package com.solson.feature.modelmanager

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.solson.core.database.ModelRecordRepository
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.VerifiedModelCatalog
import com.solson.inference.api.LocalInferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class ModelStorageManager(
    private val context: Context,
    private val modelRecordRepository: ModelRecordRepository,
    private val inferenceEngine: LocalInferenceEngine
) {
    private val workManager = WorkManager.getInstance(context)

    fun observeModels(): Flow<List<ModelState>> = modelRecordRepository.observeModelStates()

    suspend fun reconcileDiskState() = withContext(Dispatchers.IO) {
        val dir = modelsDirectory(context)
        for (spec in VerifiedModelCatalog.ALL) {
            val saved = modelRecordRepository.getModelState(spec.id)
            val finalFile = File(dir, spec.fileName)
            val partFile = File(dir, "${spec.fileName}.part")

            if (saved.status == ModelDownloadStatus.READY) {
                if (!finalFile.exists() || finalFile.length() == 0L) {
                    modelRecordRepository.clearModelRecord(spec.id)
                }
            } else if (finalFile.exists() && finalFile.length() > 0L && saved.status == ModelDownloadStatus.NOT_DOWNLOADED) {
                val validation = inferenceEngine.validateModelFile(finalFile.absolutePath)
                if (validation.valid) {
                    val sha = ResumableModelDownloader.computeSha256Hex(finalFile)
                    val checksumOk = spec.expectedSha256.isBlank() || sha.equals(spec.expectedSha256, ignoreCase = true)
                    if (checksumOk) {
                        modelRecordRepository.saveModelState(
                            ModelState(
                                spec = spec,
                                status = ModelDownloadStatus.READY,
                                downloadedBytes = finalFile.length(),
                                totalBytes = finalFile.length(),
                                verifiedSha256 = sha,
                                verifiedNativeGguf = true,
                                localFilePath = finalFile.absolutePath
                            )
                        )
                    } else {
                        modelRecordRepository.saveModelState(
                            ModelState(
                                spec = spec,
                                status = ModelDownloadStatus.FAILED,
                                downloadedBytes = finalFile.length(),
                                totalBytes = spec.expectedSizeBytes,
                                verifiedSha256 = sha,
                                verifiedNativeGguf = false,
                                errorReason = context.getString(
                                    com.solson.core.localization.R.string.models_import_sha_mismatch,
                                    spec.shortCode
                                )
                            )
                        )
                    }
                }
            } else if (saved.status == ModelDownloadStatus.DOWNLOADING || saved.status == ModelDownloadStatus.QUEUED) {
                if (partFile.exists() && partFile.length() > 0L) {
                    // Reconcile interrupted background transfer back to PAUSED so user can resume explicitly.
                    modelRecordRepository.saveModelState(
                        saved.copy(
                            status = ModelDownloadStatus.PAUSED,
                            downloadedBytes = partFile.length()
                        )
                    )
                } else {
                    modelRecordRepository.saveModelState(
                        saved.copy(
                            status = ModelDownloadStatus.NOT_DOWNLOADED,
                            downloadedBytes = 0L
                        )
                    )
                }
            }
        }
    }

    suspend fun startOrResumeDownload(modelId: ModelId) {
        pauseFlags[modelId] = false
        cancelFlags[modelId] = false
        val spec = VerifiedModelCatalog.byId(modelId)
        val current = modelRecordRepository.getModelState(modelId)
        val requiredBytes = spec.expectedSizeBytes + (128L * 1024L * 1024L)
        val partFile = File(modelsDirectory(context), "${spec.fileName}.part")
        val remainingBytes = (requiredBytes - if (partFile.exists()) partFile.length() else 0L).coerceAtLeast(64L * 1024L * 1024L)
        if (getAvailableStorageBytes() < remainingBytes) {
            modelRecordRepository.saveModelState(
                current.copy(
                    status = ModelDownloadStatus.FAILED,
                    errorReason = context.getString(com.solson.core.localization.R.string.models_import_low_storage)
                )
            )
            return
        }
        modelRecordRepository.saveModelState(
            current.copy(
                status = ModelDownloadStatus.QUEUED,
                errorReason = null
            )
        )

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_WIRE_ID to spec.id.wireId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        workManager.enqueueUniqueWork(
            ModelDownloadWorker.uniqueWorkName(modelId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun pauseDownload(modelId: ModelId) {
        pauseFlags[modelId] = true
        cancelFlags[modelId] = false
        workManager.cancelUniqueWork(ModelDownloadWorker.uniqueWorkName(modelId))
        val partFile = File(modelsDirectory(context), "${VerifiedModelCatalog.byId(modelId).fileName}.part")
        val current = modelRecordRepository.getModelState(modelId)
        modelRecordRepository.saveModelState(
            current.copy(
                status = ModelDownloadStatus.PAUSED,
                downloadedBytes = if (partFile.exists()) partFile.length() else current.downloadedBytes
            )
        )
    }

    suspend fun cancelDownload(modelId: ModelId) {
        cancelFlags[modelId] = true
        pauseFlags[modelId] = true
        workManager.cancelUniqueWork(ModelDownloadWorker.uniqueWorkName(modelId))
        withContext(Dispatchers.IO) {
            File(modelsDirectory(context), "${VerifiedModelCatalog.byId(modelId).fileName}.part").delete()
        }
        modelRecordRepository.clearModelRecord(modelId)
    }

    suspend fun deleteModel(modelId: ModelId) {
        if (inferenceEngine.engineState.value.activeModelId == modelId) {
            inferenceEngine.unloadModel()
        }
        workManager.cancelUniqueWork(ModelDownloadWorker.uniqueWorkName(modelId))
        withContext(Dispatchers.IO) {
            val spec = VerifiedModelCatalog.byId(modelId)
            File(modelsDirectory(context), spec.fileName).delete()
            File(modelsDirectory(context), "${spec.fileName}.part").delete()
        }
        modelRecordRepository.clearModelRecord(modelId)
    }

    suspend fun importLocalGguf(modelId: ModelId, uri: Uri): ModelState = withContext(Dispatchers.IO) {
        val spec = VerifiedModelCatalog.byId(modelId)
        val dir = modelsDirectory(context)
        val tempFile = File(dir, "${spec.fileName}.import.tmp")
        val finalFile = File(dir, spec.fileName)
        val baseCanonical = dir.canonicalPath + File.separator
        if (!tempFile.canonicalPath.startsWith(baseCanonical) || !finalFile.canonicalPath.startsWith(baseCanonical)) {
            val failed = ModelState(
                spec = spec,
                status = ModelDownloadStatus.FAILED,
                errorReason = "Rejected model path outside app-private directory"
            )
            modelRecordRepository.saveModelState(failed)
            return@withContext failed
        }

        if (getAvailableStorageBytes() < spec.expectedSizeBytes + (64L * 1024L * 1024L)) {
            val failed = ModelState(
                spec = spec,
                status = ModelDownloadStatus.FAILED,
                errorReason = context.getString(com.solson.core.localization.R.string.models_import_low_storage)
            )
            modelRecordRepository.saveModelState(failed)
            return@withContext failed
        }

        modelRecordRepository.saveModelState(
            ModelState(spec = spec, status = ModelDownloadStatus.VERIFYING)
        )

        val maxAllowedBytes = (spec.expectedSizeBytes * 3L / 2L)
            .coerceAtLeast(spec.expectedSizeBytes + 256L * 1024L * 1024L)
        return@withContext try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var totalCopied = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalCopied += read
                        if (totalCopied > maxAllowedBytes) {
                            error("Selected file exceeds expected GGUF size limit (${maxAllowedBytes / (1024 * 1024)} MB).")
                        }
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            } ?: error("Cannot open selected file")

            val validation = inferenceEngine.validateModelFile(tempFile.absolutePath)
            if (!validation.valid) {
                tempFile.delete()
                val failed = ModelState(
                    spec = spec,
                    status = ModelDownloadStatus.FAILED,
                    errorReason = validation.error ?: "Invalid GGUF file"
                )
                modelRecordRepository.saveModelState(failed)
                failed
            } else {
                val sha = ResumableModelDownloader.computeSha256Hex(tempFile)
                val checksumOk = spec.expectedSha256.isBlank() || sha.equals(spec.expectedSha256, ignoreCase = true)
                if (!checksumOk) {
                    tempFile.delete()
                    val failed = ModelState(
                        spec = spec,
                        status = ModelDownloadStatus.FAILED,
                        verifiedSha256 = sha,
                        verifiedNativeGguf = false,
                        errorReason = context.getString(
                            com.solson.core.localization.R.string.models_import_sha_mismatch,
                            spec.shortCode
                        )
                    )
                    modelRecordRepository.saveModelState(failed)
                    failed
                } else {
                    if (finalFile.exists()) finalFile.delete()
                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }
                    val ready = ModelState(
                        spec = spec,
                        status = ModelDownloadStatus.READY,
                        downloadedBytes = finalFile.length(),
                        totalBytes = finalFile.length(),
                        verifiedSha256 = sha,
                        verifiedNativeGguf = true,
                        localFilePath = finalFile.absolutePath
                    )
                    modelRecordRepository.saveModelState(ready)
                    ready
                }
            }
        } catch (t: Throwable) {
            tempFile.delete()
            val failed = ModelState(
                spec = spec,
                status = ModelDownloadStatus.FAILED,
                errorReason = t.message ?: "Import failed"
            )
            modelRecordRepository.saveModelState(failed)
            failed
        }
    }

    fun getAvailableStorageBytes(): Long {
        val dir = modelsDirectory(context)
        return StatFs(dir.absolutePath).availableBytes
    }

    fun getEstimatedFreeRamMb(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem / (1024L * 1024L)
    }

    companion object {
        private val pauseFlags = ConcurrentHashMap<ModelId, Boolean>()
        private val cancelFlags = ConcurrentHashMap<ModelId, Boolean>()

        fun isPauseRequested(modelId: ModelId): Boolean = pauseFlags[modelId] == true
        fun isCancelRequested(modelId: ModelId): Boolean = cancelFlags[modelId] == true

        fun modelsDirectory(context: Context): File =
            File(context.filesDir, "models").apply { mkdirs() }
    }
}
