package com.solson.core.experience.api

import com.solson.core.resources.DeviceTier
import kotlinx.coroutines.flow.StateFlow

/**
 * Modular local-first Image Generation runtime contract.
 * Completely independent from the planned 1.2.0 Vision Engine.
 * Never uploads prompts or user images to cloud services.
 */
enum class ImageGenRuntimeBackend {
    NONE_LINKED,
    STABLE_DIFFUSION_CPP,
    ONNX_RUNTIME_MOBILE,
    MNN_DIFFUSION
}

enum class ImageGenCompatibility {
    COMPATIBLE,
    LIMITED_RESOLUTION_ONLY,
    UNSUPPORTED_RAM,
    BACKEND_NOT_LINKED,
    MODEL_NOT_INSTALLED
}

enum class ImageGenPhase {
    IDLE,
    CHECKING_MEMORY,
    UNLOADING_LLM,
    LOADING_MODEL,
    DIFFUSING,
    DECODING_VAE,
    SAVING,
    CANCELLING
}

enum class ImageGenModelId(val wireId: String) {
    BK_SDM_TINY_INT8("bk_sdm_tiny_int8"),
    SD15_LCM_Q4("sd15_lcm_q4"),
    SDXL_TURBO_Q4("sdxl_turbo_q4");

    companion object {
        fun fromWire(value: String?): ImageGenModelId =
            entries.firstOrNull { it.wireId == value } ?: BK_SDM_TINY_INT8
    }
}

/**
 * Reference model catalog metadata for local downloadable/importable weights.
 * Weights are NEVER bundled inside the APK.
 */
data class ImageGenModelSpec(
    val id: ImageGenModelId,
    val displayName: String,
    val architecture: String,
    val quantization: String,
    val expectedSizeBytes: Long,
    val requiredPeakRamMb: Long,
    val degradedPeakRamMb: Long,
    val defaultWidth: Int,
    val defaultHeight: Int,
    val recommendedSteps: Int,
    val supportsImg2Img: Boolean,
    val fileExtension: String,
    val expectedSha256: String? = null
)

object LocalImageGenCatalog {
    val SPECS: List<ImageGenModelSpec> = listOf(
        ImageGenModelSpec(
            id = ImageGenModelId.BK_SDM_TINY_INT8,
            displayName = "BK-SDM-Tiny (Experimental)",
            architecture = "Compact UNet (pruned SD 1.4)",
            quantization = "INT8 / Q4",
            expectedSizeBytes = 680L * 1024L * 1024L,
            requiredPeakRamMb = 1_150L,
            degradedPeakRamMb = 920L,
            defaultWidth = 384,
            defaultHeight = 384,
            recommendedSteps = 8,
            supportsImg2Img = true,
            fileExtension = "gguf"
        ),
        ImageGenModelSpec(
            id = ImageGenModelId.SD15_LCM_Q4,
            displayName = "SD 1.5 LCM (Quantized)",
            architecture = "SD 1.5 + Latent Consistency",
            quantization = "Q4_K / INT4",
            expectedSizeBytes = 1_350L * 1024L * 1024L,
            requiredPeakRamMb = 1_850L,
            degradedPeakRamMb = 1_450L,
            defaultWidth = 512,
            defaultHeight = 512,
            recommendedSteps = 6,
            supportsImg2Img = true,
            fileExtension = "gguf"
        ),
        ImageGenModelSpec(
            id = ImageGenModelId.SDXL_TURBO_Q4,
            displayName = "SDXL-Turbo (High RAM)",
            architecture = "SDXL Adversarial Distilled",
            quantization = "Q4_0",
            expectedSizeBytes = 3_600L * 1024L * 1024L,
            requiredPeakRamMb = 4_200L,
            degradedPeakRamMb = 3_600L,
            defaultWidth = 512,
            defaultHeight = 512,
            recommendedSteps = 4,
            supportsImg2Img = false,
            fileExtension = "gguf"
        )
    )

    fun byId(id: ImageGenModelId): ImageGenModelSpec =
        SPECS.firstOrNull { it.id == id } ?: SPECS.first()
}

data class ImageGenInstalledModel(
    val spec: ImageGenModelSpec,
    val isInstalled: Boolean = false,
    val localFilePath: String? = null,
    val fileSizeBytes: Long = 0L,
    val verifiedSha256: String? = null,
    val importError: String? = null
)

data class ImageGenRequest(
    val modelId: ImageGenModelId,
    val prompt: String,
    val negativePrompt: String = "",
    val width: Int = 384,
    val height: Int = 384,
    val steps: Int = 8,
    val guidanceScale: Float = 1.5f,
    val seed: Long? = null,
    /** Optional tracked local image URI for AI img2img editing when the linked backend supports it. */
    val sourceImageUri: String? = null
)

data class ImageGenOutput(
    val success: Boolean,
    val outputFilePath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val seedUsed: Long = 0L,
    val durationMs: Long = 0L,
    val wasCancelled: Boolean = false,
    val error: String? = null
)

data class ImageGenState(
    val backend: ImageGenRuntimeBackend = ImageGenRuntimeBackend.NONE_LINKED,
    val backendDetail: String = "No native diffusion runtime linked in this build",
    val models: List<ImageGenInstalledModel> = LocalImageGenCatalog.SPECS.map {
        ImageGenInstalledModel(spec = it)
    },
    val activeModelId: ImageGenModelId = ImageGenModelId.BK_SDM_TINY_INT8,
    val compatibility: ImageGenCompatibility = ImageGenCompatibility.BACKEND_NOT_LINKED,
    val maxSafeDimensionPx: Int = 384,
    val phase: ImageGenPhase = ImageGenPhase.IDLE,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val progressFraction: Float = 0f,
    val lastGeneratedMediaId: String? = null,
    val lastError: String? = null,
    val deviceTier: DeviceTier = DeviceTier.LOW_4GB,
    val llmWillUnloadBeforeRun: Boolean = true
) {
    val isBusy: Boolean get() = phase != ImageGenPhase.IDLE
    val canGenerateNow: Boolean
        get() = !isBusy &&
            backend != ImageGenRuntimeBackend.NONE_LINKED &&
            (compatibility == ImageGenCompatibility.COMPATIBLE ||
                compatibility == ImageGenCompatibility.LIMITED_RESOLUTION_ONLY)
}

/**
 * Pure-JVM honest hardware compatibility evaluator.
 * Uses conservative RAM ceilings matching ResourceBudgetManager policy so 4 GB RAM
 * devices never advertise unsupported heavy models as safe.
 */
object ImageGenCompatibilityEvaluator {
    data class Evaluation(
        val compatibility: ImageGenCompatibility,
        val maxSafeDimensionPx: Int
    )

    fun evaluate(
        backend: ImageGenRuntimeBackend,
        spec: ImageGenModelSpec,
        isModelInstalled: Boolean,
        totalRamMb: Long,
        taskCeilingMb: Long
    ): Evaluation {
        if (backend == ImageGenRuntimeBackend.NONE_LINKED) {
            return Evaluation(
                compatibility = ImageGenCompatibility.BACKEND_NOT_LINKED,
                maxSafeDimensionPx = if (totalRamMb < 5120L) 384 else 512
            )
        }
        if (!isModelInstalled) {
            return Evaluation(
                compatibility = ImageGenCompatibility.MODEL_NOT_INSTALLED,
                maxSafeDimensionPx = if (totalRamMb < 5120L) 384 else 512
            )
        }
        // Reject heavy architectures outright on 4 GB / <5 GB devices regardless of transient free RAM.
        if (spec.degradedPeakRamMb > (totalRamMb * 0.60).toLong()) {
            return Evaluation(
                compatibility = ImageGenCompatibility.UNSUPPORTED_RAM,
                maxSafeDimensionPx = 0
            )
        }
        return when {
            taskCeilingMb >= spec.requiredPeakRamMb -> Evaluation(
                compatibility = ImageGenCompatibility.COMPATIBLE,
                maxSafeDimensionPx = spec.defaultWidth
            )
            taskCeilingMb >= spec.degradedPeakRamMb -> Evaluation(
                compatibility = ImageGenCompatibility.LIMITED_RESOLUTION_ONLY,
                maxSafeDimensionPx = minOf(spec.defaultWidth, 384)
            )
            else -> Evaluation(
                compatibility = ImageGenCompatibility.UNSUPPORTED_RAM,
                maxSafeDimensionPx = 0
            )
        }
    }
}

/**
 * Pluggable native backend interface for genuine on-device diffusion runtimes
 * (e.g., stable-diffusion.cpp JNI, ONNX Runtime Mobile, or MNN Diffusion).
 */
interface LocalImageGenEngine {
    fun probeBackend(): Pair<ImageGenRuntimeBackend, String>

    suspend fun generate(
        request: ImageGenRequest,
        modelFilePath: String,
        outputFilePath: String,
        onProgress: (phase: ImageGenPhase, step: Int, totalSteps: Int) -> Unit
    ): ImageGenOutput

    fun cancel()
    fun unload()
}

interface ExperienceImageGenPort {
    val state: StateFlow<ImageGenState>

    fun refreshStatus()
    fun selectModel(modelId: ImageGenModelId)
    fun importLocalModel(modelId: ImageGenModelId, uriString: String)
    fun deleteInstalledModel(modelId: ImageGenModelId)
    fun generate(request: ImageGenRequest)
    fun cancelGeneration()
    fun clearError()
    fun clearLastGenerated()
}
