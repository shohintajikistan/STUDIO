package com.shohin.studio.media

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Imports only a direct HTTPS video file URL. It deliberately does not extract
 * media from streaming pages, bypass DRM, authentication, or access controls.
 */
object DirectVideoUrlImporter {
    fun download(urlText: String, cacheDir: File, onProgress: (Long, Long) -> Unit = { _, _ -> Unit }): File {
        val parsed = URL(urlText.trim())
        require(parsed.protocol.equals("https", ignoreCase = true)) {
            "Разрешены только прямые HTTPS-ссылки."
        }
        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "video/*")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Сайт вернул HTTP $code." }
            require(connection.url.protocol.equals("https", ignoreCase = true)) {
                "Переход на небезопасный HTTP-адрес запрещён."
            }
            val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            require(type.startsWith("video/")) {
                "Это не прямая ссылка на видеофайл (тип: ${type.ifBlank { "не определён" }}). Вставь прямую HTTPS-ссылку на видео."
            }
            val total = connection.contentLengthLong.coerceAtLeast(0L)
            val target = File(cacheDir, "shohin_link_${System.currentTimeMillis()}.video")
            connection.inputStream.buffered().use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var received = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        onProgress(received, total)
                    }
                }
            }
            require(target.length() > 0L) { "Скачанный видеофайл пуст." }
            return target
        } finally {
            connection.disconnect()
        }
    }
}
