package com.solson.app

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.solson.core.database.AttachmentRepository
import com.solson.core.experience.api.ExperienceVisionPort
import com.solson.core.experience.api.LocalVisionCatalog
import com.solson.core.experience.api.LocalVisionEngine
import com.solson.core.experience.api.VisionCompatibility
import com.solson.core.experience.api.VisionCompatibilityEvaluator
import com.solson.core.experience.api.VisionFrameData
import com.solson.core.experience.api.VisionImportSlot
import com.solson.core.experience.api.VisionInstalledModel
import com.solson.core.experience.api.VisionModelId
import com.solson.core.experience.api.VisionPhase
import com.solson.core.experience.api.VisionResult
import com.solson.core.experience.api.VisionState
import com.solson.core.model.AttachmentKind
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.BudgetDecision
import com.solson.core.resources.CoordinatedResult
import com.solson.core.resources.ResourceBudgetManager
import com.solson.core.resources.TaskRequirement
import com.solson.core.resources.WorkloadCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Single non-UI owner for local multimodal Vision Engine lifecycle, GGUF + mmproj
 * weight import, RAM-aware compatibility evaluation, sequential execution via
 * [WorkloadCoordinator] (unloads LLM / ImageGen first!), bounded video frame sampling,
 * and separate honest local OCR probing.
 */
class SharedVisionService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val resourceBudgetManager: ResourceBudgetManager,
    private val workloadCoordinator: WorkloadCoordinator,
    private val isLlmLoaded: () -> Boolean,
    private val unloadLlm: suspend () -> Boolean,
    private val unloadImageGen: suspend () -> Unit,
    private val attachmentService: SharedAttachmentService,
    private val attachmentRepository: AttachmentRepository,
    private val ocrService: LocalOcrService = LocalOcrService(context),
    private val engine: LocalVisionEngine = NativeVisionEngine(),
    private val isOfflineOnly: () -> Boolean = { false }
) : ExperienceVisionPort {

    private val visionModelsDir: File by lazy {
        File(context.filesDir, "vision_models").apply { mkdirs() }
    }

    private val attachmentsBaseDir: File by lazy {
        File(context.filesDir, "chat_attachments")
    }

    private val _state = MutableStateFlow(VisionState())
    override val state: StateFlow<VisionState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private val analysisCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val importInProgress = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        refreshStatus()
    }

    override fun refreshStatus() {
        scope.launch(Dispatchers.IO) {
            if (!importInProgress.get()) {
                visionModelsDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }?.forEach { stale ->
                    runCatching { stale.delete() }
                }
            }
            val (backend, detail) = engine.probeBackend()
            val ocrCap = ocrService.probeCapability()
            val snap = resourceBudgetManager.captureSnapshot("vision_probe")
            val budget = resourceBudgetManager.calculateBudget(snap)

            val installed = LocalVisionCatalog.SPECS.map { spec ->
                val mFile = File(visionModelsDir, spec.modelFileName)
                val pFile = File(visionModelsDir, spec.projectorFileName)
                val mOk = mFile.exists() && mFile.isFile && mFile.length() > 0L
                val pOk = pFile.exists() && pFile.isFile && pFile.length() > 0L
                VisionInstalledModel(
                    spec = spec,
                    isModelInstalled = mOk,
                    isProjectorInstalled = pOk,
                    modelFilePath = if (mOk) mFile.canonicalPath else null,
                    projectorFilePath = if (pOk) pFile.canonicalPath else null,
                    modelSizeBytes = if (mOk) mFile.length() else 0L,
                    projectorSizeBytes = if (pOk) pFile.length() else 0L
                )
            }

            val activeId = _state.value.activeModelId
            val activeEntry = installed.firstOrNull { it.spec.id == activeId } ?: installed.first()
            val eval = VisionCompatibilityEvaluator.evaluate(
                backend = backend,
                spec = activeEntry.spec,
                isModelInstalled = activeEntry.isModelInstalled,
                isProjectorInstalled = activeEntry.isProjectorInstalled,
                totalRamMb = budget.totalMemMb,
                taskCeilingMb = budget.taskCeilingMb
            )

            _state.update { cur ->
                cur.copy(
                    backend = backend,
                    backendDetail = detail,
                    models = installed,
                    activeModelId = activeEntry.spec.id,
                    compatibility = eval.compatibility,
                    compatibilityReason = eval.reason,
                    maxSafeFrames = eval.maxSafeFrames,
                    maxSafeEdgePx = eval.maxSafeEdgePx,
                    deviceTier = budget.deviceTier,
                    ocrCapability = ocrCap
                )
            }
        }
    }

    override fun selectModel(modelId: VisionModelId) {
        if (_state.value.isBusy) return
        _state.update { it.copy(activeModelId = modelId, lastError = null) }
        refreshStatus()
    }

    override fun importModelFile(modelId: VisionModelId, slot: VisionImportSlot, uriString: String) {
        val spec = LocalVisionCatalog.byId(modelId)
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        if (uri.scheme != "content") {
            setImportError(modelId, "Only content:// document URIs can be imported safely.")
            return
        }
        if (activeJob?.isActive == true || !importInProgress.compareAndSet(false, true)) {
            setImportError(modelId, "Wait for the current vision task or import to finish.")
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val targetName = if (slot == VisionImportSlot.MODEL_WEIGHTS) {
                    spec.modelFileName
                } else {
                    spec.projectorFileName
                }
                val expectedBytes = if (slot == VisionImportSlot.MODEL_WEIGHTS) {
                    spec.expectedModelSizeBytes
                } else {
                    spec.expectedProjectorSizeBytes
                }
                val avail = runCatching { StatFs(visionModelsDir.absolutePath).availableBytes }.getOrDefault(0L)
                val required = expectedBytes + 64L * 1024L * 1024L
                if (avail <= 0L || avail < required) {
                    setImportError(
                        modelId,
                        if (avail <= 0L) {
                            "Unable to verify free storage for $targetName."
                        } else {
                            "Insufficient storage for $targetName (need ~${(expectedBytes / (1024 * 1024)) + 64} MB free)."
                        }
                    )
                    return@launch
                }

                val dest = File(visionModelsDir, targetName)
                val tmp = File(visionModelsDir, "$targetName.tmp")
                ensureConfined(dest)
                ensureConfined(tmp)

            runCatching {
                val maxAllowedBytes = (expectedBytes * 3L / 2L)
                    .coerceAtLeast(expectedBytes + 128L * 1024L * 1024L)
                var totalRead = 0L
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open selected GGUF file.")
                input.use { stream ->
                    FileOutputStream(tmp).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = stream.read(buf)
                            if (r <= 0) break
                            totalRead += r
                            if (totalRead > maxAllowedBytes) {
                                error("Selected file exceeds expected size limit (${maxAllowedBytes / (1024 * 1024)} MB).")
                            }
                            fos.write(buf, 0, r)
                        }
                        fos.flush()
                    }
                }
                if (tmp.length() < 4L || !hasGgufMagic(tmp)) {
                    tmp.delete()
                    error("Selected file is not a valid GGUF binary (missing GGUF magic header).")
                }
                if (dest.exists()) dest.delete()
                check(tmp.renameTo(dest)) { "Failed finalizing imported vision GGUF file." }
                refreshStatus()
            }.onFailure { err ->
                if (tmp.exists()) tmp.delete()
                setImportError(modelId, err.message ?: "Vision file import failed.")
            }
            } finally {
                importInProgress.set(false)
            }
        }
    }

    override fun deleteModelFiles(modelId: VisionModelId) {
        if (activeJob?.isActive == true || !importInProgress.compareAndSet(false, true)) {
            setImportError(modelId, "Cannot delete vision files while busy.")
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val spec = LocalVisionCatalog.byId(modelId)
                val mFile = File(visionModelsDir, spec.modelFileName)
                val pFile = File(visionModelsDir, spec.projectorFileName)
                ensureConfined(mFile)
                ensureConfined(pFile)
                if (mFile.exists()) mFile.delete()
                if (pFile.exists()) pFile.delete()
                engine.unload()
                refreshStatus()
            } finally {
                importInProgress.set(false)
            }
        }
    }

    override fun analyzeAttachments(prompt: String, attachmentIds: List<String>, languageTag: String) {
        if (activeJob?.isActive == true || importInProgress.get()) return
        val cleaned = prompt.trim().ifEmpty { "Describe what you see clearly and concisely." }
        if (attachmentIds.isEmpty()) {
            _state.update { it.copy(lastError = "Attach an image or video first.") }
            return
        }

        val current = _state.value
        val activeEntry = current.activeModel ?: return
        if (current.compatibility != VisionCompatibility.READY ||
            activeEntry.modelFilePath.isNullOrBlank() ||
            activeEntry.projectorFilePath.isNullOrBlank()
        ) {
            _state.update { it.copy(lastError = current.compatibilityReason) }
            return
        }

        activeJob = scope.launch {
            _state.update {
                it.copy(
                    phase = VisionPhase.CHECKING_MEMORY,
                    lastError = null,
                    lastResult = null
                )
            }
            try {
                val res = executeAnalysisSync(
                    activeEntry = activeEntry,
                    prompt = cleaned,
                    attachmentIds = attachmentIds,
                    maxSafeFrames = current.maxSafeFrames.coerceIn(1, 4),
                    maxSafeEdgePx = current.maxSafeEdgePx.coerceIn(256, 448)
                )
                _state.update {
                    it.copy(
                        phase = VisionPhase.IDLE,
                        lastResult = res,
                        lastError = if (res.success || res.wasCancelled) null else res.error
                    )
                }
            } catch (_: CancellationException) {
                engine.cancel()
                _state.update { it.copy(phase = VisionPhase.IDLE) }
            } catch (err: Throwable) {
                _state.update {
                    it.copy(
                        phase = VisionPhase.IDLE,
                        lastError = err.message ?: "Vision analysis failed."
                    )
                }
            } finally {
                activeJob = null
            }
        }
    }

    /**
     * Callable directly by [ChatCoordinator] to ground visual questions and follow-up turns
     * about previously attached images/videos using real on-device multimodal inference.
     */
    suspend fun analyzeForChat(
        prompt: String,
        attachmentIds: List<String>
    ): VisionResult {
        if (importInProgress.get()) {
            return VisionResult(
                success = false,
                error = "Vision model files are currently being updated. Try again once finished."
            )
        }
        val current = _state.value
        val activeEntry = current.activeModel
        if (activeEntry == null ||
            current.compatibility != VisionCompatibility.READY ||
            activeEntry.modelFilePath.isNullOrBlank() ||
            activeEntry.projectorFilePath.isNullOrBlank()
        ) {
            return VisionResult(
                success = false,
                error = current.compatibilityReason.ifBlank {
                    "No compatible multimodal Vision model + mmproj projector is ready."
                }
            )
        }
        return executeAnalysisSync(
            activeEntry = activeEntry,
            prompt = prompt,
            attachmentIds = attachmentIds,
            maxSafeFrames = current.maxSafeFrames.coerceIn(1, 4),
            maxSafeEdgePx = current.maxSafeEdgePx.coerceIn(256, 448)
        )
    }

    private suspend fun executeAnalysisSync(
        activeEntry: VisionInstalledModel,
        prompt: String,
        attachmentIds: List<String>,
        maxSafeFrames: Int,
        maxSafeEdgePx: Int
    ): VisionResult {
        val spec = activeEntry.spec
        val req = TaskRequirement(
            taskId = "vision_${spec.id.wireId}",
            requiredPeakMb = spec.requiredPeakRamMb,
            degradedPeakMb = spec.degradedPeakRamMb,
            requiresExclusiveEngine = true,
            label = spec.displayName
        )
        analysisCancelled.set(false)
        val coordinated = workloadCoordinator.runExclusive(
            kind = ActiveWorkloadKind.VISION_INFERENCE,
            requirement = req,
            isLlmLoaded = isLlmLoaded,
            unloadLlm = {
                _state.update { it.copy(phase = VisionPhase.UNLOADING_LLM) }
                unloadLlm()
            }
        ) { decision ->
            unloadImageGen()
            val edgePx = if (decision is BudgetDecision.AllowedDegraded) minOf(maxSafeEdgePx, 320) else maxSafeEdgePx
            val frameCap = if (decision is BudgetDecision.AllowedDegraded) minOf(maxSafeFrames, 2) else maxSafeFrames

            withContext(Dispatchers.IO) {
                _state.update { it.copy(phase = VisionPhase.SAMPLING_FRAMES) }
                val frames = mutableListOf<VisionFrameData>()
                for (attId in attachmentIds) {
                    if (analysisCancelled.get() || frames.size >= frameCap) break
                    val entity = attachmentService.resolveAttachmentEntity(attId)
                    val path = entity?.localPath ?: attachmentService.resolveLocalFile(attId) ?: continue
                    val file = File(path)
                    if (!isAttachmentConfined(file) || !file.exists()) continue
                    val isVideo = entity?.kind == AttachmentKind.VIDEO ||
                        path.endsWith(".mp4", ignoreCase = true) ||
                        path.endsWith(".webm", ignoreCase = true) ||
                        path.endsWith(".3gp", ignoreCase = true)
                    if (isVideo) {
                        val remaining = (frameCap - frames.size).coerceAtLeast(1)
                        frames += VideoFrameSampler.sampleVideoFramesAsRgb24(
                            file = file,
                            maxFrames = remaining,
                            maxEdgePx = edgePx,
                            isCancelled = { analysisCancelled.get() }
                        )
                    } else {
                        VideoFrameSampler.decodeImageAsRgb24(file, maxEdgePx = edgePx)?.let { frames += it }
                    }
                }
                if (analysisCancelled.get()) {
                    return@withContext VisionResult(
                        success = false,
                        wasCancelled = true,
                        error = "Vision analysis cancelled."
                    )
                }
                if (frames.isEmpty()) {
                    return@withContext VisionResult(
                        success = false,
                        error = "No readable image or video frames could be decoded."
                    )
                }

                val result = try {
                    engine.analyzeFrames(
                        modelPath = activeEntry.modelFilePath!!,
                        projectorPath = activeEntry.projectorFilePath!!,
                        prompt = prompt,
                        frames = frames,
                        maxTokens = 256,
                        nThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                        onPhase = { p -> _state.update { it.copy(phase = p) } }
                    )
                } finally {
                    // Release vision model + mmproj weights immediately on 4 GB devices on exit/error/cancel.
                    engine.unload()
                }

                // Store concise summary on first attachment for follow-up text context without leaking images
                if (result.success && result.answerText.isNotBlank()) {
                    val summary = result.answerText.take(600)
                    attachmentIds.firstOrNull()?.let { firstId ->
                        runCatching { attachmentRepository.updateVisualSummary(firstId, summary) }
                    }
                }
                result
            }
        }

        return when (coordinated) {
            is CoordinatedResult.Busy -> VisionResult(
                success = false,
                error = "Another heavy workload is active (${coordinated.currentWorkload}). Wait or stop it first."
            )
            is CoordinatedResult.BudgetRejected -> VisionResult(
                success = false,
                error = "Insufficient safe RAM (${coordinated.decision.calculation.taskCeilingMb} MB ceiling)."
            )
            is CoordinatedResult.Executed -> coordinated.value
        }
    }

    override fun extractOcrFromAttachment(attachmentId: String) {
        if (activeJob?.isActive == true) return
        analysisCancelled.set(false)
        activeJob = scope.launch(Dispatchers.IO) {
            _state.update { it.copy(phase = VisionPhase.CHECKING_MEMORY, lastError = null) }
            try {
                val path = attachmentService.resolveLocalFile(attachmentId)
                    ?: attachmentRepository.getById(attachmentId)?.localPath
                if (path.isNullOrBlank()) {
                    _state.update { it.copy(phase = VisionPhase.IDLE, lastError = "Attachment file not found.") }
                    return@launch
                }
                val attFile = File(path)
                if (!isAttachmentConfined(attFile) || !attFile.exists()) {
                    _state.update { it.copy(phase = VisionPhase.IDLE, lastError = "Attachment file rejected or missing.") }
                    return@launch
                }
                val ocrReq = TaskRequirement(
                    taskId = "offline_ocr_tesseract",
                    requiredPeakMb = 280L,
                    degradedPeakMb = 180L,
                    requiresExclusiveEngine = false,
                    label = "Offline OCR"
                )
                val coordinated = workloadCoordinator.runExclusive(
                    kind = ActiveWorkloadKind.OCR_EXTRACTION,
                    requirement = ocrReq,
                    isLlmLoaded = isLlmLoaded,
                    unloadLlm = {
                        _state.update { it.copy(phase = VisionPhase.UNLOADING_LLM) }
                        unloadLlm()
                    },
                    allowUnloadOnPressure = true
                ) {
                    _state.update { it.copy(phase = VisionPhase.ANALYZING) }
                    ocrService.extractText(attFile)
                }
                when (coordinated) {
                    is CoordinatedResult.Busy -> {
                        _state.update {
                            it.copy(
                                phase = VisionPhase.IDLE,
                                lastError = "Another heavy workload is active (${coordinated.currentWorkload}). Wait or cancel it first."
                            )
                        }
                    }
                    is CoordinatedResult.BudgetRejected -> {
                        _state.update {
                            it.copy(
                                phase = VisionPhase.IDLE,
                                lastError = "Insufficient safe RAM for OCR (${coordinated.decision.calculation.taskCeilingMb} MB ceiling)."
                            )
                        }
                    }
                    is CoordinatedResult.Executed -> {
                        val result = coordinated.value
                        if (result.success && result.extractedText.isNotBlank()) {
                            attachmentRepository.updateOcrText(attachmentId, result.extractedText)
                            _state.update {
                                it.copy(
                                    phase = VisionPhase.IDLE,
                                    lastResult = VisionResult(
                                        success = true,
                                        answerText = result.extractedText,
                                        analyzedFrames = 1
                                    )
                                )
                            }
                        } else {
                            _state.update {
                                it.copy(
                                    phase = VisionPhase.IDLE,
                                    lastError = result.error ?: "Offline OCR unavailable."
                                )
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                ocrService.cancel()
                _state.update { it.copy(phase = VisionPhase.IDLE) }
            } finally {
                activeJob = null
            }
        }
    }

    override fun downloadOcrLanguageData() {
        if (activeJob?.isActive == true) return
        activeJob = scope.launch(Dispatchers.IO) {
            _state.update { it.copy(phase = VisionPhase.LOADING_MODEL, lastError = null) }
            try {
                val res = ocrService.downloadLanguageData(offlineOnlyMode = isOfflineOnly())
                res.onSuccess { cap ->
                    _state.update { it.copy(phase = VisionPhase.IDLE, ocrCapability = cap, lastError = null) }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            phase = VisionPhase.IDLE,
                            ocrCapability = ocrService.probeCapability(),
                            lastError = err.message ?: "Failed downloading offline OCR language packs."
                        )
                    }
                }
            } finally {
                activeJob = null
            }
        }
    }

    override fun deleteOcrLanguageData() {
        scope.launch(Dispatchers.IO) {
            ocrService.cancel()
            val updated = ocrService.deleteLanguageData()
            _state.update { it.copy(ocrCapability = updated) }
        }
    }

    override fun cancelAnalysis() {
        analysisCancelled.set(true)
        ocrService.cancel()
        val job = activeJob
        if (job?.isActive == true) {
            _state.update { if (it.isBusy) it.copy(phase = VisionPhase.CANCELLING) else it }
            engine.cancel()
            job.cancel()
        } else {
            engine.cancel()
            _state.update { it.copy(phase = VisionPhase.IDLE) }
        }
    }

    override fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    override fun clearLastResult() {
        _state.update { it.copy(lastResult = null) }
    }

    fun unloadEngine() {
        engine.unload()
    }

    /** Cancels active Vision/OCR work, awaits termination, and releases native vision weights. */
    suspend fun cancelAndUnload() {
        analysisCancelled.set(true)
        ocrService.cancel()
        val job = activeJob
        engine.cancel()
        if (job?.isActive == true) {
            job.cancel()
            runCatching { job.join() }
        }
        withContext(Dispatchers.IO) {
            engine.unload()
        }
        _state.update { it.copy(phase = VisionPhase.IDLE) }
    }

    private fun setImportError(modelId: VisionModelId, message: String) {
        _state.update { cur ->
            cur.copy(
                models = cur.models.map {
                    if (it.spec.id == modelId) it.copy(importError = message) else it
                },
                lastError = message
            )
        }
    }

    private fun hasGgufMagic(file: File): Boolean = runCatching {
        file.inputStream().use { s ->
            val h = ByteArray(4)
            s.read(h) == 4 && h[0] == 'G'.code.toByte() && h[1] == 'G'.code.toByte() &&
                h[2] == 'U'.code.toByte() && h[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)

    private fun isAttachmentConfined(file: File): Boolean = runCatching {
        val baseCanonical = attachmentsBaseDir.canonicalPath + File.separator
        file.canonicalPath.startsWith(baseCanonical)
    }.getOrDefault(false)

    private fun ensureConfined(file: File) {
        val baseCanonical = visionModelsDir.canonicalPath + File.separator
        val targetCanonical = file.canonicalPath
        require(targetCanonical.startsWith(baseCanonical)) {
            "Rejected vision model path outside app-private directory"
        }
    }
}
