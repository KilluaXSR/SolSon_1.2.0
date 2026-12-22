package com.solson.app

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.solson.core.experience.api.ExperienceImageGenPort
import com.solson.core.experience.api.ImageGenCompatibilityEvaluator
import com.solson.core.experience.api.ImageGenInstalledModel
import com.solson.core.experience.api.ImageGenModelId
import com.solson.core.experience.api.ImageGenOutput
import com.solson.core.experience.api.ImageGenPhase
import com.solson.core.experience.api.ImageGenRequest
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.ImageGenState
import com.solson.core.experience.api.LocalImageGenCatalog
import com.solson.core.experience.api.LocalImageGenEngine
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
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single non-UI owner for local-first AI Image Generation lifecycle, model imports,
 * hardware compatibility detection, sequential LLM unloading via [WorkloadCoordinator],
 * and canonical-path-confined output storage in `filesDir/generated_media/`.
 */
class SharedImageGenService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val resourceBudgetManager: ResourceBudgetManager,
    private val workloadCoordinator: WorkloadCoordinator,
    private val isLlmLoaded: () -> Boolean,
    private val unloadLlm: suspend () -> Boolean,
    private val sharedMediaService: SharedMediaService,
    private val engine: LocalImageGenEngine = NativeStableDiffusionEngine(context),
    private val unloadVision: suspend () -> Unit = {}
) : ExperienceImageGenPort {

    private val modelDir: File by lazy {
        File(context.filesDir, "image_models").apply { mkdirs() }
    }

    private val outputDir: File by lazy {
        File(context.filesDir, "generated_media").apply { mkdirs() }
    }

    private val _state = MutableStateFlow(ImageGenState())
    override val state: StateFlow<ImageGenState> = _state.asStateFlow()

    private var activeGenJob: Job? = null
    private val importInProgress = AtomicBoolean(false)

    init {
        refreshStatus()
    }

    override fun refreshStatus() {
        scope.launch(Dispatchers.IO) {
            if (!importInProgress.get()) {
                modelDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }?.forEach { stale ->
                    runCatching { stale.delete() }
                }
            }
            val (backend, detail) = engine.probeBackend()
            val snapshot = resourceBudgetManager.captureSnapshot("image_gen_probe")
            val budget = resourceBudgetManager.calculateBudget(snapshot)
            val installed = LocalImageGenCatalog.SPECS.map { spec ->
                val file = File(modelDir, "${spec.id.wireId}.${spec.fileExtension}")
                val exists = file.exists() && file.isFile && file.length() > 0L
                ImageGenInstalledModel(
                    spec = spec,
                    isInstalled = exists,
                    localFilePath = if (exists) file.canonicalPath else null,
                    fileSizeBytes = if (exists) file.length() else 0L
                )
            }
            val activeId = _state.value.activeModelId
            val activeEntry = installed.firstOrNull { it.spec.id == activeId } ?: installed.first()
            val eval = ImageGenCompatibilityEvaluator.evaluate(
                backend = backend,
                spec = activeEntry.spec,
                isModelInstalled = activeEntry.isInstalled,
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
                    maxSafeDimensionPx = eval.maxSafeDimensionPx,
                    deviceTier = budget.deviceTier,
                    llmWillUnloadBeforeRun = true
                )
            }
        }
    }

    override fun selectModel(modelId: ImageGenModelId) {
        if (_state.value.isBusy) return
        _state.update { it.copy(activeModelId = modelId, lastError = null) }
        refreshStatus()
    }

    override fun importLocalModel(modelId: ImageGenModelId, uriString: String) {
        val spec = LocalImageGenCatalog.byId(modelId)
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        if (uri.scheme != "content") {
            setModelImportError(modelId, "Only content:// document URIs can be imported safely.")
            return
        }
        if (activeGenJob?.isActive == true || !importInProgress.compareAndSet(false, true)) {
            setModelImportError(modelId, "Wait for the current image task or import to finish.")
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val availBytes = runCatching {
                    StatFs(modelDir.absolutePath).availableBytes
                }.getOrDefault(0L)
                val requiredBytes = spec.expectedSizeBytes + 64L * 1024L * 1024L
                if (availBytes <= 0L || availBytes < requiredBytes) {
                    setModelImportError(
                        modelId,
                        if (availBytes <= 0L) {
                            "Unable to verify free storage for ${spec.displayName}."
                        } else {
                            "Insufficient storage for ${spec.displayName} (need ~${requiredBytes / (1024 * 1024)} MB free)."
                        }
                    )
                    return@launch
                }

            val targetFile = File(modelDir, "${spec.id.wireId}.${spec.fileExtension}")
            val tempFile = File(modelDir, "${spec.id.wireId}.import.tmp")
            ensureConfined(modelDir, targetFile)
            ensureConfined(modelDir, tempFile)

            runCatching {
                val maxAllowedBytes = (spec.expectedSizeBytes * 3L / 2L)
                    .coerceAtLeast(spec.expectedSizeBytes + 256L * 1024L * 1024L)
                var totalRead = 0L
                val digest = MessageDigest.getInstance("SHA-256")
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Could not open selected model file.")
                input.use { stream ->
                    FileOutputStream(tempFile).use { fos ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            totalRead += read
                            if (totalRead > maxAllowedBytes) {
                                error("Selected model file exceeds maximum expected size (${maxAllowedBytes / (1024 * 1024)} MB).")
                            }
                            fos.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                        }
                        fos.flush()
                    }
                }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha = spec.expectedSha256
                if (!expectedSha.isNullOrBlank() && !sha.equals(expectedSha, ignoreCase = true)) {
                    tempFile.delete()
                    error("Model SHA-256 mismatch.")
                }
                if (tempFile.length() <= 0L) {
                    tempFile.delete()
                    error("Selected model file is empty.")
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                check(tempFile.renameTo(targetFile)) { "Failed to finalize imported model file." }
                refreshStatus()
            }.onFailure { err ->
                if (tempFile.exists()) tempFile.delete()
                setModelImportError(modelId, err.message ?: "Model import failed.")
            }
            } finally {
                importInProgress.set(false)
            }
        }
    }

    override fun deleteInstalledModel(modelId: ImageGenModelId) {
        if (activeGenJob?.isActive == true || !importInProgress.compareAndSet(false, true)) {
            setModelImportError(modelId, "Cannot delete model while busy.")
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val spec = LocalImageGenCatalog.byId(modelId)
                val file = File(modelDir, "${spec.id.wireId}.${spec.fileExtension}")
                ensureConfined(modelDir, file)
                if (file.exists()) {
                    file.delete()
                }
                engine.unload()
                refreshStatus()
            } finally {
                importInProgress.set(false)
            }
        }
    }

    override fun generate(request: ImageGenRequest) {
        if (activeGenJob?.isActive == true || importInProgress.get()) return
        val prompt = request.prompt.trim()
        if (prompt.isEmpty()) {
            _state.update { it.copy(lastError = "Enter a prompt before generating.") }
            return
        }

        val current = _state.value
        val modelEntry = current.models.firstOrNull { it.spec.id == request.modelId }
            ?: run {
                _state.update { it.copy(lastError = "Selected image model is unavailable.") }
                return
            }

        if (current.backend == ImageGenRuntimeBackend.NONE_LINKED) {
            _state.update { it.copy(lastError = current.backendDetail) }
            return
        }
        val modelPath = modelEntry.localFilePath
        if (!modelEntry.isInstalled || modelPath.isNullOrBlank()) {
            _state.update { it.copy(lastError = "Install or import ${modelEntry.spec.displayName} first.") }
            return
        }

        activeGenJob = scope.launch {
            _state.update {
                it.copy(
                    phase = ImageGenPhase.CHECKING_MEMORY,
                    currentStep = 0,
                    totalSteps = request.steps.coerceIn(1, 32),
                    progressFraction = 0f,
                    lastError = null,
                    lastGeneratedMediaId = null
                )
            }
            val outFile = File(outputDir, "gen_${UUID.randomUUID().toString().take(8)}.png")
            try {
                val spec = modelEntry.spec
                val req = TaskRequirement(
                    taskId = "img_gen_${spec.id.wireId}",
                    requiredPeakMb = spec.requiredPeakRamMb,
                    degradedPeakMb = spec.degradedPeakRamMb,
                    requiresExclusiveEngine = true,
                    label = spec.displayName
                )
                ensureConfined(outputDir, outFile)

                val coordinated = workloadCoordinator.runExclusive(
                    kind = ActiveWorkloadKind.IMAGE_GENERATION,
                    requirement = req,
                    isLlmLoaded = isLlmLoaded,
                    unloadLlm = {
                        _state.update { it.copy(phase = ImageGenPhase.UNLOADING_LLM) }
                        unloadLlm()
                    }
                ) { decision ->
                    unloadVision()
                    val maxDim = when (decision) {
                        is BudgetDecision.Allowed -> spec.defaultWidth
                        is BudgetDecision.AllowedDegraded -> minOf(spec.defaultWidth, 384)
                        is BudgetDecision.Rejected -> spec.defaultWidth
                    }
                    val safeReq = request.copy(
                        prompt = prompt,
                        width = request.width.coerceIn(256, maxDim),
                        height = request.height.coerceIn(256, maxDim),
                        steps = request.steps.coerceIn(1, 32)
                    )
                    withContext(Dispatchers.IO) {
                        try {
                            engine.generate(
                                request = safeReq,
                                modelFilePath = modelPath,
                                outputFilePath = outFile.canonicalPath
                            ) { phase, step, total ->
                                val frac = if (total > 0) (step.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                _state.update {
                                    it.copy(
                                        phase = phase,
                                        currentStep = step,
                                        totalSteps = total,
                                        progressFraction = frac
                                    )
                                }
                            }
                        } finally {
                            // Release native diffusion weights immediately on 4 GB devices on exit/error/cancel.
                            engine.unload()
                        }
                    }
                }

                when (coordinated) {
                    is CoordinatedResult.Busy -> {
                        _state.update {
                            it.copy(
                                phase = ImageGenPhase.IDLE,
                                lastError = "Another heavy workload is active (${coordinated.currentWorkload}). Wait or cancel it first."
                            )
                        }
                    }
                    is CoordinatedResult.BudgetRejected -> {
                        _state.update {
                            it.copy(
                                phase = ImageGenPhase.IDLE,
                                lastError = "Insufficient safe RAM (${coordinated.decision.calculation.taskCeilingMb} MB safe ceiling; reason=${coordinated.decision.reason})."
                            )
                        }
                    }
                    is CoordinatedResult.Executed -> {
                        val output = coordinated.value
                        if (output.success && !output.outputFilePath.isNullOrBlank()) {
                            val saved = File(output.outputFilePath)
                            ensureConfined(outputDir, saved)
                            val registered = sharedMediaService.registerGeneratedMedia(
                                file = saved,
                                label = saved.name
                            )
                            _state.update {
                                it.copy(
                                    phase = ImageGenPhase.IDLE,
                                    progressFraction = 1f,
                                    lastGeneratedMediaId = registered?.id,
                                    lastError = null
                                )
                            }
                        } else {
                            if (outFile.exists()) outFile.delete()
                            _state.update {
                                it.copy(
                                    phase = ImageGenPhase.IDLE,
                                    progressFraction = 0f,
                                    lastError = if (output.wasCancelled) null else (output.error ?: "Generation failed.")
                                )
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                engine.cancel()
                if (outFile.exists()) outFile.delete()
                _state.update {
                    it.copy(phase = ImageGenPhase.IDLE, progressFraction = 0f)
                }
            } catch (err: Throwable) {
                if (outFile.exists()) outFile.delete()
                _state.update {
                    it.copy(
                        phase = ImageGenPhase.IDLE,
                        progressFraction = 0f,
                        lastError = err.message ?: "Image generation failed."
                    )
                }
            } finally {
                activeGenJob = null
            }
        }
    }

    override fun cancelGeneration() {
        val job = activeGenJob
        if (job?.isActive == true) {
            _state.update { if (it.isBusy) it.copy(phase = ImageGenPhase.CANCELLING) else it }
            engine.cancel()
            job.cancel()
        } else {
            engine.cancel()
            _state.update { it.copy(phase = ImageGenPhase.IDLE, progressFraction = 0f) }
        }
    }

    /** Cancels any active generation, awaits job termination, and releases native diffusion weights. */
    suspend fun cancelAndUnload() {
        val job = activeGenJob
        engine.cancel()
        if (job?.isActive == true) {
            job.cancel()
            runCatching { job.join() }
        }
        withContext(Dispatchers.IO) {
            engine.unload()
        }
        _state.update { it.copy(phase = ImageGenPhase.IDLE, progressFraction = 0f) }
    }

    override fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    override fun clearLastGenerated() {
        _state.update { it.copy(lastGeneratedMediaId = null) }
    }

    private fun setModelImportError(modelId: ImageGenModelId, message: String) {
        _state.update { cur ->
            cur.copy(
                models = cur.models.map {
                    if (it.spec.id == modelId) it.copy(importError = message) else it
                },
                lastError = message
            )
        }
    }

    private fun ensureConfined(baseDir: File, file: File) {
        val baseCanonical = baseDir.canonicalPath + File.separator
        val targetCanonical = file.canonicalPath
        require(targetCanonical.startsWith(baseCanonical)) {
            "Rejected file path outside app-private directory"
        }
    }
}
