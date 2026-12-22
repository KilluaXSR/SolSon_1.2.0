package com.solson.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.solson.core.experience.api.ExperienceImageEditState
import com.solson.core.experience.api.ExperienceMediaItem
import com.solson.core.experience.api.ExperienceMediaKind
import com.solson.core.experience.api.ExperienceMediaNotice
import com.solson.core.experience.api.ExperienceMediaSource
import com.solson.core.experience.api.ExperienceMediaState
import com.solson.core.experience.api.ImageEditParams
import com.solson.core.experience.api.ImageEditPreset
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.BudgetDecision
import com.solson.core.resources.CoordinatedResult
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

/**
 * Single non-UI owner of app media discovery (photos & videos), selection tracking,
 * permission checks, URI accessibility validation, non-destructive removal,
 * validated read-only stream access, and real on-device non-destructive image editing.
 *
 * Strictly confines edited outputs to `filesDir/edited_media/` and generated outputs
 * to `filesDir/generated_media/`. Never deletes or overwrites original user files.
 */
class SharedMediaService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val workloadCoordinator: WorkloadCoordinator? = null,
    private val isLlmLoaded: () -> Boolean = { false },
    private val unloadLlm: suspend () -> Boolean = { false }
) {
    private val editedMediaDir: File by lazy {
        File(context.filesDir, "edited_media").apply { mkdirs() }
    }
    private val generatedMediaDir: File by lazy {
        File(context.filesDir, "generated_media").apply { mkdirs() }
    }

    private val _state = MutableStateFlow(
        ExperienceMediaState(
            hasGalleryReadPermission = hasImageReadPermission(),
            hasVideoReadPermission = hasVideoReadPermission()
        )
    )
    val state: StateFlow<ExperienceMediaState> = _state.asStateFlow()

    private var activeEditJob: Job? = null

    init {
        loadSavedEditedCopies()
    }

    fun registerPickedMedia(
        uriStrings: List<String>,
        labels: List<String>,
        mimeTypes: List<String> = emptyList()
    ) {
        if (uriStrings.isEmpty()) return
        val incoming = uriStrings.mapIndexedNotNull { idx, raw ->
            val parsed = runCatching { Uri.parse(raw) }.getOrNull() ?: return@mapIndexedNotNull null
            if (!raw.startsWith("content://")) return@mapIndexedNotNull null
            val mime = mimeTypes.getOrNull(idx)
                ?: runCatching { context.contentResolver.getType(parsed) }.getOrNull()
            val kind = if (mime?.startsWith("video/") == true) {
                ExperienceMediaKind.VIDEO
            } else {
                ExperienceMediaKind.IMAGE
            }
            val label = labels.getOrNull(idx)?.takeIf { it.isNotBlank() }
                ?: parsed.lastPathSegment
                ?: if (kind == ExperienceMediaKind.VIDEO) "Video ${idx + 1}" else "Image ${idx + 1}"
            val accessible = isUriReadable(raw)
            ExperienceMediaItem(
                id = raw,
                uriString = raw,
                label = label,
                source = ExperienceMediaSource.PHOTO_PICKER,
                kind = kind,
                isAccessible = accessible,
                mimeType = mime
            )
        }
        if (incoming.isEmpty()) return
        val anyUnavailable = incoming.any { !it.isAccessible }
        _state.update { cur ->
            val merged = (incoming + cur.items).distinctBy { it.uriString }
            cur.copy(
                items = merged,
                notice = if (anyUnavailable) ExperienceMediaNotice.ITEM_UNAVAILABLE else ExperienceMediaNotice.NONE
            )
        }
    }

    fun onGalleryPermissionResult(granted: Boolean) {
        val imgPerm = hasImageReadPermission()
        val vidPerm = hasVideoReadPermission()
        _state.update {
            it.copy(
                hasGalleryReadPermission = granted || imgPerm,
                hasVideoReadPermission = vidPerm,
                notice = if (granted || imgPerm || vidPerm) {
                    ExperienceMediaNotice.NONE
                } else {
                    ExperienceMediaNotice.READ_PERMISSION_REQUIRED
                }
            )
        }
        if (granted || imgPerm || vidPerm) {
            refreshDeviceGallery()
        }
    }

    fun refreshDeviceGallery() {
        val imgGranted = hasImageReadPermission()
        val vidGranted = hasVideoReadPermission()
        if (!imgGranted && !vidGranted) {
            _state.update {
                it.copy(
                    hasGalleryReadPermission = false,
                    hasVideoReadPermission = false,
                    notice = ExperienceMediaNotice.READ_PERMISSION_REQUIRED
                )
            }
            return
        }
        _state.update {
            it.copy(
                isLoading = true,
                hasGalleryReadPermission = imgGranted,
                hasVideoReadPermission = vidGranted,
                notice = ExperienceMediaNotice.NONE
            )
        }
        scope.launch {
            val result = runCatching { queryDeviceGallery(imgGranted, vidGranted, maxItems = 48) }
            result.onSuccess { galleryItems ->
                _state.update { cur ->
                    val preserved = cur.items.filter {
                        it.source == ExperienceMediaSource.PHOTO_PICKER ||
                            it.source == ExperienceMediaSource.LOCAL_EDITED ||
                            it.source == ExperienceMediaSource.LOCAL_GENERATED
                    }
                    cur.copy(
                        items = (preserved + galleryItems).distinctBy { it.uriString },
                        isLoading = false,
                        notice = ExperienceMediaNotice.NONE
                    )
                }
            }.onFailure {
                _state.update { cur ->
                    cur.copy(isLoading = false, notice = ExperienceMediaNotice.GALLERY_LOAD_FAILED)
                }
            }
        }
    }

    /** Re-validates readability of all tracked entries without deleting any user files. */
    fun validateTrackedItems() {
        scope.launch(Dispatchers.IO) {
            val snapshot = _state.value.items
            if (snapshot.isEmpty()) return@launch
            val validated = snapshot.map { item ->
                item.copy(isAccessible = isUriReadable(item.uriString))
            }
            val anyUnavailable = validated.any { !it.isAccessible }
            _state.update { cur ->
                cur.copy(
                    items = validated,
                    notice = if (anyUnavailable) ExperienceMediaNotice.ITEM_UNAVAILABLE else ExperienceMediaNotice.NONE
                )
            }
        }
    }

    /**
     * Removes an entry from the app's tracked selection list without deleting OS device files.
     * Note: app-private edited copies inside `filesDir/edited_media` are also left safe
     * unless the user explicitly chooses to clear app data.
     */
    fun removeMediaItem(mediaId: String) {
        _state.update { cur ->
            cur.copy(items = cur.items.filterNot { it.id == mediaId })
        }
    }

    fun clearMediaNotice() {
        _state.update { it.copy(notice = ExperienceMediaNotice.NONE) }
    }

    fun clearImageEditState() {
        _state.update { it.copy(imageEdit = ExperienceImageEditState()) }
    }

    fun cancelImageEdit() {
        activeEditJob?.cancel()
        activeEditJob = null
        _state.update {
            it.copy(imageEdit = ExperienceImageEditState(isProcessing = false, progress = 0f))
        }
    }

    /**
     * Genuine on-device image editing backend using bounded Bitmap sampling (max 1024px edge
     * for 4 GB RAM safety), native ColorMatrix filters/adjustments, rotate/flip transforms,
     * and non-destructive JPEG output stored strictly in app-private `filesDir/edited_media/`.
     */
    fun applyLocalImageEdit(mediaId: String, params: ImageEditParams) {
        if (activeEditJob?.isActive == true) return
        val sourceItem = _state.value.items.firstOrNull { it.id == mediaId } ?: run {
            _state.update {
                it.copy(
                    notice = ExperienceMediaNotice.ITEM_UNAVAILABLE,
                    imageEdit = ExperienceImageEditState(lastError = "Source image not found")
                )
            }
            return
        }
        if (sourceItem.kind != ExperienceMediaKind.IMAGE) {
            _state.update {
                it.copy(
                    notice = ExperienceMediaNotice.EDIT_FAILED,
                    imageEdit = ExperienceImageEditState(lastError = "Only images can be edited locally")
                )
            }
            return
        }

        activeEditJob = scope.launch {
            _state.update {
                it.copy(
                    notice = ExperienceMediaNotice.NONE,
                    imageEdit = ExperienceImageEditState(isProcessing = true, progress = 0.15f)
                )
            }
            try {
                val savedItem = withContext(Dispatchers.IO) {
                    val runEdit: suspend (Int) -> ExperienceMediaItem = { maxEdgePx ->
                        val sourceBitmap = decodeBoundedBitmap(sourceItem.uriString, maxDimPx = maxEdgePx)
                            ?: error("Could not decode source image")
                        _state.update { it.copy(imageEdit = it.imageEdit.copy(progress = 0.45f)) }

                        val transformed = try {
                            applyTransformsAndColor(sourceBitmap, params)
                        } finally {
                            if (!sourceBitmap.isRecycled) sourceBitmap.recycle()
                        }
                        _state.update { it.copy(imageEdit = it.imageEdit.copy(progress = 0.8f)) }

                        val outId = "edit_${UUID.randomUUID().toString().take(8)}"
                        val outFile = File(editedMediaDir, "$outId.jpg")
                        ensureConfinedToAppMediaDir(outFile)
                        try {
                            FileOutputStream(outFile).use { fos ->
                                check(transformed.compress(Bitmap.CompressFormat.JPEG, 92, fos)) {
                                    "Failed to encode JPEG"
                                }
                                fos.flush()
                            }
                        } finally {
                            if (!transformed.isRecycled) transformed.recycle()
                        }

                        val baseName = sourceItem.label.substringBeforeLast('.').take(28).ifBlank { "Image" }
                        val uriStr = Uri.fromFile(outFile).toString()
                        ExperienceMediaItem(
                            id = uriStr,
                            uriString = uriStr,
                            label = "${baseName}_edited.jpg",
                            source = ExperienceMediaSource.LOCAL_EDITED,
                            kind = ExperienceMediaKind.IMAGE,
                            isAccessible = true,
                            mimeType = "image/jpeg"
                        )
                    }

                    val coord = workloadCoordinator
                    if (coord != null) {
                        val req = TaskRequirement(
                            taskId = "local_image_edit",
                            requiredPeakMb = 128L,
                            degradedPeakMb = 64L,
                            requiresExclusiveEngine = false,
                            label = "Local Image Edit"
                        )
                        when (
                            val res = coord.runWithBudget(
                                kind = ActiveWorkloadKind.IMAGE_EDIT,
                                requirement = req,
                                isLlmLoaded = isLlmLoaded,
                                unloadLlm = unloadLlm
                            ) { decision ->
                                val maxDim = if (decision is BudgetDecision.AllowedDegraded) 768 else 1024
                                try {
                                    runEdit(maxDim)
                                } catch (_: OutOfMemoryError) {
                                    runEdit(768)
                                }
                            }
                        ) {
                            is CoordinatedResult.Executed -> res.value
                            is CoordinatedResult.BudgetRejected ->
                                error("Insufficient safe RAM for image editing (${res.decision.calculation.taskCeilingMb} MB free budget)")
                            is CoordinatedResult.Busy ->
                                error("Another heavy task is running (${res.currentWorkload})")
                        }
                    } else {
                        try {
                            runEdit(1024)
                        } catch (_: OutOfMemoryError) {
                            runEdit(768)
                        }
                    }
                }

                _state.update { cur ->
                    cur.copy(
                        items = (listOf(savedItem) + cur.items).distinctBy { it.uriString },
                        notice = ExperienceMediaNotice.EDIT_SAVED,
                        imageEdit = ExperienceImageEditState(
                            isProcessing = false,
                            progress = 1f,
                            lastSavedMediaId = savedItem.id
                        )
                    )
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(imageEdit = ExperienceImageEditState(isProcessing = false, progress = 0f))
                }
            } catch (err: Throwable) {
                _state.update {
                    it.copy(
                        notice = ExperienceMediaNotice.EDIT_FAILED,
                        imageEdit = ExperienceImageEditState(
                            isProcessing = false,
                            progress = 0f,
                            lastError = err.message ?: "Image edit failed"
                        )
                    )
                }
            } finally {
                activeEditJob = null
            }
        }
    }

    /** Registers a real locally generated output stored inside `filesDir/generated_media/`. */
    fun registerGeneratedMedia(file: File, label: String): ExperienceMediaItem? {
        return runCatching {
            ensureConfinedToAppMediaDir(file)
            if (!file.exists() || !file.isFile || file.length() <= 0L) return null
            val uriStr = Uri.fromFile(file).toString()
            val item = ExperienceMediaItem(
                id = uriStr,
                uriString = uriStr,
                label = label,
                source = ExperienceMediaSource.LOCAL_GENERATED,
                kind = ExperienceMediaKind.IMAGE,
                isAccessible = true,
                mimeType = if (file.extension.equals("png", ignoreCase = true)) "image/png" else "image/jpeg"
            )
            _state.update { cur ->
                cur.copy(items = (listOf(item) + cur.items).distinctBy { it.uriString })
            }
            item
        }.getOrNull()
    }

    /**
     * Opens a validated read-only stream strictly for tracked `content://` URIs
     * OR app-private `file://` items confined inside `filesDir/edited_media/` or `filesDir/generated_media/`.
     */
    fun openReadStream(uriString: String): InputStream? {
        val tracked = _state.value.items.any { it.uriString == uriString }
        if (!tracked) return null
        return openValidatedStreamUnchecked(uriString)
    }

    private fun openValidatedStreamUnchecked(uriString: String): InputStream? {
        return when {
            uriString.startsWith("content://") -> runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriString))
            }.getOrNull()
            uriString.startsWith("file://") -> runCatching {
                val path = Uri.parse(uriString).path ?: return null
                val file = File(path)
                ensureConfinedToAppMediaDir(file)
                if (!file.exists() || !file.isFile) return null
                FileInputStream(file)
            }.getOrNull()
            else -> null
        }
    }

    private fun isUriReadable(uriString: String): Boolean {
        return runCatching {
            openValidatedStreamUnchecked(uriString)?.use { true } ?: false
        }.getOrDefault(false)
    }

    private fun ensureConfinedToAppMediaDir(file: File) {
        val editedCanonical = editedMediaDir.canonicalPath + File.separator
        val generatedCanonical = generatedMediaDir.canonicalPath + File.separator
        val targetCanonical = file.canonicalPath
        require(
            targetCanonical.startsWith(editedCanonical) ||
                targetCanonical.startsWith(generatedCanonical)
        ) {
            "Rejected file path outside app-private media directories"
        }
    }

    private fun loadSavedEditedCopies() {
        scope.launch(Dispatchers.IO) {
            val editedFiles = editedMediaDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("jpg", ignoreCase = true) && it.length() > 0L }
                ?.map { it to ExperienceMediaSource.LOCAL_EDITED }
                .orEmpty()
            val generatedFiles = generatedMediaDir.listFiles()
                ?.filter {
                    it.isFile &&
                        (it.extension.equals("png", ignoreCase = true) ||
                            it.extension.equals("jpg", ignoreCase = true)) &&
                        it.length() > 0L
                }
                ?.map { it to ExperienceMediaSource.LOCAL_GENERATED }
                .orEmpty()
            val combined = (editedFiles + generatedFiles)
                .sortedByDescending { it.first.lastModified() }
            if (combined.isEmpty()) return@launch
            val loaded = combined.map { (file, source) ->
                val uriStr = Uri.fromFile(file).toString()
                ExperienceMediaItem(
                    id = uriStr,
                    uriString = uriStr,
                    label = file.name,
                    source = source,
                    kind = ExperienceMediaKind.IMAGE,
                    isAccessible = true,
                    mimeType = if (file.extension.equals("png", ignoreCase = true)) "image/png" else "image/jpeg"
                )
            }
            _state.update { cur ->
                cur.copy(items = (loaded + cur.items).distinctBy { it.uriString })
            }
        }
    }

    private fun decodeBoundedBitmap(uriString: String, maxDimPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openValidatedStreamUnchecked(uriString)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while ((bounds.outWidth / sample) > maxDimPx || (bounds.outHeight / sample) > maxDimPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return openValidatedStreamUnchecked(uriString)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }

    private fun applyTransformsAndColor(source: Bitmap, params: ImageEditParams): Bitmap {
        val matrix = Matrix()
        val turns = ((params.rotationQuarterTurns % 4) + 4) % 4
        if (params.flipHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        if (turns != 0) {
            matrix.postRotate(turns * 90f)
        }
        val oriented = if (!matrix.isIdentity) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }
        val output = Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(params))
        }
        canvas.drawBitmap(oriented, 0f, 0f, paint)
        if (oriented !== output && !oriented.isRecycled) {
            oriented.recycle()
        }
        return output
    }

    private fun hasImageReadPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasVideoReadPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun queryDeviceGallery(
        includeImages: Boolean,
        includeVideos: Boolean,
        maxItems: Int
    ): List<ExperienceMediaItem> = withContext(Dispatchers.IO) {
        val out = mutableListOf<ExperienceMediaItem>()
        if (includeImages) {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE
            )
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                var count = 0
                while (cursor.moveToNext() && count < maxItems) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Photo"
                    val mime = cursor.getString(mimeCol) ?: "image/*"
                    val uriStr = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    ).toString()
                    out += ExperienceMediaItem(
                        id = uriStr,
                        uriString = uriStr,
                        label = name,
                        source = ExperienceMediaSource.DEVICE_GALLERY,
                        kind = ExperienceMediaKind.IMAGE,
                        isAccessible = true,
                        mimeType = mime
                    )
                    count++
                }
            }
        }
        if (includeVideos) {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.MIME_TYPE
            )
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                var count = 0
                val videoLimit = maxOf(12, maxItems / 3)
                while (cursor.moveToNext() && count < videoLimit) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Video"
                    val mime = cursor.getString(mimeCol) ?: "video/*"
                    val uriStr = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id
                    ).toString()
                    out += ExperienceMediaItem(
                        id = uriStr,
                        uriString = uriStr,
                        label = name,
                        source = ExperienceMediaSource.DEVICE_GALLERY,
                        kind = ExperienceMediaKind.VIDEO,
                        isAccessible = true,
                        mimeType = mime
                    )
                    count++
                }
            }
        }
        out
    }

    companion object {
        /** Builds the exact ColorMatrix used both for live preview and final saved output. */
        fun buildColorMatrix(params: ImageEditParams): ColorMatrix {
            var sat = params.saturation.coerceIn(0f, 2f)
            var contrast = params.contrast.coerceIn(0.5f, 1.8f)
            var bright = params.brightness.coerceIn(-0.4f, 0.4f) * 255f
            var warmth = params.warmth.coerceIn(-0.5f, 0.5f) * 40f

            when (params.preset) {
                ImageEditPreset.ORIGINAL -> Unit
                ImageEditPreset.TITANIUM_MONO -> {
                    sat = 0f
                    contrast = (contrast * 1.12f).coerceIn(0.5f, 1.8f)
                    bright += 4f
                }
                ImageEditPreset.SILVER_CONTRAST -> {
                    sat = (sat * 0.65f).coerceIn(0f, 2f)
                    contrast = (contrast * 1.28f).coerceIn(0.5f, 1.8f)
                }
                ImageEditPreset.WARM_CERAMIC -> {
                    warmth += 18f
                    sat = (sat * 0.92f).coerceIn(0f, 2f)
                    bright += 6f
                }
                ImageEditPreset.OPTICAL_COOL -> {
                    warmth -= 18f
                    contrast = (contrast * 1.08f).coerceIn(0.5f, 1.8f)
                }
            }

            val out = ColorMatrix()
            val satMatrix = ColorMatrix().apply { setSaturation(sat) }
            out.postConcat(satMatrix)

            val translate = (-0.5f * contrast + 0.5f) * 255f + bright
            val toneMatrix = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, translate + warmth,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate - warmth,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            out.postConcat(toneMatrix)
            return out
        }
    }
}
