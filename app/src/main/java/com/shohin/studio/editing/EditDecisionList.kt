package com.shohin.studio.editing

import kotlin.math.max
import kotlin.math.min

/**
 * Platform-neutral edit decision list (EDL).
 * This is the stable contract between analysis, the director and the renderer.
 */
data class SceneCandidate(
    val id: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val visualInterest: Float = 0f,
    val motion: Float = 0f,
    val speechEnergy: Float = 0f,
    val emotion: Float = 0f,
    val sharpness: Float = 0f,
    val analysisConfidence: Float = 0f,
    val transcript: String? = null
) {
    val durationMs: Long get() = (sourceEndMs - sourceStartMs).coerceAtLeast(0L)
    val score: Float
        get() = (
            visualInterest.coerceIn(0f, 1f) * 0.28f +
            motion.coerceIn(0f, 1f) * 0.16f +
            speechEnergy.coerceIn(0f, 1f) * 0.12f +
            emotion.coerceIn(0f, 1f) * 0.20f +
            sharpness.coerceIn(0f, 1f) * 0.10f +
            analysisConfidence.coerceIn(0f, 1f) * 0.14f
        )
}

data class EditSegment(
    val sceneId: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val timelineStartMs: Long,
    val timelineEndMs: Long,
    val speed: Float = 1f,
    val reason: String
)

data class EditDecisionList(
    val title: String,
    val prompt: String,
    val targetDurationMs: Long,
    val segments: List<EditSegment>,
    val revision: Int = 0,
    val notes: List<String> = emptyList()
) {
    val durationMs: Long get() = segments.lastOrNull()?.timelineEndMs ?: 0L
}

enum class EditPace { CALM, BALANCED, FAST, CINEMATIC }

data class DirectorRequest(
    val prompt: String,
    val targetDurationMs: Long = 45_000L,
    val pace: EditPace = EditPace.BALANCED,
    val preferEmotion: Boolean = false,
    val preferAction: Boolean = false,
    val removeLowInterest: Boolean = true
)

/**
 * First deterministic planner. It produces a real EDL from measured scene features.
 * Later the on-device LLM will interpret free-form prompts and provide structured
 * constraints; this class remains the safety/validation layer.
 */
object SmartEditPlanner {
    fun plan(scenes: List<SceneCandidate>, request: DirectorRequest): EditDecisionList {
        val valid = scenes.filter { it.sourceEndMs > it.sourceStartMs }
        if (valid.isEmpty()) return EditDecisionList(
            title = "Новый монтаж",
            prompt = request.prompt,
            targetDurationMs = request.targetDurationMs,
            segments = emptyList(),
            notes = listOf("Нет пригодных сцен: сначала нужен анализ исходного видео.")
        )

        val minScore = if (request.removeLowInterest) 0.24f else 0f
        val eligible = valid.filter { it.score >= minScore }.ifEmpty { valid }
        val ranked = eligible.sortedByDescending { scene ->
            scene.score +
                (if (request.preferEmotion) scene.emotion.coerceIn(0f, 1f) * 0.20f else 0f) +
                (if (request.preferAction) scene.motion.coerceIn(0f, 1f) * 0.20f else 0f)
        }

        val paceFactor = when (request.pace) {
            EditPace.CALM -> 1.35f
            EditPace.BALANCED -> 1f
            EditPace.FAST -> 0.68f
            EditPace.CINEMATIC -> 1.12f
        }
        val target = request.targetDurationMs.coerceIn(5_000L, 180_000L)
        val averageShot = when (request.pace) {
            EditPace.CALM -> 5_500L
            EditPace.BALANCED -> 3_800L
            EditPace.FAST -> 2_400L
            EditPace.CINEMATIC -> 4_800L
        }
        val selected = mutableListOf<Pair<SceneCandidate, Long>>()
        var remaining = target
        for (scene in ranked) {
            if (remaining <= 0L) break
            val desired = (averageShot * paceFactor).toLong().coerceAtLeast(900L)
            val take = min(scene.durationMs, min(desired, remaining))
            if (take >= 700L) {
                selected += scene to take
                remaining -= take
            }
        }

        // Open with the strongest available moment, then return to chronological order.
        val strongest = selected.maxByOrNull { it.first.score }
        val chronological = selected.sortedBy { it.first.sourceStartMs }.toMutableList()
        if (strongest != null) {
            chronological.remove(strongest)
            chronological.add(0, strongest)
        }

        var cursor = 0L
        val segments = chronological.map { (scene, duration) ->
            val sourceStart = scene.sourceStartMs
            val sourceEnd = min(scene.sourceEndMs, sourceStart + duration)
            val segment = EditSegment(
                sceneId = scene.id,
                sourceStartMs = sourceStart,
                sourceEndMs = sourceEnd,
                timelineStartMs = cursor,
                timelineEndMs = cursor + (sourceEnd - sourceStart),
                reason = "Оценка интереса: ${"%.2f".format(java.util.Locale.US, scene.score)}"
            )
            cursor = segment.timelineEndMs
            segment
        }

        return EditDecisionList(
            title = "Монтаж по заданию",
            prompt = request.prompt,
            targetDurationMs = target,
            segments = segments,
            notes = listOf("Черновой план построен по метрикам сцен; AI Director уточнит смысл и последовательность после локального анализа.")
        )
    }

    /** Applies a simple, transparent revision command to an existing EDL. */
    fun revise(
        current: EditDecisionList,
        scenes: List<SceneCandidate>,
        instruction: String
    ): EditDecisionList {
        val text = instruction.lowercase()
        val fast = listOf("быстр", "динамич", "темп").any(text::contains)
        val calm = listOf("медлен", "спокой", "плавн").any(text::contains)
        val emotional = listOf("эмоц", "чувств", "драм").any(text::contains)
        val action = listOf("экшен", "действ", "движ").any(text::contains)
        val removeBoring = listOf("скуч", "лишн", "затянут").any(text::contains)
        val target = Regex("(\\d{1,3})\\s*(секунд|сек|s)\\b").find(text)
            ?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)
            ?: current.targetDurationMs

        val request = DirectorRequest(
            prompt = current.prompt + "\nПравка: " + instruction,
            targetDurationMs = target,
            pace = when {
                fast -> EditPace.FAST
                calm -> EditPace.CALM
                else -> EditPace.BALANCED
            },
            preferEmotion = emotional,
            preferAction = action,
            removeLowInterest = removeBoring || true
        )
        val revised = plan(scenes, request)
        return revised.copy(
            title = current.title,
            revision = current.revision + 1,
            notes = revised.notes + "Применена правка №${current.revision + 1}: $instruction"
        )
    }
}
