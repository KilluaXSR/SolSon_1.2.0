package com.solson.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import com.solson.core.experience.api.OcrBackendKind
import com.solson.core.experience.api.OcrCapabilityState
import com.solson.core.experience.api.OcrResult
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Real standalone offline Arabic + English OCR engine backed by Tesseract4Android 4.9.0
 * (Apache-2.0, Tesseract 5.5 + Leptonica, Android 15 16 KB page-size compatible).
 *
 * Design guarantees:
 * - Strictly separated from the multimodal Vision VQA engine (`libsolson_vision.so`).
 * - Trained data files (`ara.traineddata`, `eng.traineddata`) are NEVER bundled inside the APK;
 *   they are downloaded on demand from `tesseract-ocr/tessdata_fast` into app-private
 *   `filesDir/ocr_models/tessdata/` with canonical-path confinement and checksum/size checks.
 * - Zero cloud uploads: all recognition executes 100% locally on device.
 * - Supports EXIF rotation correction, bounded downscaling, lightweight contrast enhancement,
 *   mixed RTL/LTR line preservation, cooperative cancellation, and safe native memory recycle.
 */
class LocalOcrService(
    private val context: Context? = null
) {
    private val tessRootDir: File?
        get() = context?.let { File(it.filesDir, "ocr_models").apply { mkdirs() } }

    private val tessDataDir: File?
        get() = tessRootDir?.let { File(it, "tessdata").apply { mkdirs() } }

    private val apiLock = Any()
    private var activeApi: TessBaseAPI? = null

    private val cancelRequested = AtomicBoolean(false)
    private val operationActive = AtomicBoolean(false)

    fun probeCapability(): OcrCapabilityState {
        val libraryLinked = isTesseractLinked()
        if (!libraryLinked) {
            return OcrCapabilityState(
                backend = OcrBackendKind.NONE_BUNDLED,
                isAvailable = false,
                detail = "Tesseract4Android native library is not linked in this build."
            )
        }
        val dir = tessDataDir
        val araFile = dir?.let { File(it, ARA_FILE_NAME) }
        val engFile = dir?.let { File(it, ENG_FILE_NAME) }
        val araOk = araFile != null && araFile.exists() && araFile.length() > MIN_VALID_TRAINEDDATA_BYTES
        val engOk = engFile != null && engFile.exists() && engFile.length() > MIN_VALID_TRAINEDDATA_BYTES
        val langs = buildList {
            if (araOk) add("ara")
            if (engOk) add("eng")
        }
        val bytes = (if (araOk) araFile!!.length() else 0L) + (if (engOk) engFile!!.length() else 0L)

        return if (langs.isNotEmpty()) {
            OcrCapabilityState(
                backend = OcrBackendKind.TESSERACT_OFFLINE,
                isAvailable = true,
                detail = "Offline Tesseract 5 ready (${langs.joinToString("+")}). Zero images leave the device.",
                installedLanguages = langs,
                araInstalled = araOk,
                engInstalled = engOk,
                installedBytes = bytes
            )
        } else {
            OcrCapabilityState(
                backend = OcrBackendKind.TESSERACT_OFFLINE,
                isAvailable = false,
                detail = "Tesseract 5 linked. Download Arabic + English OCR data (~5.5 MB) to enable offline text extraction.",
                installedLanguages = emptyList(),
                araInstalled = false,
                engInstalled = false,
                installedBytes = 0L
            )
        }
    }

    /**
     * Downloads `ara.traineddata` and `eng.traineddata` from official `tesseract-ocr/tessdata_fast`
     * over HTTPS strictly into app-private `filesDir/ocr_models/tessdata/`.
     * Never writes outside `tessdata/`. Verifies exact SHA-256 and byte counts for both
     * `eng.traineddata` and `ara.traineddata`.
     */
    fun downloadLanguageData(
        offlineOnlyMode: Boolean,
        onStatus: (String) -> Unit = {}
    ): Result<OcrCapabilityState> {
        if (offlineOnlyMode) {
            return Result.failure(IllegalStateException("Offline-only mode is active. Disable it to download OCR language data."))
        }
        val dir = tessDataDir ?: return Result.failure(IllegalStateException("Application storage context unavailable."))
        if (!operationActive.compareAndSet(false, true)) {
            return Result.failure(IllegalStateException("Another OCR operation is already running."))
        }
        cancelRequested.set(false)
        return try {
            runCatching {
                val packs = listOf(
                    TrainedDataSpec(
                        fileName = ENG_FILE_NAME,
                        url = ENG_URL,
                        expectedBytes = ENG_EXPECTED_BYTES,
                        expectedSha256 = ENG_EXPECTED_SHA256
                    ),
                    TrainedDataSpec(
                        fileName = ARA_FILE_NAME,
                        url = ARA_URL,
                        expectedBytes = ARA_EXPECTED_BYTES,
                        expectedSha256 = ARA_EXPECTED_SHA256
                    )
                )
                packs.forEach { pack ->
                    if (cancelRequested.get()) error("OCR language download cancelled.")
                    onStatus("Downloading ${pack.fileName}...")
                    downloadSinglePack(dir, pack)
                }
                probeCapability()
            }
        } finally {
            operationActive.set(false)
        }
    }

    fun deleteLanguageData(): OcrCapabilityState {
        val dir = tessDataDir
        if (dir != null) {
            listOf(ARA_FILE_NAME, ENG_FILE_NAME).forEach { name ->
                val f = File(dir, name)
                ensureConfined(dir, f)
                if (f.exists()) f.delete()
            }
        }
        return probeCapability()
    }

    fun cancel() {
        cancelRequested.set(true)
        synchronized(apiLock) {
            runCatching { activeApi?.stop() }
        }
    }

    suspend fun extractText(imageFile: File, preferredLanguages: String? = null): OcrResult {
        if (!imageFile.exists() || !imageFile.isFile) {
            return OcrResult(
                success = false,
                backend = OcrBackendKind.NONE_BUNDLED,
                error = "Image file is missing or unreadable."
            )
        }
        val cap = probeCapability()
        if (!cap.isAvailable || cap.backend != OcrBackendKind.TESSERACT_OFFLINE) {
            return OcrResult(
                success = false,
                backend = cap.backend,
                error = cap.detail
            )
        }
        val rootPath = tessRootDir?.canonicalPath
            ?: return OcrResult(
                success = false,
                backend = cap.backend,
                error = "OCR data directory unavailable."
            )

        if (!operationActive.compareAndSet(false, true)) {
            return OcrResult(
                success = false,
                backend = cap.backend,
                error = "Another OCR operation is currently active."
            )
        }
        val langSpec = selectLanguageSpec(cap, preferredLanguages)
        cancelRequested.set(false)

        val preprocessed = try {
            decodeAndPreprocessForOcr(imageFile, MAX_OCR_EDGE_PX)
        } catch (_: Throwable) {
            null
        } ?: run {
            operationActive.set(false)
            return OcrResult(
                success = false,
                backend = cap.backend,
                error = "Could not decode image for OCR (corrupt or unsupported format)."
            )
        }

        var api: TessBaseAPI? = null
        return try {
            if (cancelRequested.get()) {
                return OcrResult(success = false, backend = cap.backend, error = "OCR cancelled.")
            }
            val instance = TessBaseAPI()
            synchronized(apiLock) {
                api = instance
            }
            val initialized = instance.init(rootPath, langSpec)
            if (!initialized) {
                return OcrResult(
                    success = false,
                    backend = cap.backend,
                    languagesUsed = langSpec,
                    error = "Failed initializing Tesseract engine for '$langSpec'."
                )
            }
            if (cancelRequested.get()) {
                return OcrResult(
                    success = false,
                    backend = cap.backend,
                    languagesUsed = langSpec,
                    error = "OCR cancelled."
                )
            }
            synchronized(apiLock) {
                activeApi = instance
            }
            instance.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            instance.setVariable("preserve_interword_spaces", "1")
            instance.setImage(preprocessed)

            val rawText = instance.utF8Text.orEmpty()
            if (cancelRequested.get()) {
                return OcrResult(
                    success = false,
                    backend = cap.backend,
                    languagesUsed = langSpec,
                    error = "OCR cancelled."
                )
            }
            val cleaned = normalizeRecognizedText(rawText)
            if (cleaned.isBlank()) {
                OcrResult(
                    success = false,
                    backend = cap.backend,
                    languagesUsed = langSpec,
                    error = "No readable Arabic or English text was detected in this image."
                )
            } else {
                OcrResult(
                    success = true,
                    extractedText = cleaned,
                    backend = cap.backend,
                    languagesUsed = langSpec
                )
            }
        } catch (err: Throwable) {
            OcrResult(
                success = false,
                backend = cap.backend,
                languagesUsed = langSpec,
                error = err.message ?: "Local OCR execution failed."
            )
        } finally {
            synchronized(apiLock) {
                activeApi = null
                runCatching { api?.recycle() }
            }
            if (!preprocessed.isRecycled) preprocessed.recycle()
            operationActive.set(false)
        }
    }

    private fun selectLanguageSpec(cap: OcrCapabilityState, preferred: String?): String {
        val wantAra = preferred?.contains("ara", ignoreCase = true) == true
        val wantEng = preferred?.contains("eng", ignoreCase = true) == true
        return when {
            wantAra && cap.araInstalled && cap.engInstalled -> "ara+eng"
            wantEng && cap.engInstalled && cap.araInstalled -> "eng+ara"
            cap.araInstalled && cap.engInstalled -> "ara+eng"
            cap.araInstalled -> "ara"
            else -> "eng"
        }
    }

    private fun normalizeRecognizedText(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lineSequence()
            .map { line -> line.trimEnd() }
            .filterIndexed { idx, line ->
                // Collapse consecutive blank lines while preserving paragraph separation.
                line.isNotBlank() || idx > 0
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun decodeAndPreprocessForOcr(file: File, maxEdgePx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while ((bounds.outWidth / sample) > maxEdgePx * 2 || (bounds.outHeight / sample) > maxEdgePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val rotated = try {
            applyExifOrientation(decoded, file.absolutePath)
        } catch (_: Throwable) {
            decoded
        }
        if (rotated !== decoded && !decoded.isRecycled) decoded.recycle()

        val scaled = try {
            scaleDownIfNeeded(rotated, maxEdgePx)
        } catch (_: Throwable) {
            rotated
        }
        if (scaled !== rotated && !rotated.isRecycled) rotated.recycle()

        // Convert to grayscale + mild contrast stretch to help low-light/low-quality phone captures.
        val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val saturation = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.25f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        saturation.postConcat(contrastMatrix)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(saturation)
        }
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        if (scaled !== out && !scaled.isRecycled) scaled.recycle()
        out
    }.getOrNull()

    private fun applyExifOrientation(src: Bitmap, path: String): Bitmap {
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxEdgePx: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxEdgePx) return src
        val ratio = maxEdgePx.toFloat() / longest.toFloat()
        val w = max(1, (src.width * ratio).roundToInt())
        val h = max(1, (src.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun downloadSinglePack(dir: File, pack: TrainedDataSpec) {
        val dest = File(dir, pack.fileName)
        val tmp = File(dir, "${pack.fileName}.tmp")
        ensureConfined(dir, dest)
        ensureConfined(dir, tmp)

        var currentUrl = URL(pack.url)
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (true) {
                require(currentUrl.protocol == "https") { "OCR traineddata downloads require HTTPS." }
                val activeConn = (currentUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                }
                conn = activeConn
                val code = activeConn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = activeConn.getHeaderField("Location")?.trim().orEmpty()
                    activeConn.disconnect()
                    conn = null
                    check(location.isNotEmpty()) { "Redirect missing Location header downloading ${pack.fileName}." }
                    check(++redirects <= MAX_HTTPS_REDIRECTS) { "Too many redirects downloading ${pack.fileName}." }
                    val nextUrl = URL(currentUrl, location)
                    require(nextUrl.protocol == "https") { "Blocked non-HTTPS redirect downloading ${pack.fileName}." }
                    currentUrl = nextUrl
                    continue
                }
                check(code in 200..299) { "HTTP $code downloading ${pack.fileName}." }
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                activeConn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (cancelRequested.get()) error("OCR download cancelled.")
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            check(total <= MAX_TRAINEDDATA_BYTES) {
                                "OCR traineddata exceeded safe size cap."
                            }
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                        }
                        output.flush()
                    }
                }
                check(total >= MIN_VALID_TRAINEDDATA_BYTES) { "Downloaded ${pack.fileName} is unexpectedly small." }
                if (pack.expectedBytes > 0L) {
                    check(total == pack.expectedBytes) {
                        "Size mismatch for ${pack.fileName} (expected ${pack.expectedBytes} B, got $total B)."
                    }
                }
                if (pack.expectedSha256 != null) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    check(actualSha.equals(pack.expectedSha256, ignoreCase = true)) {
                        "SHA-256 mismatch for ${pack.fileName}."
                    }
                }
                if (dest.exists()) dest.delete()
                check(tmp.renameTo(dest)) { "Failed finalizing ${pack.fileName}." }
                break
            }
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            throw t
        } finally {
            conn?.disconnect()
        }
    }

    private fun isTesseractLinked(): Boolean = runCatching {
        Class.forName("com.googlecode.tesseract.android.TessBaseAPI")
        true
    }.getOrDefault(false)

    private fun ensureConfined(baseDir: File, target: File) {
        val base = baseDir.canonicalPath + File.separator
        require(target.canonicalPath.startsWith(base)) {
            "Rejected OCR file path outside app-private tessdata directory"
        }
    }

    private data class TrainedDataSpec(
        val fileName: String,
        val url: String,
        val expectedBytes: Long,
        val expectedSha256: String?
    )

    companion object {
        const val ARA_FILE_NAME = "ara.traineddata"
        const val ENG_FILE_NAME = "eng.traineddata"
        const val ARA_URL = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/ara.traineddata"
        const val ENG_URL = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata"
        const val ARA_EXPECTED_BYTES = 1_432_056L
        const val ENG_EXPECTED_BYTES = 4_113_088L
        const val ARA_EXPECTED_SHA256 = "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729"
        const val ENG_EXPECTED_SHA256 = "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"
        const val MIN_VALID_TRAINEDDATA_BYTES = 100_000L
        const val MAX_TRAINEDDATA_BYTES = 20L * 1024L * 1024L
        const val MAX_HTTPS_REDIRECTS = 5
        const val MAX_OCR_EDGE_PX = 1600
    }
}
