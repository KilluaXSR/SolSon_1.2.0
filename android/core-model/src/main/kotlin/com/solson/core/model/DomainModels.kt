package com.solson.core.model

enum class AppVisualSystem(val wireValue: String) {
    FIBER("fiber"),
    CLASSIC("classic");

    companion object {
        fun fromWire(value: String?): AppVisualSystem =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: FIBER

        fun fromWireOrNull(value: String?): AppVisualSystem? =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) }
    }
}

enum class AppThemeMode(val wireValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromWire(value: String?): AppThemeMode =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

enum class AppLanguage(val tag: String) {
    EN("en"),
    AR("ar");

    companion object {
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: EN
    }
}

enum class MessageRole(val wireValue: String) {
    USER("user"),
    ASSISTANT("assistant"),
    SYSTEM("system");

    companion object {
        fun fromWire(value: String?): MessageRole =
            entries.firstOrNull { it.wireValue == value } ?: USER
    }
}

enum class MessageFeedback(val wireValue: Int) {
    NONE(0),
    LIKE(1),
    DISLIKE(-1);

    companion object {
        fun fromWire(value: Int): MessageFeedback =
            entries.firstOrNull { it.wireValue == value } ?: NONE
    }
}

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val reasoningContent: String? = null,
    val createdAtMillis: Long,
    val modelShortCode: String? = null,
    val tokensPerSecond: Float? = null,
    val latencyMs: Long? = null,
    val feedback: MessageFeedback = MessageFeedback.NONE,
    val isError: Boolean = false
)

data class Conversation(
    val id: String,
    val title: String,
    val sequenceNumber: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val activeModelWireId: String? = null,
    val parentConversationId: String? = null,
    val parentMessageId: String? = null,
    val branchedFromSummary: String? = null,
    val isTemporary: Boolean = false
) {
    val isBranch: Boolean get() = !parentConversationId.isNullOrBlank()
}

enum class MemoryTopic(val wireValue: String) {
    GENERAL("general"),
    IDENTITY("identity"),
    PREFERENCE("preference"),
    WORK("work"),
    PROJECT("project"),
    TECHNICAL("technical"),
    LANGUAGE("language"),
    FACT("fact");

    companion object {
        fun fromWire(value: String?): MemoryTopic =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: GENERAL
    }
}

enum class MemoryImportance(val wireValue: String, val weight: Float) {
    LOW("low", 0.6f),
    MEDIUM("medium", 1.0f),
    HIGH("high", 1.5f);

    companion object {
        fun fromWire(value: String?): MemoryImportance =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: MEDIUM
    }
}

enum class MemoryConflictState(val wireValue: String) {
    NONE("none"),
    PENDING_REVIEW("pending_review");

    companion object {
        fun fromWire(value: String?): MemoryConflictState =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: NONE
    }
}

data class MemoryCandidate(
    val title: String,
    val content: String,
    val topic: MemoryTopic,
    val importance: MemoryImportance,
    val isSensitive: Boolean = false,
    val sensitiveReason: String? = null,
    val duplicateOfNoteId: String? = null,
    val conflictWithNoteId: String? = null,
    val conflictSummary: String? = null
)

data class UserMemoryProfile(
    val name: String = "",
    val userDescription: String = "",
    val interestingTopic: String = "",
    val generalCharacteristic: String = "",
    val updatedAtMillis: Long = 0L
) {
    fun isEmpty(): Boolean =
        name.isBlank() &&
            userDescription.isBlank() &&
            interestingTopic.isBlank() &&
            generalCharacteristic.isBlank()
}

data class MemoryNote(
    val id: String,
    val title: String,
    val content: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val topic: MemoryTopic = MemoryTopic.GENERAL,
    val importance: MemoryImportance = MemoryImportance.MEDIUM,
    val conflictWithNoteId: String? = null,
    val conflictSummary: String? = null,
    val autoCaptured: Boolean = false
) {
    val hasConflict: Boolean get() = !conflictWithNoteId.isNullOrBlank()
}

enum class KvCacheType(val wireValue: String, val label: String) {
    F16("f16", "FP16"),
    Q8_0("q8_0", "Q8_0"),
    Q4_0("q4_0", "Q4_0");

    companion object {
        fun fromWire(value: String?): KvCacheType =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: F16
    }
}

enum class AttachmentKind(val wireValue: String) {
    IMAGE("image"),
    VIDEO("video");

    companion object {
        fun fromWire(value: String?): AttachmentKind =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: IMAGE
    }
}

data class ChatAttachment(
    val id: String,
    val conversationId: String,
    val messageId: String,
    val localPath: String,
    val thumbnailPath: String? = null,
    val sourceUriString: String? = null,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val durationMs: Long = 0L,
    val sha256: String? = null,
    val ocrText: String? = null,
    val visualSummary: String? = null,
    val createdAtMillis: Long
)

data class InferenceSettings(
    val activeModelId: ModelId = ModelId.N1,
    val nThreads: Int = 4,
    val nThreadsBatch: Int = 4,
    val nContext: Int = 1024,
    val nBatch: Int = 256,
    val nUbatch: Int = 128,
    val maxTokens: Int = 512,
    val temperature: Float = 0.6f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val kvCacheType: KvCacheType = KvCacheType.F16,
    val enablePrefixCache: Boolean = true,
    val enableThinking: Boolean = false,
    val includeMemoryInPrompt: Boolean = true,
    val autoMemoryEnabled: Boolean = true
)

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String
)

enum class WebSearchProviderKind {
    BRAVE_API,
    WIKIPEDIA_API
}

data class WebSearchResponse(
    val query: String,
    val provider: WebSearchProviderKind,
    val results: List<WebSearchResult>,
    val errorMessage: String? = null
)
