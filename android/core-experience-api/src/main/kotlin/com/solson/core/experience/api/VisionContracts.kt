package com.solson.core.experience.api

import com.solson.core.model.AttachmentKind
import com.solson.core.model.ChatAttachment
import com.solson.core.resources.DeviceTier
import kotlinx.coroutines.flow.StateFlow

enum class VisionBackend {
    NONE_LINKED,
    LLAMA_CPP_MTMD
}

enum class VisionCapability {
    IMAGE_UNDERSTANDING,
    VQA,
    OBJECT_SCENE_RECOGNITION,
    DIAGRAM_SCREENSHOT_QA,
    VIDEO_FRAME_SAMPLING,
    LOCAL_OCR_SEPARATE
}

enum class VisionCompatibility {
    READY,
    BACKEND_NOT_LINKED,
    MODEL_NOT_INSTALLED,
    PROJECTOR_MISSING,
    TEXT_ONLY_MODEL_UNSUPPORTED,
    INSUFFICIENT_RAM_TIER
}

enum class VisionModelId(val wireId: String) {
    SMOLVLM_500M_Q4("smolvlm_500m_q4"),
    QWEN2_5_VL_3B_Q4("qwen2_5_vl_3b_q4"),
    MOONDREAM2_Q4("moondream2_q4")
}

data class VisionModelSpec(
    val id: VisionModelId,
    val displayName: String,
    val familyLabel: String,
    val modelFileName: String,
    val projectorFileName: String,
    val expectedModelSizeBytes: Long,
    val expectedProjectorSizeBytes: Long,
    val requiredPeakRamMb: Long,
    val degradedPeakRamMb: Long,
    val maxFramesPerRequest: Int,
    val maxEdgePx: Int,
    val requiresProjector: Boolean = true,
    val supportsVideoFrames: Boolean = true,
    val licenseName: String = "Apache-2.0 / MIT",
    val sourceNote: String = "",
    val expectedModelSha256: String? = null,
    val expectedProjectorSha256: String? = null
)

object LocalVisionCatalog {
    val SMOLVLM_500M_Q4 = VisionModelSpec(
        id = VisionModelId.SMOLVLM_500M_Q4,
        displayName = "SmolVLM-500M-Instruct",
        familyLabel = "Q4_K_M + mmproj-f16",
        modelFileName = "smolvlm-500m-instruct-q4_k_m.gguf",
        projectorFileName = "mmproj-smolvlm-500m-f16.gguf",
        expectedModelSizeBytes = 380L * 1024L * 1024L,
        expectedProjectorSizeBytes = 195L * 1024L * 1024L,
        requiredPeakRamMb = 950L,
        degradedPeakRamMb = 720L,
        maxFramesPerRequest = 4,
        maxEdgePx = 384,
        licenseName = "Apache-2.0",
        sourceNote = "Best fit for 4 GB RAM devices (e.g. RMX3834) with bounded frame sampling."
    )

    val MOONDREAM2_Q4 = VisionModelSpec(
        id = VisionModelId.MOONDREAM2_Q4,
        displayName = "Moondream2",
        familyLabel = "Q4_K_M + mmproj-f16",
        modelFileName = "moondream2-text-model-f16_q4.gguf",
        projectorFileName = "moondream2-mmproj-f16.gguf",
        expectedModelSizeBytes = 920L * 1024L * 1024L,
        expectedProjectorSizeBytes = 420L * 1024L * 1024L,
        requiredPeakRamMb = 1450L,
        degradedPeakRamMb = 1100L,
        maxFramesPerRequest = 3,
        maxEdgePx = 384,
        licenseName = "Apache-2.0",
        sourceNote = "Strong single-image VQA & scene description; tighter headroom on 4 GB RAM."
    )

    val QWEN2_5_VL_3B_Q4 = VisionModelSpec(
        id = VisionModelId.QWEN2_5_VL_3B_Q4,
        displayName = "Qwen2.5-VL-3B-Instruct",
        familyLabel = "Q4_K_M + mmproj-f16",
        modelFileName = "qwen2.5-vl-3b-instruct-q4_k_m.gguf",
        projectorFileName = "mmproj-qwen2.5-vl-3b-f16.gguf",
        expectedModelSizeBytes = 1_950L * 1024L * 1024L,
        expectedProjectorSizeBytes = 680L * 1024L * 1024L,
        requiredPeakRamMb = 2650L,
        degradedPeakRamMb = 2150L,
        maxFramesPerRequest = 4,
        maxEdgePx = 448,
        licenseName = "Apache-2.0",
        sourceNote = "High quality VQA & diagram/OCR-adjacent reasoning. Recommended for 6–8 GB+ RAM devices."
    )

    val SPECS: List<VisionModelSpec> = listOf(
        SMOLVLM_500M_Q4,
        MOONDREAM2_Q4,
        QWEN2_5_VL_3B_Q4
    )

    fun byId(id: VisionModelId): VisionModelSpec =
        SPECS.firstOrNull { it.id == id } ?: SMOLVLM_500M_Q4
}

data class VisionInstalledModel(
    val spec: VisionModelSpec,
    val isModelInstalled: Boolean = false,
    val isProjectorInstalled: Boolean = false,
    val modelFilePath: String? = null,
    val projectorFilePath: String? = null,
    val modelSizeBytes: Long = 0L,
    val projectorSizeBytes: Long = 0L,
    val importError: String? = null
) {
    val isComplete: Boolean
        get() = isModelInstalled && (!spec.requiresProjector || isProjectorInstalled)
}

data class VisionCompatibilityEvaluation(
    val compatibility: VisionCompatibility,
    val maxSafeFrames: Int,
    val maxSafeEdgePx: Int,
    val reason: String
)

/**
 * Pure-JVM RAM-aware compatibility evaluator for local multimodal vision models.
 * Deliberately evaluates real device RAM headroom and projector presence rather
 * than rejecting models arbitrarily by parameter count or confusing storage with RAM.
 */
object VisionCompatibilityEvaluator {
    fun evaluate(
        backend: VisionBackend,
        spec: VisionModelSpec,
        isModelInstalled: Boolean,
        isProjectorInstalled: Boolean,
        totalRamMb: Long,
        taskCeilingMb: Long,
        isTextOnlyModelSelected: Boolean = false
    ): VisionCompatibilityEvaluation {
        if (backend == VisionBackend.NONE_LINKED) {
            return VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.BACKEND_NOT_LINKED,
                maxSafeFrames = 0,
                maxSafeEdgePx = 0,
                reason = "Native llama.cpp multimodal (mtmd) runtime is not linked in this build."
            )
        }
        if (isTextOnlyModelSelected) {
            return VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.TEXT_ONLY_MODEL_UNSUPPORTED,
                maxSafeFrames = 0,
                maxSafeEdgePx = 0,
                reason = "Text-only GGUF models (such as Qwen3-0.6B/1.7B) cannot inspect images without a vision projector (mmproj) and multimodal model."
            )
        }
        if (!isModelInstalled) {
            return VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.MODEL_NOT_INSTALLED,
                maxSafeFrames = spec.maxFramesPerRequest,
                maxSafeEdgePx = spec.maxEdgePx,
                reason = "Import ${spec.displayName} GGUF weights to enable local vision."
            )
        }
        if (spec.requiresProjector && !isProjectorInstalled) {
            return VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.PROJECTOR_MISSING,
                maxSafeFrames = 0,
                maxSafeEdgePx = 0,
                reason = "Missing vision projector (${spec.projectorFileName}). Both model and mmproj GGUF files are required."
            )
        }
        val effectiveCeiling = if (taskCeilingMb > 0L) taskCeilingMb else (totalRamMb * 45L / 100L)
        return when {
            effectiveCeiling >= spec.requiredPeakRamMb -> VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.READY,
                maxSafeFrames = spec.maxFramesPerRequest,
                maxSafeEdgePx = spec.maxEdgePx,
                reason = "Ready for local multimodal inference."
            )
            effectiveCeiling >= spec.degradedPeakRamMb -> VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.READY,
                maxSafeFrames = minOf(2, spec.maxFramesPerRequest),
                maxSafeEdgePx = minOf(320, spec.maxEdgePx),
                reason = "Tight RAM headroom: using bounded degraded frame count and resolution."
            )
            else -> VisionCompatibilityEvaluation(
                compatibility = VisionCompatibility.INSUFFICIENT_RAM_TIER,
                maxSafeFrames = 0,
                maxSafeEdgePx = 0,
                reason = "Needs ~${spec.degradedPeakRamMb} MB safe RAM budget (available ceiling: ${effectiveCeiling} MB)."
            )
        }
    }
}

enum class VisionPhase {
    IDLE,
    CHECKING_MEMORY,
    UNLOADING_LLM,
    SAMPLING_FRAMES,
    LOADING_MODEL,
    ANALYZING,
    CANCELLING
}

enum class VisionImportSlot {
    MODEL_WEIGHTS,
    PROJECTOR_MMPROJ
}

enum class OcrBackendKind {
    NONE_BUNDLED,
    ANDROID_LOCAL_ENGINE,
    TESSERACT_OFFLINE
}

data class OcrCapabilityState(
    val backend: OcrBackendKind = OcrBackendKind.NONE_BUNDLED,
    val isAvailable: Boolean = false,
    val detail: String = "Standalone offline OCR engine is not ready yet.",
    val installedLanguages: List<String> = emptyList(),
    val araInstalled: Boolean = false,
    val engInstalled: Boolean = false,
    val installedBytes: Long = 0L,
    val licenseName: String = "Apache-2.0 (Tesseract 5 + tessdata_fast)"
)

data class OcrResult(
    val success: Boolean,
    val extractedText: String = "",
    val backend: OcrBackendKind = OcrBackendKind.NONE_BUNDLED,
    val languagesUsed: String = "",
    val error: String? = null
)

data class VisionFrameData(
    val rgbBytes: ByteArray,
    val width: Int,
    val height: Int,
    val timestampMs: Long = 0L,
    val sourceLabel: String = ""
)

data class VisionRequest(
    val modelId: VisionModelId,
    val prompt: String,
    val attachmentIds: List<String>,
    val languageTag: String = "en",
    val maxFrames: Int = 4,
    val maxEdgePx: Int = 384,
    val maxTokens: Int = 256,
    val nThreads: Int = 4
)

data class VisionResult(
    val success: Boolean,
    val answerText: String = "",
    val analyzedFrames: Int = 0,
    val durationMs: Long = 0L,
    val wasCancelled: Boolean = false,
    val error: String? = null
)

/**
 * Pure-JVM pluggable local Vision Engine interface (real implementation backed by llama.cpp mtmd JNI).
 */
interface LocalVisionEngine {
    fun probeBackend(): Pair<VisionBackend, String>

    suspend fun analyzeFrames(
        modelPath: String,
        projectorPath: String,
        prompt: String,
        frames: List<VisionFrameData>,
        maxTokens: Int,
        nThreads: Int,
        onPhase: (VisionPhase) -> Unit
    ): VisionResult

    fun cancel()
    fun unload()
}

data class VisionState(
    val backend: VisionBackend = VisionBackend.NONE_LINKED,
    val backendDetail: String = "",
    val models: List<VisionInstalledModel> = LocalVisionCatalog.SPECS.map { VisionInstalledModel(spec = it) },
    val activeModelId: VisionModelId = VisionModelId.SMOLVLM_500M_Q4,
    val compatibility: VisionCompatibility = VisionCompatibility.BACKEND_NOT_LINKED,
    val compatibilityReason: String = "",
    val maxSafeFrames: Int = 0,
    val maxSafeEdgePx: Int = 0,
    val deviceTier: DeviceTier = DeviceTier.LOW_4GB,
    val phase: VisionPhase = VisionPhase.IDLE,
    val ocrCapability: OcrCapabilityState = OcrCapabilityState(),
    val lastResult: VisionResult? = null,
    val lastError: String? = null
) {
    val isBusy: Boolean get() = phase != VisionPhase.IDLE
    val activeModel: VisionInstalledModel?
        get() = models.firstOrNull { it.spec.id == activeModelId }
}

/**
 * UI-free staged attachment draft held by the shared attachment service before sending.
 */
data class ChatAttachmentDraft(
    val id: String,
    val localPath: String,
    val thumbnailPath: String? = null,
    val sourceUriString: String? = null,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val durationMs: Long = 0L,
    val sha256: String? = null
)

data class AttachmentState(
    val pendingDrafts: List<ChatAttachmentDraft> = emptyList(),
    val attachmentsByMessage: Map<String, List<ChatAttachment>> = emptyMap(),
    val isImporting: Boolean = false,
    val lastError: String? = null
)

interface ExperienceAttachmentPort {
    val state: StateFlow<AttachmentState>

    fun stagePickedMedia(uriStrings: List<String>, labels: List<String> = emptyList(), mimeTypes: List<String> = emptyList())
    fun removePendingDraft(draftId: String)
    fun clearPendingDrafts()
    fun clearError()
    fun resolveLocalFile(attachmentId: String): String?
}

interface ExperienceVisionPort {
    val state: StateFlow<VisionState>

    fun refreshStatus()
    fun selectModel(modelId: VisionModelId)
    fun importModelFile(modelId: VisionModelId, slot: VisionImportSlot, uriString: String)
    fun deleteModelFiles(modelId: VisionModelId)
    fun analyzeAttachments(prompt: String, attachmentIds: List<String>, languageTag: String)
    fun extractOcrFromAttachment(attachmentId: String)
    fun downloadOcrLanguageData() {}
    fun deleteOcrLanguageData() {}
    fun cancelAnalysis()
    fun clearError()
    fun clearLastResult()
}
