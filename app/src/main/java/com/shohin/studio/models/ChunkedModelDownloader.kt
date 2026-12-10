package com.shohin.studio.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Verified, resumable model downloader.
 *
 * Model manifests must be bundled with the app and pin HTTPS URL, byte size,
 * full SHA-256, license metadata and per-chunk SHA-256 values. Never trust
 * URLs or checksums supplied by an untrusted remote response.
 *
 * Each chunk is small (4 MiB by default) and an interrupted chunk is resumed
 * with HTTP Range on the next attempt. This supports large models (including
 * multi-gigabyte files) without restarting a whole download after a disconnect.
 */
data class ModelDownloadManifest(
    val modelId: String,
    val version: String,
    val downloadUrl: String,
    val totalBytes: Long,
    val sha256: String,
    val chunkSizeBytes: Long = 4L * 1024L * 1024L,
    val chunkSha256: List<String>,
    val licenseName: String,
    val licenseUrl: String
) {
    init {
        require(modelId.matches(Regex("[A-Za-z0-9._-]+"))) { "Invalid model ID." }
        require(version.isNotBlank())
        require(downloadUrl.startsWith("https://")) { "Only HTTPS model sources are allowed." }
        require(totalBytes > 0L)
        require(chunkSizeBytes in (256L * 1024L..(16L * 1024L * 1024L)))
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")))
        require(licenseName.isNotBlank() && licenseUrl.startsWith("https://"))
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
    val fraction: Float
        get() = (completedBytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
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
        require(modelsDirectory.exists() || modelsDirectory.mkdirs()) {
            "Cannot create models directory"
        }
        val workDir = File(modelsDirectory, ".${manifest.modelId}-${manifest.version}.parts")
        if (!workDir.exists() && !workDir.mkdirs()) error("Cannot create model staging directory")

        val totalChunks = manifest.chunkSha256.size
        var doneBytes = 0L
        var doneChunks = 0

        for (index in 0 until totalChunks) {
            val start = index.toLong() * manifest.chunkSizeBytes
            val expectedLength = minOf(manifest.chunkSizeBytes, manifest.totalBytes - start)
            val part = File(workDir, "part-%05d.bin".format(index))
            val validExisting = part.isFile && part.length() == expectedLength &&
                sha256(part).equals(manifest.chunkSha256[index], ignoreCase = true)

            if (!validExisting) {
                if (part.exists() && part.length() > expectedLength) part.delete()
                downloadRangeResumable(
                    manifest.downloadUrl,
                    start,
                    expectedLength,
                    part
                )
                require(part.length() == expectedLength) {
                    "Chunk ${index + 1} has an unexpected size"
                }
                require(sha256(part).equals(manifest.chunkSha256[index], ignoreCase = true)) {
                    "Chunk ${index + 1} failed SHA-256 verification. Retry the download."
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

    /**
     * Resume an incomplete chunk from its current byte length. If the process
     * or connection stops, the partial file is intentionally kept for retry.
     */
    private fun downloadRangeResumable(
        url: String,
        chunkStart: Long,
        expectedLength: Long,
        destination: File
    ) {
        val chunkEnd = chunkStart + expectedLength - 1L
        var existing = if (destination.isFile) destination.length() else 0L
        if (existing >= expectedLength) {
            if (existing == expectedLength) return
            destination.delete()
            existing = 0L
        }

        val requestStart = chunkStart + existing
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=$requestStart-$chunkEnd")
            setRequestProperty("Accept-Encoding", "identity")
        }

        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_PARTIAL) {
                "Model host must support HTTP Range (expected 206, got $code)"
            }
            val contentRange = connection.getHeaderField("Content-Range") ?: ""
            require(contentRange.startsWith("bytes $requestStart-$chunkEnd/")) {
                "Unexpected Content-Range: $contentRange"
            }

            RandomAccessFile(destination, "rw").use { output ->
                output.seek(existing)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
                output.fd.sync()
            }
            require(destination.length() == expectedLength) {
                "Incomplete chunk received; retry to resume from the last byte"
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
