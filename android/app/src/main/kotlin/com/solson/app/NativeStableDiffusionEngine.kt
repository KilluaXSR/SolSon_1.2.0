package com.solson.app

import android.content.Context
import android.graphics.Bitmap
import com.solson.core.experience.api.ImageGenOutput
import com.solson.core.experience.api.ImageGenPhase
import com.solson.core.experience.api.ImageGenRequest
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.LocalImageGenEngine
import com.solson.inference.nativeengine.NativeStableDiffusionBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Real local image generation engine backed by the optional native
 * `libsolson_sd.so` (stable-diffusion.cpp) JNI bridge.
 *
 * Strictly honest: if `libsolson_sd.so` is not linked in the APK or compiled
 * without vendored stable-diffusion.cpp sources, returns an explicit error
 * and NEVER creates fake or placeholder images.
 */
class NativeStableDiffusionEngine(
    private val context: Context
) : LocalImageGenEngine {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var initialized = false

    @Volatile
    private var cancelRequested = false

    override fun probeBackend(): Pair<ImageGenRuntimeBackend, String> {
        if (!NativeStableDiffusionBridge.ensureLibraryLoaded()) {
            val nativeDir = runCatching { File(context.applicationInfo.nativeLibraryDir) }.getOrNull()
            val libs = nativeDir?.list()?.toSet().orEmpty()
            return when {
                "libonnxruntime.so" in libs -> ImageGenRuntimeBackend.ONNX_RUNTIME_MOBILE to
                    "ONNX Runtime Mobile library detected (pipeline wiring required)."
                "libMNN.so" in libs -> ImageGenRuntimeBackend.MNN_DIFFUSION to
                    "MNN library detected (diffusion graph wiring required)."
                else -> ImageGenRuntimeBackend.NONE_LINKED to
                    "libsolson_sd.so not linked. Run ./scripts/fetch-sd-cpp.sh and rebuild with NDK 27 to enable offline stable-diffusion.cpp generation."
            }
        }
        ensureInit()
        val raw = runCatching { NativeStableDiffusionBridge.nativeProbe() }.getOrNull().orEmpty()
        val parsed = runCatching { json.decodeFromString<SdProbeResponse>(raw) }.getOrNull()
        return if (parsed?.linked == true) {
            ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP to parsed.detail.ifBlank {
                "Native stable-diffusion.cpp ARM64 bridge linked."
            }
        } else {
            ImageGenRuntimeBackend.NONE_LINKED to (parsed?.detail?.ifBlank { null }
                ?: "libsolson_sd.so was built without stable-diffusion.cpp sources.")
        }
    }

    override suspend fun generate(
        request: ImageGenRequest,
        modelFilePath: String,
        outputFilePath: String,
        onProgress: (phase: ImageGenPhase, step: Int, totalSteps: Int) -> Unit
    ): ImageGenOutput {
        if (!NativeStableDiffusionBridge.ensureLibraryLoaded()) {
            return ImageGenOutput(
                success = false,
                error = "Native stable-diffusion.cpp library (libsolson_sd.so) is not linked in this build."
            )
        }
        ensureInit()

        cancelRequested = false
        onProgress(ImageGenPhase.LOADING_MODEL, 0, request.steps)
        val safeThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val loadRaw = NativeStableDiffusionBridge.nativeLoadModel(
            modelPath = modelFilePath,
            threads = safeThreads
        )
        val loadResp = runCatching { json.decodeFromString<SdLoadResponse>(loadRaw) }.getOrNull()
        if (loadResp == null || !loadResp.ok) {
            return ImageGenOutput(
                success = false,
                error = loadResp?.error?.ifBlank { null } ?: "Failed to load diffusion model."
            )
        }

        if (cancelRequested) {
            return ImageGenOutput(
                success = false,
                wasCancelled = true,
                error = "Image generation cancelled."
            )
        }

        val startedAt = System.currentTimeMillis()
        onProgress(ImageGenPhase.DIFFUSING, 0, request.steps)

        val callback = object : NativeStableDiffusionBridge.ProgressCallback {
            override fun onStepProgress(step: Int, totalSteps: Int) {
                onProgress(ImageGenPhase.DIFFUSING, step, totalSteps)
            }
        }

        val packed = NativeStableDiffusionBridge.nativeGenerateImageRgb(
            prompt = request.prompt,
            negativePrompt = request.negativePrompt,
            width = request.width,
            height = request.height,
            steps = request.steps,
            cfgScale = request.guidanceScale,
            seed = request.seed ?: -1L,
            callback = callback
        ) ?: return ImageGenOutput(
            success = false,
            wasCancelled = cancelRequested,
            error = if (cancelRequested) {
                "Image generation cancelled."
            } else {
                "Native diffusion engine returned no image (check RAM headroom or model format)."
            }
        )

        if (packed.size < 12) {
            return ImageGenOutput(success = false, error = "Invalid image pixel payload returned from native engine.")
        }

        onProgress(ImageGenPhase.SAVING, request.steps, request.steps)
        val header = ByteBuffer.wrap(packed, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        val width = header.int
        val height = header.int
        val channels = header.int
        val pixelCount = width.toLong() * height.toLong()
        val expectedPixels = pixelCount * channels.toLong()
        if (width <= 0 || height <= 0 || width > 2048 || height > 2048 ||
            (channels != 3 && channels != 4) ||
            pixelCount > 4_194_304L ||
            (packed.size - 12).toLong() < expectedPixels
        ) {
            return ImageGenOutput(success = false, error = "Corrupt image dimensions from native diffusion output.")
        }

        val argb = IntArray(width * height)
        var src = 12
        for (i in argb.indices) {
            val r = packed[src].toInt() and 0xFF
            val g = packed[src + 1].toInt() and 0xFF
            val b = packed[src + 2].toInt() and 0xFF
            val a = if (channels >= 4) (packed[src + 3].toInt() and 0xFF) else 0xFF
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            src += channels
        }

        val bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
        val outFile = File(outputFilePath)
        return try {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    "PNG compression failed."
                }
                fos.flush()
            }
            ImageGenOutput(
                success = true,
                outputFilePath = outFile.canonicalPath,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            )
        } catch (err: Throwable) {
            if (outFile.exists()) outFile.delete()
            ImageGenOutput(success = false, error = err.message ?: "Failed saving generated PNG.")
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    override fun cancel() {
        cancelRequested = true
        if (initialized) {
            runCatching { NativeStableDiffusionBridge.nativeRequestAbort() }
        }
    }

    override fun unload() {
        if (initialized) {
            runCatching { NativeStableDiffusionBridge.nativeUnloadModel() }
        }
    }

    private fun ensureInit() {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
                    runCatching { NativeStableDiffusionBridge.nativeInit(nativeDir) }
                    initialized = true
                }
            }
        }
    }

    @Serializable
    private data class SdProbeResponse(
        val linked: Boolean = false,
        val backend: String = "none",
        val detail: String = ""
    )

    @Serializable
    private data class SdLoadResponse(
        val ok: Boolean = false,
        val error: String = ""
    )
}
