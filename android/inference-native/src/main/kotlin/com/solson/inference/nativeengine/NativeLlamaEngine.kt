package com.solson.inference.nativeengine

import android.content.Context
import com.solson.core.model.OutputSanitizer
import com.solson.core.resources.BudgetDecision
import com.solson.core.resources.MemoryPressureLevel
import com.solson.core.resources.MemorySnapshotProvider
import com.solson.core.resources.ResourceBudgetManager
import com.solson.core.resources.TaskRequirement
import com.solson.core.resources.TrimMemoryClassifier
import com.solson.inference.api.BenchmarkRequest
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.GenerationPhase
import com.solson.inference.api.GenerationRequest
import com.solson.inference.api.GenerationResult
import com.solson.inference.api.InferenceEngineState
import com.solson.inference.api.InferenceEngineStatus
import com.solson.inference.api.LocalInferenceEngine
import com.solson.inference.api.ModelLoadRequest
import com.solson.inference.api.ModelLoadResult
import com.solson.inference.api.ModelValidationResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class NativeLlamaEngine(
    private val context: Context,
    private val inferenceDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val memorySnapshotProvider: MemorySnapshotProvider = AndroidMemorySnapshotProvider(context),
    private val resourceBudgetManager: ResourceBudgetManager = ResourceBudgetManager(memorySnapshotProvider)
) : LocalInferenceEngine {

    private val json = Json { ignoreUnknownKeys = true }
    private val opMutex = Mutex()
    private data class PendingTrim(val isCritical: Boolean, val epoch: Long)
    private data class TrimState(val pending: PendingTrim? = null, val clearedEpoch: Long = 0L)

    private val trimState = AtomicReference(TrimState())
    private val pendingShutdown = AtomicBoolean(false)

    private val _engineState = MutableStateFlow(InferenceEngineState())
    override val engineState: StateFlow<InferenceEngineState> = _engineState.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    private var nativeModelLoaded = false

    private fun ensureInit() {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
                    NativeLlamaBridge.nativeInit(nativeDir)
                    initialized = true
                }
            }
        }
    }

    override suspend fun validateModelFile(modelPath: String): ModelValidationResult =
        withContext(Dispatchers.IO) {
            try {
                opMutex.withLock {
                    ensureInit()
                    val raw = NativeLlamaBridge.nativeValidateGguf(modelPath)
                    val parsed = runCatching { json.decodeFromString<JniValidationResponse>(raw) }.getOrNull()
                    consumePendingTrimLocked()
                    if (parsed == null) {
                        ModelValidationResult(valid = false, error = "Invalid GGUF probe response")
                    } else {
                        ModelValidationResult(
                            valid = parsed.valid,
                            architecture = parsed.arch,
                            hasChatTemplate = parsed.hasChatTemplate,
                            supportsThinkingToggle = parsed.supportsEnableThinking,
                            vocabSize = parsed.vocabSize,
                            trainedContextSize = parsed.nCtxTrain,
                            error = parsed.error.ifBlank { null }
                        )
                    }
                }
            } finally {
                drainPendingTrimAndShutdownIfNeeded()
            }
        }

    override suspend fun loadModel(request: ModelLoadRequest): ModelLoadResult =
        withContext(inferenceDispatcher) {
            try {
                opMutex.withLock {
                    ensureInit()
                    val file = File(request.modelPath)
                    if (!file.exists() || !file.canRead()) {
                        val err = "Model file not found at ${request.modelPath}"
                        _engineState.value = InferenceEngineState(
                            status = InferenceEngineStatus.ERROR,
                            lastError = err
                        )
                        return@withLock ModelLoadResult(success = false, error = err)
                    }

                    val fileSizeMb = (file.length() / (1024L * 1024L)).coerceAtLeast(1L)
                    val requiredWorkingMb = resourceBudgetManager.estimateLlmWorkingPeakMb(
                        fileSizeMb = fileSizeMb,
                        nContext = request.settings.nContext,
                        nBatch = request.settings.nBatch
                    )
                    val requirement = TaskRequirement(
                        taskId = "llm_load_${request.modelId.name}",
                        requiredPeakMb = requiredWorkingMb,
                        requiresExclusiveEngine = (_engineState.value.activeModelId != null),
                        label = "load_${request.modelId.name}"
                    )

                    // Unload existing model FIRST when switching/reloading, then take a brand-new
                    // MemorySnapshot for budget evaluation (never add estimated model size to availMem).
                    val budgetDecision = resourceBudgetManager.evaluateAfterUnloadIfNeeded(
                        requirement = requirement,
                        isLlmLoaded = { _engineState.value.activeModelId != null || _engineState.value.status == InferenceEngineStatus.READY },
                        unloadLlm = {
                            if (initialized) {
                                NativeLlamaBridge.nativeUnloadModel()
                            }
                            nativeModelLoaded = false
                            _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
                            clearPendingTrimKeepEpoch()
                            true
                        }
                    )

                    if (budgetDecision is BudgetDecision.Rejected) {
                        val err = "Insufficient safe memory budget to load ${request.modelId.name} " +
                            "(reason=${budgetDecision.reason}, " +
                            "avail=${budgetDecision.calculation.availMemMb} MB, " +
                            "reserve=${budgetDecision.calculation.systemReserveMb} MB, " +
                            "ceiling=${budgetDecision.calculation.taskCeilingMb} MB, " +
                            "estWorking=${requiredWorkingMb} MB)"
                        _engineState.value = InferenceEngineState(
                            status = InferenceEngineStatus.ERROR,
                            lastError = err
                        )
                        return@withLock ModelLoadResult(success = false, error = err)
                    }

                    // Guard against nativeLoadModel() early-returning before unload_locked()
                    // if the model file disappears between Kotlin check and C++ access().
                    if (hasLoadedNativeModel()) {
                        NativeLlamaBridge.nativeUnloadModel()
                        nativeModelLoaded = false
                    }

                    _engineState.value = InferenceEngineState(
                        status = InferenceEngineStatus.LOADING,
                        activeModelId = request.modelId,
                        activeModelPath = request.modelPath
                    )

                    val raw = NativeLlamaBridge.nativeLoadModel(
                        modelPath = request.modelPath,
                        nCtx = request.settings.nContext,
                        nBatch = request.settings.nBatch,
                        nUbatch = request.settings.nUbatch,
                        nThreads = request.settings.nThreads,
                        nThreadsBatch = request.settings.nThreadsBatch,
                        kvCacheType = request.settings.kvCacheType.wireValue
                    )
                    val parsed = runCatching { json.decodeFromString<JniLoadResponse>(raw) }.getOrNull()
                    if (parsed == null || !parsed.ok) {
                        nativeModelLoaded = false
                        val snap = budgetDecision.snapshot
                        val err = parsed?.error?.ifBlank { null }
                            ?: "Native engine failed to load ${request.modelId.name} (avail RAM: ${snap.availMemMb} MB)"
                        _engineState.value = InferenceEngineState(
                            status = InferenceEngineStatus.ERROR,
                            lastError = err
                        )
                        consumePendingTrimLocked()
                        ModelLoadResult(success = false, error = err)
                    } else {
                        nativeModelLoaded = true
                        if (consumePendingTrimLocked()) {
                            val err = "Model unloaded immediately due to critical memory pressure during load"
                            ModelLoadResult(success = false, error = err)
                        } else {
                            _engineState.value = InferenceEngineState(
                                status = InferenceEngineStatus.READY,
                                activeModelId = request.modelId,
                                activeModelPath = request.modelPath,
                                supportsThinkingToggle = parsed.supportsThinkingToggle,
                                actualContextSize = parsed.nCtxActual
                            )
                            ModelLoadResult(
                                success = true,
                                supportsThinkingToggle = parsed.supportsThinkingToggle,
                                actualContextSize = parsed.nCtxActual,
                                actualKvCacheType = parsed.actualKvCacheType,
                                loadDurationMs = parsed.loadMs
                            )
                        }
                    }
                }
            } finally {
                drainPendingTrimAndShutdownIfNeeded()
            }
        }

    override suspend fun unloadModel() {
        withContext(inferenceDispatcher) {
            try {
                opMutex.withLock {
                    if (initialized) {
                        NativeLlamaBridge.nativeUnloadModel()
                    }
                    nativeModelLoaded = false
                    _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
                    consumePendingTrimLocked()
                }
            } finally {
                drainPendingTrimAndShutdownIfNeeded()
            }
        }
    }

    /**
     * Deterministic unload hook for Stage B external heavy tasks (e.g. :image_engine).
     * Cancels any active generation, acquires [opMutex], releases native model state,
     * and leaves the LLM UNLOADED. The LLM is NEVER auto-reloaded by this engine.
     */
    override suspend fun unloadForExternalTask(): Boolean = withContext(inferenceDispatcher) {
        if (initialized && _engineState.value.status == InferenceEngineStatus.GENERATING) {
            NativeLlamaBridge.nativeRequestAbort()
        }
        try {
            opMutex.withLock {
                runCatching {
                    if (initialized) {
                        NativeLlamaBridge.nativeUnloadModel()
                    }
                    nativeModelLoaded = false
                    _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
                    consumePendingTrimLocked()
                    true
                }.getOrDefault(false)
            }
        } finally {
            drainPendingTrimAndShutdownIfNeeded()
        }
    }

    override suspend fun generateResponse(
        request: GenerationRequest,
        onProgress: (phase: GenerationPhase, generatedTokens: Int) -> Unit
    ): GenerationResult = withContext(inferenceDispatcher) {
        try {
            opMutex.withLock {
                ensureInit()
                val prevState = _engineState.value
                if (prevState.status != InferenceEngineStatus.READY && prevState.status != InferenceEngineStatus.GENERATING) {
                    return@withLock GenerationResult(
                        success = false,
                        visibleText = "",
                        error = "Model is not loaded"
                    )
                }

                _engineState.value = prevState.copy(status = InferenceEngineStatus.GENERATING, lastError = null)

                var latestPhase = GenerationPhase.PREPARING_PROMPT
                val callback = object : NativeLlamaBridge.GenerationCallback {
                    override fun onPhase(phaseCode: Int) {
                        latestPhase = when (phaseCode) {
                            0 -> GenerationPhase.PREPARING_PROMPT
                            1 -> GenerationPhase.PREFILLING
                            2 -> GenerationPhase.GENERATING
                            else -> GenerationPhase.FINALIZING
                        }
                        onProgress(latestPhase, 0)
                    }

                    override fun onTokenCount(count: Int) {
                        onProgress(GenerationPhase.GENERATING, count)
                    }
                }

                val wireTurns = request.turns.map { JniChatTurn(it.role, it.content) }
                val messagesJson = json.encodeToString(wireTurns)

                val raw = NativeLlamaBridge.nativeGenerateChatResponse(
                    messagesJson = messagesJson,
                    enableThinking = request.settings.enableThinking,
                    enablePrefixCache = request.settings.enablePrefixCache,
                    maxTokens = request.settings.maxTokens,
                    temperature = request.settings.temperature,
                    topP = request.settings.topP,
                    topK = request.settings.topK,
                    repeatPenalty = request.settings.repeatPenalty,
                    callback = callback
                )

                val parsed = runCatching { json.decodeFromString<JniGenerateResponse>(raw) }.getOrNull()
                if (!consumePendingTrimLocked()) {
                    _engineState.value = prevState.copy(status = InferenceEngineStatus.READY)
                }

                if (parsed == null || !parsed.ok) {
                    return@withLock GenerationResult(
                        success = false,
                        visibleText = "",
                        error = parsed?.error?.ifBlank { null } ?: "Native generation failed"
                    )
                }

                val sanitized = OutputSanitizer.sanitizeAssistantOutput(
                    rawContent = parsed.content,
                    nativeReasoning = parsed.reasoning,
                    keepThinking = request.settings.enableThinking
                )

                GenerationResult(
                    success = true,
                    visibleText = sanitized.visibleText,
                    thinkingText = sanitized.thinkingText,
                    wasCancelled = parsed.cancelled,
                    promptTokens = parsed.promptTokens,
                    generatedTokens = parsed.generatedTokens,
                    prefillMs = parsed.prefillMs,
                    decodeMs = parsed.decodeMs,
                    ttftMs = parsed.ttftMs,
                    promptTruncated = parsed.truncated,
                    droppedPromptTokens = parsed.droppedPromptTokens,
                    tokensPerSecond = parsed.tokPerSec.toFloat()
                )
            }
        } finally {
            drainPendingTrimAndShutdownIfNeeded()
        }
    }

    override fun cancelGeneration() {
        if (initialized) {
            NativeLlamaBridge.nativeRequestAbort()
        }
    }

    override suspend fun runBenchmark(request: BenchmarkRequest): BenchmarkResult =
        withContext(inferenceDispatcher) {
            try {
                opMutex.withLock {
                    ensureInit()
                    // Guard against nativeRunBenchmark() early-returning before unload_locked()
                    // when the benchmark model path is missing or unreadable.
                    if (hasLoadedNativeModel()) {
                        NativeLlamaBridge.nativeUnloadModel()
                        nativeModelLoaded = false
                    }
                    _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
                    val raw = NativeLlamaBridge.nativeRunBenchmark(
                        modelPath = request.modelPath,
                        nThreads = request.nThreads,
                        nThreadsBatch = request.nThreadsBatch,
                        nCtx = request.nContext,
                        nBatch = request.nBatch,
                        nUbatch = request.nUbatch,
                        kvCacheType = request.kvCacheType.wireValue,
                        ppTokens = request.promptTokens,
                        tgTokens = request.generateTokens
                    )
                    nativeModelLoaded = false
                    consumePendingTrimLocked()
                    val parsed = runCatching { json.decodeFromString<JniBenchmarkResponse>(raw) }.getOrNull()
                    if (parsed == null || !parsed.ok) {
                        BenchmarkResult(
                            success = false,
                            configLabel = request.label,
                            nThreads = request.nThreads,
                            nThreadsBatch = request.nThreadsBatch,
                            nBatch = request.nBatch,
                            nUbatch = request.nUbatch,
                            kvCacheType = request.kvCacheType,
                            error = parsed?.error?.ifBlank { null } ?: "Benchmark execution failed"
                        )
                    } else {
                        BenchmarkResult(
                            success = true,
                            promptTokensPerSec = parsed.ppTokPerSec.toFloat(),
                            generateTokensPerSec = parsed.tgTokPerSec.toFloat(),
                            loadMs = parsed.loadMs,
                            rssMb = parsed.rssMb,
                            peakRssMb = parsed.peakRssMb,
                            actualKvCacheType = parsed.actualKvCacheType,
                            simdFeatures = parsed.simd,
                            backendDescription = parsed.backend,
                            modelDescription = parsed.modelDesc,
                            configLabel = request.label,
                            nThreads = request.nThreads,
                            nThreadsBatch = request.nThreadsBatch,
                            nBatch = request.nBatch,
                            nUbatch = request.nUbatch,
                            kvCacheType = request.kvCacheType
                        )
                    }
                }
            } finally {
                drainPendingTrimAndShutdownIfNeeded()
            }
        }

    override fun getSystemInfo(): String = synchronized(this) {
        ensureInit()
        NativeLlamaBridge.nativeSystemInfo()
    }

    override fun shutdown() {
        if (initialized) {
            NativeLlamaBridge.nativeRequestAbort()
        }
        pendingShutdown.set(true)
        if (opMutex.tryLock()) {
            try {
                performShutdownLocked()
            } finally {
                opMutex.unlock()
            }
        }
        drainPendingTrimAndShutdownIfNeeded()
    }

    /**
     * Thread-safe memory pressure handler driven by semantic [MemoryPressureLevel]
     * rather than raw numeric comparisons on ComponentCallbacks2.TRIM_MEMORY_* constants.
     */
    fun onMemoryPressureTrim(level: Int): MemoryPressureLevel {
        val (pressure, epoch) = if (memorySnapshotProvider is AndroidMemorySnapshotProvider) {
            val event = memorySnapshotProvider.recordTrimMemory(level)
            event.level to event.epoch
        } else {
            TrimMemoryClassifier.classify(level) to 0L
        }
        applyMemoryPressure(pressure, isLowMemoryCallback = false, epoch = epoch)
        return pressure
    }

    fun onLowMemoryPressure() {
        val epoch = if (memorySnapshotProvider is AndroidMemorySnapshotProvider) {
            memorySnapshotProvider.recordLowMemory()
        } else {
            0L
        }
        applyMemoryPressure(MemoryPressureLevel.RUNNING_CRITICAL, isLowMemoryCallback = true, epoch = epoch)
    }

    fun clearStalePendingTrimOnHealthyResume(clearedEpoch: Long) {
        while (true) {
            val cur = trimState.get()
            val newCleared = maxOf(cur.clearedEpoch, clearedEpoch)
            val curPending = cur.pending
            val nextPending = if (curPending != null && !curPending.isCritical && curPending.epoch < newCleared) {
                null
            } else {
                curPending
            }
            if (cur.clearedEpoch == newCleared && curPending === nextPending) {
                break
            }
            if (trimState.compareAndSet(cur, TrimState(pending = nextPending, clearedEpoch = newCleared))) {
                break
            }
        }
        drainPendingTrimAndShutdownIfNeeded()
    }

    private fun hasLoadedNativeModel(): Boolean = initialized && nativeModelLoaded

    private fun clearPendingTrimKeepEpoch(): PendingTrim? {
        while (true) {
            val cur = trimState.get()
            val consumed = cur.pending ?: return null
            if (trimState.compareAndSet(cur, cur.copy(pending = null))) {
                return consumed
            }
        }
    }

    private fun escalatePendingTrim(incoming: PendingTrim) {
        while (true) {
            val cur = trimState.get()
            if (!incoming.isCritical && incoming.epoch < cur.clearedEpoch) {
                return
            }
            val existing = cur.pending
            val nextPending = when {
                existing == null -> incoming
                incoming.isCritical -> {
                    if (!existing.isCritical || incoming.epoch >= existing.epoch) incoming else existing
                }
                existing.isCritical -> return
                incoming.epoch > existing.epoch -> incoming
                else -> return
            }
            if (nextPending === existing || trimState.compareAndSet(cur, cur.copy(pending = nextPending))) {
                return
            }
        }
    }

    private fun consumePendingTrimLocked(): Boolean {
        if (clearPendingTrimKeepEpoch() == null) return false
        if (hasLoadedNativeModel()) {
            NativeLlamaBridge.nativeUnloadModel()
            nativeModelLoaded = false
            _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
            return true
        }
        return false
    }

    private fun performShutdownLocked() {
        if (!pendingShutdown.getAndSet(false)) return
        clearPendingTrimKeepEpoch()
        synchronized(this) {
            if (initialized) {
                NativeLlamaBridge.nativeShutdown()
                initialized = false
            }
        }
        nativeModelLoaded = false
        _engineState.value = InferenceEngineState(status = InferenceEngineStatus.UNLOADED)
    }

    private fun drainPendingTrimAndShutdownIfNeeded() {
        while ((pendingShutdown.get() || trimState.get().pending != null) && opMutex.tryLock()) {
            try {
                if (pendingShutdown.get()) {
                    performShutdownLocked()
                } else {
                    consumePendingTrimLocked()
                }
            } finally {
                opMutex.unlock()
            }
        }
    }

    private fun applyMemoryPressure(
        pressure: MemoryPressureLevel,
        isLowMemoryCallback: Boolean,
        epoch: Long
    ) {
        if (!pressure.shouldTrimIdleModel && !isLowMemoryCallback) {
            return
        }
        val incoming = PendingTrim(
            isCritical = pressure.shouldAbortActiveGeneration || isLowMemoryCallback,
            epoch = epoch
        )
        escalatePendingTrim(incoming)
        if (opMutex.tryLock()) {
            try {
                consumePendingTrimLocked()
            } finally {
                opMutex.unlock()
            }
            drainPendingTrimAndShutdownIfNeeded()
        } else if (initialized && incoming.isCritical) {
            NativeLlamaBridge.nativeRequestAbort()
        }
    }

    @Serializable
    private data class JniChatTurn(val role: String, val content: String)

    @Serializable
    private data class JniValidationResponse(
        val valid: Boolean = false,
        val arch: String = "",
        val vocabSize: Int = 0,
        val nCtxTrain: Int = 0,
        val hasChatTemplate: Boolean = false,
        val supportsEnableThinking: Boolean = false,
        val error: String = ""
    )

    @Serializable
    private data class JniLoadResponse(
        val ok: Boolean = false,
        val supportsThinkingToggle: Boolean = false,
        val nCtxActual: Int = 0,
        val actualKvCacheType: String = "",
        val loadMs: Long = 0L,
        val error: String = ""
    )

    @Serializable
    private data class JniGenerateResponse(
        val ok: Boolean = false,
        val content: String = "",
        val reasoning: String = "",
        val cancelled: Boolean = false,
        val promptTokens: Int = 0,
        val generatedTokens: Int = 0,
        val prefillMs: Long = 0L,
        val decodeMs: Long = 0L,
        val ttftMs: Long = 0L,
        val truncated: Boolean = false,
        val droppedPromptTokens: Int = 0,
        val tokPerSec: Double = 0.0,
        val error: String = ""
    )

    @Serializable
    private data class JniBenchmarkResponse(
        val ok: Boolean = false,
        val loadMs: Long = 0L,
        val ppTokPerSec: Double = 0.0,
        val tgTokPerSec: Double = 0.0,
        val rssMb: Long = 0L,
        val peakRssMb: Long = 0L,
        val actualKvCacheType: String = "",
        val simd: String = "",
        val backend: String = "",
        val modelDesc: String = "",
        val error: String = ""
    )
}
