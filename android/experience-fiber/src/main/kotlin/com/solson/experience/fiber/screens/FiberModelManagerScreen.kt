package com.solson.experience.fiber.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.solson.core.experience.api.ExperienceDataControlPort
import com.solson.core.experience.api.ExperienceImageGenPort
import com.solson.core.experience.api.ExperienceModelPort
import com.solson.core.experience.api.ExperienceSettingsPort
import com.solson.core.experience.api.ExperienceVisionPort
import com.solson.core.experience.api.ImageGenCompatibility
import com.solson.core.experience.api.ImageGenInstalledModel
import com.solson.core.experience.api.ImageGenModelId
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.VisionBackend
import com.solson.core.experience.api.VisionCompatibility
import com.solson.core.experience.api.VisionImportSlot
import com.solson.core.experience.api.VisionInstalledModel
import com.solson.core.experience.api.VisionModelId
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.ArabicSupportLevel
import com.solson.core.model.AssetHealthStatus
import com.solson.core.model.LocalAssetKind
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.experience.fiber.icons.FiberOpticIcons
import com.solson.experience.fiber.primitives.FiberAnchorButton
import com.solson.experience.fiber.primitives.FiberDialog
import com.solson.experience.fiber.primitives.FiberGaugeBar
import com.solson.experience.fiber.primitives.FiberOrbIconButton
import com.solson.experience.fiber.primitives.FiberPhaseBeam
import com.solson.experience.fiber.primitives.FiberSecondaryButton
import com.solson.experience.fiber.primitives.fiberPlate
import com.solson.experience.fiber.primitives.fiberRecessedWell
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberTypography
import kotlinx.coroutines.delay

@Composable
fun FiberModelManagerScreen(
    modelPort: ExperienceModelPort,
    imageGenPort: ExperienceImageGenPort,
    visionPort: ExperienceVisionPort,
    settingsPort: ExperienceSettingsPort,
    dataControlPort: ExperienceDataControlPort? = null,
    onBack: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val models by modelPort.models.collectAsState()
    val imageGenState by imageGenPort.state.collectAsState()
    val visionState by visionPort.state.collectAsState()
    val settings by settingsPort.settings.collectAsState()
    val unifiedAssets = dataControlPort?.unifiedAssets?.collectAsState()?.value.orEmpty()
    val activeModelId = settings.inference.activeModelId

    val availableStorage = remember(models) { modelPort.availableStorageBytes() }
    val freeRamMb = remember(models) { modelPort.estimatedFreeRamMb() }

    var pendingImportSlot by remember { mutableStateOf<ModelId?>(null) }
    var pendingImageGenImportSlot by remember { mutableStateOf<ImageGenModelId?>(null) }
    var pendingVisionImport by remember { mutableStateOf<Pair<VisionModelId, VisionImportSlot>?>(null) }
    var pendingDownloadSlot by remember { mutableStateOf<ModelId?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<ModelState?>(null) }
    var deleteImageGenTarget by remember { mutableStateOf<ImageGenInstalledModel?>(null) }
    var deleteVisionTarget by remember { mutableStateOf<VisionInstalledModel?>(null) }
    var shaCopiedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(shaCopiedBanner) {
        if (shaCopiedBanner) {
            delay(1500)
            shaCopiedBanner = false
        }
    }

    LaunchedEffect(Unit) {
        modelPort.reconcileModels()
        imageGenPort.refreshStatus()
        visionPort.refreshStatus()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        val slot = pendingDownloadSlot
        pendingDownloadSlot = null
        if (slot != null) {
            modelPort.downloadModel(slot)
        }
    }

    val triggerDownload: (ModelId) -> Unit = { id ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadSlot = id
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            modelPort.downloadModel(id)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = pendingImportSlot
        if (uri != null && slot != null) {
            modelPort.importLocalGguf(slot, uri.toString())
        }
        pendingImportSlot = null
    }

    val imageGenFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = pendingImageGenImportSlot
        if (uri != null && slot != null) {
            imageGenPort.importLocalModel(slot, uri.toString())
        }
        pendingImageGenImportSlot = null
    }

    val visionFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingVisionImport
        if (uri != null && target != null) {
            visionPort.importModelFile(target.first, target.second, uri.toString())
        }
        pendingVisionImport = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.m0Canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FiberOrbIconButton(
                icon = FiberOpticIcons.Back,
                contentDescription = stringResource(R.string.nav_back),
                onClick = onBack,
                size = 42.dp
            )
            Text(
                text = stringResource(R.string.models_title),
                style = typography.titlePage,
                color = palette.inkPrimary
            )
        }

        if (shaCopiedBanner) {
            Text(
                text = stringResource(R.string.models_sha_copied),
                style = typography.monoTelemetry,
                color = palette.statusReady,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .fiberPlate(cornerRadius = 10.dp, accentRim = palette.statusReady.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Dual storage & RAM threshold gauges
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.models_subtitle),
                        style = typography.bodyCompact,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.models_ram_policy),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )

                    val storageFraction = (availableStorage.toFloat() / (4L * 1024L * 1024L * 1024L)).coerceIn(0f, 1f)
                    val ramFraction = (freeRamMb.toFloat() / 2400f).coerceIn(0f, 1f)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fiberRecessedWell(cornerRadius = 10.dp)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.models_storage_header),
                                style = typography.captionMicro,
                                color = palette.inkTertiary
                            )
                            Text(
                                text = LocaleController.formatBytes(availableStorage),
                                style = typography.monoTelemetry,
                                color = palette.inkPrimary
                            )
                            FiberGaugeBar(
                                fraction = storageFraction,
                                accent = if (storageFraction > 0.25f) palette.statusReady else palette.statusWarn
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fiberRecessedWell(cornerRadius = 10.dp)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.models_ram_header),
                                style = typography.captionMicro,
                                color = palette.inkTertiary
                            )
                            Text(
                                text = "$freeRamMb MB",
                                style = typography.monoTelemetry,
                                color = palette.inkPrimary
                            )
                            FiberGaugeBar(
                                fraction = ramFraction,
                                accent = if (freeRamMb >= 1000L) palette.dispersionCyan else palette.statusWarn
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.models_import_hint),
                        style = typography.captionMicro,
                        color = palette.inkTertiary
                    )
                }
            }

            if (unifiedAssets.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fiberPlate(cornerRadius = 16.dp)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.models_unified_header),
                            style = typography.labelControl,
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
                                    "$readyCount/${bucket.size} ${stringResource(R.string.models_health_ready)}"
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = kindLabel,
                                        style = typography.captionMicro,
                                        color = palette.inkSecondary
                                    )
                                    Text(
                                        text = summary,
                                        style = typography.monoTelemetry,
                                        color = if (readyCount > 0) palette.statusReady else palette.inkTertiary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            items(models, key = { it.spec.id.wireId }) { state ->
                FiberModelCard(
                    state = state,
                    isActive = state.spec.id == activeModelId,
                    onCopySha = {
                        val shaToCopy = state.verifiedSha256?.takeIf { it.isNotBlank() } ?: state.spec.expectedSha256
                        if (shaToCopy.isNotBlank()) {
                            clipboard.setText(AnnotatedString(shaToCopy))
                            shaCopiedBanner = true
                        }
                    },
                    onDownloadClick = { triggerDownload(state.spec.id) },
                    onPauseClick = { modelPort.pauseDownload(state.spec.id) },
                    onCancelClick = { modelPort.cancelDownload(state.spec.id) },
                    onDeleteRequest = { deleteConfirmTarget = state },
                    onSelectActive = { modelPort.selectActiveModel(state.spec.id) },
                    onImportClick = {
                        pendingImportSlot = state.spec.id
                        filePicker.launch(arrayOf("*/*"))
                    }
                )
            }

            item {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.35f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.imggen_section_models),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.imggen_models_note),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Text(
                        text = when (imageGenState.backend) {
                            ImageGenRuntimeBackend.NONE_LINKED -> stringResource(R.string.imggen_backend_missing)
                            ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP -> stringResource(R.string.imggen_backend_sd_ready)
                            else -> stringResource(R.string.imggen_backend_detected, imageGenState.backend.name)
                        },
                        style = typography.monoTelemetry,
                        color = if (imageGenState.backend == ImageGenRuntimeBackend.NONE_LINKED) palette.statusWarn else palette.statusReady
                    )
                }
            }

            items(imageGenState.models, key = { "imggen_${it.spec.id.wireId}" }) { item ->
                FiberImageGenModelCard(
                    installed = item,
                    selected = item.spec.id == imageGenState.activeModelId,
                    backend = imageGenState.backend,
                    compatibility = if (item.spec.id == imageGenState.activeModelId) imageGenState.compatibility else null,
                    maxSafeDimensionPx = imageGenState.maxSafeDimensionPx,
                    onSelect = { imageGenPort.selectModel(item.spec.id) },
                    onImport = {
                        pendingImageGenImportSlot = item.spec.id
                        imageGenFilePicker.launch(arrayOf("*/*"))
                    },
                    onDeleteRequest = { deleteImageGenTarget = item }
                )
            }

            item {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.35f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.vision_section_title),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.vision_section_note),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Text(
                        text = if (visionState.backend == VisionBackend.LLAMA_CPP_MTMD) {
                            stringResource(R.string.vision_backend_linked)
                        } else {
                            stringResource(R.string.vision_backend_missing)
                        },
                        style = typography.monoTelemetry,
                        color = if (visionState.backend == VisionBackend.LLAMA_CPP_MTMD) palette.statusReady else palette.statusWarn
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fiberRecessedWell(cornerRadius = 10.dp)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.vision_ocr_separate_title),
                            style = typography.captionMicro,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = if (visionState.ocrCapability.isAvailable) {
                                visionState.ocrCapability.detail
                            } else {
                                visionState.ocrCapability.detail.ifBlank {
                                    stringResource(R.string.vision_ocr_unavailable)
                                }
                            },
                            style = typography.captionMicro,
                            color = palette.inkTertiary
                        )
                        if (visionState.ocrCapability.backend == com.solson.core.experience.api.OcrBackendKind.TESSERACT_OFFLINE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!(visionState.ocrCapability.araInstalled && visionState.ocrCapability.engInstalled)) {
                                    FiberSecondaryButton(
                                        text = stringResource(R.string.vision_ocr_download_packs),
                                        enabled = !visionState.isBusy,
                                        onClick = { visionPort.downloadOcrLanguageData() }
                                    )
                                }
                                if (visionState.ocrCapability.installedLanguages.isNotEmpty()) {
                                    FiberSecondaryButton(
                                        text = stringResource(R.string.vision_ocr_delete_packs),
                                        enabled = !visionState.isBusy,
                                        onClick = { visionPort.deleteOcrLanguageData() }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            items(visionState.models, key = { "vision_${it.spec.id.wireId}" }) { item ->
                FiberVisionModelCard(
                    installed = item,
                    selected = item.spec.id == visionState.activeModelId,
                    compatibility = if (item.spec.id == visionState.activeModelId) visionState.compatibility else null,
                    compatibilityReason = if (item.spec.id == visionState.activeModelId) visionState.compatibilityReason else "",
                    onSelect = { visionPort.selectModel(item.spec.id) },
                    onImportModel = {
                        pendingVisionImport = item.spec.id to VisionImportSlot.MODEL_WEIGHTS
                        visionFilePicker.launch(arrayOf("*/*"))
                    },
                    onImportProjector = {
                        pendingVisionImport = item.spec.id to VisionImportSlot.PROJECTOR_MMPROJ
                        visionFilePicker.launch(arrayOf("*/*"))
                    },
                    onDeleteRequest = { deleteVisionTarget = item }
                )
            }

            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }

    deleteConfirmTarget?.let { target ->
        FiberDialog(
            title = stringResource(R.string.models_delete_confirm_title),
            onDismiss = { deleteConfirmTarget = null },
            body = {
                Text(
                    text = stringResource(
                        R.string.models_delete_confirm_body,
                        target.spec.displayName,
                        LocaleController.formatBytes(target.spec.expectedSizeBytes)
                    ),
                    style = typography.bodyCompact,
                    color = palette.inkSecondary
                )
            },
            confirmText = stringResource(R.string.models_btn_delete),
            onConfirm = {
                modelPort.deleteModel(target.spec.id)
                deleteConfirmTarget = null
            },
            dismissText = stringResource(R.string.chat_cancel),
            destructive = true
        )
    }

    deleteImageGenTarget?.let { target ->
        FiberDialog(
            title = stringResource(R.string.imggen_delete_model),
            onDismiss = { deleteImageGenTarget = null },
            body = {
                Text(
                    text = stringResource(
                        R.string.models_delete_confirm_body,
                        target.spec.displayName,
                        LocaleController.formatBytes(target.fileSizeBytes.takeIf { it > 0L } ?: target.spec.expectedSizeBytes)
                    ),
                    style = typography.bodyCompact,
                    color = palette.inkSecondary
                )
            },
            confirmText = stringResource(R.string.imggen_delete_model),
            onConfirm = {
                imageGenPort.deleteInstalledModel(target.spec.id)
                deleteImageGenTarget = null
            },
            dismissText = stringResource(R.string.chat_cancel),
            destructive = true
        )
    }

    deleteVisionTarget?.let { target ->
        val combinedBytes = (target.modelSizeBytes + target.projectorSizeBytes)
            .takeIf { it > 0L }
            ?: (target.spec.expectedModelSizeBytes + target.spec.expectedProjectorSizeBytes)
        FiberDialog(
            title = stringResource(R.string.vision_delete_files),
            onDismiss = { deleteVisionTarget = null },
            body = {
                Text(
                    text = stringResource(
                        R.string.models_delete_confirm_body,
                        target.spec.displayName,
                        LocaleController.formatBytes(combinedBytes)
                    ),
                    style = typography.bodyCompact,
                    color = palette.inkSecondary
                )
            },
            confirmText = stringResource(R.string.vision_delete_files),
            onConfirm = {
                visionPort.deleteModelFiles(target.spec.id)
                deleteVisionTarget = null
            },
            dismissText = stringResource(R.string.chat_cancel),
            destructive = true
        )
    }
}

@Composable
private fun FiberVisionModelCard(
    installed: VisionInstalledModel,
    selected: Boolean,
    compatibility: VisionCompatibility?,
    compatibilityReason: String,
    onSelect: () -> Unit,
    onImportModel: () -> Unit,
    onImportProjector: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fiberPlate(
                cornerRadius = 16.dp,
                accentRim = if (selected) palette.dispersionCyan.copy(alpha = 0.55f) else null
            )
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = installed.spec.displayName,
                style = typography.titleSection,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(
                    if (installed.isComplete) R.string.models_status_ready else R.string.imggen_not_installed
                ),
                style = typography.captionMicro,
                color = if (installed.isComplete) palette.statusReady else palette.inkTertiary
            )
        }
        Text(
            text = "${installed.spec.familyLabel} · ${installed.spec.licenseName}",
            style = typography.bodyCompact,
            color = palette.inkSecondary
        )
        Text(
            text = stringResource(
                R.string.models_size_label,
                LocaleController.formatBytes(installed.spec.expectedModelSizeBytes + installed.spec.expectedProjectorSizeBytes)
            ) + " · " + stringResource(R.string.models_ram_rec_label, installed.spec.degradedPeakRamMb),
            style = typography.captionMicro,
            color = palette.inkTertiary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(
                    if (installed.isModelInstalled) R.string.vision_model_ready else R.string.vision_model_missing
                ),
                style = typography.monoTelemetry,
                color = if (installed.isModelInstalled) palette.statusReady else palette.statusWarn,
                modifier = Modifier
                    .fiberRecessedWell(cornerRadius = 8.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Text(
                text = stringResource(
                    if (installed.isProjectorInstalled) R.string.vision_mmproj_ready else R.string.vision_mmproj_missing
                ),
                style = typography.monoTelemetry,
                color = if (installed.isProjectorInstalled) palette.statusReady else palette.statusWarn,
                modifier = Modifier
                    .fiberRecessedWell(cornerRadius = 8.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        if (compatibility != null && compatibilityReason.isNotBlank()) {
            Text(
                text = compatibilityReason,
                style = typography.captionMicro,
                color = when (compatibility) {
                    VisionCompatibility.READY -> palette.statusReady
                    VisionCompatibility.INSUFFICIENT_RAM_TIER,
                    VisionCompatibility.TEXT_ONLY_MODEL_UNSUPPORTED -> palette.statusDanger
                    else -> palette.statusWarn
                }
            )
        }
        if (!installed.importError.isNullOrBlank()) {
            Text(
                text = installed.importError.orEmpty(),
                style = typography.captionMicro,
                color = palette.statusDanger
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FiberSecondaryButton(
                text = stringResource(R.string.vision_import_model),
                onClick = onImportModel
            )
            FiberSecondaryButton(
                text = stringResource(R.string.vision_import_mmproj),
                onClick = onImportProjector
            )
        }
        if (installed.isModelInstalled || installed.isProjectorInstalled) {
            FiberSecondaryButton(
                text = stringResource(R.string.vision_delete_files),
                tint = palette.statusDanger,
                leadingIcon = FiberOpticIcons.Delete,
                onClick = onDeleteRequest
            )
        }
    }
}

@Composable
private fun FiberImageGenModelCard(
    installed: ImageGenInstalledModel,
    selected: Boolean,
    backend: ImageGenRuntimeBackend,
    compatibility: ImageGenCompatibility?,
    maxSafeDimensionPx: Int,
    onSelect: () -> Unit,
    onImport: () -> Unit,
    onDeleteRequest: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fiberPlate(
                cornerRadius = 16.dp,
                accentRim = if (selected) palette.dispersionCyan.copy(alpha = 0.55f) else null
            )
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = installed.spec.displayName,
                style = typography.titleSection,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(
                    if (installed.isInstalled) R.string.imggen_installed else R.string.imggen_not_installed
                ),
                style = typography.captionMicro,
                color = if (installed.isInstalled) palette.statusReady else palette.inkTertiary
            )
        }
        Text(
            text = "${installed.spec.architecture} · ${installed.spec.quantization}",
            style = typography.bodyCompact,
            color = palette.inkSecondary
        )
        Text(
            text = stringResource(R.string.models_size_label, LocaleController.formatBytes(installed.spec.expectedSizeBytes)) +
                " · " + stringResource(R.string.models_ram_rec_label, installed.spec.requiredPeakRamMb),
            style = typography.captionMicro,
            color = palette.inkTertiary
        )
        if (compatibility != null) {
            val compatText = when (compatibility) {
                ImageGenCompatibility.BACKEND_NOT_LINKED -> stringResource(R.string.imggen_backend_missing)
                ImageGenCompatibility.MODEL_NOT_INSTALLED -> stringResource(R.string.imggen_model_missing)
                ImageGenCompatibility.UNSUPPORTED_RAM -> stringResource(R.string.imggen_unsupported_ram)
                ImageGenCompatibility.LIMITED_RESOLUTION_ONLY -> stringResource(R.string.imggen_limited_res, maxSafeDimensionPx)
                ImageGenCompatibility.COMPATIBLE -> stringResource(R.string.imggen_compatible, maxSafeDimensionPx)
            }
            Text(
                text = compatText,
                style = typography.captionMicro,
                color = when (compatibility) {
                    ImageGenCompatibility.COMPATIBLE -> palette.statusReady
                    ImageGenCompatibility.LIMITED_RESOLUTION_ONLY -> palette.dispersionCyan
                    ImageGenCompatibility.UNSUPPORTED_RAM -> palette.statusDanger
                    else -> palette.statusWarn
                }
            )
        } else if (backend == ImageGenRuntimeBackend.NONE_LINKED) {
            Text(
                text = stringResource(R.string.imggen_not_installed),
                style = typography.monoTelemetry,
                color = palette.inkTertiary
            )
        }
        if (!installed.importError.isNullOrBlank()) {
            Text(
                text = installed.importError.orEmpty(),
                style = typography.captionMicro,
                color = palette.statusDanger
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FiberSecondaryButton(
                text = stringResource(R.string.imggen_import_model),
                onClick = onImport
            )
            if (installed.isInstalled) {
                FiberSecondaryButton(
                    text = stringResource(R.string.imggen_delete_model),
                    tint = palette.statusDanger,
                    leadingIcon = FiberOpticIcons.Delete,
                    onClick = onDeleteRequest
                )
            }
        }
    }
}

@Composable
private fun FiberModelCard(
    state: ModelState,
    isActive: Boolean,
    onCopySha: () -> Unit,
    onDownloadClick: () -> Unit,
    onPauseClick: () -> Unit,
    onCancelClick: () -> Unit,
    onDeleteRequest: () -> Unit,
    onSelectActive: () -> Unit,
    onImportClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    val statusText = when (state.status) {
        ModelDownloadStatus.NOT_DOWNLOADED -> stringResource(R.string.models_status_not_downloaded)
        ModelDownloadStatus.QUEUED -> stringResource(R.string.models_status_queued)
        ModelDownloadStatus.DOWNLOADING -> stringResource(R.string.models_status_downloading)
        ModelDownloadStatus.PAUSED -> stringResource(R.string.models_status_paused)
        ModelDownloadStatus.VERIFYING -> stringResource(R.string.models_status_verifying)
        ModelDownloadStatus.READY -> stringResource(R.string.models_status_ready)
        ModelDownloadStatus.FAILED -> stringResource(R.string.models_status_failed)
    }

    val statusColor = when (state.status) {
        ModelDownloadStatus.READY -> palette.statusReady
        ModelDownloadStatus.FAILED -> palette.statusDanger
        ModelDownloadStatus.DOWNLOADING, ModelDownloadStatus.VERIFYING -> palette.dispersionCyan
        ModelDownloadStatus.PAUSED -> palette.statusWarn
        else -> palette.inkSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fiberPlate(
                cornerRadius = 16.dp,
                accentRim = if (isActive && state.isReady) palette.dispersionCyan.copy(alpha = 0.65f) else null
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = state.spec.shortCode,
                    style = typography.monoTelemetry,
                    color = palette.dispersionCyan,
                    modifier = Modifier
                        .fiberRecessedWell(cornerRadius = 7.dp)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
                Text(
                    text = state.spec.displayName,
                    style = typography.titlePage,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = statusText,
                style = typography.captionMicro,
                color = statusColor
            )
        }

        Text(
            text = stringResource(
                R.string.models_quant_label,
                state.spec.quantization,
                state.spec.parameterLabel
            ),
            style = typography.bodyCompact,
            color = palette.inkSecondary
        )

        Text(
            text = "${stringResource(R.string.models_file_label, state.spec.fileName)} · " +
                stringResource(R.string.models_size_label, LocaleController.formatBytes(state.spec.expectedSizeBytes)) +
                " · " + stringResource(R.string.models_ram_rec_label, state.spec.recommendedFreeRamMb),
            style = typography.captionMicro,
            color = palette.inkTertiary
        )

        val arabicLabel = when (state.spec.arabicSupport) {
            ArabicSupportLevel.STRONG -> stringResource(R.string.models_arabic_strong)
            ArabicSupportLevel.GOOD -> stringResource(R.string.models_arabic_good)
            ArabicSupportLevel.BASIC -> stringResource(R.string.models_arabic_basic)
        }
        Text(
            text = stringResource(R.string.models_license_label, state.spec.licenseName) + " · " +
                stringResource(R.string.models_arabic_support_label, arabicLabel),
            style = typography.captionMicro,
            color = palette.inkSecondary
        )
        if (!state.spec.commercialUsePermitted) {
            Text(
                text = stringResource(R.string.models_noncommercial_warning),
                style = typography.captionMicro,
                color = palette.statusWarn
            )
        }
        if (state.spec.requiresHighRam) {
            Text(
                text = stringResource(R.string.models_high_ram_warning),
                style = typography.captionMicro,
                color = palette.statusWarn
            )
        }

        val hasPinnedSha = state.spec.sha256Pinned && state.spec.expectedSha256.isNotBlank()
        val copyableSha = when {
            hasPinnedSha -> state.spec.expectedSha256
            !state.verifiedSha256.isNullOrBlank() -> state.verifiedSha256!!
            else -> ""
        }
        val shaText = when {
            hasPinnedSha -> stringResource(R.string.models_sha_label, state.spec.expectedSha256.take(18) + "…")
            !state.verifiedSha256.isNullOrBlank() ->
                stringResource(R.string.models_sha_recorded_label, state.verifiedSha256!!.take(18) + "…")
            else -> stringResource(R.string.models_sha_unpinned_label)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .fiberRecessedWell(cornerRadius = 9.dp)
                .clickable(enabled = copyableSha.isNotBlank(), role = Role.Button, onClick = onCopySha)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = shaText,
                style = typography.monoTelemetry,
                color = if (hasPinnedSha) palette.inkSecondary else palette.statusWarn,
                maxLines = if (copyableSha.isNotBlank()) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (copyableSha.isNotBlank()) {
                Icon(
                    imageVector = FiberOpticIcons.Copy,
                    contentDescription = stringResource(R.string.chat_action_copy),
                    tint = palette.inkTertiary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        if (state.status == ModelDownloadStatus.VERIFYING) {
            FiberPhaseBeam(height = 3.dp)
        } else if (state.status == ModelDownloadStatus.DOWNLOADING || state.status == ModelDownloadStatus.PAUSED) {
            FiberGaugeBar(fraction = state.progressFraction)
            Text(
                text = "${LocaleController.formatBytes(state.downloadedBytes)} / " +
                    "${LocaleController.formatBytes(state.totalBytes)} (${(state.progressFraction * 100).toInt()}%)",
                style = typography.monoTelemetry,
                color = palette.inkSecondary
            )
        }

        if (!state.errorReason.isNullOrBlank()) {
            Text(
                text = state.errorReason.orEmpty(),
                style = typography.captionMicro,
                color = palette.statusDanger
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (state.status) {
                ModelDownloadStatus.NOT_DOWNLOADED -> {
                    FiberAnchorButton(
                        text = stringResource(R.string.models_btn_download),
                        leadingIcon = FiberOpticIcons.Download,
                        onClick = onDownloadClick
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_import_local),
                        onClick = onImportClick
                    )
                }
                ModelDownloadStatus.QUEUED,
                ModelDownloadStatus.DOWNLOADING -> {
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_pause),
                        onClick = onPauseClick
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_cancel),
                        tint = palette.statusDanger,
                        onClick = onCancelClick
                    )
                }
                ModelDownloadStatus.PAUSED -> {
                    FiberAnchorButton(
                        text = stringResource(R.string.models_btn_resume),
                        onClick = onDownloadClick
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_cancel),
                        tint = palette.statusDanger,
                        onClick = onCancelClick
                    )
                }
                ModelDownloadStatus.FAILED -> {
                    FiberAnchorButton(
                        text = stringResource(R.string.models_btn_retry),
                        onClick = onDownloadClick
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_import_local),
                        onClick = onImportClick
                    )
                }
                ModelDownloadStatus.VERIFYING -> {
                    Text(
                        text = stringResource(R.string.models_status_verifying),
                        style = typography.monoTelemetry,
                        color = palette.dispersionCyan
                    )
                }
                ModelDownloadStatus.READY -> {
                    if (isActive) {
                        FiberAnchorButton(
                            text = stringResource(R.string.models_btn_active),
                            enabled = false,
                            onClick = {}
                        )
                    } else {
                        FiberAnchorButton(
                            text = stringResource(R.string.models_btn_activate),
                            onClick = onSelectActive
                        )
                    }
                    FiberSecondaryButton(
                        text = stringResource(R.string.models_btn_delete),
                        tint = palette.statusDanger,
                        leadingIcon = FiberOpticIcons.Delete,
                        onClick = onDeleteRequest
                    )
                }
            }
        }
    }
}
