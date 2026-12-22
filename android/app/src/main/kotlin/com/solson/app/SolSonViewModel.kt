package com.solson.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solson.core.experience.api.ExperienceAttachmentPort
import com.solson.core.experience.api.ExperienceDataControlPort
import com.solson.core.experience.api.ExperienceImageGenPort
import com.solson.core.experience.api.ExperienceMediaSource
import com.solson.core.experience.api.ExperienceMediaState
import com.solson.core.experience.api.ExperienceRuntimeSignal
import com.solson.core.experience.api.ExperienceVisionPort
import com.solson.core.experience.api.ExperienceVoicePort
import com.solson.core.experience.api.ImageEditParams
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.ImageGenState
import com.solson.core.experience.api.UnifiedLocalAsset
import com.solson.core.experience.api.UserDataExportResult
import com.solson.core.experience.api.UserDataStorageSummary
import com.solson.core.experience.api.VisionBackend
import com.solson.core.experience.api.VoiceState
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.AssetHealthStatus
import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.InferenceSettings
import com.solson.core.model.LocalAssetKind
import com.solson.core.model.MemoryCandidate
import com.solson.core.model.MemoryNote
import com.solson.core.model.MessageFeedback
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.UserMemoryProfile
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.CoordinatedResult
import com.solson.core.resources.TaskRequirement
import com.solson.core.settings.AppSettings
import com.solson.feature.chat.ChatCoordinator
import com.solson.feature.chat.ChatUiSessionState
import com.solson.inference.api.BenchmarkRequest
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.BenchmarkSweepReport
import com.solson.inference.api.PerformanceAdvisor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream

@OptIn(ExperimentalCoroutinesApi::class)
class SolSonViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SolSonApplication

    val settings: StateFlow<AppSettings> = app.settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppSettings()
    )

    val models: StateFlow<List<ModelState>> = app.modelStorageManager.observeModels().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val conversations: StateFlow<List<Conversation>> = app.chatRepository.observeConversations().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val memoryProfile: StateFlow<UserMemoryProfile> = app.memoryRepository.observeProfile().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserMemoryProfile()
    )

    val memoryNotes: StateFlow<List<MemoryNote>> = app.memoryRepository.observeNotes().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val chatCoordinator = ChatCoordinator(
        context = app,
        scope = viewModelScope,
        chatRepository = app.chatRepository,
        memoryRepository = app.memoryRepository,
        modelRecordRepository = app.modelRecordRepository,
        inferenceEngine = app.inferenceEngine,
        webSearchClient = app.webSearchClient,
        braveApiKeyProvider = { app.settingsRepository.resolveBraveSearchApiKey() },
        onUserMessagePersisted = { convId, msgId ->
            val saved = app.sharedAttachmentService.consumePendingDraftsForMessage(convId, msgId)
            if (saved.isNotEmpty()) {
                app.attachmentRepository.saveAll(saved)
            }
            saved.map { it.id }
        },
        onConversationDeleted = { convId ->
            app.sharedAttachmentService.deleteFilesForConversation(convId)
        },
        attachmentContextProvider = { convId ->
            val items = app.attachmentRepository.getForConversation(convId)
            if (items.isEmpty()) "" else buildString {
                items.takeLast(4).forEach { att ->
                    append("- ${att.kind.wireValue.uppercase()} \"${att.displayName}\"")
                    if (!att.visualSummary.isNullOrBlank()) {
                        append(": ${att.visualSummary}")
                    }
                    if (!att.ocrText.isNullOrBlank()) {
                        append(" | OCR: ${att.ocrText}")
                    }
                    append("\n")
                }
            }.trim()
        },
        visualAnalyzer = { prompt, ids ->
            val res = app.sharedVisionService.analyzeForChat(prompt, ids)
            res.success to (if (res.success) res.answerText else res.error.orEmpty())
        },
        exclusiveExecutionGuard = { block ->
            app.sharedVisionService.cancelAndUnload()
            app.sharedImageGenService.cancelAndUnload()
            val activeSpec = com.solson.core.model.VerifiedModelCatalog.byId(settings.value.inference.activeModelId)
            val alreadyLoaded = app.inferenceEngine.engineState.value.activeModelId == activeSpec.id
            val requiredMb = if (alreadyLoaded) 128L else activeSpec.recommendedFreeRamMb.toLong().coerceAtMost(1800L)
            val coordinated = app.workloadCoordinator.runExclusive(
                kind = ActiveWorkloadKind.TEXT_INFERENCE,
                requirement = TaskRequirement(
                    taskId = "llm_text_inference",
                    requiredPeakMb = requiredMb,
                    degradedPeakMb = minOf(requiredMb, 768L),
                    requiresExclusiveEngine = true,
                    label = "Text Inference"
                ),
                isLlmLoaded = { false },
                unloadLlm = { true },
                allowUnloadOnPressure = false,
                waitIfBusy = false
            ) {
                block()
            }
            coordinated is CoordinatedResult.Executed
        },
        onBranchAttachmentsClone = { srcConvId, dstConvId, messageIdMap ->
            app.sharedAttachmentService.cloneAttachmentsForBranch(srcConvId, dstConvId, messageIdMap)
        }
    )

    val pendingSensitiveCandidate: StateFlow<MemoryCandidate?> = chatCoordinator.pendingSensitiveCandidate

    private val userDataExportService: UserDataExportService by lazy {
        UserDataExportService(
            context = app,
            chatRepository = app.chatRepository,
            memoryRepository = app.memoryRepository,
            attachmentRepository = app.attachmentRepository
        )
    }

    private val _storageSummary = MutableStateFlow(UserDataStorageSummary())
    val storageSummary: StateFlow<UserDataStorageSummary> = _storageSummary.asStateFlow()

    val chatSession: StateFlow<ChatUiSessionState> = chatCoordinator.session

    val activeMessages: StateFlow<List<ChatMessage>> = chatCoordinator.session
        .flatMapLatest { session ->
            val id = session.activeConversationId
            if (id != null) {
                app.sharedAttachmentService.loadConversationAttachments(id)
            }
            if (id == null) flowOf(emptyList()) else app.chatRepository.observeMessages(id)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _benchmarkRunning = MutableStateFlow(false)
    val benchmarkRunning: StateFlow<Boolean> = _benchmarkRunning.asStateFlow()

    private val _benchmarkResult = MutableStateFlow<BenchmarkResult?>(null)
    val benchmarkResult: StateFlow<BenchmarkResult?> = _benchmarkResult.asStateFlow()

    private val _benchmarkSweepReport = MutableStateFlow<BenchmarkSweepReport?>(null)
    val benchmarkSweepReport: StateFlow<BenchmarkSweepReport?> = _benchmarkSweepReport.asStateFlow()

    private val _visualSystemResolved = MutableStateFlow(false)
    val visualSystemResolved: StateFlow<Boolean> = _visualSystemResolved.asStateFlow()

    private val _draftsByConversation = MutableStateFlow<Map<String?, String>>(emptyMap())
    val draftsByConversation: StateFlow<Map<String?, String>> = _draftsByConversation.asStateFlow()

    val mediaState: StateFlow<ExperienceMediaState> = app.sharedMediaService.state
    val runtimeSignal: StateFlow<ExperienceRuntimeSignal> = app.runtimeSignal
    val voicePort: ExperienceVoicePort = app.sharedVoiceService
    val voiceState: StateFlow<VoiceState> = app.sharedVoiceService.state
    val imageGenPort: ExperienceImageGenPort = app.sharedImageGenService
    val imageGenState: StateFlow<ImageGenState> = app.sharedImageGenService.state
    val attachmentPort: ExperienceAttachmentPort = app.sharedAttachmentService
    val visionPort: ExperienceVisionPort = app.sharedVisionService

    val unifiedAssets: StateFlow<List<UnifiedLocalAsset>> = combine(
        models,
        app.sharedVisionService.state,
        imageGenState
    ) { chatModels, visState, imgState ->
        buildList {
            chatModels.forEach { m ->
                val filePresent = !m.localFilePath.isNullOrBlank() && File(m.localFilePath!!).exists()
                val health = when (m.status) {
                    ModelDownloadStatus.READY -> when {
                        !filePresent -> AssetHealthStatus.MISSING_FILE
                        !m.verifiedNativeGguf -> AssetHealthStatus.CORRUPT
                        else -> AssetHealthStatus.READY
                    }
                    ModelDownloadStatus.DOWNLOADING,
                    ModelDownloadStatus.QUEUED,
                    ModelDownloadStatus.VERIFYING -> AssetHealthStatus.DOWNLOADING
                    ModelDownloadStatus.PAUSED -> AssetHealthStatus.PAUSED
                    ModelDownloadStatus.FAILED -> AssetHealthStatus.FAILED
                    ModelDownloadStatus.NOT_DOWNLOADED -> AssetHealthStatus.NOT_INSTALLED
                }
                add(
                    UnifiedLocalAsset(
                        id = "chat_${m.spec.id.wireId}",
                        kind = LocalAssetKind.CHAT_LLM,
                        name = m.spec.displayName,
                        status = health,
                        sizeBytes = if (filePresent) File(m.localFilePath!!).length() else m.spec.expectedSizeBytes,
                        licenseName = m.spec.licenseName,
                        checksumPinned = m.spec.sha256Pinned,
                        detail = if (m.spec.requiresHighRam) "6 GB+ RAM" else m.spec.quantization
                    )
                )
            }

            visState.models.forEach { v ->
                val modelFileOk = v.isModelInstalled && !v.modelFilePath.isNullOrBlank() && File(v.modelFilePath!!).exists()
                val projFileOk = v.isProjectorInstalled && !v.projectorFilePath.isNullOrBlank() && File(v.projectorFilePath!!).exists()
                val modelHealth = when {
                    visState.backend != VisionBackend.LLAMA_CPP_MTMD -> AssetHealthStatus.UNSUPPORTED_ENGINE
                    !v.isModelInstalled -> AssetHealthStatus.NOT_INSTALLED
                    !modelFileOk -> AssetHealthStatus.MISSING_FILE
                    !v.importError.isNullOrBlank() -> AssetHealthStatus.CORRUPT
                    else -> AssetHealthStatus.READY
                }
                add(
                    UnifiedLocalAsset(
                        id = "vision_${v.spec.id.wireId}",
                        kind = LocalAssetKind.VISION_LLM,
                        name = v.spec.displayName,
                        status = modelHealth,
                        sizeBytes = if (modelFileOk) v.modelSizeBytes else v.spec.expectedModelSizeBytes,
                        licenseName = v.spec.licenseName,
                        checksumPinned = !v.spec.expectedModelSha256.isNullOrBlank(),
                        detail = v.spec.familyLabel
                    )
                )
                if (v.spec.requiresProjector) {
                    val projHealth = when {
                        visState.backend != VisionBackend.LLAMA_CPP_MTMD -> AssetHealthStatus.UNSUPPORTED_ENGINE
                        !v.isProjectorInstalled -> AssetHealthStatus.NOT_INSTALLED
                        !projFileOk -> AssetHealthStatus.MISSING_FILE
                        !v.importError.isNullOrBlank() -> AssetHealthStatus.CORRUPT
                        else -> AssetHealthStatus.READY
                    }
                    add(
                        UnifiedLocalAsset(
                            id = "mmproj_${v.spec.id.wireId}",
                            kind = LocalAssetKind.VISION_PROJECTOR,
                            name = "${v.spec.displayName} (mmproj)",
                            status = projHealth,
                            sizeBytes = if (projFileOk) v.projectorSizeBytes else v.spec.expectedProjectorSizeBytes,
                            licenseName = v.spec.licenseName,
                            checksumPinned = !v.spec.expectedProjectorSha256.isNullOrBlank(),
                            detail = "mmproj"
                        )
                    )
                }
            }

            val ocrCap = visState.ocrCapability
            val ocrHealth = when {
                ocrCap.backend == com.solson.core.experience.api.OcrBackendKind.NONE_BUNDLED -> AssetHealthStatus.UNSUPPORTED_ENGINE
                ocrCap.araInstalled && ocrCap.engInstalled -> AssetHealthStatus.READY
                ocrCap.araInstalled || ocrCap.engInstalled -> AssetHealthStatus.INCOMPLETE
                else -> AssetHealthStatus.NOT_INSTALLED
            }
            add(
                UnifiedLocalAsset(
                    id = "ocr_standalone",
                    kind = LocalAssetKind.OCR_MODEL,
                    name = "Offline OCR (Arabic + English)",
                    status = ocrHealth,
                    sizeBytes = if (ocrCap.installedBytes > 0L) ocrCap.installedBytes else (LocalOcrService.ARA_EXPECTED_BYTES + LocalOcrService.ENG_EXPECTED_BYTES),
                    licenseName = ocrCap.licenseName,
                    checksumPinned = LocalOcrService.ARA_EXPECTED_SHA256.isNotBlank() && LocalOcrService.ENG_EXPECTED_SHA256.isNotBlank(),
                    detail = ocrCap.detail
                )
            )

            imgState.models.forEach { ig ->
                val igFileOk = ig.isInstalled && !ig.localFilePath.isNullOrBlank() && File(ig.localFilePath!!).exists()
                val igHealth = when {
                    imgState.backend == ImageGenRuntimeBackend.NONE_LINKED -> AssetHealthStatus.UNSUPPORTED_ENGINE
                    !ig.isInstalled -> AssetHealthStatus.NOT_INSTALLED
                    !igFileOk -> AssetHealthStatus.MISSING_FILE
                    !ig.importError.isNullOrBlank() -> AssetHealthStatus.CORRUPT
                    else -> AssetHealthStatus.READY
                }
                add(
                    UnifiedLocalAsset(
                        id = "imggen_${ig.spec.id.wireId}",
                        kind = LocalAssetKind.IMAGE_GEN,
                        name = ig.spec.displayName,
                        status = igHealth,
                        sizeBytes = if (igFileOk) ig.fileSizeBytes else ig.spec.expectedSizeBytes,
                        licenseName = "External weights",
                        checksumPinned = !ig.spec.expectedSha256.isNullOrBlank(),
                        detail = "${ig.spec.architecture} · ${ig.spec.quantization}"
                    )
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val dataControlPort: ExperienceDataControlPort = object : ExperienceDataControlPort {
        override val storageSummary: StateFlow<UserDataStorageSummary> = this@SolSonViewModel.storageSummary
        override val unifiedAssets: StateFlow<List<UnifiedLocalAsset>> = this@SolSonViewModel.unifiedAssets

        override fun refreshSummary() = refreshStorageSummary()
        override fun exportUserDataJson(onResult: (UserDataExportResult) -> Unit) =
            this@SolSonViewModel.exportUserDataJson(onResult)
        override fun deleteAllConversations() = deleteAllConversationsAndAttachments()
        override fun deleteAllMemory() = clearAllMemory()
        override fun deleteAllAttachments() = deleteAllChatAttachments()
        override fun deleteAllUserData() = this@SolSonViewModel.deleteAllUserData()
    }

    private val visualSystemGate = CompletableDeferred<Unit>()

    init {
        viewModelScope.launch {
            // Strictly resolve visual system BEFORE any database initialization
            // so clean installs never misclassify after reconcileDiskState() creates solson_private.db.
            try {
                app.settingsRepository.ensureVisualSystemInitialized("solson_private.db")
            } finally {
                _visualSystemResolved.value = true
                visualSystemGate.complete(Unit)
            }
            app.modelStorageManager.reconcileDiskState()
        }
    }

    fun ensureVisualSystemInitialized() {
        // Initialization is driven deterministically by init{}; callers only need to wait safely.
        if (_visualSystemResolved.value) return
        viewModelScope.launch {
            visualSystemGate.await()
        }
    }

    fun setVisualSystem(system: AppVisualSystem) {
        viewModelScope.launch {
            app.settingsRepository.setVisualSystem(system)
        }
    }

    fun updateDraft(conversationId: String?, text: String) {
        _draftsByConversation.update { current ->
            if (text.isEmpty()) current - conversationId else current + (conversationId to text)
        }
    }

    fun clearDraft(conversationId: String?) {
        _draftsByConversation.update { current -> current - conversationId }
    }

    fun registerPickedMedia(
        uriStrings: List<String>,
        labels: List<String>,
        mimeTypes: List<String> = emptyList()
    ) = app.sharedMediaService.registerPickedMedia(uriStrings, labels, mimeTypes)

    fun refreshDeviceGallery() = app.sharedMediaService.refreshDeviceGallery()

    fun onGalleryPermissionResult(granted: Boolean) =
        app.sharedMediaService.onGalleryPermissionResult(granted)

    fun removeMediaItem(mediaId: String) = app.sharedMediaService.removeMediaItem(mediaId)

    fun validateTrackedMedia() = app.sharedMediaService.validateTrackedItems()

    fun applyLocalImageEdit(mediaId: String, params: ImageEditParams) =
        app.sharedMediaService.applyLocalImageEdit(mediaId, params)

    fun cancelImageEdit() = app.sharedMediaService.cancelImageEdit()

    fun clearImageEditState() = app.sharedMediaService.clearImageEditState()

    fun clearMediaNotice() = app.sharedMediaService.clearMediaNotice()

    fun openMediaReadStream(uriString: String): InputStream? =
        app.sharedMediaService.openReadStream(uriString)

    fun availableStorageBytes(): Long = app.modelStorageManager.getAvailableStorageBytes()
    fun estimatedFreeRamMb(): Long = app.modelStorageManager.getEstimatedFreeRamMb()

    fun reconcileModels() {
        viewModelScope.launch {
            visualSystemGate.await()
            app.modelStorageManager.reconcileDiskState()
        }
    }

    fun downloadModel(modelId: ModelId) {
        if (settings.value.offlineOnlyMode) {
            chatCoordinator.postNotice("Offline-only mode is active. Disable it to download models.")
            return
        }
        viewModelScope.launch { app.modelStorageManager.startOrResumeDownload(modelId) }
    }

    fun pauseDownload(modelId: ModelId) {
        viewModelScope.launch { app.modelStorageManager.pauseDownload(modelId) }
    }

    fun cancelDownload(modelId: ModelId) {
        viewModelScope.launch { app.modelStorageManager.cancelDownload(modelId) }
    }

    fun deleteModel(modelId: ModelId) {
        viewModelScope.launch { app.modelStorageManager.deleteModel(modelId) }
    }

    fun selectActiveModel(modelId: ModelId) {
        viewModelScope.launch {
            if (app.inferenceEngine.engineState.value.activeModelId != null &&
                app.inferenceEngine.engineState.value.activeModelId != modelId
            ) {
                app.inferenceEngine.unloadModel()
            }
            app.settingsRepository.setActiveModel(modelId)
        }
    }

    fun importLocalGguf(modelId: ModelId, uri: Uri) {
        viewModelScope.launch { app.modelStorageManager.importLocalGguf(modelId, uri) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { app.settingsRepository.setThemeMode(mode) }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { app.settingsRepository.setLanguage(language) }
    }

    fun updateInference(transform: (InferenceSettings) -> InferenceSettings) {
        viewModelScope.launch { app.settingsRepository.updateInferenceSettings(transform) }
    }

    fun applyRmx3834Preset() {
        viewModelScope.launch { app.settingsRepository.applyRmx3834SafePreset() }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setWebSearchEnabled(enabled) }
    }

    fun setOfflineOnlyMode(enabled: Boolean) {
        app.sharedVoiceService.offlineOnlyMode = enabled
        viewModelScope.launch { app.settingsRepository.setOfflineOnlyMode(enabled) }
    }

    fun saveBraveKey(key: String) {
        viewModelScope.launch {
            val saved = app.settingsRepository.setBraveSearchApiKey(key)
            if (!saved) {
                chatCoordinator.postNotice("Could not securely encrypt API key with Android Keystore.")
            }
        }
    }

    fun clearBraveApiKey() {
        viewModelScope.launch { app.settingsRepository.setBraveSearchApiKey("") }
    }

    fun runBenchmark() {
        if (_benchmarkRunning.value) return
        viewModelScope.launch {
            _benchmarkRunning.value = true
            try {
                val curSettings = settings.value
                val active = models.value.firstOrNull { it.spec.id == curSettings.inference.activeModelId }
                val path = active?.localFilePath
                if (path.isNullOrBlank()) {
                    _benchmarkResult.value = BenchmarkResult(
                        success = false,
                        error = "Active model is not downloaded or verified"
                    )
                } else {
                    val thermal = app.thermalMonitor.currentStatusLabel()
                    val fileMb = runCatching { File(path).length() / (1024L * 1024L) }.getOrDefault(0L)
                    val requiredBenchMb = app.resourceBudgetManager.estimateLlmWorkingPeakMb(
                        fileSizeMb = fileMb,
                        nContext = curSettings.inference.nContext,
                        nBatch = curSettings.inference.nBatch
                    )
                    val coordinated = app.workloadCoordinator.runExclusive(
                        kind = ActiveWorkloadKind.MODEL_BENCHMARK,
                        requirement = TaskRequirement(
                            taskId = "llm_benchmark",
                            requiredPeakMb = requiredBenchMb,
                            degradedPeakMb = minOf(requiredBenchMb, 768L),
                            requiresExclusiveEngine = true,
                            label = "Benchmark"
                        ),
                        isLlmLoaded = { app.inferenceEngine.engineState.value.activeModelId != null },
                        unloadLlm = { app.inferenceEngine.unloadForExternalTask() },
                        allowUnloadOnPressure = true,
                        waitIfBusy = false
                    ) {
                        app.inferenceEngine.runBenchmark(
                            BenchmarkRequest(
                                modelPath = path,
                                nThreads = curSettings.inference.nThreads,
                                nThreadsBatch = curSettings.inference.nThreadsBatch,
                                nContext = curSettings.inference.nContext,
                                nBatch = curSettings.inference.nBatch,
                                nUbatch = curSettings.inference.nUbatch,
                                kvCacheType = curSettings.inference.kvCacheType,
                                label = "Current config"
                            )
                        )
                    }
                    _benchmarkResult.value = when (coordinated) {
                        is CoordinatedResult.Executed -> coordinated.value.copy(thermalStatusLabel = thermal)
                        is CoordinatedResult.Busy -> BenchmarkResult(
                            success = false,
                            error = "Another heavy workload is active (${coordinated.currentWorkload})."
                        )
                        is CoordinatedResult.BudgetRejected -> BenchmarkResult(
                            success = false,
                            error = "Insufficient safe RAM to run benchmark."
                        )
                    }
                }
            } finally {
                _benchmarkRunning.value = false
            }
        }
    }

    fun runBenchmarkSweep() {
        if (_benchmarkRunning.value) return
        viewModelScope.launch {
            _benchmarkRunning.value = true
            try {
                val curSettings = settings.value
                val active = models.value.firstOrNull { it.spec.id == curSettings.inference.activeModelId }
                val path = active?.localFilePath
                if (path.isNullOrBlank()) {
                    _benchmarkResult.value = BenchmarkResult(
                        success = false,
                        error = "Active model is not downloaded or verified"
                    )
                    return@launch
                }
                val thermalStart = app.thermalMonitor.currentStatusLabel()
                val candidates = PerformanceAdvisor.buildDefaultCandidates(
                    modelPath = path,
                    baseContext = curSettings.inference.nContext
                )
                val collected = mutableListOf<BenchmarkResult>()
                var aborted = false
                val fileMb = runCatching { File(path).length() / (1024L * 1024L) }.getOrDefault(0L)
                val requiredBenchMb = app.resourceBudgetManager.estimateLlmWorkingPeakMb(
                    fileSizeMb = fileMb,
                    nContext = curSettings.inference.nContext,
                    nBatch = curSettings.inference.nBatch
                )
                val coordinated = app.workloadCoordinator.runExclusive(
                    kind = ActiveWorkloadKind.MODEL_BENCHMARK,
                    requirement = TaskRequirement(
                        taskId = "llm_benchmark_sweep",
                        requiredPeakMb = requiredBenchMb,
                        degradedPeakMb = minOf(requiredBenchMb, 768L),
                        requiresExclusiveEngine = true,
                        label = "Benchmark Sweep"
                    ),
                    isLlmLoaded = { app.inferenceEngine.engineState.value.activeModelId != null },
                    unloadLlm = { app.inferenceEngine.unloadForExternalTask() },
                    allowUnloadOnPressure = true,
                    waitIfBusy = false
                ) {
                    for (cand in candidates) {
                        if (app.thermalMonitor.isSeverelyThrottled()) {
                            aborted = true
                            break
                        }
                        val res = app.inferenceEngine.runBenchmark(cand)
                        val thermalNow = app.thermalMonitor.currentStatusLabel()
                        val enriched = res.copy(thermalStatusLabel = thermalNow)
                        collected += enriched
                        _benchmarkResult.value = enriched
                    }
                }
                if (coordinated !is CoordinatedResult.Executed) {
                    _benchmarkResult.value = BenchmarkResult(
                        success = false,
                        error = "Another heavy workload is active. Stop it before benchmarking."
                    )
                    return@launch
                }
                val thermalEnd = app.thermalMonitor.currentStatusLabel()
                val snap = app.resourceBudgetManager.captureSnapshot("bench_sweep_ceiling")
                val ceiling = app.resourceBudgetManager.calculateBudget(snap).taskCeilingMb
                val recommended = PerformanceAdvisor.selectBestStableCandidate(collected, maxSafeRssMb = ceiling)
                _benchmarkSweepReport.value = BenchmarkSweepReport(
                    candidates = collected,
                    recommended = recommended,
                    completedAtMillis = System.currentTimeMillis(),
                    thermalStart = thermalStart,
                    thermalEnd = thermalEnd,
                    abortedForThermalOrMemory = aborted,
                    note = if (aborted) "Stopped early due to severe device thermal status." else ""
                )
            } finally {
                _benchmarkRunning.value = false
            }
        }
    }

    fun applyBenchmarkConfig(result: BenchmarkResult) {
        if (!result.success) return
        updateInference { cur ->
            cur.copy(
                nThreads = result.nThreads.takeIf { it > 0 } ?: cur.nThreads,
                nThreadsBatch = result.nThreadsBatch.takeIf { it > 0 } ?: cur.nThreadsBatch,
                nBatch = result.nBatch.takeIf { it > 0 } ?: cur.nBatch,
                nUbatch = result.nUbatch.takeIf { it > 0 } ?: cur.nUbatch,
                kvCacheType = result.kvCacheType
            )
        }
    }

    fun saveMemoryProfile(profile: UserMemoryProfile) {
        viewModelScope.launch { app.memoryRepository.saveProfile(profile) }
    }

    fun upsertMemoryNote(id: String?, title: String, content: String) {
        viewModelScope.launch { app.memoryRepository.upsertNote(id, title, content) }
    }

    fun deleteMemoryNote(id: String) {
        viewModelScope.launch { app.memoryRepository.deleteNote(id) }
    }

    fun clearAllMemory() {
        viewModelScope.launch {
            app.memoryRepository.clearAllMemory()
            refreshStorageSummary()
        }
    }

    fun resolveMemoryConflict(noteId: String, keepNew: Boolean) {
        viewModelScope.launch {
            app.memoryRepository.resolveConflict(noteId, keepNew)
            refreshStorageSummary()
        }
    }

    fun confirmSensitiveCandidate() = chatCoordinator.confirmSensitiveCandidate()
    fun dismissSensitiveCandidate() = chatCoordinator.dismissSensitiveCandidate()

    fun setAutoMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch { app.settingsRepository.setAutoMemoryEnabled(enabled) }
    }

    fun startTemporaryChat() {
        chatCoordinator.startTemporaryChat(settings.value.inference.activeModelId.wireId)
    }

    fun branchFromMessage(messageId: String) {
        chatCoordinator.branchFromMessage(messageId, settings.value.inference.activeModelId.wireId)
    }

    fun openParentConversation(conversationId: String) {
        chatCoordinator.openParentConversation(conversationId)
    }

    fun refreshStorageSummary() {
        viewModelScope.launch {
            val convCount = runCatching { app.chatRepository.getAllConversations().size }.getOrDefault(0)
            val msgCount = runCatching { app.chatRepository.getAllMessages().size }.getOrDefault(0)
            val noteCount = memoryNotes.value.size
            val attachments = runCatching { app.attachmentRepository.getAll() }.getOrDefault(emptyList())
            val attBytes = attachments.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val editedMediaCount = mediaState.value.items.count {
                it.source == ExperienceMediaSource.LOCAL_EDITED || it.source == ExperienceMediaSource.LOCAL_GENERATED
            }
            val modelBytes = models.value.sumOf { m ->
                val p = m.localFilePath
                if (m.status == ModelDownloadStatus.READY && !p.isNullOrBlank()) {
                    File(p).takeIf { it.exists() }?.length() ?: 0L
                } else 0L
            } + app.sharedVisionService.state.value.models.sumOf { v ->
                v.modelSizeBytes + v.projectorSizeBytes
            } + app.sharedVisionService.state.value.ocrCapability.installedBytes +
                imageGenState.value.models.sumOf { it.fileSizeBytes }

            _storageSummary.update { prev ->
                prev.copy(
                    conversationCount = convCount,
                    messageCount = msgCount,
                    memoryNoteCount = noteCount,
                    attachmentCount = attachments.size,
                    attachmentBytes = attBytes,
                    editedMediaCount = editedMediaCount,
                    installedModelBytes = modelBytes
                )
            }
        }
    }

    fun exportUserDataJson(onResult: (UserDataExportResult) -> Unit) {
        viewModelScope.launch {
            val result = userDataExportService.exportToAppStorage()
            if (result.success && !result.filePath.isNullOrBlank()) {
                _storageSummary.update { it.copy(lastExportPath = result.filePath) }
            }
            onResult(result)
        }
    }

    fun deleteAllConversationsAndAttachments() {
        viewModelScope.launch {
            chatCoordinator.stopGeneration()
            app.sharedAttachmentService.deleteAllAttachmentFilesAndRows()
            app.chatRepository.deleteAllConversations()
            chatCoordinator.startNewChat()
            refreshStorageSummary()
        }
    }

    fun deleteAllChatAttachments() {
        viewModelScope.launch {
            app.sharedAttachmentService.deleteAllAttachmentFilesAndRows()
            refreshStorageSummary()
        }
    }

    fun deleteAllUserData() {
        viewModelScope.launch {
            chatCoordinator.stopGeneration()
            app.sharedAttachmentService.deleteAllAttachmentFilesAndRows()
            app.chatRepository.deleteAllConversations()
            app.memoryRepository.clearAllMemory()
            app.settingsRepository.clearPrivacyDataSettings()
            runCatching {
                val exportsDir = File(app.filesDir, "exports")
                if (exportsDir.exists()) exportsDir.deleteRecursively()
            }
            _storageSummary.update { it.copy(lastExportPath = null) }
            chatCoordinator.startNewChat()
            refreshStorageSummary()
        }
    }

    fun sendChatPrompt(prompt: String, useWebSearch: Boolean) {
        chatCoordinator.sendUserMessage(prompt, useWebSearch, settings.value)
    }

    fun regenerateMessage(msg: ChatMessage, useWebSearch: Boolean) {
        chatCoordinator.regenerateAssistantMessage(msg, useWebSearch, settings.value)
    }

    fun stopGeneration() = chatCoordinator.stopGeneration()
    fun setFeedback(messageId: String, feedback: MessageFeedback) = chatCoordinator.setFeedback(messageId, feedback)

    override fun onCleared() {
        app.sharedVoiceService.stopSpeaking()
        app.sharedVoiceService.cancelListening()
        super.onCleared()
    }
}
