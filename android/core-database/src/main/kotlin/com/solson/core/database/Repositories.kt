package com.solson.core.database

import com.solson.core.model.AttachmentKind
import com.solson.core.model.ChatAttachment
import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.MemoryImportance
import com.solson.core.model.MemoryNote
import com.solson.core.model.MemoryTopic
import com.solson.core.model.MessageFeedback
import com.solson.core.model.MessageRole
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.UserMemoryProfile
import com.solson.core.model.VerifiedModelCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Executes a suspend database operation inside a single atomic transaction boundary.
 * Backed by Room's `withTransaction` in production; injectable for pure-JVM SQLite tests.
 */
interface DbTransactionRunner {
    suspend fun <T> runInTransaction(block: suspend () -> T): T

    object Direct : DbTransactionRunner {
        override suspend fun <T> runInTransaction(block: suspend () -> T): T = block()
    }
}

class ChatRepository(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct
) {
    fun observeConversations(): Flow<List<Conversation>> =
        conversationDao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        messageDao.observeForConversation(conversationId).map { list -> list.map { it.toDomain() } }

    suspend fun getAllConversations(): List<Conversation> =
        conversationDao.getAll().map { it.toDomain() }

    suspend fun getAllMessages(): List<ChatMessage> =
        messageDao.getAll().map { it.toDomain() }

    suspend fun getConversation(id: String): Conversation? =
        conversationDao.getById(id)?.toDomain()

    suspend fun getMessages(conversationId: String): List<ChatMessage> =
        messageDao.getForConversation(conversationId).map { it.toDomain() }

    suspend fun createConversation(
        titleFormatter: (Int) -> String,
        activeModelWireId: String?,
        isTemporary: Boolean = false
    ): Conversation = transactionRunner.runInTransaction {
        val nextSeq = conversationDao.getMaxSequenceNumber() + 1
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = titleFormatter(nextSeq),
            sequenceNumber = nextSeq,
            createdAtMillis = now,
            updatedAtMillis = now,
            activeModelWireId = activeModelWireId,
            isTemporary = isTemporary
        )
        conversationDao.upsert(entity)
        entity.toDomain()
    }

    /**
     * Creates an independent branched conversation carrying messages up to the chosen slice.
     * Returns the new conversation plus a map from oldMessageId -> newMessageId so attachments
     * can be cloned with independent DB ownership.
     */
    suspend fun createBranchedConversation(
        parentConversation: Conversation,
        parentMessageId: String,
        messagesToCopy: List<ChatMessage>,
        branchedFromSummary: String?,
        branchTitle: String,
        activeModelWireId: String?
    ): Pair<Conversation, Map<String, String>> = transactionRunner.runInTransaction {
        val nextSeq = conversationDao.getMaxSequenceNumber() + 1
        val now = System.currentTimeMillis()
        val newConvId = UUID.randomUUID().toString()
        val convEntity = ConversationEntity(
            id = newConvId,
            title = branchTitle.trim().ifEmpty { "${parentConversation.title} (Branch)" },
            sequenceNumber = nextSeq,
            createdAtMillis = now,
            updatedAtMillis = now,
            activeModelWireId = activeModelWireId ?: parentConversation.activeModelWireId,
            parentConversationId = parentConversation.id,
            parentMessageId = parentMessageId,
            branchedFromSummary = branchedFromSummary,
            isTemporary = parentConversation.isTemporary
        )
        conversationDao.upsert(convEntity)

        val idMap = LinkedHashMap<String, String>(messagesToCopy.size)
        val copiedEntities = messagesToCopy.map { msg ->
            val newMsgId = UUID.randomUUID().toString()
            idMap[msg.id] = newMsgId
            MessageEntity(
                id = newMsgId,
                conversationId = newConvId,
                role = msg.role.wireValue,
                content = msg.content,
                reasoningContent = msg.reasoningContent,
                createdAtMillis = msg.createdAtMillis,
                modelShortCode = msg.modelShortCode,
                tokensPerSecond = msg.tokensPerSecond,
                latencyMs = msg.latencyMs,
                feedback = msg.feedback.wireValue,
                isError = msg.isError
            )
        }
        if (copiedEntities.isNotEmpty()) {
            messageDao.upsertAll(copiedEntities)
        }
        convEntity.toDomain() to idMap
    }

    suspend fun renameConversation(conversationId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) {
            conversationDao.rename(conversationId, trimmed, System.currentTimeMillis())
        }
    }

    suspend fun deleteConversation(conversationId: String) {
        conversationDao.deleteById(conversationId)
    }

    suspend fun deleteTemporaryConversations() {
        conversationDao.deleteTemporary()
    }

    suspend fun deleteAllConversations() = transactionRunner.runInTransaction {
        messageDao.deleteAll()
        conversationDao.deleteAll()
    }

    suspend fun appendMessage(message: ChatMessage, activeModelWireId: String?) =
        transactionRunner.runInTransaction {
            messageDao.upsert(message.toEntity())
            conversationDao.touch(message.conversationId, message.createdAtMillis, activeModelWireId)
        }

    suspend fun updateMessage(message: ChatMessage) {
        messageDao.upsert(message.toEntity())
    }

    suspend fun setFeedback(messageId: String, feedback: MessageFeedback) {
        messageDao.setFeedback(messageId, feedback.wireValue)
    }

    suspend fun deleteMessage(messageId: String) {
        messageDao.deleteById(messageId)
    }

    suspend fun deleteFromTimestamp(conversationId: String, fromCreatedAt: Long) {
        messageDao.deleteFromTimestamp(conversationId, fromCreatedAt)
    }

    private fun ConversationEntity.toDomain() = Conversation(
        id = id,
        title = title,
        sequenceNumber = sequenceNumber,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        activeModelWireId = activeModelWireId,
        parentConversationId = parentConversationId,
        parentMessageId = parentMessageId,
        branchedFromSummary = branchedFromSummary,
        isTemporary = isTemporary
    )

    private fun MessageEntity.toDomain() = ChatMessage(
        id = id,
        conversationId = conversationId,
        role = MessageRole.fromWire(role),
        content = content,
        reasoningContent = reasoningContent,
        createdAtMillis = createdAtMillis,
        modelShortCode = modelShortCode,
        tokensPerSecond = tokensPerSecond,
        latencyMs = latencyMs,
        feedback = MessageFeedback.fromWire(feedback),
        isError = isError
    )

    private fun ChatMessage.toEntity() = MessageEntity(
        id = id,
        conversationId = conversationId,
        role = role.wireValue,
        content = content,
        reasoningContent = reasoningContent,
        createdAtMillis = createdAtMillis,
        modelShortCode = modelShortCode,
        tokensPerSecond = tokensPerSecond,
        latencyMs = latencyMs,
        feedback = feedback.wireValue,
        isError = isError
    )
}

class MemoryRepository(
    private val memoryDao: MemoryDao,
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct
) {
    fun observeProfile(): Flow<UserMemoryProfile> =
        memoryDao.observeProfile().map { entity ->
            entity?.let {
                UserMemoryProfile(
                    name = it.name,
                    userDescription = it.userDescription,
                    interestingTopic = it.interestingTopic,
                    generalCharacteristic = it.generalCharacteristic,
                    updatedAtMillis = it.updatedAtMillis
                )
            } ?: UserMemoryProfile()
        }

    fun observeNotes(): Flow<List<MemoryNote>> =
        memoryDao.observeNotes().map { list -> list.map { it.toDomain() } }

    suspend fun getProfile(): UserMemoryProfile =
        memoryDao.getProfile()?.let {
            UserMemoryProfile(
                name = it.name,
                userDescription = it.userDescription,
                interestingTopic = it.interestingTopic,
                generalCharacteristic = it.generalCharacteristic,
                updatedAtMillis = it.updatedAtMillis
            )
        } ?: UserMemoryProfile()

    suspend fun getNotes(): List<MemoryNote> =
        memoryDao.getNotes().map { it.toDomain() }

    suspend fun saveProfile(profile: UserMemoryProfile) {
        val now = System.currentTimeMillis()
        memoryDao.upsertProfile(
            UserMemoryProfileEntity(
                id = 1,
                name = profile.name.trim(),
                userDescription = profile.userDescription.trim(),
                interestingTopic = profile.interestingTopic.trim(),
                generalCharacteristic = profile.generalCharacteristic.trim(),
                updatedAtMillis = now
            )
        )
    }

    suspend fun upsertNote(
        id: String?,
        title: String,
        content: String,
        topic: MemoryTopic = MemoryTopic.GENERAL,
        importance: MemoryImportance = MemoryImportance.MEDIUM,
        conflictWithNoteId: String? = null,
        conflictSummary: String? = null,
        autoCaptured: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val noteId = id ?: UUID.randomUUID().toString()
        memoryDao.upsertNote(
            MemoryNoteEntity(
                id = noteId,
                title = title.trim(),
                content = content.trim(),
                createdAtMillis = now,
                updatedAtMillis = now,
                topic = topic.wireValue,
                importance = importance.wireValue,
                conflictWithNoteId = conflictWithNoteId,
                conflictSummary = conflictSummary,
                autoCaptured = autoCaptured
            )
        )
    }

    /**
     * Resolves a flagged memory conflict explicitly:
     * - keepNew = true  -> replaces old note content with the new note and removes conflict entry.
     * - keepNew = false -> keeps old note untouched and deletes the pending conflict entry.
     */
    suspend fun resolveConflict(conflictNoteId: String, keepNew: Boolean) =
        transactionRunner.runInTransaction {
            val all = memoryDao.getNotes()
            val pending = all.firstOrNull { it.id == conflictNoteId } ?: return@runInTransaction
            val existingId = pending.conflictWithNoteId
            if (keepNew) {
                if (!existingId.isNullOrBlank()) {
                    val existing = all.firstOrNull { it.id == existingId }
                    if (existing != null) {
                        memoryDao.upsertNote(
                            existing.copy(
                                title = pending.title,
                                content = pending.content,
                                topic = pending.topic,
                                importance = pending.importance,
                                conflictWithNoteId = null,
                                conflictSummary = null,
                                updatedAtMillis = System.currentTimeMillis()
                            )
                        )
                        memoryDao.deleteNote(pending.id)
                        return@runInTransaction
                    }
                }
                memoryDao.upsertNote(
                    pending.copy(
                        conflictWithNoteId = null,
                        conflictSummary = null,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                )
            } else {
                memoryDao.deleteNote(pending.id)
            }
        }

    suspend fun deleteNote(noteId: String) {
        memoryDao.deleteNote(noteId)
    }

    suspend fun clearAllMemory() = transactionRunner.runInTransaction {
        memoryDao.clearProfile()
        memoryDao.clearNotes()
    }

    private fun MemoryNoteEntity.toDomain() = MemoryNote(
        id = id,
        title = title,
        content = content,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        topic = MemoryTopic.fromWire(topic),
        importance = MemoryImportance.fromWire(importance),
        conflictWithNoteId = conflictWithNoteId,
        conflictSummary = conflictSummary,
        autoCaptured = autoCaptured
    )
}

class ModelRecordRepository(private val modelRecordDao: ModelRecordDao) {
    fun observeModelStates(): Flow<List<ModelState>> =
        modelRecordDao.observeAll().map { rows ->
            val byWire = rows.associateBy { it.wireId }
            VerifiedModelCatalog.ALL.map { spec ->
                val row = byWire[spec.id.wireId]
                if (row == null) {
                    ModelState(spec = spec, status = ModelDownloadStatus.NOT_DOWNLOADED)
                } else {
                    ModelState(
                        spec = spec,
                        status = runCatching { ModelDownloadStatus.valueOf(row.status) }
                            .getOrDefault(ModelDownloadStatus.NOT_DOWNLOADED),
                        downloadedBytes = row.downloadedBytes,
                        totalBytes = row.totalBytes.takeIf { it > 0L } ?: spec.expectedSizeBytes,
                        eTag = row.eTag,
                        verifiedSha256 = row.verifiedSha256,
                        verifiedNativeGguf = row.verifiedNativeGguf,
                        localFilePath = row.localFilePath,
                        errorReason = row.errorReason
                    )
                }
            }
        }

    suspend fun getModelState(modelId: ModelId): ModelState {
        val spec = VerifiedModelCatalog.byId(modelId)
        val row = modelRecordDao.getByWireId(modelId.wireId)
            ?: return ModelState(spec = spec, status = ModelDownloadStatus.NOT_DOWNLOADED)
        return ModelState(
            spec = spec,
            status = runCatching { ModelDownloadStatus.valueOf(row.status) }
                .getOrDefault(ModelDownloadStatus.NOT_DOWNLOADED),
            downloadedBytes = row.downloadedBytes,
            totalBytes = row.totalBytes.takeIf { it > 0L } ?: spec.expectedSizeBytes,
            eTag = row.eTag,
            verifiedSha256 = row.verifiedSha256,
            verifiedNativeGguf = row.verifiedNativeGguf,
            localFilePath = row.localFilePath,
            errorReason = row.errorReason
        )
    }

    suspend fun saveModelState(state: ModelState) {
        modelRecordDao.upsert(state.toEntity())
    }

    fun saveModelStateSync(state: ModelState) {
        modelRecordDao.upsertSync(state.toEntity())
    }

    private fun ModelState.toEntity() = ModelRecordEntity(
        wireId = spec.id.wireId,
        status = status.name,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        eTag = eTag,
        verifiedSha256 = verifiedSha256,
        verifiedNativeGguf = verifiedNativeGguf,
        localFilePath = localFilePath,
        errorReason = errorReason,
        updatedAtMillis = System.currentTimeMillis()
    )

    suspend fun clearModelRecord(modelId: ModelId) {
        modelRecordDao.deleteByWireId(modelId.wireId)
    }
}

class AttachmentRepository(private val attachmentDao: AttachmentDao) {
    fun observeForConversation(conversationId: String): Flow<List<ChatAttachment>> =
        attachmentDao.observeForConversation(conversationId).map { list -> list.map { it.toDomain() } }

    suspend fun getAll(): List<ChatAttachment> =
        attachmentDao.getAll().map { it.toDomain() }

    suspend fun getForConversation(conversationId: String): List<ChatAttachment> =
        attachmentDao.getForConversation(conversationId).map { it.toDomain() }

    suspend fun getForMessage(messageId: String): List<ChatAttachment> =
        attachmentDao.getForMessage(messageId).map { it.toDomain() }

    suspend fun getById(id: String): ChatAttachment? =
        attachmentDao.getById(id)?.toDomain()

    suspend fun countReferencesToPath(path: String): Int =
        attachmentDao.countByLocalPath(path) + attachmentDao.countByThumbnailPath(path)

    suspend fun getFilePathsForConversation(conversationId: String): List<String> =
        attachmentDao.getLocalPathsForConversation(conversationId) +
            attachmentDao.getThumbnailPathsForConversation(conversationId)

    suspend fun saveAll(attachments: List<ChatAttachment>) {
        if (attachments.isEmpty()) return
        attachmentDao.upsertAll(attachments.map { it.toEntity() })
    }

    suspend fun updateOcrText(id: String, ocrText: String?) {
        attachmentDao.updateOcrText(id, ocrText)
    }

    suspend fun updateVisualSummary(id: String, summary: String?) {
        attachmentDao.updateVisualSummary(id, summary)
    }

    suspend fun deleteById(id: String) {
        attachmentDao.deleteById(id)
    }

    suspend fun deleteForConversation(conversationId: String) {
        attachmentDao.deleteForConversation(conversationId)
    }

    suspend fun deleteAll() {
        attachmentDao.deleteAll()
    }

    private fun MessageAttachmentEntity.toDomain() = ChatAttachment(
        id = id,
        conversationId = conversationId,
        messageId = messageId,
        localPath = localPath,
        thumbnailPath = thumbnailPath,
        sourceUriString = sourceUriString,
        displayName = displayName,
        mimeType = mimeType,
        kind = AttachmentKind.fromWire(kind),
        sizeBytes = sizeBytes,
        widthPx = widthPx,
        heightPx = heightPx,
        durationMs = durationMs,
        sha256 = sha256,
        ocrText = ocrText,
        visualSummary = visualSummary,
        createdAtMillis = createdAtMillis
    )

    private fun ChatAttachment.toEntity() = MessageAttachmentEntity(
        id = id,
        conversationId = conversationId,
        messageId = messageId,
        localPath = localPath,
        thumbnailPath = thumbnailPath,
        sourceUriString = sourceUriString,
        displayName = displayName,
        mimeType = mimeType,
        kind = kind.wireValue,
        sizeBytes = sizeBytes,
        widthPx = widthPx,
        heightPx = heightPx,
        durationMs = durationMs,
        sha256 = sha256,
        ocrText = ocrText,
        visualSummary = visualSummary,
        createdAtMillis = createdAtMillis
    )
}
