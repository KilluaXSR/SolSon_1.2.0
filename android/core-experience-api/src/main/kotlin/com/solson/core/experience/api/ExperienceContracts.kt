package com.solson.core.experience.api

import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.InferenceSettings
import com.solson.core.model.MemoryCandidate
import com.solson.core.model.MemoryNote
import com.solson.core.model.MessageFeedback
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.UserMemoryProfile
import com.solson.core.model.WebSearchResult
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.DeviceTier
import com.solson.core.resources.MemoryPressureLevel
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.BenchmarkSweepReport
import com.solson.inference.api.GenerationPhase
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream

enum class SystemEntryHint {
    DEFAULT,
    SETTINGS
}

data class ExperienceSystemBars(
    val edgeToEdge: Boolean,
    val useLightStatusBarIcons: Boolean,
    val useLightNavBarIcons: Boolean
)

sealed interface ExperienceProgressState {
    data object Idle : ExperienceProgressState
    data object SearchingWeb : ExperienceProgressState
    data object LoadingModel : ExperienceProgressState
    data class RunningInference(
        val phase: GenerationPhase,
        val generatedTokens: Int
    ) : ExperienceProgressState
}

data class ExperienceChatState(
    val activeConversationId: String? = null,
    val progress: ExperienceProgressState = ExperienceProgressState.Idle,
    val latestWebResults: Map<String, List<WebSearchResult>> = emptyMap(),
    val transientNotice: String? = null
) {
    val isBusy: Boolean get() = progress != ExperienceProgressState.Idle
}

/**
 * UI-free settings snapshot exposed to independent experience systems.
 * Intentionally omits raw API secrets; only [braveSearchConfigured] is surfaced.
 */
data class ExperienceSettingsSnapshot(
    val visualSystem: AppVisualSystem = AppVisualSystem.FIBER,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.EN,
    val inference: InferenceSettings = InferenceSettings(),
    val webSearchEnabled: Boolean = false,
    val braveSearchConfigured: Boolean = false,
    val offlineOnlyMode: Boolean = false,
    val autoMemoryEnabled: Boolean = true
)

enum class ExperienceMediaSource {
    PHOTO_PICKER,
    DEVICE_GALLERY,
    LOCAL_EDITED,
    LOCAL_GENERATED
}

enum class ExperienceMediaKind {
    IMAGE,
    VIDEO
}

data class ExperienceMediaItem(
    val id: String,
    val uriString: String,
    val label: String,
    val source: ExperienceMediaSource,
    val kind: ExperienceMediaKind = ExperienceMediaKind.IMAGE,
    val isAccessible: Boolean = true,
    val mimeType: String? = null
)

enum class ExperienceMediaNotice {
    NONE,
    READ_PERMISSION_REQUIRED,
    GALLERY_LOAD_FAILED,
    ITEM_UNAVAILABLE,
    EDIT_SAVED,
    EDIT_FAILED
}

enum class ImageEditPreset(val wireId: String) {
    ORIGINAL("original"),
    TITANIUM_MONO("titanium_mono"),
    SILVER_CONTRAST("silver_contrast"),
    WARM_CERAMIC("warm_ceramic"),
    OPTICAL_COOL("optical_cool")
}

data class ImageEditParams(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val warmth: Float = 0f,
    val rotationQuarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val preset: ImageEditPreset = ImageEditPreset.ORIGINAL
) {
    val isModified: Boolean
        get() = brightness != 0f || contrast != 1f || saturation != 1f || warmth != 0f ||
            rotationQuarterTurns % 4 != 0 || flipHorizontal || preset != ImageEditPreset.ORIGINAL
}

data class ExperienceImageEditState(
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val lastSavedMediaId: String? = null,
    val lastError: String? = null
)

data class ExperienceMediaState(
    val items: List<ExperienceMediaItem> = emptyList(),
    val isLoading: Boolean = false,
    val hasGalleryReadPermission: Boolean = false,
    val hasVideoReadPermission: Boolean = false,
    val notice: ExperienceMediaNotice = ExperienceMediaNotice.NONE,
    val imageEdit: ExperienceImageEditState = ExperienceImageEditState()
)

data class ExperienceRuntimeSignal(
    val pressureLevel: MemoryPressureLevel = MemoryPressureLevel.NONE,
    val lowMemoryCallbackActive: Boolean = false,
    val isInferenceBusy: Boolean = false,
    val activeWorkload: ActiveWorkloadKind = ActiveWorkloadKind.IDLE,
    val freeRamMb: Long = 0L,
    val deviceTier: DeviceTier = DeviceTier.LOW_4GB
)

data class SystemSwitchRequest(
    val targetSystem: AppVisualSystem,
    val entryHint: SystemEntryHint = SystemEntryHint.SETTINGS
)

interface ExperienceChatPort {
    val conversations: StateFlow<List<Conversation>>
    val activeMessages: StateFlow<List<ChatMessage>>
    val chatState: StateFlow<ExperienceChatState>
    val draftsByConversation: StateFlow<Map<String?, String>>

    fun selectConversation(id: String?)
    fun startNewChat()
    fun startTemporaryChat()
    fun branchFromMessage(messageId: String)
    fun openParentConversation(conversationId: String)
    fun sendPrompt(prompt: String, useWebSearch: Boolean)
    fun regenerateMessage(message: ChatMessage, useWebSearch: Boolean)
    fun stopGeneration()
    fun setFeedback(messageId: String, feedback: MessageFeedback)
    fun renameConversation(id: String, newTitle: String)
    fun deleteConversation(id: String)
    fun dismissNotice()
    fun updateDraft(conversationId: String?, text: String)
    fun clearDraft(conversationId: String?)
}

interface ExperienceModelPort {
    val models: StateFlow<List<ModelState>>
    val benchmarkRunning: StateFlow<Boolean>
    val benchmarkResult: StateFlow<BenchmarkResult?>
    val benchmarkSweepReport: StateFlow<BenchmarkSweepReport?>

    fun availableStorageBytes(): Long
    fun estimatedFreeRamMb(): Long
    fun reconcileModels()
    fun downloadModel(modelId: ModelId)
    fun pauseDownload(modelId: ModelId)
    fun cancelDownload(modelId: ModelId)
    fun deleteModel(modelId: ModelId)
    fun selectActiveModel(modelId: ModelId)
    fun importLocalGguf(modelId: ModelId, uriString: String)
    fun runBenchmark()
    fun runBenchmarkSweep()
    fun applyBenchmarkConfig(result: BenchmarkResult)
}

interface ExperienceMemoryPort {
    val profile: StateFlow<UserMemoryProfile>
    val notes: StateFlow<List<MemoryNote>>
    val pendingSensitiveCandidate: StateFlow<MemoryCandidate?>

    fun saveProfile(profile: UserMemoryProfile)
    fun upsertNote(id: String?, title: String, content: String)
    fun deleteNote(id: String)
    fun resolveConflict(noteId: String, keepNew: Boolean)
    fun confirmSensitiveCandidate()
    fun dismissSensitiveCandidate()
    fun setAutoMemoryEnabled(enabled: Boolean)
    fun clearAllMemory()
}

interface ExperienceMediaPort {
    val state: StateFlow<ExperienceMediaState>

    fun registerPickedMedia(uriStrings: List<String>, labels: List<String>, mimeTypes: List<String> = emptyList())
    fun refreshDeviceGallery()
    fun onGalleryPermissionResult(granted: Boolean)
    /** Non-destructive removal from the app's tracked selection list only. */
    fun removeMediaItem(mediaId: String)
    /** Re-checks read access for tracked items and flags unavailable URIs without deleting files. */
    fun validateTrackedItems()
    /** Applies non-destructive local bitmap editing and saves a new copy into app-private storage. */
    fun applyLocalImageEdit(mediaId: String, params: ImageEditParams)
    fun cancelImageEdit()
    fun clearImageEditState()
    fun clearMediaNotice()
    /** Opens a validated read-only stream for a currently tracked content:// or app-private edited item. */
    fun openReadStream(uriString: String): InputStream?
}

interface ExperienceSettingsPort {
    val settings: StateFlow<ExperienceSettingsSnapshot>

    fun requestVisualSystemSwitch(request: SystemSwitchRequest)
    fun setThemeMode(mode: AppThemeMode)
    fun setLanguage(language: AppLanguage)
    fun updateInferenceSettings(transform: (InferenceSettings) -> InferenceSettings)
    fun applyRmx3834Preset()
    fun setWebSearchEnabled(enabled: Boolean)
    fun setOfflineOnlyMode(enabled: Boolean)
    /** Write-only secret update; raw value is never echoed back in [settings]. */
    fun saveBraveApiKey(apiKey: String)
    /** Write-only secret removal. */
    fun clearBraveApiKey()
}

interface ExperienceRuntimePort {
    val signal: StateFlow<ExperienceRuntimeSignal>
}

data class ExperiencePorts(
    val chat: ExperienceChatPort,
    val models: ExperienceModelPort,
    val memory: ExperienceMemoryPort,
    val media: ExperienceMediaPort,
    val settings: ExperienceSettingsPort,
    val runtime: ExperienceRuntimePort,
    val voice: ExperienceVoicePort,
    val imageGen: ExperienceImageGenPort,
    val attachments: ExperienceAttachmentPort,
    val vision: ExperienceVisionPort,
    val dataControl: ExperienceDataControlPort
)
