package com.solson.core.experience.api

import com.solson.core.model.AssetHealthStatus
import com.solson.core.model.LocalAssetKind
import kotlinx.coroutines.flow.StateFlow

/**
 * UI-free inventory entry uniting all 5 local asset categories without duplicating storage logic.
 */
data class UnifiedLocalAsset(
    val id: String,
    val kind: LocalAssetKind,
    val name: String,
    val status: AssetHealthStatus,
    val sizeBytes: Long,
    val licenseName: String,
    val checksumPinned: Boolean,
    val detail: String = ""
)

data class UserDataStorageSummary(
    val conversationCount: Int = 0,
    val messageCount: Int = 0,
    val memoryNoteCount: Int = 0,
    val attachmentCount: Int = 0,
    val attachmentBytes: Long = 0L,
    val editedMediaCount: Int = 0,
    val installedModelBytes: Long = 0L,
    val lastExportPath: String? = null
)

data class UserDataExportResult(
    val success: Boolean,
    val filePath: String? = null,
    val bytesWritten: Long = 0L,
    val error: String? = null
)

interface ExperienceDataControlPort {
    val storageSummary: StateFlow<UserDataStorageSummary>
    val unifiedAssets: StateFlow<List<UnifiedLocalAsset>>

    fun refreshSummary()
    fun exportUserDataJson(onResult: (UserDataExportResult) -> Unit)
    fun deleteAllConversations()
    fun deleteAllMemory()
    fun deleteAllAttachments()
    fun deleteAllUserData()
}
