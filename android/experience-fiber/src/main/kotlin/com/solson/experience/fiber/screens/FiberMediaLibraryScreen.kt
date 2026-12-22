package com.solson.experience.fiber.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.solson.core.experience.api.ExperienceImageGenPort
import com.solson.core.experience.api.ExperienceMediaItem
import com.solson.core.experience.api.ExperienceMediaKind
import com.solson.core.experience.api.ExperienceMediaNotice
import com.solson.core.experience.api.ExperienceMediaPort
import com.solson.core.experience.api.ExperienceMediaSource
import com.solson.core.experience.api.ImageEditParams
import com.solson.core.experience.api.ImageEditPreset
import com.solson.core.experience.api.ImageGenCompatibility
import com.solson.core.experience.api.ImageGenPhase
import com.solson.core.experience.api.ImageGenRequest
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.ImageGenState
import com.solson.core.localization.R
import com.solson.experience.fiber.icons.FiberOpticIcons
import com.solson.experience.fiber.primitives.FiberAnchorButton
import com.solson.experience.fiber.primitives.FiberOrbIconButton
import com.solson.experience.fiber.primitives.FiberRecessedTextField
import com.solson.experience.fiber.primitives.FiberSecondaryButton
import com.solson.experience.fiber.primitives.FiberVernierSlider
import com.solson.experience.fiber.primitives.fiberPlate
import com.solson.experience.fiber.primitives.fiberRecessedWell
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fiber Media Library & Local Image Studio consuming exclusively [ExperienceMediaPort].
 * Supports photos & videos, URI access checks, bounded 8 MiB cache, non-destructive removal,
 * and genuine on-device non-destructive Bitmap/ColorMatrix editing.
 */
@Composable
fun FiberMediaLibraryScreen(
    mediaPort: ExperienceMediaPort,
    imageGenPort: ExperienceImageGenPort,
    onBack: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val context = LocalContext.current
    val state by mediaPort.state.collectAsState()
    val imageGenState by imageGenPort.state.collectAsState()

    var lightboxItem by remember { mutableStateOf<ExperienceMediaItem?>(null) }
    var editingItem by remember { mutableStateOf<ExperienceMediaItem?>(null) }
    var showAiStudio by remember { mutableStateOf(false) }

    val readPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            mediaPort.registerPickedMedia(
                uriStrings = uris.map { it.toString() },
                labels = uris.map { it.lastPathSegment ?: "Media" },
                mimeTypes = uris.map { runCatching { context.contentResolver.getType(it) }.getOrNull().orEmpty() }
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val anyGranted = results.values.any { it }
        mediaPort.onGalleryPermissionResult(anyGranted)
        if (anyGranted) mediaPort.refreshDeviceGallery()
    }

    val requestGalleryRefresh: () -> Unit = {
        val anyGranted = readPermissions.any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        mediaPort.onGalleryPermissionResult(anyGranted)
        if (anyGranted) {
            mediaPort.refreshDeviceGallery()
        } else {
            permissionLauncher.launch(readPermissions)
        }
    }

    LaunchedEffect(state.imageEdit.lastSavedMediaId) {
        if (state.imageEdit.lastSavedMediaId != null && editingItem != null) {
            editingItem = null
        }
    }

    LaunchedEffect(imageGenState.lastGeneratedMediaId) {
        if (imageGenState.lastGeneratedMediaId != null && showAiStudio) {
            showAiStudio = false
            imageGenPort.clearLastGenerated()
        }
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
                text = stringResource(R.string.media_title),
                style = typography.titlePage,
                color = palette.inkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (state.items.isNotEmpty()) {
                FiberOrbIconButton(
                    icon = FiberOpticIcons.VerifiedSeal,
                    contentDescription = stringResource(R.string.media_validate_list),
                    onClick = { mediaPort.validateTrackedItems() },
                    size = 40.dp
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 14.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.4f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.WarningShard,
                        contentDescription = null,
                        tint = palette.dispersionCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.media_honest_notice),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                }
                Text(
                    text = stringResource(R.string.media_ai_gen_note),
                    style = typography.captionMicro,
                    color = palette.inkTertiary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FiberAnchorButton(
                    text = stringResource(R.string.media_pick_media),
                    onClick = {
                        mediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                FiberSecondaryButton(
                    text = stringResource(R.string.media_scan_device),
                    onClick = requestGalleryRefresh,
                    modifier = Modifier.weight(1f)
                )
            }

            FiberSecondaryButton(
                text = stringResource(R.string.imggen_open_studio),
                leadingIcon = FiberOpticIcons.SparkPrism,
                onClick = {
                    imageGenPort.refreshStatus()
                    showAiStudio = true
                },
                modifier = Modifier.fillMaxWidth()
            )

            when (state.notice) {
                ExperienceMediaNotice.READ_PERMISSION_REQUIRED -> Text(
                    text = stringResource(R.string.media_permission_needed),
                    style = typography.captionMicro,
                    color = palette.statusWarn
                )
                ExperienceMediaNotice.GALLERY_LOAD_FAILED -> Text(
                    text = stringResource(R.string.fiber_media_load_failed),
                    style = typography.captionMicro,
                    color = palette.statusDanger
                )
                ExperienceMediaNotice.ITEM_UNAVAILABLE -> Text(
                    text = stringResource(R.string.media_item_unavailable),
                    style = typography.captionMicro,
                    color = palette.statusWarn
                )
                ExperienceMediaNotice.EDIT_SAVED -> Text(
                    text = stringResource(R.string.media_edit_saved),
                    style = typography.captionMicro,
                    color = palette.statusReady
                )
                ExperienceMediaNotice.EDIT_FAILED -> Text(
                    text = stringResource(R.string.media_edit_failed, state.imageEdit.lastError ?: "Unknown"),
                    style = typography.captionMicro,
                    color = palette.statusDanger
                )
                ExperienceMediaNotice.NONE -> Unit
            }
        }

        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.media_empty),
                    style = typography.bodyCompact,
                    color = palette.inkTertiary
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.items, key = { it.id }) { item ->
                    FiberMediaTile(
                        item = item,
                        mediaPort = mediaPort,
                        onClick = { lightboxItem = item }
                    )
                }
            }
        }
    }

    lightboxItem?.let { item ->
        FiberMediaLightbox(
            item = item,
            mediaPort = mediaPort,
            onDismiss = { lightboxItem = null },
            onEditLocally = {
                lightboxItem = null
                mediaPort.clearImageEditState()
                editingItem = item
            },
            onRemoveFromList = {
                mediaPort.removeMediaItem(item.id)
                lightboxItem = null
            }
        )
    }

    editingItem?.let { item ->
        FiberLocalImageStudioDialog(
            item = item,
            mediaPort = mediaPort,
            isProcessing = state.imageEdit.isProcessing,
            progress = state.imageEdit.progress,
            onSave = { params -> mediaPort.applyLocalImageEdit(item.id, params) },
            onCancel = { mediaPort.cancelImageEdit() },
            onDismiss = {
                if (!state.imageEdit.isProcessing) {
                    editingItem = null
                }
            }
        )
    }

    if (showAiStudio) {
        FiberAiImageGenDialog(
            state = imageGenState,
            onSelectModel = imageGenPort::selectModel,
            onGenerate = imageGenPort::generate,
            onCancel = imageGenPort::cancelGeneration,
            onClearError = imageGenPort::clearError,
            onDismiss = {
                if (!imageGenState.isBusy) {
                    showAiStudio = false
                }
            }
        )
    }
}

@Composable
private fun FiberMediaTile(
    item: ExperienceMediaItem,
    mediaPort: ExperienceMediaPort,
    onClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    var bitmap by remember(item.uriString, item.isAccessible) {
        mutableStateOf<Bitmap?>(FiberMediaThumbnailCache.get(item.uriString))
    }

    LaunchedEffect(item.uriString, item.isAccessible) {
        if (bitmap == null && item.isAccessible && item.kind == ExperienceMediaKind.IMAGE) {
            val loaded = withContext(Dispatchers.IO) {
                decodeSampledFromPort(mediaPort, item.uriString, maxDimPx = 320)
            }
            if (loaded != null) {
                FiberMediaThumbnailCache.put(item.uriString, loaded)
                bitmap = loaded
            }
        }
    }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .fiberPlate(
                cornerRadius = 12.dp,
                accentRim = if (!item.isAccessible) palette.statusWarn.copy(alpha = 0.65f) else null
            )
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(palette.m1Inset),
            contentAlignment = Alignment.Center
        ) {
            val current = bitmap
            when {
                !item.isAccessible -> {
                    Icon(
                        imageVector = FiberOpticIcons.WarningShard,
                        contentDescription = stringResource(R.string.media_item_unavailable),
                        tint = palette.statusWarn,
                        modifier = Modifier.size(24.dp)
                    )
                }
                item.kind == ExperienceMediaKind.VIDEO -> {
                    Text(
                        text = stringResource(R.string.media_video_badge),
                        style = typography.monoTelemetry,
                        color = palette.dispersionCyan
                    )
                }
                current != null -> {
                    Image(
                        bitmap = current.asImageBitmap(),
                        contentDescription = item.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                else -> {
                    Icon(
                        imageVector = FiberOpticIcons.MediaLibrary,
                        contentDescription = null,
                        tint = palette.inkTertiary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            if (item.source == ExperienceMediaSource.LOCAL_EDITED) {
                Text(
                    text = stringResource(R.string.media_edited_badge),
                    style = typography.monoTelemetry,
                    color = palette.inkOnAnchor,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.anchorSurface)
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            } else if (item.source == ExperienceMediaSource.LOCAL_GENERATED) {
                Text(
                    text = stringResource(R.string.imggen_generated_badge),
                    style = typography.monoTelemetry,
                    color = palette.m0Canvas,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.dispersionCyan)
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = item.label,
            style = typography.captionMicro,
            color = if (item.isAccessible) palette.inkSecondary else palette.statusWarn,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun FiberMediaLightbox(
    item: ExperienceMediaItem,
    mediaPort: ExperienceMediaPort,
    onDismiss: () -> Unit,
    onEditLocally: () -> Unit,
    onRemoveFromList: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var fullBitmap by remember(item.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uriString) {
        if (item.isAccessible && item.kind == ExperienceMediaKind.IMAGE) {
            fullBitmap = withContext(Dispatchers.IO) {
                decodeSampledFromPort(mediaPort, item.uriString, maxDimPx = 1280)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.m0Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.label,
                    style = typography.titlePage,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                FiberOrbIconButton(
                    icon = FiberOpticIcons.Close,
                    contentDescription = stringResource(R.string.fiber_close),
                    onClick = onDismiss,
                    size = 42.dp
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(item.id) {
                        detectTransformGestures { _, _, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 3.5f)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = fullBitmap
                when {
                    !item.isAccessible -> Text(
                        text = stringResource(R.string.media_item_unavailable),
                        style = typography.bodyCompact,
                        color = palette.statusWarn
                    )
                    item.kind == ExperienceMediaKind.VIDEO -> Text(
                        text = stringResource(R.string.media_video_badge),
                        style = typography.titlePage,
                        color = palette.dispersionCyan
                    )
                    bmp != null -> Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(scaleX = scale, scaleY = scale)
                    )
                    else -> Icon(
                        imageVector = FiberOpticIcons.MediaLibrary,
                        contentDescription = null,
                        tint = palette.inkTertiary,
                        modifier = Modifier.size(48.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.fiber_media_remove_hint),
                    style = typography.captionMicro,
                    color = palette.inkTertiary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (item.isAccessible && item.kind == ExperienceMediaKind.IMAGE) {
                        FiberAnchorButton(
                            text = stringResource(R.string.media_edit_image),
                            onClick = onEditLocally,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    FiberSecondaryButton(
                        text = stringResource(R.string.fiber_media_remove),
                        tint = palette.statusDanger,
                        leadingIcon = FiberOpticIcons.Delete,
                        onClick = onRemoveFromList,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun FiberLocalImageStudioDialog(
    item: ExperienceMediaItem,
    mediaPort: ExperienceMediaPort,
    isProcessing: Boolean,
    progress: Float,
    onSave: (ImageEditParams) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    var params by remember(item.id) { mutableStateOf(ImageEditParams()) }
    var preview by remember(item.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uriString) {
        preview = withContext(Dispatchers.IO) {
            decodeSampledFromPort(mediaPort, item.uriString, maxDimPx = 820)
        }
    }

    val colorFilter = remember(params) {
        ColorFilter.colorMatrix(
            androidx.compose.ui.graphics.ColorMatrix(buildFiberColorMatrixArray(params))
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.m0Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.media_edit_title),
                        style = typography.titlePage,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.media_edit_subtitle),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                }
                FiberOrbIconButton(
                    icon = FiberOpticIcons.Close,
                    contentDescription = stringResource(R.string.chat_cancel),
                    onClick = if (isProcessing) onCancel else onDismiss,
                    size = 40.dp
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
                    .fiberRecessedWell(cornerRadius = 14.dp)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                preview?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.label,
                        contentScale = ContentScale.Fit,
                        colorFilter = colorFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                rotationZ = (params.rotationQuarterTurns % 4) * 90f,
                                scaleX = if (params.flipHorizontal) -1f else 1f
                            )
                    )
                }
            }

            if (isProcessing) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.media_edit_saving),
                    style = typography.monoTelemetry,
                    color = palette.dispersionCyan
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ImageEditPreset.entries.forEach { preset ->
                    val selected = params.preset == preset
                    val label = when (preset) {
                        ImageEditPreset.ORIGINAL -> stringResource(R.string.media_edit_preset_original)
                        ImageEditPreset.TITANIUM_MONO -> stringResource(R.string.media_edit_preset_titanium)
                        ImageEditPreset.SILVER_CONTRAST -> stringResource(R.string.media_edit_preset_silver)
                        ImageEditPreset.WARM_CERAMIC -> stringResource(R.string.media_edit_preset_warm)
                        ImageEditPreset.OPTICAL_COOL -> stringResource(R.string.media_edit_preset_cool)
                    }
                    Text(
                        text = label,
                        style = typography.captionMicro,
                        color = if (selected) palette.inkOnAnchor else palette.inkPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.anchorSurface else palette.m2Plate)
                            .border(
                                1.dp,
                                if (selected) palette.anchorSurface else palette.dividerHairline,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable(role = Role.Button) { params = params.copy(preset = preset) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 14.dp)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LabeledVernierSlider(
                    label = stringResource(R.string.media_edit_brightness),
                    valueLabel = "${(params.brightness * 100).toInt()}%",
                    value = params.brightness,
                    valueRange = -0.35f..0.35f,
                    tickCount = 15,
                    onValueChange = { params = params.copy(brightness = it) }
                )
                LabeledVernierSlider(
                    label = stringResource(R.string.media_edit_contrast),
                    valueLabel = "${(params.contrast * 100).toInt()}%",
                    value = params.contrast,
                    valueRange = 0.6f..1.6f,
                    tickCount = 11,
                    onValueChange = { params = params.copy(contrast = it) }
                )
                LabeledVernierSlider(
                    label = stringResource(R.string.media_edit_saturation),
                    valueLabel = "${(params.saturation * 100).toInt()}%",
                    value = params.saturation,
                    valueRange = 0f..1.8f,
                    tickCount = 13,
                    onValueChange = { params = params.copy(saturation = it) }
                )
                LabeledVernierSlider(
                    label = stringResource(R.string.media_edit_warmth),
                    valueLabel = "${(params.warmth * 100).toInt()}",
                    value = params.warmth,
                    valueRange = -0.45f..0.45f,
                    tickCount = 11,
                    onValueChange = { params = params.copy(warmth = it) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FiberSecondaryButton(
                    text = stringResource(R.string.media_edit_rotate),
                    onClick = {
                        params = params.copy(rotationQuarterTurns = (params.rotationQuarterTurns + 1) % 4)
                    },
                    modifier = Modifier.weight(1f)
                )
                FiberSecondaryButton(
                    text = stringResource(R.string.media_edit_flip),
                    onClick = { params = params.copy(flipHorizontal = !params.flipHorizontal) },
                    modifier = Modifier.weight(1f)
                )
                FiberSecondaryButton(
                    text = stringResource(R.string.media_edit_reset),
                    onClick = { params = ImageEditParams() },
                    modifier = Modifier.weight(1f)
                )
            }

            FiberAnchorButton(
                text = stringResource(R.string.media_edit_save_copy),
                onClick = { onSave(params) },
                enabled = !isProcessing && preview != null,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun FiberAiImageGenDialog(
    state: ImageGenState,
    onSelectModel: (com.solson.core.experience.api.ImageGenModelId) -> Unit,
    onGenerate: (ImageGenRequest) -> Unit,
    onCancel: () -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val activeSpec = remember(state.models, state.activeModelId) {
        state.models.firstOrNull { it.spec.id == state.activeModelId }?.spec
            ?: state.models.first().spec
    }

    var prompt by remember { mutableStateOf("") }
    var negativePrompt by remember { mutableStateOf("") }
    var steps by remember(activeSpec.id) { mutableFloatStateOf(activeSpec.recommendedSteps.toFloat()) }
    var seedDraft by remember { mutableStateOf("") }
    val safeMaxDim = state.maxSafeDimensionPx.takeIf { it > 0 } ?: 384
    val resOptions = remember(safeMaxDim) {
        listOf(256, 384, 512).filter { it <= safeMaxDim }.ifEmpty { listOf(safeMaxDim) }
    }
    var selectedDim by remember(safeMaxDim) { mutableStateOf(resOptions.last()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.m0Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.imggen_title),
                        style = typography.titlePage,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.imggen_subtitle),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                }
                FiberOrbIconButton(
                    icon = FiberOpticIcons.Close,
                    contentDescription = stringResource(R.string.fiber_close),
                    onClick = if (state.isBusy) onCancel else onDismiss,
                    size = 40.dp
                )
            }

            // Honest runtime & compatibility plate
            val compatBanner = when (state.compatibility) {
                ImageGenCompatibility.BACKEND_NOT_LINKED -> stringResource(R.string.imggen_backend_missing)
                ImageGenCompatibility.MODEL_NOT_INSTALLED -> stringResource(R.string.imggen_model_missing)
                ImageGenCompatibility.UNSUPPORTED_RAM -> stringResource(R.string.imggen_unsupported_ram)
                ImageGenCompatibility.LIMITED_RESOLUTION_ONLY -> stringResource(R.string.imggen_limited_res, safeMaxDim)
                ImageGenCompatibility.COMPATIBLE -> stringResource(R.string.imggen_compatible, safeMaxDim)
            }
            val bannerColor = when (state.compatibility) {
                ImageGenCompatibility.COMPATIBLE -> palette.statusReady
                ImageGenCompatibility.LIMITED_RESOLUTION_ONLY -> palette.dispersionCyan
                ImageGenCompatibility.UNSUPPORTED_RAM -> palette.statusDanger
                else -> palette.statusWarn
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 14.dp, accentRim = bannerColor.copy(alpha = 0.55f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = when (state.backend) {
                        ImageGenRuntimeBackend.NONE_LINKED -> stringResource(R.string.imggen_backend_missing)
                        ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP -> stringResource(R.string.imggen_backend_sd_ready)
                        else -> stringResource(R.string.imggen_backend_detected, state.backend.name)
                    },
                    style = typography.monoTelemetry,
                    color = bannerColor
                )
                if (state.compatibility != ImageGenCompatibility.BACKEND_NOT_LINKED) {
                    Text(
                        text = compatBanner,
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                }
                if (state.llmWillUnloadBeforeRun) {
                    Text(
                        text = stringResource(R.string.imggen_llm_unload_note),
                        style = typography.captionMicro,
                        color = palette.inkTertiary
                    )
                }
            }

            // Model selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.models.forEach { model ->
                    val selected = model.spec.id == state.activeModelId
                    Text(
                        text = model.spec.displayName,
                        style = typography.captionMicro,
                        color = if (selected) palette.inkOnAnchor else palette.inkPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.anchorSurface else palette.m2Plate)
                            .border(
                                1.dp,
                                if (selected) palette.anchorSurface else palette.dividerHairline,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable(role = Role.Button) { onSelectModel(model.spec.id) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            FiberRecessedTextField(
                value = prompt,
                onValueChange = { prompt = it; onClearError() },
                placeholder = stringResource(R.string.imggen_prompt_hint),
                singleLine = false,
                minLines = 3
            )
            FiberRecessedTextField(
                value = negativePrompt,
                onValueChange = { negativePrompt = it },
                placeholder = stringResource(R.string.imggen_negative_hint),
                singleLine = true
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 14.dp)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.imggen_resolution),
                    style = typography.captionMicro,
                    color = palette.inkSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    resOptions.forEach { dim ->
                        val selected = selectedDim == dim
                        Text(
                            text = "${dim}×${dim}",
                            style = typography.monoTelemetry,
                            color = if (selected) palette.inkOnAnchor else palette.inkPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) palette.anchorSurface else palette.m1Inset)
                                .border(
                                    1.dp,
                                    if (selected) palette.anchorSurface else palette.dividerHairline,
                                    RoundedCornerShape(9.dp)
                                )
                                .clickable(role = Role.Button) { selectedDim = dim }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
                LabeledVernierSlider(
                    label = stringResource(R.string.imggen_steps, steps.toInt()),
                    valueLabel = "${steps.toInt()}",
                    value = steps,
                    valueRange = 2f..20f,
                    tickCount = 10,
                    onValueChange = { steps = it }
                )
                FiberRecessedTextField(
                    value = seedDraft,
                    onValueChange = { raw -> seedDraft = raw.filter { it.isDigit() } },
                    placeholder = stringResource(R.string.imggen_seed_hint),
                    singleLine = true
                )
            }

            if (state.isBusy) {
                val phaseLabel = when (state.phase) {
                    ImageGenPhase.CHECKING_MEMORY -> stringResource(R.string.imggen_status_checking)
                    ImageGenPhase.UNLOADING_LLM -> stringResource(R.string.imggen_status_unloading)
                    ImageGenPhase.LOADING_MODEL -> stringResource(R.string.imggen_status_loading)
                    ImageGenPhase.DIFFUSING -> stringResource(R.string.imggen_status_diffusing, state.currentStep, state.totalSteps)
                    ImageGenPhase.DECODING_VAE -> stringResource(R.string.imggen_status_decoding)
                    ImageGenPhase.SAVING -> stringResource(R.string.imggen_status_saving)
                    ImageGenPhase.CANCELLING -> stringResource(R.string.imggen_status_cancelling)
                    ImageGenPhase.IDLE -> ""
                }
                LinearProgressIndicator(progress = { state.progressFraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    text = phaseLabel,
                    style = typography.monoTelemetry,
                    color = palette.dispersionCyan
                )
                FiberSecondaryButton(
                    text = stringResource(R.string.imggen_cancel),
                    tint = palette.statusDanger,
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                FiberAnchorButton(
                    text = stringResource(R.string.imggen_generate),
                    enabled = state.canGenerateNow && prompt.isNotBlank(),
                    onClick = {
                        onGenerate(
                            ImageGenRequest(
                                modelId = state.activeModelId,
                                prompt = prompt.trim(),
                                negativePrompt = negativePrompt.trim(),
                                width = selectedDim,
                                height = selectedDim,
                                steps = steps.toInt(),
                                seed = seedDraft.toLongOrNull()
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!state.lastError.isNullOrBlank()) {
                Text(
                    text = state.lastError.orEmpty(),
                    style = typography.captionMicro,
                    color = palette.statusDanger
                )
            }
        }
    }
}

@Composable
private fun LabeledVernierSlider(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    tickCount: Int,
    onValueChange: (Float) -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = typography.captionMicro,
                color = palette.inkSecondary
            )
            Text(
                text = valueLabel,
                style = typography.monoTelemetry,
                color = palette.inkPrimary
            )
        }
        FiberVernierSlider(
            value = value,
            valueRange = valueRange,
            tickCount = tickCount,
            onValueChange = onValueChange
        )
    }
}

private fun decodeSampledFromPort(
    mediaPort: ExperienceMediaPort,
    uriString: String,
    maxDimPx: Int
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    mediaPort.openReadStream(uriString)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    } ?: return null

    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while ((bounds.outWidth / sample) > maxDimPx || (bounds.outHeight / sample) > maxDimPx) {
        sample *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return try {
        mediaPort.openReadStream(uriString)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Throwable) {
        null
    }
}

private fun buildFiberColorMatrixArray(params: ImageEditParams): FloatArray {
    var sat = params.saturation.coerceIn(0f, 2f)
    var contrast = params.contrast.coerceIn(0.5f, 1.8f)
    var bright = params.brightness.coerceIn(-0.4f, 0.4f) * 255f
    var warmth = params.warmth.coerceIn(-0.5f, 0.5f) * 40f
    when (params.preset) {
        ImageEditPreset.ORIGINAL -> Unit
        ImageEditPreset.TITANIUM_MONO -> { sat = 0f; contrast = (contrast * 1.12f).coerceIn(0.5f, 1.8f); bright += 4f }
        ImageEditPreset.SILVER_CONTRAST -> { sat = (sat * 0.65f).coerceIn(0f, 2f); contrast = (contrast * 1.28f).coerceIn(0.5f, 1.8f) }
        ImageEditPreset.WARM_CERAMIC -> { warmth += 18f; sat = (sat * 0.92f).coerceIn(0f, 2f); bright += 6f }
        ImageEditPreset.OPTICAL_COOL -> { warmth -= 18f; contrast = (contrast * 1.08f).coerceIn(0.5f, 1.8f) }
    }
    val out = ColorMatrix()
    out.postConcat(ColorMatrix().apply { setSaturation(sat) })
    val t = (-0.5f * contrast + 0.5f) * 255f + bright
    out.postConcat(
        ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, t + warmth,
                0f, contrast, 0f, 0f, t,
                0f, 0f, contrast, 0f, t - warmth,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    return out.array
}
