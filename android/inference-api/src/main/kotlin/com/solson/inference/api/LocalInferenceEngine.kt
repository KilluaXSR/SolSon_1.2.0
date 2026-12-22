package com.solson.inference.api

import com.solson.core.model.InferenceSettings
import com.solson.core.model.KvCacheType
import com.solson.core.model.ModelId
import kotlinx.coroutines.flow.StateFlow

enum class InferenceEngineStatus {
    UNLOADED,
    LOADING,
    READY,
    GENERATING,
    ERROR
}

enum class GenerationPhase {
    PREPARING_PROMPT,
    PREFILLING,
    GENERATING,
    FINALIZING
}

data class InferenceEngineState(
    val status: InferenceEngineStatus = InferenceEngineStatus.UNLOADED,
    val activeModelId: ModelId? = null,
    val activeModelPath: String? = null,
    val supportsThinkingToggle: Boolean = false,
    val actualContextSize: Int = 0,
    val lastError: String? = null
)

data class ChatPromptTurn(
    val role: String,
    val content: String
)

data class ModelValidationResult(
    val valid: Boolean,
    val architecture: String = "",
    val hasChatTemplate: Boolean = false,
    val supportsThinkingToggle: Boolean = false,
    val vocabSize: Int = 0,
    val trainedContextSize: Int = 0,
    val error: String? = null
)

data class ModelLoadRequest(
    val modelId: ModelId,
    val modelPath: String,
    val settings: InferenceSettings
)

data class ModelLoadResult(
    val success: Boolean,
    val supportsThinkingToggle: Boolean = false,
    val actualContextSize: Int = 0,
    val actualKvCacheType: String = "",
    val loadDurationMs: Long = 0L,
    val error: String? = null
)

data class GenerationRequest(
    val turns: List<ChatPromptTurn>,
    val settings: InferenceSettings
)

data class GenerationResult(
    val success: Boolean,
    val visibleText: String,
    val thinkingText: String? = null,
    val wasCancelled: Boolean = false,
    val promptTokens: Int = 0,
    val generatedTokens: Int = 0,
    val prefillMs: Long = 0L,
    val decodeMs: Long = 0L,
    val ttftMs: Long = 0L,
    val promptTruncated: Boolean = false,
    val droppedPromptTokens: Int = 0,
    val tokensPerSecond: Float = 0f,
    val error: String? = null
)

data class BenchmarkRequest(
    val modelPath: String,
    val nThreads: Int,
    val nThreadsBatch: Int = nThreads,
    val nContext: Int,
    val nBatch: Int,
    val nUbatch: Int = minOf(128, nBatch),
    val kvCacheType: KvCacheType = KvCacheType.F16,
    val promptTokens: Int = 128,
    val generateTokens: Int = 64,
    val label: String = ""
)

data class BenchmarkResult(
    val success: Boolean,
    val promptTokensPerSec: Float = 0f,
    val generateTokensPerSec: Float = 0f,
    val loadMs: Long = 0L,
    val rssMb: Long = 0L,
    val peakRssMb: Long = 0L,
    val actualKvCacheType: String = "",
    val thermalStatusLabel: String = "unknown",
    val simdFeatures: String = "",
    val backendDescription: String = "",
    val modelDescription: String = "",
    val configLabel: String = "",
    val nThreads: Int = 0,
    val nThreadsBatch: Int = 0,
    val nBatch: Int = 0,
    val nUbatch: Int = 0,
    val kvCacheType: KvCacheType = KvCacheType.F16,
    val error: String? = null
)

data class BenchmarkSweepReport(
    val candidates: List<BenchmarkResult>,
    val recommended: BenchmarkResult?,
    val completedAtMillis: Long,
    val thermalStart: String,
    val thermalEnd: String,
    val abortedForThermalOrMemory: Boolean = false,
    val note: String = ""
)

/**
 * Pure-JVM selector that chooses the best stable benchmark candidate from measured
 * sweep results while respecting RAM ceiling and thermal throttling status.
 * Never fabricates throughput targets.
 */
object PerformanceAdvisor {
    fun buildDefaultCandidates(
        modelPath: String,
        baseContext: Int
    ): List<BenchmarkRequest> {
        val safeCtx = baseContext.coerceIn(512, 2048)
        return listOf(
            BenchmarkRequest(
                modelPath = modelPath,
                nThreads = 4,
                nThreadsBatch = 4,
                nContext = safeCtx,
                nBatch = 256,
                nUbatch = 128,
                kvCacheType = KvCacheType.Q8_0,
                label = "4T/4B · b256/ub128 · Q8 KV"
            ),
            BenchmarkRequest(
                modelPath = modelPath,
                nThreads = 4,
                nThreadsBatch = 6,
                nContext = safeCtx,
                nBatch = 256,
                nUbatch = 128,
                kvCacheType = KvCacheType.Q8_0,
                label = "4T/6B · b256/ub128 · Q8 KV"
            ),
            BenchmarkRequest(
                modelPath = modelPath,
                nThreads = 6,
                nThreadsBatch = 6,
                nContext = safeCtx,
                nBatch = 128,
                nUbatch = 64,
                kvCacheType = KvCacheType.Q8_0,
                label = "6T/6B · b128/ub64 · Q8 KV"
            ),
            BenchmarkRequest(
                modelPath = modelPath,
                nThreads = 4,
                nThreadsBatch = 4,
                nContext = safeCtx,
                nBatch = 128,
                nUbatch = 64,
                kvCacheType = KvCacheType.F16,
                label = "4T/4B · b128/ub64 · FP16 KV"
            ),
            BenchmarkRequest(
                modelPath = modelPath,
                nThreads = 2,
                nThreadsBatch = 4,
                nContext = safeCtx,
                nBatch = 128,
                nUbatch = 64,
                kvCacheType = KvCacheType.Q8_0,
                label = "2T/4B · b128/ub64 · Q8 KV"
            )
        )
    }

    fun selectBestStableCandidate(
        results: List<BenchmarkResult>,
        maxSafeRssMb: Long
    ): BenchmarkResult? {
        val successful = results.filter { it.success && it.generateTokensPerSec > 0f }
        if (successful.isEmpty()) return null
        val withinMemory = if (maxSafeRssMb > 0L) {
            successful.filter { it.peakRssMb == 0L || it.peakRssMb <= maxSafeRssMb }
        } else {
            successful
        }
        val pool = withinMemory.ifEmpty { successful }
        // Favor decode tok/s heavily (interactive responsiveness), with prompt prefill as tie-breaker
        // and slight penalty when thermal status indicates severe/critical throttling.
        return pool.maxByOrNull { r ->
            val thermalPenalty = when (r.thermalStatusLabel.lowercase()) {
                "severe", "critical", "emergency", "shutdown" -> 0.7f
                "moderate" -> 0.92f
                else -> 1.0f
            }
            (r.generateTokensPerSec * 0.78f + (r.promptTokensPerSec / 10f) * 0.22f) * thermalPenalty
        }
    }
}

interface LocalInferenceEngine {
    val engineState: StateFlow<InferenceEngineState>

    suspend fun validateModelFile(modelPath: String): ModelValidationResult

    suspend fun loadModel(request: ModelLoadRequest): ModelLoadResult

    suspend fun unloadModel()

    /** Releases the active LLM before another exclusive local engine task. */
    suspend fun unloadForExternalTask(): Boolean {
        unloadModel()
        return true
    }

    suspend fun generateResponse(
        request: GenerationRequest,
        onProgress: (phase: GenerationPhase, generatedTokens: Int) -> Unit = { _, _ -> }
    ): GenerationResult

    fun cancelGeneration()

    suspend fun runBenchmark(request: BenchmarkRequest): BenchmarkResult

    fun getSystemInfo(): String

    fun shutdown()
}
