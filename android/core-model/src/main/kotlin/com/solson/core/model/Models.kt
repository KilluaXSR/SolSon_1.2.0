package com.solson.core.model

import kotlinx.serialization.Serializable

enum class ModelId(val wireId: String) {
    N1("n1_qwen3_0_6b"),
    N2("n2_qwen3_1_7b"),
    R1_1_5B("r1_distill_qwen_1_5b"),
    LLAMA32_1B("llama_3_2_1b_instruct"),
    LLAMA32_3B("llama_3_2_3b_instruct"),
    QWEN25_3B("qwen_2_5_3b_instruct")
}

enum class ChatTemplateFamily(val wireId: String) {
    CHATML_QWEN3("chatml_qwen3"),
    CHATML_QWEN25("chatml_qwen25"),
    DEEPSEEK_R1("deepseek_r1"),
    LLAMA3("llama3")
}

enum class ArabicSupportLevel(val wireId: String) {
    STRONG("strong"),
    GOOD("good"),
    BASIC("basic")
}

/**
 * Distinct local asset families managed by the unified storage/model manager.
 * Weights are NEVER bundled inside the APK.
 */
enum class LocalAssetKind(val wireId: String) {
    CHAT_LLM("chat_llm"),
    VISION_LLM("vision_llm"),
    VISION_PROJECTOR("vision_projector"),
    OCR_MODEL("ocr_model"),
    IMAGE_GEN("image_gen")
}

enum class AssetHealthStatus(val wireId: String) {
    NOT_INSTALLED("not_installed"),
    READY("ready"),
    INCOMPLETE("incomplete"),
    CORRUPT("corrupt"),
    MISSING_FILE("missing_file"),
    DOWNLOADING("downloading"),
    PAUSED("paused"),
    FAILED("failed"),
    UNSUPPORTED_ENGINE("unsupported_engine")
}

@Serializable
data class ModelSpec(
    val id: ModelId,
    val shortCode: String,
    val displayName: String,
    val quantization: String,
    val fileName: String,
    val downloadUrl: String,
    val sourceRepository: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String,
    val recommendedFreeRamMb: Int,
    val parameterLabel: String,
    val licenseName: String = "Apache-2.0",
    val commercialUsePermitted: Boolean = true,
    val licenseNote: String = "",
    val chatTemplateFamily: ChatTemplateFamily = ChatTemplateFamily.CHATML_QWEN3,
    val arabicSupport: ArabicSupportLevel = ArabicSupportLevel.GOOD,
    val defaultContextSize: Int = 1024,
    val defaultKvCacheType: KvCacheType = KvCacheType.Q8_0,
    val defaultEnableThinking: Boolean = false,
    val requiresHighRam: Boolean = false,
    val sha256Pinned: Boolean = expectedSha256.isNotBlank()
)

object VerifiedModelCatalog {
    val N1 = ModelSpec(
        id = ModelId.N1,
        shortCode = "N1",
        displayName = "Qwen3-0.6B",
        quantization = "Q4_K_M",
        fileName = "qwen3.gguf",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
        sourceRepository = "unsloth/Qwen3-0.6B-GGUF",
        expectedSizeBytes = 396_705_472L,
        expectedSha256 = "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a",
        recommendedFreeRamMb = 900,
        parameterLabel = "0.6B",
        licenseName = "Apache-2.0",
        commercialUsePermitted = true,
        licenseNote = "Permissive Apache-2.0 license. Best baseline for 4 GB RAM devices.",
        chatTemplateFamily = ChatTemplateFamily.CHATML_QWEN3,
        arabicSupport = ArabicSupportLevel.GOOD,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = false,
        requiresHighRam = false,
        sha256Pinned = true
    )

    val N2 = ModelSpec(
        id = ModelId.N2,
        shortCode = "N2",
        displayName = "Qwen3-1.7B",
        quantization = "Q4_K_M",
        fileName = "qwen3-1.7b.gguf",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
        sourceRepository = "unsloth/Qwen3-1.7B-GGUF",
        expectedSizeBytes = 1_107_409_472L,
        expectedSha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
        recommendedFreeRamMb = 1750,
        parameterLabel = "1.7B",
        licenseName = "Apache-2.0",
        commercialUsePermitted = true,
        licenseNote = "Permissive Apache-2.0 license. Strong Arabic & reasoning; tighter on 4 GB RAM.",
        chatTemplateFamily = ChatTemplateFamily.CHATML_QWEN3,
        arabicSupport = ArabicSupportLevel.STRONG,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = false,
        requiresHighRam = false,
        sha256Pinned = true
    )

    val R1_1_5B = ModelSpec(
        id = ModelId.R1_1_5B,
        shortCode = "R1",
        displayName = "DeepSeek-R1-Distill-Qwen-1.5B",
        quantization = "Q4_K_M",
        fileName = "deepseek-r1-distill-qwen-1.5b-q4_k_m.gguf",
        downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
        sourceRepository = "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
        expectedSizeBytes = 1_117_320_800L,
        expectedSha256 = "1741e5b2d062b07acf048bf0d2c514dadf2a48f94e2b4aa0cfe069af3838ee2f",
        recommendedFreeRamMb = 1800,
        parameterLabel = "1.5B",
        licenseName = "MIT",
        commercialUsePermitted = true,
        licenseNote = "MIT License. Reasoning-distilled model (<think> blocks parsed & sanitized). SHA-256 & exact byte size pinned from Hugging Face.",
        chatTemplateFamily = ChatTemplateFamily.DEEPSEEK_R1,
        arabicSupport = ArabicSupportLevel.GOOD,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = true,
        requiresHighRam = false,
        sha256Pinned = true
    )

    val LLAMA32_1B = ModelSpec(
        id = ModelId.LLAMA32_1B,
        shortCode = "L1",
        displayName = "Llama 3.2 1B Instruct",
        quantization = "Q4_K_M",
        fileName = "llama-3.2-1b-instruct-q4_k_m.gguf",
        downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
        sourceRepository = "bartowski/Llama-3.2-1B-Instruct-GGUF",
        expectedSizeBytes = 807_694_464L,
        expectedSha256 = "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
        recommendedFreeRamMb = 1350,
        parameterLabel = "1B",
        licenseName = "Meta Llama 3.2 Community License",
        commercialUsePermitted = true,
        licenseNote = "Subject to Meta Llama 3.2 Community License and Acceptable Use Policy. SHA-256 & exact byte size pinned from Hugging Face.",
        chatTemplateFamily = ChatTemplateFamily.LLAMA3,
        arabicSupport = ArabicSupportLevel.BASIC,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = false,
        requiresHighRam = false,
        sha256Pinned = true
    )

    val LLAMA32_3B = ModelSpec(
        id = ModelId.LLAMA32_3B,
        shortCode = "L3",
        displayName = "Llama 3.2 3B Instruct",
        quantization = "Q4_K_M",
        fileName = "llama-3.2-3b-instruct-q4_k_m.gguf",
        downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
        sourceRepository = "bartowski/Llama-3.2-3B-Instruct-GGUF",
        expectedSizeBytes = 2_019_377_696L,
        expectedSha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
        recommendedFreeRamMb = 2900,
        parameterLabel = "3B",
        licenseName = "Meta Llama 3.2 Community License",
        commercialUsePermitted = true,
        licenseNote = "Subject to Meta Llama 3.2 Community License. Recommended for 6 GB+ RAM devices only. SHA-256 & exact byte size pinned from Hugging Face.",
        chatTemplateFamily = ChatTemplateFamily.LLAMA3,
        arabicSupport = ArabicSupportLevel.GOOD,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = false,
        requiresHighRam = true,
        sha256Pinned = true
    )

    val QWEN25_3B = ModelSpec(
        id = ModelId.QWEN25_3B,
        shortCode = "Q3",
        displayName = "Qwen2.5-3B-Instruct",
        quantization = "Q4_K_M",
        fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
        downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf",
        sourceRepository = "bartowski/Qwen2.5-3B-Instruct-GGUF",
        expectedSizeBytes = 1_929_903_264L,
        expectedSha256 = "9c9f56a391a3abbd5b89d0245bf6106081bcc3173119d4229235dd9d23253f94",
        recommendedFreeRamMb = 2850,
        parameterLabel = "3B",
        licenseName = "Qwen Research License (Non-Commercial)",
        commercialUsePermitted = false,
        licenseNote = "Non-commercial research/evaluation only under Qwen Research License Agreement. Recommended for 6 GB+ RAM. SHA-256 & exact byte size pinned from Hugging Face.",
        chatTemplateFamily = ChatTemplateFamily.CHATML_QWEN25,
        arabicSupport = ArabicSupportLevel.STRONG,
        defaultContextSize = 1024,
        defaultKvCacheType = KvCacheType.Q8_0,
        defaultEnableThinking = false,
        requiresHighRam = true,
        sha256Pinned = true
    )

    val ALL: List<ModelSpec> = listOf(N1, N2, R1_1_5B, LLAMA32_1B, LLAMA32_3B, QWEN25_3B)

    fun byId(id: ModelId): ModelSpec = ALL.firstOrNull { it.id == id } ?: N1

    fun byWireId(wireId: String?): ModelSpec =
        ALL.firstOrNull { it.id.wireId == wireId } ?: N1
}

enum class ModelDownloadStatus {
    NOT_DOWNLOADED,
    QUEUED,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    READY,
    FAILED
}

data class ModelState(
    val spec: ModelSpec,
    val status: ModelDownloadStatus,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = spec.expectedSizeBytes,
    val eTag: String? = null,
    val verifiedSha256: String? = null,
    val verifiedNativeGguf: Boolean = false,
    val localFilePath: String? = null,
    val errorReason: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isReady: Boolean
        get() = status == ModelDownloadStatus.READY && verifiedNativeGguf && !localFilePath.isNullOrBlank()
}
