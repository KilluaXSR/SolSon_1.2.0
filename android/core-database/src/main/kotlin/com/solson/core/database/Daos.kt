package com.solson.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAtMillis DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Query("SELECT COALESCE(MAX(sequenceNumber), 0) FROM conversations")
    suspend fun getMaxSequenceNumber(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAtMillis = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAtMillis = :updatedAt, activeModelWireId = :modelWireId WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long, modelWireId: String?)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversations WHERE isTemporary = 1")
    suspend fun deleteTemporary()

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()

    @Query("SELECT * FROM conversations ORDER BY updatedAtMillis DESC")
    suspend fun getAll(): List<ConversationEntity>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAtMillis ASC")
    fun observeForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAtMillis ASC")
    suspend fun getForConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY createdAtMillis ASC")
    suspend fun getAll(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<MessageEntity>)

    @Query("UPDATE messages SET feedback = :feedback WHERE id = :messageId")
    suspend fun setFeedback(messageId: String, feedback: Int)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteById(messageId: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND createdAtMillis >= :fromCreatedAt")
    suspend fun deleteFromTimestamp(conversationId: String, fromCreatedAt: Long)

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM user_memory_profile WHERE id = 1 LIMIT 1")
    fun observeProfile(): Flow<UserMemoryProfileEntity?>

    @Query("SELECT * FROM user_memory_profile WHERE id = 1 LIMIT 1")
    suspend fun getProfile(): UserMemoryProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(entity: UserMemoryProfileEntity)

    @Query("DELETE FROM user_memory_profile")
    suspend fun clearProfile()

    @Query("SELECT * FROM memory_notes ORDER BY updatedAtMillis DESC")
    fun observeNotes(): Flow<List<MemoryNoteEntity>>

    @Query("SELECT * FROM memory_notes ORDER BY updatedAtMillis DESC")
    suspend fun getNotes(): List<MemoryNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(entity: MemoryNoteEntity)

    @Query("DELETE FROM memory_notes WHERE id = :noteId")
    suspend fun deleteNote(noteId: String)

    @Query("DELETE FROM memory_notes")
    suspend fun clearNotes()
}

@Dao
interface ModelRecordDao {
    @Query("SELECT * FROM model_records")
    fun observeAll(): Flow<List<ModelRecordEntity>>

    @Query("SELECT * FROM model_records WHERE wireId = :wireId LIMIT 1")
    suspend fun getByWireId(wireId: String): ModelRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ModelRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertSync(entity: ModelRecordEntity)

    @Query("DELETE FROM model_records WHERE wireId = :wireId")
    suspend fun deleteByWireId(wireId: String)
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM message_attachments WHERE conversationId = :conversationId ORDER BY createdAtMillis ASC")
    fun observeForConversation(conversationId: String): Flow<List<MessageAttachmentEntity>>

    @Query("SELECT * FROM message_attachments WHERE conversationId = :conversationId ORDER BY createdAtMillis ASC")
    suspend fun getForConversation(conversationId: String): List<MessageAttachmentEntity>

    @Query("SELECT * FROM message_attachments ORDER BY createdAtMillis ASC")
    suspend fun getAll(): List<MessageAttachmentEntity>

    @Query("SELECT * FROM message_attachments WHERE messageId = :messageId ORDER BY createdAtMillis ASC")
    suspend fun getForMessage(messageId: String): List<MessageAttachmentEntity>

    @Query("SELECT * FROM message_attachments WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MessageAttachmentEntity?

    @Query("SELECT COUNT(*) FROM message_attachments WHERE localPath = :path")
    suspend fun countByLocalPath(path: String): Int

    @Query("SELECT COUNT(*) FROM message_attachments WHERE thumbnailPath = :path")
    suspend fun countByThumbnailPath(path: String): Int

    @Query("SELECT localPath FROM message_attachments WHERE conversationId = :conversationId")
    suspend fun getLocalPathsForConversation(conversationId: String): List<String>

    @Query("SELECT thumbnailPath FROM message_attachments WHERE conversationId = :conversationId AND thumbnailPath IS NOT NULL")
    suspend fun getThumbnailPathsForConversation(conversationId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<MessageAttachmentEntity>)

    @Query("UPDATE message_attachments SET ocrText = :ocrText WHERE id = :id")
    suspend fun updateOcrText(id: String, ocrText: String?)

    @Query("UPDATE message_attachments SET visualSummary = :summary WHERE id = :id")
    suspend fun updateVisualSummary(id: String, summary: String?)

    @Query("DELETE FROM message_attachments WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM message_attachments WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM message_attachments")
    suspend fun deleteAll()
}
