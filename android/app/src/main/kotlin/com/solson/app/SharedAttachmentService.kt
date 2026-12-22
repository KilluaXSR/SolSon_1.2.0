package com.solson.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.solson.core.database.AttachmentRepository
import com.solson.core.experience.api.AttachmentState
import com.solson.core.experience.api.ChatAttachmentDraft
import com.solson.core.experience.api.ExperienceAttachmentPort
import com.solson.core.model.AttachmentKind
import com.solson.core.model.ChatAttachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Single non-UI owner for multimodal chat attachments across Fiber and Classic.
 *
 * Security & 4 GB RAM safeguards:
 * - Zero extra storage permissions (reads strictly through `content://` Photo Picker URIs).
 * - Validates supported MIME types & streaming magic bytes (JPEG, PNG, WebP, MP4, WebM, 3GP).
 * - Streams picked files into canonical-path-confined `filesDir/chat_attachments/` with size cap.
 * - Generates tiny bounded JPEG thumbnails in `filesDir/chat_attachments/thumbs/` for Recycler/Lazy UI.
 * - Cleans up staged draft files on removal and conversation attachment files on deletion.
 */
class SharedAttachmentService(
    private val context: Context,
    private val scope: CoroutineScope,
    private val attachmentRepository: AttachmentRepository
) : ExperienceAttachmentPort {

    private val attachmentsDir: File by lazy {
        File(context.filesDir, "chat_attachments").apply { mkdirs() }
    }
    private val thumbsDir: File by lazy {
        File(attachmentsDir, "thumbs").apply { mkdirs() }
    }

    private val _state = MutableStateFlow(AttachmentState())
    override val state: StateFlow<AttachmentState> = _state.asStateFlow()

    private val localPathCache = mutableMapOf<String, String>()

    override fun stagePickedMedia(
        uriStrings: List<String>,
        labels: List<String>,
        mimeTypes: List<String>
    ) {
        if (uriStrings.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            _state.update { it.copy(isImporting = true, lastError = null) }
            val currentCount = _state.value.pendingDrafts.size
            val remainingSlots = (MAX_ATTACHMENTS_PER_MESSAGE - currentCount).coerceAtLeast(0)
            if (remainingSlots == 0) {
                _state.update {
                    it.copy(
                        isImporting = false,
                        lastError = "Maximum $MAX_ATTACHMENTS_PER_MESSAGE attachments per message."
                    )
                }
                return@launch
            }

            val added = mutableListOf<ChatAttachmentDraft>()
            var lastErr: String? = null

            uriStrings.take(remainingSlots).forEachIndexed { idx, rawUri ->
                runCatching {
                    val uri = Uri.parse(rawUri)
                    require(uri.scheme == "content") { "Only content:// media URIs are supported." }
                    val mime = mimeTypes.getOrNull(idx)?.takeIf { it.isNotBlank() }
                        ?: context.contentResolver.getType(uri)
                        ?: ""
                    val kind = classifySupportedMime(mime)
                        ?: error("Unsupported media format (${mime.ifBlank { "unknown" }}). Use JPEG, PNG, WebP, or MP4/WebM.")

                    val displayName = labels.getOrNull(idx)?.takeIf { it.isNotBlank() }
                        ?: queryDisplayName(uri)
                        ?: if (kind == AttachmentKind.VIDEO) "video_${idx + 1}.mp4" else "image_${idx + 1}.jpg"

                    val maxBytes = if (kind == AttachmentKind.VIDEO) MAX_VIDEO_BYTES else MAX_IMAGE_BYTES
                    val ext = extensionForMime(mime, kind)
                    val id = "att_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    val destFile = File(attachmentsDir, "$id.$ext")
                    ensureConfined(attachmentsDir, destFile)

                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalCopied = 0L
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Unable to open selected media stream.")
                    input.use { stream ->
                        FileOutputStream(destFile).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = stream.read(buf)
                                if (read <= 0) break
                                totalCopied += read
                                if (totalCopied > maxBytes) {
                                    throw IllegalStateException(
                                        "File exceeds safe local limit (${maxBytes / (1024 * 1024)} MB)."
                                    )
                                }
                                fos.write(buf, 0, read)
                                digest.update(buf, 0, read)
                            }
                            fos.flush()
                        }
                    }

                    if (totalCopied <= 0L) {
                        destFile.delete()
                        error("Selected media file is empty.")
                    }
                    if (!verifyMagicBytes(destFile, kind)) {
                        destFile.delete()
                        error("File header does not match a valid ${kind.wireValue} format.")
                    }

                    val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    val (w, h, durationMs, thumbFile) = extractMetadataAndThumb(id, destFile, kind)

                    val draft = ChatAttachmentDraft(
                        id = id,
                        localPath = destFile.canonicalPath,
                        thumbnailPath = thumbFile?.canonicalPath,
                        sourceUriString = rawUri,
                        displayName = displayName.take(80),
                        mimeType = mime.ifBlank { if (kind == AttachmentKind.VIDEO) "video/mp4" else "image/jpeg" },
                        kind = kind,
                        sizeBytes = totalCopied,
                        widthPx = w,
                        heightPx = h,
                        durationMs = durationMs,
                        sha256 = sha256
                    )
                    synchronized(localPathCache) {
                        localPathCache[id] = draft.localPath
                    }
                    added += draft
                }.onFailure { err ->
                    lastErr = err.message ?: "Failed to attach media."
                }
            }

            _state.update { cur ->
                cur.copy(
                    pendingDrafts = cur.pendingDrafts + added,
                    isImporting = false,
                    lastError = lastErr
                )
            }
        }
    }

    override fun removePendingDraft(draftId: String) {
        val removed = _state.value.pendingDrafts.firstOrNull { it.id == draftId }
        _state.update { cur ->
            cur.copy(pendingDrafts = cur.pendingDrafts.filterNot { it.id == draftId })
        }
        if (removed != null) {
            scope.launch(Dispatchers.IO) {
                deleteConfinedSafe(removed.localPath)
                removed.thumbnailPath?.let { deleteConfinedSafe(it) }
            }
        }
    }

    override fun clearPendingDrafts() {
        val toDelete = _state.value.pendingDrafts
        _state.update { it.copy(pendingDrafts = emptyList()) }
        if (toDelete.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                toDelete.forEach { d ->
                    deleteConfinedSafe(d.localPath)
                    d.thumbnailPath?.let { deleteConfinedSafe(it) }
                }
            }
        }
    }

    /** Atomically drains pending drafts when a chat message is sent (files are retained). */
    fun consumePendingDraftsForMessage(conversationId: String, messageId: String): List<ChatAttachment> {
        val drained = _state.value.pendingDrafts
        if (drained.isEmpty()) return emptyList()
        _state.update { it.copy(pendingDrafts = emptyList(), lastError = null) }
        val now = System.currentTimeMillis()
        val entities = drained.map { d ->
            ChatAttachment(
                id = d.id,
                conversationId = conversationId,
                messageId = messageId,
                localPath = d.localPath,
                thumbnailPath = d.thumbnailPath,
                sourceUriString = d.sourceUriString,
                displayName = d.displayName,
                mimeType = d.mimeType,
                kind = d.kind,
                sizeBytes = d.sizeBytes,
                widthPx = d.widthPx,
                heightPx = d.heightPx,
                durationMs = d.durationMs,
                sha256 = d.sha256,
                createdAtMillis = now
            )
        }
        _state.update { cur ->
            cur.copy(attachmentsByMessage = cur.attachmentsByMessage + (messageId to entities))
        }
        return entities
    }

    fun loadConversationAttachments(conversationId: String) {
        scope.launch(Dispatchers.IO) {
            val all = attachmentRepository.getForConversation(conversationId)
            synchronized(localPathCache) {
                all.forEach { localPathCache[it.id] = it.localPath }
            }
            val grouped = all.groupBy { it.messageId }
            _state.update { cur ->
                cur.copy(attachmentsByMessage = cur.attachmentsByMessage + grouped)
            }
        }
    }

    suspend fun deleteFilesForConversation(conversationId: String) = withContext(Dispatchers.IO) {
        val entities = attachmentRepository.getForConversation(conversationId)
        val idsToRemove = entities.map { it.id }.toSet()
        val msgIdsToRemove = entities.map { it.messageId }.toSet()
        val paths = attachmentRepository.getFilePathsForConversation(conversationId).distinct()
        paths.forEach { path ->
            // Safe across branched conversations: delete disk file only if no other DB row still references it.
            val refCount = attachmentRepository.countReferencesToPath(path)
            val refsInDeleted = entities.count { it.localPath == path || it.thumbnailPath == path }
            if (refCount <= refsInDeleted) {
                deleteConfinedSafe(path)
            }
        }
        synchronized(localPathCache) {
            idsToRemove.forEach { localPathCache.remove(it) }
        }
        if (msgIdsToRemove.isNotEmpty()) {
            _state.update { cur ->
                cur.copy(attachmentsByMessage = cur.attachmentsByMessage - msgIdsToRemove)
            }
        }
    }

    suspend fun cloneAttachmentsForBranch(
        sourceConversationId: String,
        targetConversationId: String,
        messageIdMap: Map<String, String>
    ) {
        if (messageIdMap.isEmpty()) return
        val sourceItems = attachmentRepository.getForConversation(sourceConversationId)
        val cloned = sourceItems.mapNotNull { att ->
            val newMsgId = messageIdMap[att.messageId] ?: return@mapNotNull null
            att.copy(
                id = "att_${UUID.randomUUID().toString().replace("-", "").take(16)}",
                conversationId = targetConversationId,
                messageId = newMsgId
            )
        }
        if (cloned.isNotEmpty()) {
            attachmentRepository.saveAll(cloned)
            synchronized(localPathCache) {
                cloned.forEach { localPathCache[it.id] = it.localPath }
            }
        }
    }

    suspend fun deleteAllAttachmentFilesAndRows() {
        attachmentRepository.deleteAll()
        synchronized(localPathCache) { localPathCache.clear() }
        _state.update { it.copy(pendingDrafts = emptyList(), attachmentsByMessage = emptyMap()) }
        runCatching {
            attachmentsDir.listFiles()?.forEach { f ->
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
            thumbsDir.mkdirs()
        }
    }

    override fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    override fun resolveLocalFile(attachmentId: String): String? {
        synchronized(localPathCache) {
            localPathCache[attachmentId]?.let { return it }
        }
        return _state.value.pendingDrafts.firstOrNull { it.id == attachmentId }?.localPath
            ?: _state.value.attachmentsByMessage.values.flatten().firstOrNull { it.id == attachmentId }?.localPath
    }

    suspend fun resolveAttachmentEntity(attachmentId: String): ChatAttachment? {
        return _state.value.attachmentsByMessage.values.flatten().firstOrNull { it.id == attachmentId }
            ?: attachmentRepository.getById(attachmentId)
    }

    private fun extractMetadataAndThumb(
        id: String,
        file: File,
        kind: AttachmentKind
    ): Quadruple<Int, Int, Long, File?> {
        return if (kind == AttachmentKind.IMAGE) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val thumb = generateImageThumb(id, file)
            Quadruple(bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0), 0L, thumb)
        } else {
            val (w, h, durationMs) = VideoFrameSampler.readVideoMetadata(file)
            val thumb = generateVideoThumb(id, file)
            Quadruple(w, h, durationMs, thumb)
        }
    }

    private fun generateImageThumb(id: String, file: File): File? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > MAX_IMAGE_DIMENSION_PX || bounds.outHeight > MAX_IMAGE_DIMENSION_PX
        ) return null
        var sample = 1
        while ((bounds.outWidth / sample) > THUMB_EDGE_PX || (bounds.outHeight / sample) > THUMB_EDGE_PX) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        try {
            val out = File(thumbsDir, "${id}_thumb.jpg")
            ensureConfined(thumbsDir, out)
            FileOutputStream(out).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, fos)
                fos.flush()
            }
            out
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }.getOrNull()

    private fun generateVideoThumb(id: String, file: File): File? = runCatching {
        val sampled = VideoFrameSampler.sampleVideoFramesAsRgb24(file, maxFrames = 1, maxEdgePx = THUMB_EDGE_PX)
            .firstOrNull() ?: return null
        val argb = IntArray(sampled.width * sampled.height)
        var s = 0
        for (i in argb.indices) {
            val r = sampled.rgbBytes[s++].toInt() and 0xFF
            val g = sampled.rgbBytes[s++].toInt() and 0xFF
            val b = sampled.rgbBytes[s++].toInt() and 0xFF
            argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bmp = Bitmap.createBitmap(argb, sampled.width, sampled.height, Bitmap.Config.ARGB_8888)
        try {
            val out = File(thumbsDir, "${id}_thumb.jpg")
            ensureConfined(thumbsDir, out)
            FileOutputStream(out).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, fos)
                fos.flush()
            }
            out
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }.getOrNull()

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun classifySupportedMime(mime: String): AttachmentKind? {
        val lower = mime.lowercase()
        return when (lower) {
            "image/jpeg", "image/jpg", "image/png", "image/webp" -> AttachmentKind.IMAGE
            "video/mp4", "video/webm", "video/3gpp", "video/quicktime" -> AttachmentKind.VIDEO
            else -> null
        }
    }

    private fun extensionForMime(mime: String, kind: AttachmentKind): String = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "video/webm" -> "webm"
        "video/3gpp" -> "3gp"
        "image/jpeg", "image/jpg" -> "jpg"
        else -> if (kind == AttachmentKind.VIDEO) "mp4" else "jpg"
    }

    private fun verifyMagicBytes(file: File, kind: AttachmentKind): Boolean = runCatching {
        val head = ByteArray(16)
        val n = FileInputStream(file).use { it.read(head) }
        if (n < 8) return false
        if (kind == AttachmentKind.IMAGE) {
            val isJpeg = (head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte())
            val isPng = (head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte())
            val isWebp = (n >= 12 &&
                head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
                head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
                head[8] == 'W'.code.toByte() && head[9] == 'E'.code.toByte() &&
                head[10] == 'B'.code.toByte() && head[11] == 'P'.code.toByte())
            isJpeg || isPng || isWebp
        } else {
            val hasFtyp = (n >= 8 &&
                head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte())
            val isEbml = (head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte())
            hasFtyp || isEbml
        }
    }.getOrDefault(false)

    private fun deleteConfinedSafe(path: String) {
        runCatching {
            val f = File(path)
            ensureConfined(attachmentsDir, f)
            if (f.exists()) f.delete()
        }
    }

    private fun ensureConfined(baseDir: File, file: File) {
        val baseCanonical = baseDir.canonicalPath + File.separator
        val targetCanonical = file.canonicalPath
        require(targetCanonical.startsWith(baseCanonical)) {
            "Rejected attachment path outside app-private directory"
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        const val MAX_ATTACHMENTS_PER_MESSAGE = 4
        const val MAX_IMAGE_BYTES = 18L * 1024L * 1024L // 18 MB per image
        const val MAX_VIDEO_BYTES = 80L * 1024L * 1024L // 80 MB per video
        const val MAX_IMAGE_DIMENSION_PX = 16_384
        const val THUMB_EDGE_PX = 256
    }
}
