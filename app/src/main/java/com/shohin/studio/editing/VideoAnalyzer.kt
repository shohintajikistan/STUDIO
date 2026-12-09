package com.shohin.studio.editing

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class VideoAnalysisResult(
    val durationMs: Long, val width: Int, val height: Int, val frameCount: Int,
    val scenes: List<SceneCandidate>, val hasAudio: Boolean
)

/** Extracts real video frames and computes lightweight visual features on-device. */
class VideoAnalyzer(private val context: Context) {
    suspend fun analyze(uri: Uri): VideoAnalysisResult = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(1L) ?: error("Не удалось прочитать длительность видео")
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)?.equals("yes", true) == true
            val stepMs = max(1_500L, duration / 100L)
            val scenes = mutableListOf<SceneCandidate>()
            var previous: Bitmap? = null
            var timeMs = 0L
            var index = 0
            while (timeMs < duration && index < 120) {
                val frame = retriever.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    val features = inspect(frame, previous)
                    val start = max(0L, timeMs - stepMs / 2)
                    val end = min(duration, max(start + 500L, timeMs + stepMs / 2))
                    scenes += SceneCandidate(
                        id = "frame_$index", sourceStartMs = start, sourceEndMs = end,
                        visualInterest = features.interest, motion = features.motion,
                        speechEnergy = 0f, emotion = 0f, sharpness = features.sharpness,
                        analysisConfidence = 0.72f
                    )
                    previous?.recycle()
                    previous = frame
                    index++
                } else {
                    previous?.recycle()
                    previous = null
                }
                timeMs += stepMs
            }
            previous?.recycle()
            if (scenes.isEmpty()) error("Не удалось извлечь кадры из этого видео")
            VideoAnalysisResult(duration, width, height, scenes.size, scenes, hasAudio)
        } finally {
            retriever.release()
        }
    }

    private data class Features(val interest: Float, val motion: Float, val sharpness: Float)

    private fun inspect(bitmap: Bitmap, previous: Bitmap?): Features {
        val w = bitmap.width
        val h = bitmap.height
        val grid = 24
        var sum = 0.0
        var sumSq = 0.0
        var saturation = 0.0
        var edge = 0.0
        var motion = 0.0
        var count = 0
        val prevW = previous?.width ?: 0
        val prevH = previous?.height ?: 0
        for (gy in 0 until grid) {
            val y = (gy * h / grid).coerceIn(0, h - 1)
            for (gx in 0 until grid) {
                val x = (gx * w / grid).coerceIn(0, w - 1)
                val c = bitmap.getPixel(x, y)
                val r = (c shr 16 and 255).toDouble() / 255.0
                val g = (c shr 8 and 255).toDouble() / 255.0
                val b = (c and 255).toDouble() / 255.0
                val l = 0.2126 * r + 0.7152 * g + 0.0722 * b
                sum += l
                sumSq += l * l
                saturation += max(r, max(g, b)) - min(r, min(g, b))
                if (gx > 0) {
                    val left = bitmap.getPixel(((gx - 1) * w / grid).coerceIn(0, w - 1), y)
                    val ll = (0.2126 * (left shr 16 and 255) + 0.7152 * (left shr 8 and 255) + 0.0722 * (left and 255)) / 255.0
                    edge += abs(l - ll)
                }
                if (previous != null && prevW > 0 && prevH > 0) {
                    val pc = previous.getPixel((x.toLong() * prevW / w).toInt().coerceIn(0, prevW - 1), (y.toLong() * prevH / h).toInt().coerceIn(0, prevH - 1))
                    val pr = (pc shr 16 and 255).toDouble() / 255.0
                    val pg = (pc shr 8 and 255).toDouble() / 255.0
                    val pb = (pc and 255).toDouble() / 255.0
                    val pl = 0.2126 * pr + 0.7152 * pg + 0.0722 * pb
                    motion += abs(l - pl)
                }
                count++
            }
        }
        val mean = sum / count
        val variance = max(0.0, sumSq / count - mean * mean)
        val contrast = min(1.0, kotlin.math.sqrt(variance) * 2.5)
        val color = saturation / count
        val interest = (contrast * 0.55 + color * 0.25 + min(1.0, edge / count * 5.0) * 0.20).toFloat().coerceIn(0f, 1f)
        val motionScore = if (previous == null) 0f else (motion / count * 2.8).toFloat().coerceIn(0f, 1f)
        val sharpness = min(1.0, edge / count * 7.0).toFloat()
        return Features(interest, motionScore, sharpness)
    }
}
