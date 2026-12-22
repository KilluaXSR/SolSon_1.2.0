package com.solson.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sequenceNumber: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val activeModelWireId: String?,
    val parentConversationId: String? = null,
    val parentMessageId: String? = null,
    val branchedFromSummary: String? = null,
    val isTemporary: Boolean = false
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["conversationId", "createdAtMillis"])]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val reasoningContent: String?,
    val createdAtMillis: Long,
    val modelShortCode: String?,
    val tokensPerSecond: Float?,
    val latencyMs: Long?,
    val feedback: Int,
    val isError: Boolean
)

@Entity(tableName = "user_memory_profile")
data class UserMemoryProfileEntity(
    @PrimaryKey val id: Int = 1,
    val name: String,
    val userDescription: String,
    val interestingTopic: String,
    val generalCharacteristic: String,
    val updatedAtMillis: Long
)

@Entity(tableName = "memory_notes")
data class MemoryNoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val topic: String = "general",
    val importance: String = "medium",
    val conflictWithNoteId: String? = null,
    val conflictSummary: String? = null,
    val autoCaptured: Boolean = false
)

@Entity(tableName = "model_records")
data class ModelRecordEntity(
    @PrimaryKey val wireId: String,
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val eTag: String?,
    val verifiedSha256: String?,
    val verifiedNativeGguf: Boolean,
    val localFilePath: String?,
    val errorReason: String?,
    val updatedAtMillis: Long
)

@Entity(
    tableName = "message_attachments",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["messageId"]),
        Index(value = ["conversationId", "createdAtMillis"])
    ]
)
data class MessageAttachmentEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val messageId: String,
    val localPath: String,
    val thumbnailPath: String?,
    val sourceUriString: String?,
    val displayName: String,
    val mimeType: String,
    val kind: String,
    val sizeBytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val durationMs: Long,
    val sha256: String?,
    val ocrText: String?,
    val visualSummary: String?,
    val createdAtMillis: Long
)
