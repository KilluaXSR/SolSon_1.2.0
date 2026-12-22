package com.solson.feature.modelmanager

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed class DownloadOutcome {
    data class Completed(
        val finalFile: File,
        val totalBytes: Long,
        val sha256Hex: String,
        val eTag: String?
    ) : DownloadOutcome()

    data class Paused(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val eTag: String?
    ) : DownloadOutcome()

    data class Failed(
        val message: String,
        val downloadedBytes: Long,
        val eTag: String?
    ) : DownloadOutcome()
}

/**
 * Pure JVM-testable HTTP Range downloader for large GGUF weights.
 * Supports:
 * - If-Range / ETag validation so mismatched model revisions never append onto stale .part files
 * - HTTP 206 Partial Content resume
 * - HTTP 200 full-restart truncation
 * - HTTP 416 Range Not Satisfiable recovery
 * - Full streaming SHA-256 verification before atomic .part -> final rename
 */
class ResumableModelDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()
) {
    fun download(
        url: String,
        partFile: File,
        finalFile: File,
        expectedSha256: String,
        expectedSizeBytes: Long,
        savedETag: String?,
        shouldStop: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, eTag: String?) -> Unit
    ): DownloadOutcome {
        if (!isSafeDownloadUrl(url)) {
            return DownloadOutcome.Failed(
                message = "Rejected insecure non-HTTPS model download URL",
                downloadedBytes = 0L,
                eTag = null
            )
        }
        partFile.parentFile?.mkdirs()
        finalFile.parentFile?.mkdirs()

        val initialOutcome = executeTransfer(
            url = url,
            partFile = partFile,
            expectedSizeBytes = expectedSizeBytes,
            savedETag = savedETag,
            allowResume = true,
            shouldStop = shouldStop,
            onProgress = onProgress
        )

        val transfer = when (initialOutcome) {
            is TransferResult.RestartClean -> {
                partFile.delete()
                executeTransfer(
                    url = url,
                    partFile = partFile,
                    expectedSizeBytes = expectedSizeBytes,
                    savedETag = null,
                    allowResume = false,
                    shouldStop = shouldStop,
                    onProgress = onProgress
                )
            }
            else -> initialOutcome
        }

        return when (transfer) {
            is TransferResult.Success -> {
                val computedSha = computeSha256Hex(partFile)
                val enforcePinnedSha = expectedSha256.isNotBlank()
                if (enforcePinnedSha && !computedSha.equals(expectedSha256, ignoreCase = true)) {
                    partFile.delete()
                    DownloadOutcome.Failed(
                        message = "SHA-256 checksum mismatch (expected $expectedSha256, got $computedSha)",
                        downloadedBytes = 0L,
                        eTag = null
                    )
                } else {
                    if (finalFile.exists()) {
                        finalFile.delete()
                    }
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }
                    DownloadOutcome.Completed(
                        finalFile = finalFile,
                        totalBytes = finalFile.length(),
                        sha256Hex = computedSha,
                        eTag = transfer.eTag
                    )
                }
            }
            is TransferResult.Paused -> DownloadOutcome.Paused(
                downloadedBytes = transfer.downloadedBytes,
                totalBytes = transfer.totalBytes,
                eTag = transfer.eTag
            )
            is TransferResult.Error -> DownloadOutcome.Failed(
                message = transfer.message,
                downloadedBytes = partFile.takeIf { it.exists() }?.length() ?: 0L,
                eTag = transfer.eTag
            )
            is TransferResult.RestartClean -> DownloadOutcome.Failed(
                message = "Download failed after clean restart attempt",
                downloadedBytes = 0L,
                eTag = null
            )
        }
    }

    private sealed class TransferResult {
        data class Success(val totalBytes: Long, val eTag: String?) : TransferResult()
        data class Paused(val downloadedBytes: Long, val totalBytes: Long, val eTag: String?) : TransferResult()
        data class Error(val message: String, val eTag: String?) : TransferResult()
        data object RestartClean : TransferResult()
    }

    private fun executeTransfer(
        url: String,
        partFile: File,
        expectedSizeBytes: Long,
        savedETag: String?,
        allowResume: Boolean,
        shouldStop: () -> Boolean,
        onProgress: (Long, Long, String?) -> Unit
    ): TransferResult {
        val existingBytes = if (allowResume && partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "SolSon-Android/1.2")

        val attemptingRange = existingBytes > 0L && !savedETag.isNullOrBlank()
        if (attemptingRange) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
            reqBuilder.header("If-Range", savedETag!!)
        } else if (existingBytes > 0L) {
            // Without a verified ETag, do not blindly append onto an unknown revision.
            partFile.delete()
        }

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val respETag = resp.header("ETag")?.trim()?.takeIf { it.isNotEmpty() } ?: savedETag
                when (resp.code) {
                    416 -> {
                        val currentLen = if (partFile.exists()) partFile.length() else 0L
                        if (expectedSizeBytes > 0L && currentLen == expectedSizeBytes) {
                            return TransferResult.Success(totalBytes = currentLen, eTag = respETag)
                        }
                        return TransferResult.RestartClean
                    }
                    200 -> {
                        val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: expectedSizeBytes
                        val body = resp.body ?: return TransferResult.Error("Empty response body", respETag)
                        streamToFile(
                            input = body.byteStream(),
                            partFile = partFile,
                            append = false,
                            initialOffset = 0L,
                            totalBytes = contentLen,
                            eTag = respETag,
                            shouldStop = shouldStop,
                            onProgress = onProgress
                        )
                    }
                    206 -> {
                        if (!attemptingRange) {
                            return TransferResult.RestartClean
                        }
                        if (!savedETag.isNullOrBlank() && respETag != null && respETag != savedETag) {
                            // Server switched file revision despite Range request: restart cleanly.
                            return TransferResult.RestartClean
                        }
                        val contentRange = resp.header("Content-Range")
                        val rangeTotal = parseContentRangeTotal(contentRange) ?: expectedSizeBytes
                        val rangeStart = parseContentRangeStart(contentRange)
                        if (rangeStart != null && rangeStart != existingBytes) {
                            return TransferResult.RestartClean
                        }
                        val body = resp.body ?: return TransferResult.Error("Empty 206 body", respETag)
                        streamToFile(
                            input = body.byteStream(),
                            partFile = partFile,
                            append = true,
                            initialOffset = existingBytes,
                            totalBytes = rangeTotal,
                            eTag = respETag,
                            shouldStop = shouldStop,
                            onProgress = onProgress
                        )
                    }
                    else -> TransferResult.Error("HTTP ${resp.code} ${resp.message}", respETag)
                }
            }
        } catch (t: Throwable) {
            TransferResult.Error(t.message ?: "Network error", savedETag)
        }
    }

    private fun streamToFile(
        input: java.io.InputStream,
        partFile: File,
        append: Boolean,
        initialOffset: Long,
        totalBytes: Long,
        eTag: String?,
        shouldStop: () -> Boolean,
        onProgress: (Long, Long, String?) -> Unit
    ): TransferResult {
        var written = initialOffset
        val buffer = ByteArray(64 * 1024)
        var lastEmit = System.currentTimeMillis()
        FileOutputStream(partFile, append).use { out ->
            while (true) {
                if (shouldStop()) {
                    out.flush()
                    return TransferResult.Paused(written, totalBytes, eTag)
                }
                val read = input.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
                written += read
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 350L) {
                    onProgress(written, totalBytes, eTag)
                    lastEmit = now
                }
            }
            out.flush()
        }
        onProgress(written, totalBytes, eTag)
        return TransferResult.Success(totalBytes = written, eTag = eTag)
    }

    companion object {
        fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun isSafeDownloadUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) return false
            val parsed = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
            val scheme = parsed.scheme?.lowercase() ?: return false
            val host = parsed.host?.lowercase() ?: return false
            if (scheme == "https") return true
            if (scheme == "http" && (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]")) {
                return true
            }
            return false
        }

        internal fun parseContentRangeStart(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)").find(header) ?: return null
            return match.groupValues[1].toLongOrNull()
        }

        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+)").find(header) ?: return null
            return match.groupValues[3].toLongOrNull()
        }
    }
}
