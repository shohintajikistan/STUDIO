package com.shohin.studio.editing

/**
 * Converts common Russian/English editing instructions into explicit constraints.
 * This lightweight parser is a fallback and validation layer, not a replacement
 * for the planned on-device AI Director model.
 */
object PromptInterpreter {
    fun interpret(prompt: String, defaultDurationMs: Long = 45_000L): DirectorRequest {
        val text = prompt.lowercase()
        val seconds = Regex("(?:на|длительностью|for)?\\s*(\\d{1,3})\\s*(?:секунд|сек|seconds|second|s)\\b")
            .find(text)?.groupValues?.get(1)?.toLongOrNull()
        val pace = when {
            containsAny(text, "быстро", "динамично", "быстрый монтаж", "fast", "quick cuts") -> EditPace.FAST
            containsAny(text, "медленно", "спокойно", "плавно", "slow", "relaxed") -> EditPace.CALM
            containsAny(text, "кинематограф", "cinematic", "film look") -> EditPace.CINEMATIC
            else -> EditPace.BALANCED
        }
        return DirectorRequest(
            prompt = prompt,
            targetDurationMs = (seconds?.times(1_000L) ?: defaultDurationMs).coerceIn(5_000L, 180_000L),
            pace = pace,
            preferEmotion = containsAny(text, "эмоци", "драма", "чувства", "emotion", "dramatic"),
            preferAction = containsAny(text, "экшен", "движение", "действие", "action", "exciting"),
            removeLowInterest = containsAny(text, "скуч", "паузы", "лишнее", "boring", "remove dead air")
        )
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any(text::contains)
}
