package com.solson.app

import android.app.Application
import androidx.room.withTransaction
import com.solson.core.database.AttachmentRepository
import com.solson.core.database.ChatRepository
import com.solson.core.database.DbTransactionRunner
import com.solson.core.database.MemoryRepository
import com.solson.core.database.ModelRecordRepository
import com.solson.core.database.SolSonDatabase
import com.solson.core.experience.api.ExperienceRuntimeSignal
import com.solson.core.resources.BudgetDecision
import com.solson.core.resources.MemoryPressureLevel
import com.solson.core.resources.ResourceBudgetManager
import com.solson.core.resources.TaskRequirement
import com.solson.core.resources.TrimMemoryClassifier
import com.solson.core.resources.WorkloadCoordinator
import com.solson.core.settings.SettingsRepository
import com.solson.feature.modelmanager.ModelDownloadDependenciesProvider
import com.solson.feature.modelmanager.ModelStorageManager
import com.solson.feature.websearch.WebSearchClient
import com.solson.inference.api.InferenceEngineStatus
import com.solson.inference.api.LocalInferenceEngine
import com.solson.inference.nativeengine.AndroidMemorySnapshotProvider
import com.solson.inference.nativeengine.NativeLlamaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SolSonApplication : Application(), ModelDownloadDependenciesProvider {
    val database: SolSonDatabase by lazy { SolSonDatabase.getInstance(this) }
    private val dbTransactionRunner: DbTransactionRunner by lazy {
        object : DbTransactionRunner {
            override suspend fun <T> runInTransaction(block: suspend () -> T): T =
                database.withTransaction(block)
        }
    }
    val chatRepository: ChatRepository by lazy {
        ChatRepository(database.conversationDao(), database.messageDao(), dbTransactionRunner)
    }
    val memoryRepository: MemoryRepository by lazy {
        MemoryRepository(database.memoryDao(), dbTransactionRunner)
    }
    val modelRecordRepository: ModelRecordRepository by lazy {
        ModelRecordRepository(database.modelRecordDao())
    }
    val attachmentRepository: AttachmentRepository by lazy {
        AttachmentRepository(database.attachmentDao())
    }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val webSearchClient: WebSearchClient by lazy { WebSearchClient() }
    val thermalMonitor: ThermalMonitor by lazy { ThermalMonitor(this) }

    val memorySnapshotProvider: AndroidMemorySnapshotProvider by lazy {
        AndroidMemorySnapshotProvider(this)
    }

    val resourceBudgetManager: ResourceBudgetManager by lazy {
        ResourceBudgetManager(memorySnapshotProvider)
    }

    /** Single heavy-workload serializer layered on top of [resourceBudgetManager]. */
    val workloadCoordinator: WorkloadCoordinator by lazy {
        WorkloadCoordinator(resourceBudgetManager)
    }

    private val nativeEngine: NativeLlamaEngine by lazy {
        NativeLlamaEngine(
            context = this,
            memorySnapshotProvider = memorySnapshotProvider,
            resourceBudgetManager = resourceBudgetManager
        )
    }

    override val inferenceEngine: LocalInferenceEngine
        get() = nativeEngine

    private val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val isLlmCurrentlyLoaded: () -> Boolean = {
        val state = nativeEngine.engineState.value
        state.activeModelId != null || state.status == InferenceEngineStatus.READY ||
            state.status == InferenceEngineStatus.GENERATING
    }

    val sharedMediaService: SharedMediaService by lazy {
        SharedMediaService(
            context = this,
            scope = applicationScope,
            workloadCoordinator = workloadCoordinator,
            isLlmLoaded = isLlmCurrentlyLoaded,
            unloadLlm = { nativeEngine.unloadForExternalTask() }
        )
    }

    val sharedVoiceService: SharedVoiceService by lazy {
        SharedVoiceService(context = this)
    }

    val sharedAttachmentService: SharedAttachmentService by lazy {
        SharedAttachmentService(
            context = this,
            scope = applicationScope,
            attachmentRepository = attachmentRepository
        )
    }

    @Volatile
    private var offlineOnlyFlag: Boolean = false

    override val isOfflineOnlyMode: Boolean
        get() = offlineOnlyFlag

    val sharedImageGenService: SharedImageGenService by lazy {
        SharedImageGenService(
            context = this,
            scope = applicationScope,
            resourceBudgetManager = resourceBudgetManager,
            workloadCoordinator = workloadCoordinator,
            isLlmLoaded = isLlmCurrentlyLoaded,
            unloadLlm = { nativeEngine.unloadForExternalTask() },
            sharedMediaService = sharedMediaService,
            unloadVision = { sharedVisionService.cancelAndUnload() }
        )
    }

    val sharedVisionService: SharedVisionService by lazy {
        SharedVisionService(
            context = this,
            scope = applicationScope,
            resourceBudgetManager = resourceBudgetManager,
            workloadCoordinator = workloadCoordinator,
            isLlmLoaded = isLlmCurrentlyLoaded,
            unloadLlm = { nativeEngine.unloadForExternalTask() },
            unloadImageGen = { sharedImageGenService.cancelAndUnload() },
            attachmentService = sharedAttachmentService,
            attachmentRepository = attachmentRepository,
            ocrService = LocalOcrService(this),
            isOfflineOnly = { offlineOnlyFlag }
        )
    }

    private val _runtimeSignal = MutableStateFlow(ExperienceRuntimeSignal())
    val runtimeSignal: StateFlow<ExperienceRuntimeSignal> = _runtimeSignal.asStateFlow()

    val modelStorageManager: ModelStorageManager by lazy {
        ModelStorageManager(
            context = this,
            modelRecordRepository = modelRecordRepository,
            inferenceEngine = inferenceEngine
        )
    }

    override fun onCreate() {
        super.onCreate()
        refreshRuntimeTelemetry()
        workloadCoordinator.activeWorkload
            .onEach { workload ->
                _runtimeSignal.update { it.copy(activeWorkload = workload) }
            }
            .launchIn(applicationScope)
        settingsRepository.settings
            .onEach { s ->
                offlineOnlyFlag = s.offlineOnlyMode
                sharedVoiceService.offlineOnlyMode = s.offlineOnlyMode
            }
            .launchIn(applicationScope)
        applicationScope.launch(Dispatchers.IO) {
            settingsRepository.migrateLegacySecretsIfNeeded()
        }
    }

    fun refreshRuntimeTelemetry() {
        runCatching {
            val snap = resourceBudgetManager.captureSnapshot("runtime_telemetry")
            val tier = resourceBudgetManager.classifyDeviceTier(snap.totalMemMb)
            _runtimeSignal.update { cur ->
                cur.copy(
                    freeRamMb = snap.availMemMb,
                    deviceTier = tier,
                    pressureLevel = MemoryPressureLevel.nextActiveLevel(cur.pressureLevel, snap.pressureLevel)
                )
            }
        }
    }

    /**
     * Evaluates an external heavy task using strict unload-first, re-measure-second
     * semantics. Does NOT auto-reload the LLM.
     */
    suspend fun evaluateTaskBudget(requirement: TaskRequirement): BudgetDecision =
        resourceBudgetManager.evaluateAfterUnloadIfNeeded(
            requirement = requirement,
            isLlmLoaded = isLlmCurrentlyLoaded,
            unloadLlm = { nativeEngine.unloadForExternalTask() }
        )

    fun onForegroundResume() {
        val clearedEpoch = memorySnapshotProvider.clearTransientPressureIfHealthy() ?: return
        nativeEngine.clearStalePendingTrimOnHealthyResume(clearedEpoch)
        val snap = resourceBudgetManager.captureSnapshot("foreground_resume")
        _runtimeSignal.update {
            it.copy(
                pressureLevel = MemoryPressureLevel.NONE,
                lowMemoryCallbackActive = false,
                freeRamMb = snap.availMemMb,
                deviceTier = resourceBudgetManager.classifyDeviceTier(snap.totalMemMb)
            )
        }
        sharedVoiceService.refreshCapabilities()
        sharedImageGenService.refreshStatus()
        sharedVisionService.refreshStatus()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val classified = TrimMemoryClassifier.classify(level)
        val snap = runCatching { resourceBudgetManager.captureSnapshot("trim_$level") }.getOrNull()
        _runtimeSignal.update { cur ->
            val nextLevel = MemoryPressureLevel.nextActiveLevel(cur.pressureLevel, classified)
            cur.copy(
                pressureLevel = nextLevel,
                freeRamMb = snap?.availMemMb ?: cur.freeRamMb
            )
        }
        if (classified.shouldTrimIdleModel) {
            sharedImageGenService.cancelGeneration()
            sharedVisionService.cancelAnalysis()
            sharedVisionService.unloadEngine()
        }
        nativeEngine.onMemoryPressureTrim(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        _runtimeSignal.update { cur ->
            cur.copy(
                pressureLevel = MemoryPressureLevel.nextActiveLevel(
                    cur.pressureLevel,
                    MemoryPressureLevel.RUNNING_CRITICAL
                ),
                lowMemoryCallbackActive = true
            )
        }
        sharedImageGenService.cancelGeneration()
        sharedVisionService.cancelAnalysis()
        sharedVisionService.unloadEngine()
        sharedVoiceService.stopSpeaking()
        nativeEngine.onLowMemoryPressure()
    }
}
