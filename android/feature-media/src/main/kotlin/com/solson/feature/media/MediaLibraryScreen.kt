package com.solson.feature.media

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.solson.core.experience.api.ExperienceMediaItem
import com.solson.core.experience.api.ExperienceMediaKind
import com.solson.core.experience.api.ExperienceMediaNotice
import com.solson.core.experience.api.ExperienceMediaSource
import com.solson.core.experience.api.ExperienceMediaState
import com.solson.core.experience.api.ImageEditParams
import com.solson.core.experience.api.ImageEditPreset
import com.solson.core.experience.api.ImageGenCompatibility
import com.solson.core.experience.api.ImageGenModelId
import com.solson.core.experience.api.ImageGenPhase
import com.solson.core.experience.api.ImageGenRequest
import com.solson.core.experience.api.ImageGenRuntimeBackend
import com.solson.core.experience.api.ImageGenState
import com.solson.core.localization.R
import com.solson.core.ui.LocalSolSonPalette
import com.solson.core.ui.MetallicCard
import com.solson.core.ui.SolSonTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/** Bounded 6 MiB in-memory thumbnail cache for Classic Media Library. */
private object ClassicMediaThumbnailCache {
    private const val MAX_BYTES = 6 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * Classic Media Library consuming the single shared [ExperienceMediaState] owned by
 * `SharedMediaService` (zero duplicated MediaStore logic). Supports photos & videos,
 * URI validation, non-destructive removal, and Local Image Studio editing.
 */
@Composable
fun MediaLibraryScreen(
    state: ExperienceMediaState,
    onBackClick: () -> Unit,
    onRegisterPicked: (uriStrings: List<String>, labels: List<String>, mimeTypes: List<String>) -> Unit,
    onRefreshGallery: () -> Unit,
    onPermissionResult: (Boolean) -> Unit,
    onRemoveItem: (String) -> Unit,
    onValidateItems: () -> Unit,
    onApplyLocalEdit: (String, ImageEditParams) -> Unit,
    onCancelEdit: () -> Unit,
    onClearEditState: () -> Unit,
    onOpenReadStream: (String) -> InputStream?,
    imageGenState: ImageGenState? = null,
    onRefreshImageGen: () -> Unit = {},
    onSelectImageGenModel: (ImageGenModelId) -> Unit = {},
    onImportImageGenModel: (ImageGenModelId, String) -> Unit = { _, _ -> },
    onDeleteImageGenModel: (ImageGenModelId) -> Unit = {},
    onGenerateImage: (ImageGenRequest) -> Unit = {},
    onCancelImageGen: () -> Unit = {},
    onClearImageGenError: () -> Unit = {},
    onClearLastGenerated: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalSolSonPalette.current
    var selectedItem by remember { mutableStateOf<ExperienceMediaItem?>(null) }
    var editingItem by remember { mutableStateOf<ExperienceMediaItem?>(null) }
    var showAiStudio by remember { mutableStateOf(false) }
    var pendingModelImport by remember { mutableStateOf<ImageGenModelId?>(null) }

    val modelImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val slot = pendingModelImport
        if (uri != null && slot != null) {
            onImportImageGenModel(slot, uri.toString())
        }
        pendingModelImport = null
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 24)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onRegisterPicked(
                uris.map { it.toString() },
                uris.map { it.lastPathSegment ?: "Media" },
                uris.map { runCatching { context.contentResolver.getType(it) }.getOrNull().orEmpty() }
            )
        }
    }

    val readPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val anyGranted = results.values.any { it }
        onPermissionResult(anyGranted)
        if (anyGranted) onRefreshGallery()
    }

    Scaffold(
        containerColor = palette.backgroundCanvas,
        topBar = {
            SolSonTopBar(
                title = stringResource(R.string.media_title),
                isRootScreen = false,
                onMenuOrBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetallicCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.media_honest_notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.media_ai_gen_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                mediaPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentSilver,
                                contentColor = palette.backgroundCanvas
                            )
                        ) {
                            Text(stringResource(R.string.media_pick_media))
                        }
                        OutlinedButton(
                            onClick = {
                                val anyGranted = readPermissions.any {
                                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                                }
                                if (anyGranted) {
                                    onPermissionResult(true)
                                    onRefreshGallery()
                                } else {
                                    permissionLauncher.launch(readPermissions)
                                }
                            }
                        ) {
                            Text(stringResource(R.string.media_scan_device))
                        }
                        if (state.items.isNotEmpty()) {
                            OutlinedButton(onClick = onValidateItems) {
                                Text(stringResource(R.string.media_validate_list))
                            }
                        }
                        if (imageGenState != null) {
                            OutlinedButton(
                                onClick = {
                                    onRefreshImageGen()
                                    showAiStudio = true
                                }
                            ) {
                                Text(stringResource(R.string.imggen_open_studio))
                            }
                        }
                    }

                    val noticeText = when (state.notice) {
                        ExperienceMediaNotice.READ_PERMISSION_REQUIRED -> stringResource(R.string.media_permission_needed)
                        ExperienceMediaNotice.GALLERY_LOAD_FAILED -> stringResource(R.string.fiber_media_load_failed)
                        ExperienceMediaNotice.ITEM_UNAVAILABLE -> stringResource(R.string.media_item_unavailable)
                        ExperienceMediaNotice.EDIT_SAVED -> stringResource(R.string.media_edit_saved)
                        ExperienceMediaNotice.EDIT_FAILED -> stringResource(
                            R.string.media_edit_failed,
                            state.imageEdit.lastError ?: "Unknown"
                        )
                        ExperienceMediaNotice.NONE -> null
                    }
                    if (!noticeText.isNullOrBlank()) {
                        Text(
                            text = noticeText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = when (state.notice) {
                                ExperienceMediaNotice.EDIT_SAVED -> palette.successInk
                                ExperienceMediaNotice.EDIT_FAILED -> palette.dangerInk
                                else -> palette.warningInk
                            }
                        )
                    }
                }
            }

            if (state.items.isEmpty()) {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.media_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.items, key = { it.id }) { entry ->
                        ClassicMediaTile(
                            entry = entry,
                            onOpenReadStream = onOpenReadStream,
                            onClick = { selectedItem = entry }
                        )
                    }
                }
            }
        }
    }

    selectedItem?.let { item ->
        ClassicMediaDetailDialog(
            item = item,
            onOpenReadStream = onOpenReadStream,
            onDismiss = { selectedItem = null },
            onEditLocally = {
                selectedItem = null
                onClearEditState()
                editingItem = item
            },
            onRemoveFromList = {
                onRemoveItem(item.id)
                selectedItem = null
            }
        )
    }

    editingItem?.let { item ->
        ClassicLocalImageEditorDialog(
            item = item,
            isProcessing = state.imageEdit.isProcessing,
            progress = state.imageEdit.progress,
            onOpenReadStream = onOpenReadStream,
            onSave = { params -> onApplyLocalEdit(item.id, params) },
            onCancel = onCancelEdit,
            onDismiss = {
                if (!state.imageEdit.isProcessing) {
                    editingItem = null
                }
            }
        )
    }

    LaunchedEffect(state.imageEdit.lastSavedMediaId) {
        if (state.imageEdit.lastSavedMediaId != null && editingItem != null) {
            editingItem = null
        }
    }

    LaunchedEffect(imageGenState?.lastGeneratedMediaId) {
        if (imageGenState?.lastGeneratedMediaId != null && showAiStudio) {
            showAiStudio = false
            onClearLastGenerated()
        }
    }

    if (showAiStudio && imageGenState != null) {
        ClassicAiImageGenDialog(
            state = imageGenState,
            onSelectModel = onSelectImageGenModel,
            onImportModel = { id ->
                pendingModelImport = id
                modelImportLauncher.launch(arrayOf("*/*"))
            },
            onDeleteModel = onDeleteImageGenModel,
            onGenerate = onGenerateImage,
            onCancel = onCancelImageGen,
            onClearError = onClearImageGenError,
            onDismiss = {
                if (!imageGenState.isBusy) {
                    showAiStudio = false
                }
            }
        )
    }
}

@Composable
private fun ClassicMediaTile(
    entry: ExperienceMediaItem,
    onOpenReadStream: (String) -> InputStream?,
    onClick: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    var thumb by remember(entry.uriString, entry.isAccessible) {
        mutableStateOf(ClassicMediaThumbnailCache.get(entry.uriString))
    }

    LaunchedEffect(entry.uriString, entry.isAccessible) {
        if (thumb == null && entry.isAccessible && entry.kind == ExperienceMediaKind.IMAGE) {
            val loaded = withContext(Dispatchers.IO) {
                decodeClassicSampled(onOpenReadStream, entry.uriString, 256)
            }
            if (loaded != null) {
                ClassicMediaThumbnailCache.put(entry.uriString, loaded)
                thumb = loaded
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.plateSecondary)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(palette.platePrimary),
            contentAlignment = Alignment.Center
        ) {
            val bmp = thumb
            when {
                !entry.isAccessible -> {
                    Text(
                        text = "!",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.warningInk
                    )
                }
                entry.kind == ExperienceMediaKind.VIDEO -> {
                    Text(
                        text = stringResource(R.string.media_video_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.chromeHighlight
                    )
                }
                bmp != null -> {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = entry.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            if (entry.source == ExperienceMediaSource.LOCAL_EDITED) {
                Text(
                    text = stringResource(R.string.media_edited_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.backgroundCanvas,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.accentSilver)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            } else if (entry.source == ExperienceMediaSource.LOCAL_GENERATED) {
                Text(
                    text = stringResource(R.string.imggen_generated_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.backgroundCanvas,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.chromeHighlight)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = entry.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (entry.isAccessible) palette.inkSecondary else palette.warningInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(6.dp)
        )
    }
}

@Composable
private fun ClassicMediaDetailDialog(
    item: ExperienceMediaItem,
    onOpenReadStream: (String) -> InputStream?,
    onDismiss: () -> Unit,
    onEditLocally: () -> Unit,
    onRemoveFromList: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    var preview by remember(item.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uriString) {
        if (item.isAccessible && item.kind == ExperienceMediaKind.IMAGE) {
            preview = withContext(Dispatchers.IO) {
                decodeClassicSampled(onOpenReadStream, item.uriString, 960)
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onDismiss) {
                    Text(stringResource(R.string.fiber_close))
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val bmp = preview
                when {
                    !item.isAccessible -> Text(
                        text = stringResource(R.string.media_item_unavailable),
                        color = palette.warningInk
                    )
                    item.kind == ExperienceMediaKind.VIDEO -> Text(
                        text = stringResource(R.string.media_video_badge),
                        color = palette.chromeHighlight
                    )
                    bmp != null -> Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = item.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Text(
                text = stringResource(R.string.fiber_media_remove_hint),
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.isAccessible && item.kind == ExperienceMediaKind.IMAGE) {
                    Button(
                        onClick = onEditLocally,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accentSilver,
                            contentColor = palette.backgroundCanvas
                        )
                    ) {
                        Text(stringResource(R.string.media_edit_image))
                    }
                }
                OutlinedButton(
                    onClick = onRemoveFromList,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.fiber_media_remove), color = palette.dangerInk)
                }
            }
        }
    }
}

@Composable
private fun ClassicLocalImageEditorDialog(
    item: ExperienceMediaItem,
    isProcessing: Boolean,
    progress: Float,
    onOpenReadStream: (String) -> InputStream?,
    onSave: (ImageEditParams) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    var params by remember(item.id) { mutableStateOf(ImageEditParams()) }
    var preview by remember(item.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uriString) {
        preview = withContext(Dispatchers.IO) {
            decodeClassicSampled(onOpenReadStream, item.uriString, 720)
        }
    }

    val colorFilter = remember(params) {
        ColorFilter.colorMatrix(
            androidx.compose.ui.graphics.ColorMatrix(buildClassicColorMatrixArray(params))
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.media_edit_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary
                )
                OutlinedButton(onClick = if (isProcessing) onCancel else onDismiss) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
            Text(
                text = stringResource(R.string.media_edit_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.2f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.plateSecondary),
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
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.chromeHighlight
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ImageEditPreset.entries.forEach { preset ->
                    val label = when (preset) {
                        ImageEditPreset.ORIGINAL -> stringResource(R.string.media_edit_preset_original)
                        ImageEditPreset.TITANIUM_MONO -> stringResource(R.string.media_edit_preset_titanium)
                        ImageEditPreset.SILVER_CONTRAST -> stringResource(R.string.media_edit_preset_silver)
                        ImageEditPreset.WARM_CERAMIC -> stringResource(R.string.media_edit_preset_warm)
                        ImageEditPreset.OPTICAL_COOL -> stringResource(R.string.media_edit_preset_cool)
                    }
                    FilterChip(
                        selected = params.preset == preset,
                        onClick = { params = params.copy(preset = preset) },
                        label = { Text(label) }
                    )
                }
            }

            Text(stringResource(R.string.media_edit_brightness), color = palette.inkPrimary)
            Slider(value = params.brightness, onValueChange = { params = params.copy(brightness = it) }, valueRange = -0.35f..0.35f)
            Text(stringResource(R.string.media_edit_contrast), color = palette.inkPrimary)
            Slider(value = params.contrast, onValueChange = { params = params.copy(contrast = it) }, valueRange = 0.6f..1.6f)
            Text(stringResource(R.string.media_edit_saturation), color = palette.inkPrimary)
            Slider(value = params.saturation, onValueChange = { params = params.copy(saturation = it) }, valueRange = 0f..1.8f)
            Text(stringResource(R.string.media_edit_warmth), color = palette.inkPrimary)
            Slider(value = params.warmth, onValueChange = { params = params.copy(warmth = it) }, valueRange = -0.45f..0.45f)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { params = params.copy(rotationQuarterTurns = (params.rotationQuarterTurns + 1) % 4) },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.media_edit_rotate)) }
                OutlinedButton(
                    onClick = { params = params.copy(flipHorizontal = !params.flipHorizontal) },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.media_edit_flip)) }
                OutlinedButton(
                    onClick = { params = ImageEditParams() },
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.media_edit_reset)) }
            }

            Button(
                onClick = { onSave(params) },
                enabled = !isProcessing && preview != null,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accentSilver,
                    contentColor = palette.backgroundCanvas
                )
            ) {
                Text(stringResource(R.string.media_edit_save_copy))
            }
        }
    }
}

@Composable
private fun ClassicAiImageGenDialog(
    state: ImageGenState,
    onSelectModel: (ImageGenModelId) -> Unit,
    onImportModel: (ImageGenModelId) -> Unit,
    onDeleteModel: (ImageGenModelId) -> Unit,
    onGenerate: (ImageGenRequest) -> Unit,
    onCancel: () -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalSolSonPalette.current
    val activeInstalled = remember(state.models, state.activeModelId) {
        state.models.firstOrNull { it.spec.id == state.activeModelId } ?: state.models.first()
    }
    var prompt by remember { mutableStateOf("") }
    var negativePrompt by remember { mutableStateOf("") }
    var steps by remember(activeInstalled.spec.id) {
        mutableFloatStateOf(activeInstalled.spec.recommendedSteps.toFloat())
    }
    var seedDraft by remember { mutableStateOf("") }
    val safeMaxDim = state.maxSafeDimensionPx.takeIf { it > 0 } ?: 384
    val resOptions = remember(safeMaxDim) {
        listOf(256, 384, 512).filter { it <= safeMaxDim }.ifEmpty { listOf(safeMaxDim) }
    }
    var selectedDim by remember(safeMaxDim) { mutableStateOf(resOptions.last()) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.imggen_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary
                )
                OutlinedButton(onClick = if (state.isBusy) onCancel else onDismiss) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
            Text(
                text = stringResource(R.string.imggen_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary
            )

            MetallicCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = when (state.backend) {
                            ImageGenRuntimeBackend.NONE_LINKED -> stringResource(R.string.imggen_backend_missing)
                            ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP -> stringResource(R.string.imggen_backend_sd_ready)
                            else -> stringResource(R.string.imggen_backend_detected, state.backend.name)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.backend == ImageGenRuntimeBackend.NONE_LINKED) palette.warningInk else palette.successInk
                    )
                    val compatText = when (state.compatibility) {
                        ImageGenCompatibility.BACKEND_NOT_LINKED -> null
                        ImageGenCompatibility.MODEL_NOT_INSTALLED -> stringResource(R.string.imggen_model_missing)
                        ImageGenCompatibility.UNSUPPORTED_RAM -> stringResource(R.string.imggen_unsupported_ram)
                        ImageGenCompatibility.LIMITED_RESOLUTION_ONLY -> stringResource(R.string.imggen_limited_res, safeMaxDim)
                        ImageGenCompatibility.COMPATIBLE -> stringResource(R.string.imggen_compatible, safeMaxDim)
                    }
                    compatText?.let {
                        Text(text = it, style = MaterialTheme.typography.bodySmall, color = palette.inkSecondary)
                    }
                    if (state.llmWillUnloadBeforeRun) {
                        Text(
                            text = stringResource(R.string.imggen_llm_unload_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.inkSecondary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.models.forEach { m ->
                    FilterChip(
                        selected = m.spec.id == state.activeModelId,
                        onClick = { onSelectModel(m.spec.id) },
                        label = { Text(m.spec.displayName) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onImportModel(activeInstalled.spec.id) }) {
                    Text(stringResource(R.string.imggen_import_model))
                }
                if (activeInstalled.isInstalled) {
                    OutlinedButton(onClick = { onDeleteModel(activeInstalled.spec.id) }) {
                        Text(stringResource(R.string.imggen_delete_model), color = palette.dangerInk)
                    }
                }
            }

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it; onClearError() },
                label = { Text(stringResource(R.string.imggen_prompt_hint)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = negativePrompt,
                onValueChange = { negativePrompt = it },
                label = { Text(stringResource(R.string.imggen_negative_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(stringResource(R.string.imggen_resolution), color = palette.inkPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                resOptions.forEach { dim ->
                    FilterChip(
                        selected = selectedDim == dim,
                        onClick = { selectedDim = dim },
                        label = { Text("${dim}×${dim}") }
                    )
                }
            }
            Text(stringResource(R.string.imggen_steps, steps.toInt()), color = palette.inkPrimary)
            Slider(value = steps, onValueChange = { steps = it }, valueRange = 2f..20f)
            OutlinedTextField(
                value = seedDraft,
                onValueChange = { raw -> seedDraft = raw.filter { it.isDigit() } },
                label = { Text(stringResource(R.string.imggen_seed_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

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
                Text(phaseLabel, style = MaterialTheme.typography.bodySmall, color = palette.chromeHighlight)
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.imggen_cancel), color = palette.dangerInk)
                }
            } else {
                Button(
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
                    enabled = state.canGenerateNow && prompt.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentSilver,
                        contentColor = palette.backgroundCanvas
                    )
                ) {
                    Text(stringResource(R.string.imggen_generate))
                }
            }

            if (!state.lastError.isNullOrBlank()) {
                Text(
                    text = state.lastError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.dangerInk
                )
            }
        }
    }
}

private fun decodeClassicSampled(
    onOpenReadStream: (String) -> InputStream?,
    uriString: String,
    maxDimPx: Int
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    onOpenReadStream(uriString)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while ((bounds.outWidth / sample) > maxDimPx || (bounds.outHeight / sample) > maxDimPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return runCatching {
        onOpenReadStream(uriString)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.getOrNull()
}

private fun buildClassicColorMatrixArray(params: ImageEditParams): FloatArray {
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
