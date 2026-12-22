package com.solson.feature.modelmanager

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ResumableModelDownloaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `downloads full model via HTTP 200 and verifies SHA-256`() {
        val payload = "GGUF_TEST_MODEL_PAYLOAD_0123456789".toByteArray()
        val expectedHash = sha256(payload)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"v1\"")
                .setBody(String(payload))
        )

        val dir = tempFolder.newFolder("models")
        val part = File(dir, "qwen3.gguf.part")
        val finalFile = File(dir, "qwen3.gguf")

        val outcome = ResumableModelDownloader().download(
            url = server.url("/qwen3.gguf").toString(),
            partFile = part,
            finalFile = finalFile,
            expectedSha256 = expectedHash,
            expectedSizeBytes = payload.size.toLong(),
            savedETag = null,
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )

        assertTrue(outcome is DownloadOutcome.Completed)
        assertTrue(finalFile.exists())
        assertFalse(part.exists())
        assertEquals(expectedHash, (outcome as DownloadOutcome.Completed).sha256Hex)
    }

    @Test
    fun `resumes partial file via HTTP 206 when ETag matches`() {
        val full = "FIRST_HALF__SECOND_HALF".toByteArray()
        val firstHalf = full.copyOfRange(0, 12)
        val secondHalf = full.copyOfRange(12, full.size)
        val expectedHash = sha256(full)

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("ETag", "\"rev-1\"")
                .setHeader("Content-Range", "bytes 12-${full.size - 1}/${full.size}")
                .setBody(String(secondHalf))
        )

        val dir = tempFolder.newFolder("resume")
        val part = File(dir, "qwen3.gguf.part").apply { writeBytes(firstHalf) }
        val finalFile = File(dir, "qwen3.gguf")

        val outcome = ResumableModelDownloader().download(
            url = server.url("/qwen3.gguf").toString(),
            partFile = part,
            finalFile = finalFile,
            expectedSha256 = expectedHash,
            expectedSizeBytes = full.size.toLong(),
            savedETag = "\"rev-1\"",
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )

        val req = server.takeRequest()
        assertEquals("bytes=12-", req.getHeader("Range"))
        assertEquals("\"rev-1\"", req.getHeader("If-Range"))
        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(String(full), finalFile.readText())
    }

    @Test
    fun `restarts cleanly on ETag mismatch instead of appending stale bytes`() {
        val newContent = "BRAND_NEW_REVISION_BYTES".toByteArray()
        val expectedHash = sha256(newContent)

        // First response ignores If-Range and sends 206 with mismatched ETag -> downloader must restart clean
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("ETag", "\"rev-2\"")
                .setHeader("Content-Range", "bytes 5-9/10")
                .setBody("STALE")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"rev-2\"")
                .setBody(String(newContent))
        )

        val dir = tempFolder.newFolder("mismatch")
        val part = File(dir, "qwen3.gguf.part").apply { writeText("OLD_R") }
        val finalFile = File(dir, "qwen3.gguf")

        val outcome = ResumableModelDownloader().download(
            url = server.url("/qwen3.gguf").toString(),
            partFile = part,
            finalFile = finalFile,
            expectedSha256 = expectedHash,
            expectedSizeBytes = newContent.size.toLong(),
            savedETag = "\"rev-1\"",
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(String(newContent), finalFile.readText())
    }

    @Test
    fun `recovers from HTTP 416 via clean restart`() {
        val validBytes = "RECOVERED_FROM_416".toByteArray()
        val expectedHash = sha256(validBytes)

        server.enqueue(MockResponse().setResponseCode(416))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"rev-3\"")
                .setBody(String(validBytes))
        )

        val dir = tempFolder.newFolder("r416")
        val part = File(dir, "qwen3.gguf.part").apply { writeText("OVERSIZED_STALE_DATA") }
        val finalFile = File(dir, "qwen3.gguf")

        val outcome = ResumableModelDownloader().download(
            url = server.url("/qwen3.gguf").toString(),
            partFile = part,
            finalFile = finalFile,
            expectedSha256 = expectedHash,
            expectedSizeBytes = validBytes.size.toLong(),
            savedETag = "\"rev-3\"",
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(String(validBytes), finalFile.readText())
    }

    @Test
    fun `rejects file and deletes partial on SHA-256 mismatch`() {
        val badBytes = "CORRUPT_GGUF_DATA".toByteArray()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"v1\"")
                .setBody(String(badBytes))
        )

        val dir = tempFolder.newFolder("sha")
        val part = File(dir, "qwen3.gguf.part")
        val finalFile = File(dir, "qwen3.gguf")

        val outcome = ResumableModelDownloader().download(
            url = server.url("/qwen3.gguf").toString(),
            partFile = part,
            finalFile = finalFile,
            expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
            expectedSizeBytes = badBytes.size.toLong(),
            savedETag = null,
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )

        assertTrue(outcome is DownloadOutcome.Failed)
        assertFalse(finalFile.exists())
        assertFalse(part.exists())
    }

    @Test
    fun `download url policy allows https and loopback only`() {
        assertTrue(ResumableModelDownloader.isSafeDownloadUrl("https://huggingface.co/org/model/resolve/main/m.gguf"))
        assertTrue(ResumableModelDownloader.isSafeDownloadUrl("http://127.0.0.1:8080/m.gguf"))
        assertTrue(ResumableModelDownloader.isSafeDownloadUrl("http://localhost:9000/m.gguf"))
        assertTrue(ResumableModelDownloader.isSafeDownloadUrl("http://[::1]:9000/m.gguf"))

        assertFalse(ResumableModelDownloader.isSafeDownloadUrl("http://huggingface.co/model.gguf"))
        assertFalse(ResumableModelDownloader.isSafeDownloadUrl("http://example.com/model.gguf"))
        assertFalse(ResumableModelDownloader.isSafeDownloadUrl("file:///sdcard/model.gguf"))
        assertFalse(ResumableModelDownloader.isSafeDownloadUrl("ftp://example.com/model.gguf"))
        assertFalse(ResumableModelDownloader.isSafeDownloadUrl(""))

        val dir = tempFolder.newFolder("insecure")
        val outcome = ResumableModelDownloader().download(
            url = "http://example.com/insecure.gguf",
            partFile = File(dir, "insecure.gguf.part"),
            finalFile = File(dir, "insecure.gguf"),
            expectedSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
            expectedSizeBytes = 10L,
            savedETag = null,
            shouldStop = { false },
            onProgress = { _, _, _ -> }
        )
        assertTrue(outcome is DownloadOutcome.Failed)
        assertTrue((outcome as DownloadOutcome.Failed).message.contains("non-HTTPS"))
    }
}
