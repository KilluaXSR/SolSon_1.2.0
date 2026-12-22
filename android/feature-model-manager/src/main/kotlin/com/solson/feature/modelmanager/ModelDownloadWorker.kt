package com.solson.feature.modelmanager

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.solson.core.database.ModelRecordRepository
import com.solson.core.database.SolSonDatabase
import com.solson.core.localization.R
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.VerifiedModelCatalog
import com.solson.inference.api.LocalInferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

interface ModelDownloadDependenciesProvider {
    val inferenceEngine: LocalInferenceEngine
    val isOfflineOnlyMode: Boolean
        get() = false
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val wireId = inputData.getString(KEY_MODEL_WIRE_ID)
            ?: return@withContext Result.failure()
        val spec = VerifiedModelCatalog.byWireId(wireId)
        val pauseMode = inputData.getBoolean(KEY_PAUSE_FLAG, false)

        val db = SolSonDatabase.getInstance(applicationContext)
        val repo = ModelRecordRepository(db.modelRecordDao())
        val currentState = repo.getModelState(spec.id)

        val deps = applicationContext as? ModelDownloadDependenciesProvider
        if (deps?.isOfflineOnlyMode == true) {
            repo.saveModelState(
                currentState.copy(
                    status = ModelDownloadStatus.PAUSED,
                    errorReason = "Offline-only mode is active"
                )
            )
            return@withContext Result.failure()
        }

        val modelsDir = ModelStorageManager.modelsDirectory(applicationContext)
        val partFile = File(modelsDir, "${spec.fileName}.part")
        val finalFile = File(modelsDir, spec.fileName)

        // Check available device storage before starting download
        val availableBytes = runCatching { StatFs(modelsDir.absolutePath).availableBytes }.getOrDefault(0L)
        val alreadyOnDisk = if (partFile.exists()) partFile.length() else 0L
        val neededBytes = (spec.expectedSizeBytes - alreadyOnDisk).coerceAtLeast(0L) + SAFETY_BUFFER_BYTES
        if (availableBytes <= 0L || availableBytes < neededBytes) {
            repo.saveModelState(
                currentState.copy(
                    status = ModelDownloadStatus.FAILED,
                    errorReason = if (availableBytes <= 0L) {
                        "Unable to verify free storage space"
                    } else {
                        "Insufficient storage space (${availableBytes / (1024 * 1024)} MiB free)"
                    }
                )
            )
            return@withContext Result.failure()
        }

        ensureNotificationChannel()
        setForeground(createForegroundInfo(spec.displayName, 0))

        repo.saveModelState(
            currentState.copy(
                status = ModelDownloadStatus.DOWNLOADING,
                errorReason = null
            )
        )

        val downloader = ResumableModelDownloader()
        val outcome = downloader.download(
            url = spec.downloadUrl,
            partFile = partFile,
            finalFile = finalFile,
            expectedSha256 = spec.expectedSha256,
            expectedSizeBytes = spec.expectedSizeBytes,
            savedETag = currentState.eTag,
            shouldStop = { isStopped || ModelStorageManager.isPauseRequested(spec.id) || pauseMode },
            onProgress = { downloaded, total, eTag ->
                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                setForegroundAsync(createForegroundInfo(spec.displayName, pct))
                repo.saveModelStateSync(
                    ModelState(
                        spec = spec,
                        status = ModelDownloadStatus.DOWNLOADING,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        eTag = eTag
                    )
                )
            }
        )

        return@withContext when (outcome) {
            is DownloadOutcome.Completed -> {
                repo.saveModelState(
                    ModelState(
                        spec = spec,
                        status = ModelDownloadStatus.VERIFYING,
                        downloadedBytes = outcome.totalBytes,
                        totalBytes = outcome.totalBytes,
                        eTag = outcome.eTag,
                        verifiedSha256 = outcome.sha256Hex,
                        localFilePath = outcome.finalFile.absolutePath
                    )
                )

                val provider = applicationContext as? ModelDownloadDependenciesProvider
                val nativeValid = if (provider != null) {
                    provider.inferenceEngine.validateModelFile(outcome.finalFile.absolutePath).valid
                } else {
                    true
                }

                if (!nativeValid) {
                    outcome.finalFile.delete()
                    repo.saveModelState(
                        ModelState(
                            spec = spec,
                            status = ModelDownloadStatus.FAILED,
                            errorReason = "Native llama.cpp GGUF verification failed"
                        )
                    )
                    Result.failure()
                } else {
                    repo.saveModelState(
                        ModelState(
                            spec = spec,
                            status = ModelDownloadStatus.READY,
                            downloadedBytes = outcome.totalBytes,
                            totalBytes = outcome.totalBytes,
                            eTag = outcome.eTag,
                            verifiedSha256 = outcome.sha256Hex,
                            verifiedNativeGguf = true,
                            localFilePath = outcome.finalFile.absolutePath
                        )
                    )
                    Result.success()
                }
            }
            is DownloadOutcome.Paused -> {
                val cancelled = ModelStorageManager.isCancelRequested(spec.id)
                if (cancelled) {
                    partFile.delete()
                    repo.clearModelRecord(spec.id)
                } else {
                    repo.saveModelState(
                        ModelState(
                            spec = spec,
                            status = ModelDownloadStatus.PAUSED,
                            downloadedBytes = outcome.downloadedBytes,
                            totalBytes = outcome.totalBytes,
                            eTag = outcome.eTag
                        )
                    )
                }
                Result.success()
            }
            is DownloadOutcome.Failed -> {
                repo.saveModelState(
                    ModelState(
                        spec = spec,
                        status = ModelDownloadStatus.FAILED,
                        downloadedBytes = outcome.downloadedBytes,
                        totalBytes = spec.expectedSizeBytes,
                        eTag = outcome.eTag,
                        errorReason = outcome.message
                    )
                )
                Result.failure()
            }
        }
    }

    private fun ensureNotificationChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.models_title),
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
    }

    private fun createForegroundInfo(modelName: String, progressPct: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.app_name))
            .setContentText("$modelName ($progressPct%)")
            .setOngoing(true)
            .setProgress(100, progressPct, progressPct == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_MODEL_WIRE_ID = "model_wire_id"
        const val KEY_PAUSE_FLAG = "pause_flag"
        private const val CHANNEL_ID = "solson_model_downloads"
        private const val NOTIFICATION_ID = 4102
        private const val SAFETY_BUFFER_BYTES = 128L * 1024L * 1024L

        fun uniqueWorkName(modelId: ModelId): String = "solson_download_${modelId.wireId}"
    }
}
