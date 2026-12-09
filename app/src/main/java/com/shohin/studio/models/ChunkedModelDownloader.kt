package com.shohin.studio.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Verified, resumable-by-chunk model downloader.
 *
 * A manifest must be shipped by the app with pinned HTTPS URL, byte size,
 * full SHA-256, license metadata and per-chunk SHA-256 values. Never trust
 * a model URL or checksum supplied by an untrusted remote response.
 */
data class ModelDownloadManifest(
    val modelId: String,
    val version: String,
    val downloadUrl: String,
    val totalBytes: Long,
    val sha256: String,
    val chunkSizeBytes: Long = 50L * 1024L * 1024L,
    val chunkSha256: List<String>,
    val licenseName: String,
    val licenseUrl: String
) {
    init {
        require(downloadUrl.startsWith("https://")) { "Only HTTPS model sources are allowed." }
        require(totalBytes > 0L)
        require(chunkSizeBytes in (1L..(50L * 1024L * 1024L)))
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")))
        val expectedChunks = ((totalBytes + chunkSizeBytes - 1L) / chunkSizeBytes).toInt()
        require(chunkSha256.size == expectedChunks)
        require(chunkSha256.all { it.matches(Regex("[a-fA-F0-9]{64}")) })
    }
}

data class ModelDownloadProgress(
    val completedBytes: Long,
    val totalBytes: Long,
    val completedChunks: Int,
    val totalChunks: Int
) {
    val fraction: Float get() = (completedBytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
}

class ChunkedModelDownloader(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 60_000
) {
    suspend fun download(
        manifest: ModelDownloadManifest,
        modelsDirectory: File,
        onProgress: (ModelDownloadProgress) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val workDir = File(modelsDirectory, ".${manifest.modelId}-${manifest.version}.parts")
        if (!workDir.exists() && !workDir.mkdirs()) error("Cannot create model staging directory")
        val totalChunks = manifest.chunkSha256.size
        var doneBytes = 0L
        var doneChunks = 0

        for (index in 0 until totalChunks) {
            val start = index * manifest.chunkSizeBytes
            val expectedLength = minOf(manifest.chunkSizeBytes, manifest.totalBytes - start)
            val part = File(workDir, "part-%05d.bin".format(index))
            val validExisting = part.isFile && part.length() == expectedLength &&
                sha256(part).equals(manifest.chunkSha256[index], ignoreCase = true)
            if (!validExisting) {
                part.delete()
                downloadRange(manifest.downloadUrl, start, start + expectedLength - 1L, part)
                require(part.length() == expectedLength) { "Chunk ${index + 1} has an unexpected size" }
                require(sha256(part).equals(manifest.chunkSha256[index], ignoreCase = true)) {
                    "Chunk ${index + 1} failed SHA-256 verification"
                }
            }
            doneBytes += expectedLength
            doneChunks++
            onProgress(ModelDownloadProgress(doneBytes, manifest.totalBytes, doneChunks, totalChunks))
        }

        val finalFile = File(modelsDirectory, "${manifest.modelId}-${manifest.version}.model")
        val temporary = File(modelsDirectory, finalFile.name + ".assembling")
        RandomAccessFile(temporary, "rw").use { output ->
            output.setLength(0L)
            for (index in 0 until totalChunks) {
                File(workDir, "part-%05d.bin".format(index)).inputStream().use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            output.fd.sync()
        }
        require(temporary.length() == manifest.totalBytes) { "Assembled model size mismatch" }
        require(sha256(temporary).equals(manifest.sha256, ignoreCase = true)) {
            "Final model failed SHA-256 verification"
        }
        if (finalFile.exists() && !finalFile.delete()) error("Cannot replace previous model file")
        if (!temporary.renameTo(finalFile)) error("Cannot finalize downloaded model")
        workDir.deleteRecursively()
        finalFile
    }

    private fun downloadRange(url: String, start: Long, end: Long, destination: File) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=$start-$end")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_PARTIAL) {
                "Model host must support HTTP Range (expected 206, got $code)"
            }
            val contentRange = connection.getHeaderField("Content-Range") ?: ""
            require(contentRange.startsWith("bytes $start-$end/")) { "Unexpected Content-Range: $contentRange" }
            connection.inputStream.use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
