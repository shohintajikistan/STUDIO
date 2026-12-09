package com.shohin.studio.editing

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File

/** Local FFmpeg renderer. All media processing happens on-device. */
class FfmpegRenderEngine {
    fun render(input: File, output: File, edl: EditDecisionList, hasAudio: Boolean): File {
        require(input.exists() && input.length() > 0L) { "Исходное видео не найдено" }
        require(edl.segments.isNotEmpty()) { "Монтажный план пуст" }
        output.parentFile?.mkdirs()
        val filters = mutableListOf<String>()
        val videoLabels = mutableListOf<String>()
        val audioLabels = mutableListOf<String>()
        edl.segments.forEachIndexed { i, segment ->
            val start = segment.sourceStartMs / 1000.0
            val end = segment.sourceEndMs / 1000.0
            filters += "[0:v:0]trim=start=\${fmt(start)}:end=\${fmt(end)},setpts=PTS-STARTPTS,fps=30,scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p[v$i]"
            videoLabels += "[v$i]"
            if (hasAudio) {
                filters += "[0:a:0]atrim=start=\${fmt(start)}:end=\${fmt(end)},asetpts=PTS-STARTPTS,aresample=44100[a$i]"
                audioLabels += "[a$i]"
            }
        }
        if (hasAudio) {
            filters += videoLabels.zip(audioLabels).joinToString("") { it.first + it.second } +
                "concat=n=\${edl.segments.size}:v=1:a=1[outv][outa]"
        } else {
            filters += videoLabels.joinToString("") + "concat=n=\${edl.segments.size}:v=1:a=0[outv]"
        }
        val command = buildString {
            append("-y -i ").append(quote(input.absolutePath))
            append(" -filter_complex ").append(quote(filters.joinToString(";")))
            append(" -map ").append(quote("[outv]"))
            if (hasAudio) append(" -map ").append(quote("[outa]"))
            append(" -c:v libx264 -preset ultrafast -crf 23 ")
            if (hasAudio) append("-c:a aac -b:a 128k ") else append("-an ")
            append("-movflags +faststart ").append(quote(output.absolutePath))
        }
        val session = FFmpegKit.execute(command)
        if (!ReturnCode.isSuccess(session.returnCode)) {
            val detail = session.failStackTrace ?: session.allLogsAsString
            throw IllegalStateException("FFmpeg не смог собрать видео: \${detail.take(900)}")
        }
        if (!output.exists() || output.length() < 1024L) {
            throw IllegalStateException("FFmpeg завершился без корректного MP4-файла")
        }
        return output
    }

    private fun fmt(value: Double) = String.format(java.util.Locale.US, "%.3f", value)
    private fun quote(value: String) = "'" + value.replace("'", "'\\\\''") + "'"
}
