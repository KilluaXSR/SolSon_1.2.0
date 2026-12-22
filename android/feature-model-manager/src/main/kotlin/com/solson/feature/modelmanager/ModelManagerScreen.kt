package com.solson.feature.modelmanager

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.solson.core.experience.api.UnifiedLocalAsset
import com.solson.core.experience.api.VisionBackend
import com.solson.core.experience.api.VisionCompatibility
import com.solson.core.experience.api.VisionImportSlot
import com.solson.core.experience.api.VisionInstalledModel
import com.solson.core.experience.api.VisionModelId
import com.solson.core.experience.api.VisionState
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.ArabicSupportLevel
import com.solson.core.model.AssetHealthStatus
import com.solson.core.model.LocalAssetKind
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.ui.LocalSolSonPalette
import com.solson.core.ui.MetallicCard
import com.solson.core.ui.SolSonTopBar

@Composable
fun ModelManagerScreen(
    models: List<ModelState>,
    activeModelId: ModelId,
    availableStorageBytes: Long,
    estimatedFreeRamMb: Long,
    onBackClick: () -> Unit,
    onDownloadClick: (ModelId) -> Unit,
    onPauseClick: (ModelId) -> Unit,
    onCancelClick: (ModelId) -> Unit,
    onDeleteClick: (ModelId) -> Unit,
    onSelectActive: (ModelId) -> Unit,
    onImportLocalGguf: (ModelId, Uri) -> Unit,
    onReconcile: () -> Unit,
    visionState: VisionState? = null,
    onRefreshVision: () -> Unit = {},
    onSelectVisionModel: (VisionModelId) -> Unit = {},
    onImportVisionFile: (VisionModelId, VisionImportSlot, Uri) -> Unit = { _, _, _ -> },
    onDeleteVisionFiles: (VisionModelId) -> Unit = {},
    onDownloadOcrData: () -> Unit = {},
    onDeleteOcrData: () -> Unit = {},
    unifiedAssets: List<UnifiedLocalAsset> = emptyList()
) {
    val context = LocalContext.current
    val palette = LocalSolSonPalette.current
    var pendingImportSlot by remember { mutableStateOf<ModelId?>(null) }
    var pendingDownloadSlot by remember { mutableStateOf<ModelId?>(null) }
    var pendingVisionImport by remember { mutableStateOf<Pair<VisionModelId, VisionImportSlot>?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<ModelState?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        val slot = pendingDownloadSlot
        pendingDownloadSlot = null
        if (slot != null) {
            onDownloadClick(slot)
        }
    }

    val triggerDownload: (ModelId) -> Unit = { id ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadSlot = id
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onDownloadClick(id)
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = pendingImportSlot
        if (uri != null && slot != null) {
            onImportLocalGguf(slot, uri)
        }
        pendingImportSlot = null
    }

    val visionPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingVisionImport
        if (uri != null && target != null) {
            onImportVisionFile(target.first, target.second, uri)
        }
        pendingVisionImport = null
    }

    LaunchedEffect(Unit) {
        onReconcile()
        onRefreshVision()
    }

    Scaffold(
        containerColor = palette.backgroundCanvas,
        topBar = {
            SolSonTopBar(
                title = stringResource(R.string.models_title),
                isRootScreen = false,
                onMenuOrBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.models_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.models_ram_policy),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Text(
                            text = stringResource(R.string.models_import_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                R.string.models_free_storage,
                                LocaleController.formatBytes(availableStorageBytes)
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                        Text(
                            text = stringResource(R.string.models_free_ram, estimatedFreeRamMb.toString()),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                    }
                }
            }

            if (unifiedAssets.isNotEmpty()) {
                item {
                    MetallicCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.models_unified_header),
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.inkPrimary
                            )
                            LocalAssetKind.entries.forEach { kind ->
                                val bucket = unifiedAssets.filter { it.kind == kind }
                                if (bucket.isNotEmpty()) {
                                    val kindLabel = when (kind) {
                                        LocalAssetKind.CHAT_LLM -> stringResource(R.string.models_asset_chat)
                                        LocalAssetKind.VISION_LLM -> stringResource(R.string.models_asset_vision)
                                        LocalAssetKind.VISION_PROJECTOR -> stringResource(R.string.models_asset_projector)
                                        LocalAssetKind.OCR_MODEL -> stringResource(R.string.models_asset_ocr)
                                        LocalAssetKind.IMAGE_GEN -> stringResource(R.string.models_asset_imggen)
                                    }
                                    val readyCount = bucket.count { it.status == AssetHealthStatus.READY }
                                    val unavailableCount = bucket.count { it.status == AssetHealthStatus.UNSUPPORTED_ENGINE }
                                    val summary = if (unavailableCount == bucket.size) {
                                        stringResource(R.string.models_health_unavailable)
                                    } else {
                                        "$readyCount / ${bucket.size} ${stringResource(R.string.models_health_ready)}"
                                    }
                                    Text(
                                        text = "• $kindLabel: $summary",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.inkSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            items(models, key = { it.spec.id.wireId }) { state ->
                val isActive = state.spec.id == activeModelId
                ModelCard(
                    state = state,
                    isActive = isActive,
                    onDownloadClick = { triggerDownload(state.spec.id) },
                    onPauseClick = { onPauseClick(state.spec.id) },
                    onCancelClick = { onCancelClick(state.spec.id) },
                    onDeleteClick = { deleteConfirmTarget = state },
                    onSelectActive = { onSelectActive(state.spec.id) },
                    onImportClick = {
                        pendingImportSlot = state.spec.id
                        picker.launch(arrayOf("*/*"))
                    }
                )
            }

            if (visionState != null) {
                item {
                    MetallicCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.vision_section_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = stringResource(R.string.vision_section_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                            Text(
                                text = if (visionState.backend == VisionBackend.LLAMA_CPP_MTMD) {
                                    stringResource(R.string.vision_backend_linked)
                                } else {
                                    stringResource(R.string.vision_backend_missing)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (visionState.backend == VisionBackend.LLAMA_CPP_MTMD) {
                                    palette.successInk
                                } else {
                                    palette.warningInk
                                }
                            )
                            Text(
                                text = "${stringResource(R.string.vision_ocr_separate_title)}: " +
                                    if (visionState.ocrCapability.isAvailable) {
                                        visionState.ocrCapability.detail
                                    } else {
                                        visionState.ocrCapability.detail.ifBlank {
                                            stringResource(R.string.vision_ocr_unavailable)
                                        }
                                    },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.inkSecondary
                            )
                            if (visionState.ocrCapability.backend == com.solson.core.experience.api.OcrBackendKind.TESSERACT_OFFLINE) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!(visionState.ocrCapability.araInstalled && visionState.ocrCapability.engInstalled)) {
                                        OutlinedButton(
                                            enabled = !visionState.isBusy,
                                            onClick = onDownloadOcrData
                                        ) {
                                            Text(stringResource(R.string.vision_ocr_download_packs))
                                        }
                                    }
                                    if (visionState.ocrCapability.installedLanguages.isNotEmpty()) {
                                        OutlinedButton(
                                            enabled = !visionState.isBusy,
                                            onClick = onDeleteOcrData
                                        ) {
                                            Text(stringResource(R.string.vision_ocr_delete_packs))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                items(visionState.models, key = { "vision_${it.spec.id.wireId}" }) { item ->
                    VisionModelCard(
                        installed = item,
                        selected = item.spec.id == visionState.activeModelId,
                        compatibility = if (item.spec.id == visionState.activeModelId) visionState.compatibility else null,
                        compatibilityReason = if (item.spec.id == visionState.activeModelId) visionState.compatibilityReason else "",
                        onSelect = { onSelectVisionModel(item.spec.id) },
                        onImportModel = {
                            pendingVisionImport = item.spec.id to VisionImportSlot.MODEL_WEIGHTS
                            visionPicker.launch(arrayOf("*/*"))
                        },
                        onImportProjector = {
                            pendingVisionImport = item.spec.id to VisionImportSlot.PROJECTOR_MMPROJ
                            visionPicker.launch(arrayOf("*/*"))
                        },
                        onDelete = { onDeleteVisionFiles(item.spec.id) }
                    )
                }
            }
        }
    }

    deleteConfirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            title = { Text(stringResource(R.string.models_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.models_delete_confirm_body,
                        target.spec.displayName,
                        LocaleController.formatBytes(target.spec.expectedSizeBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteClick(target.spec.id)
                        deleteConfirmTarget = null
                    }
                ) {
                    Text(stringResource(R.string.models_btn_delete), color = palette.dangerInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTarget = null }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
        )
    }
}

@Composable
private fun VisionModelCard(
    installed: VisionInstalledModel,
    selected: Boolean,
    compatibility: VisionCompatibility?,
    compatibilityReason: String,
    onSelect: () -> Unit,
    onImportModel: () -> Unit,
    onImportProjector: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    MetallicCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = installed.spec.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary
                )
                Text(
                    text = stringResource(
                        if (installed.isComplete) R.string.models_status_ready else R.string.imggen_not_installed
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (installed.isComplete) palette.successInk else palette.inkSecondary
                )
            }
            Text(
                text = "${installed.spec.familyLabel} • ${installed.spec.licenseName}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary
            )
            Text(
                text = stringResource(
                    if (installed.isModelInstalled) R.string.vision_model_ready else R.string.vision_model_missing
                ) + " • " + stringResource(
                    if (installed.isProjectorInstalled) R.string.vision_mmproj_ready else R.string.vision_mmproj_missing
                ),
                style = MaterialTheme.typography.labelMedium,
                color = if (installed.isComplete) palette.successInk else palette.warningInk
            )
            if (compatibility != null && compatibilityReason.isNotBlank()) {
                Text(
                    text = compatibilityReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (compatibility) {
                        VisionCompatibility.READY -> palette.successInk
                        VisionCompatibility.INSUFFICIENT_RAM_TIER,
                        VisionCompatibility.TEXT_ONLY_MODEL_UNSUPPORTED -> palette.dangerInk
                        else -> palette.warningInk
                    }
                )
            }
            if (!installed.importError.isNullOrBlank()) {
                Text(
                    text = installed.importError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.dangerInk
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!selected) {
                    OutlinedButton(onClick = onSelect) {
                        Text(stringResource(R.string.models_btn_activate))
                    }
                }
                OutlinedButton(onClick = onImportModel) {
                    Text(stringResource(R.string.vision_import_model))
                }
                OutlinedButton(onClick = onImportProjector) {
                    Text(stringResource(R.string.vision_import_mmproj))
                }
            }
            if (installed.isModelInstalled || installed.isProjectorInstalled) {
                OutlinedButton(onClick = onDelete) {
                    Text(stringResource(R.string.vision_delete_files), color = palette.dangerInk)
                }
            }
        }
    }
}

@Composable
private fun ModelCard(
    state: ModelState,
    isActive: Boolean,
    onDownloadClick: () -> Unit,
    onPauseClick: () -> Unit,
    onCancelClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onSelectActive: () -> Unit,
    onImportClick: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    val statusText = when (state.status) {
        ModelDownloadStatus.NOT_DOWNLOADED -> stringResource(R.string.models_status_not_downloaded)
        ModelDownloadStatus.QUEUED -> stringResource(R.string.models_status_queued)
        ModelDownloadStatus.DOWNLOADING -> stringResource(R.string.models_status_downloading)
        ModelDownloadStatus.PAUSED -> stringResource(R.string.models_status_paused)
        ModelDownloadStatus.VERIFYING -> stringResource(R.string.models_status_verifying)
        ModelDownloadStatus.READY -> stringResource(R.string.models_status_ready)
        ModelDownloadStatus.FAILED -> stringResource(R.string.models_status_failed)
    }

    MetallicCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${state.spec.shortCode} • ${state.spec.displayName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = when (state.status) {
                        ModelDownloadStatus.READY -> palette.successInk
                        ModelDownloadStatus.FAILED -> palette.dangerInk
                        ModelDownloadStatus.DOWNLOADING -> palette.chromeHighlight
                        else -> palette.inkSecondary
                    }
                )
            }

            Text(
                text = stringResource(
                    R.string.models_quant_label,
                    state.spec.quantization,
                    state.spec.parameterLabel
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary
            )

            Text(
                text = "${stringResource(R.string.models_file_label, state.spec.fileName)} • ${
                    stringResource(
                        R.string.models_size_label,
                        LocaleController.formatBytes(state.spec.expectedSizeBytes)
                    )
                }",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary
            )

            val arabicLabel = when (state.spec.arabicSupport) {
                ArabicSupportLevel.STRONG -> stringResource(R.string.models_arabic_strong)
                ArabicSupportLevel.GOOD -> stringResource(R.string.models_arabic_good)
                ArabicSupportLevel.BASIC -> stringResource(R.string.models_arabic_basic)
            }
            Text(
                text = "${stringResource(R.string.models_license_label, state.spec.licenseName)} • ${
                    stringResource(R.string.models_arabic_support_label, arabicLabel)
                }",
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary
            )
            if (!state.spec.commercialUsePermitted) {
                Text(
                    text = stringResource(R.string.models_noncommercial_warning),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.warningInk
                )
            }
            if (state.spec.requiresHighRam) {
                Text(
                    text = stringResource(R.string.models_high_ram_warning),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.warningInk
                )
            }

            val shaDisplay = when {
                state.spec.sha256Pinned && state.spec.expectedSha256.isNotBlank() ->
                    stringResource(R.string.models_sha_label, state.spec.expectedSha256.take(16) + "...")
                !state.verifiedSha256.isNullOrBlank() ->
                    stringResource(R.string.models_sha_recorded_label, state.verifiedSha256!!.take(16) + "...")
                else -> stringResource(R.string.models_sha_unpinned_label)
            }
            Text(
                text = shaDisplay,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = if (state.spec.sha256Pinned) palette.inkSecondary else palette.warningInk
            )

            if (state.status == ModelDownloadStatus.DOWNLOADING ||
                state.status == ModelDownloadStatus.PAUSED ||
                state.status == ModelDownloadStatus.VERIFYING
            ) {
                LinearProgressIndicator(
                    progress = { state.progressFraction },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "${LocaleController.formatBytes(state.downloadedBytes)} / ${
                        LocaleController.formatBytes(state.totalBytes)
                    } (${(state.progressFraction * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.inkSecondary
                )
            }

            if (!state.errorReason.isNullOrBlank()) {
                Text(
                    text = state.errorReason!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.dangerInk
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (state.status) {
                    ModelDownloadStatus.NOT_DOWNLOADED -> {
                        Button(
                            onClick = onDownloadClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentSilver,
                                contentColor = palette.backgroundCanvas
                            )
                        ) {
                            Text(stringResource(R.string.models_btn_download))
                        }
                        OutlinedButton(onClick = onImportClick) {
                            Text(stringResource(R.string.models_btn_import_local))
                        }
                    }
                    ModelDownloadStatus.QUEUED,
                    ModelDownloadStatus.DOWNLOADING -> {
                        OutlinedButton(onClick = onPauseClick) {
                            Text(stringResource(R.string.models_btn_pause))
                        }
                        OutlinedButton(onClick = onCancelClick) {
                            Text(stringResource(R.string.models_btn_cancel))
                        }
                    }
                    ModelDownloadStatus.PAUSED -> {
                        Button(onClick = onDownloadClick) {
                            Text(stringResource(R.string.models_btn_resume))
                        }
                        OutlinedButton(onClick = onCancelClick) {
                            Text(stringResource(R.string.models_btn_cancel))
                        }
                    }
                    ModelDownloadStatus.FAILED -> {
                        Button(onClick = onDownloadClick) {
                            Text(stringResource(R.string.models_btn_retry))
                        }
                        OutlinedButton(onClick = onImportClick) {
                            Text(stringResource(R.string.models_btn_import_local))
                        }
                    }
                    ModelDownloadStatus.VERIFYING -> {
                        Text(
                            text = stringResource(R.string.models_status_verifying),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                    }
                    ModelDownloadStatus.READY -> {
                        if (isActive) {
                            Button(
                                onClick = {},
                                enabled = false
                            ) {
                                Text(stringResource(R.string.models_btn_active))
                            }
                        } else {
                            Button(onClick = onSelectActive) {
                                Text(stringResource(R.string.models_btn_activate))
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        OutlinedButton(onClick = onDeleteClick) {
                            Text(stringResource(R.string.models_btn_delete), color = palette.dangerInk)
                        }
                    }
                }
            }
        }
    }
}
