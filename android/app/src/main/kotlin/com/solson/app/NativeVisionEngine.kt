package com.solson.app

import com.solson.core.experience.api.LocalVisionEngine
import com.solson.core.experience.api.VisionBackend
import com.solson.core.experience.api.VisionFrameData
import com.solson.core.experience.api.VisionPhase
import com.solson.core.experience.api.VisionResult
import com.solson.inference.nativeengine.NativeVisionBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Real local multimodal Vision Engine backed by the optional native
 * `libsolson_vision.so` (llama.cpp mtmd/clip) JNI bridge.
 *
 * Strictly honest: NEVER fabricates visual descriptions or OCR when the native
 * mtmd library or mmproj projector is missing.
 */
class NativeVisionEngine : LocalVisionEngine {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cancelRequested = false

    override fun probeBackend(): Pair<VisionBackend, String> {
        if (!NativeVisionBridge.ensureLibraryLoaded()) {
            return VisionBackend.NONE_LINKED to
                "libsolson_vision.so not linked. Fetch llama.cpp with tools/mtmd support and rebuild with NDK 27 to enable offline VQA."
        }
        val raw = runCatching { NativeVisionBridge.nativeProbe() }.getOrNull().orEmpty()
        val parsed = runCatching { json.decodeFromString<VisionProbeResp>(raw) }.getOrNull()
        return if (parsed?.linked == true) {
            VisionBackend.LLAMA_CPP_MTMD to parsed.detail.ifBlank {
                "Native llama.cpp multimodal (mtmd) bridge linked."
            }
        } else {
            VisionBackend.NONE_LINKED to (parsed?.detail?.ifBlank { null }
                ?: "libsolson_vision.so built without mtmd headers.")
        }
    }

    override suspend fun analyzeFrames(
        modelPath: String,
        projectorPath: String,
        prompt: String,
        frames: List<VisionFrameData>,
        maxTokens: Int,
        nThreads: Int,
        onPhase: (VisionPhase) -> Unit
    ): VisionResult {
        if (!NativeVisionBridge.ensureLibraryLoaded()) {
            return VisionResult(
                success = false,
                error = "Native multimodal vision library (libsolson_vision.so) is not linked."
            )
        }
        if (frames.isEmpty()) {
            return VisionResult(
                success = false,
                error = "No readable image or video frames available for analysis."
            )
        }

        cancelRequested = false
        val startedAt = System.currentTimeMillis()
        onPhase(VisionPhase.LOADING_MODEL)
        val loadRaw = NativeVisionBridge.nativeLoadVisionModel(
            modelPath = modelPath,
            projectorPath = projectorPath,
            threads = nThreads,
            nCtx = 2048
        )
        val loadResp = runCatching { json.decodeFromString<VisionLoadResp>(loadRaw) }.getOrNull()
        if (loadResp == null || !loadResp.ok) {
            return VisionResult(
                success = false,
                error = loadResp?.error?.ifBlank { null } ?: "Failed to load vision model + mmproj projector."
            )
        }
        if (cancelRequested) {
            return VisionResult(
                success = false,
                wasCancelled = true,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
                error = "Vision analysis cancelled."
            )
        }

        onPhase(VisionPhase.ANALYZING)
        val frameBytes = Array(frames.size) { frames[it].rgbBytes }
        val widths = IntArray(frames.size) { frames[it].width }
        val heights = IntArray(frames.size) { frames[it].height }
        val timestampsMs = LongArray(frames.size) { frames[it].timestampMs }

        val raw = NativeVisionBridge.nativeAnalyzeFrames(
            prompt = prompt,
            frameBytesArray = frameBytes,
            widths = widths,
            heights = heights,
            timestampsMs = timestampsMs,
            maxTokens = maxTokens.coerceIn(16, 512)
        )
        val parsed = runCatching { json.decodeFromString<VisionAnalyzeResp>(raw) }.getOrNull()
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)

        if (parsed == null) {
            return VisionResult(
                success = false,
                durationMs = elapsed,
                error = "Invalid response returned from native vision engine."
            )
        }
        return VisionResult(
            success = parsed.ok,
            answerText = parsed.answer,
            analyzedFrames = parsed.frames.takeIf { it > 0 } ?: frames.size,
            durationMs = elapsed,
            wasCancelled = parsed.cancelled,
            error = parsed.error.ifBlank { null }
        )
    }

    override fun cancel() {
        cancelRequested = true
        if (NativeVisionBridge.ensureLibraryLoaded()) {
            runCatching { NativeVisionBridge.nativeRequestAbort() }
        }
    }

    override fun unload() {
        if (NativeVisionBridge.ensureLibraryLoaded()) {
            runCatching { NativeVisionBridge.nativeUnloadVisionModel() }
        }
    }

    @Serializable
    private data class VisionProbeResp(
        val linked: Boolean = false,
        val backend: String = "none",
        val detail: String = ""
    )

    @Serializable
    private data class VisionLoadResp(
        val ok: Boolean = false,
        val error: String = ""
    )

    @Serializable
    private data class VisionAnalyzeResp(
        val ok: Boolean = false,
        val answer: String = "",
        val cancelled: Boolean = false,
        val frames: Int = 0,
        val error: String = ""
    )
}
