package com.solson.app

import android.net.Uri
import com.solson.core.experience.api.ExperienceChatPort
import com.solson.core.experience.api.ExperienceChatState
import com.solson.core.experience.api.ExperienceMediaPort
import com.solson.core.experience.api.ExperienceMediaState
import com.solson.core.experience.api.ExperienceMemoryPort
import com.solson.core.experience.api.ExperienceModelPort
import com.solson.core.experience.api.ExperiencePorts
import com.solson.core.experience.api.ExperienceProgressState
import com.solson.core.experience.api.ExperienceRuntimePort
import com.solson.core.experience.api.ExperienceRuntimeSignal
import com.solson.core.experience.api.ExperienceSettingsPort
import com.solson.core.experience.api.ExperienceSettingsSnapshot
import com.solson.core.experience.api.ImageEditParams
import com.solson.core.experience.api.SystemSwitchRequest
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.InferenceSettings
import com.solson.core.model.MemoryCandidate
import com.solson.core.model.MemoryNote
import com.solson.core.model.MessageFeedback
import com.solson.core.model.ModelId
import com.solson.core.model.ModelState
import com.solson.core.model.UserMemoryProfile
import com.solson.feature.chat.ChatProgressPhase
import com.solson.feature.chat.ChatUiSessionState
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.BenchmarkSweepReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.InputStream

/**
 * Adapter layer in :app bridging ViewModel/shared services to the UI-free
 * :core:experience-api ports. Never leaks raw API secrets into Fiber state.
 */
class SolSonExperienceAdapter(
    private val vm: SolSonViewModel,
    private val scope: CoroutineScope,
    private val onSwitchRequested: (SystemSwitchRequest) -> Unit
) {
    private val chatStateFlow: StateFlow<ExperienceChatState> = vm.chatSession
        .map { it.toExperienceState() }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = vm.chatSession.value.toExperienceState()
        )

    private val settingsSnapshotFlow: StateFlow<ExperienceSettingsSnapshot> = vm.settings
        .map { s ->
            ExperienceSettingsSnapshot(
                visualSystem = s.visualSystem,
                themeMode = s.themeMode,
                language = s.language,
                inference = s.inference,
                webSearchEnabled = s.webSearchEnabled,
                braveSearchConfigured = s.braveSearchConfigured,
                offlineOnlyMode = s.offlineOnlyMode,
                autoMemoryEnabled = s.inference.autoMemoryEnabled
            )
        }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = ExperienceSettingsSnapshot()
        )

    private val runtimeSignalFlow: StateFlow<ExperienceRuntimeSignal> = combine(
        vm.runtimeSignal,
        vm.chatSession
    ) { signal, session ->
        signal.copy(isInferenceBusy = session.isBusy)
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = vm.runtimeSignal.value
    )

    val ports: ExperiencePorts = ExperiencePorts(
        chat = object : ExperienceChatPort {
            override val conversations: StateFlow<List<Conversation>> = vm.conversations
            override val activeMessages: StateFlow<List<ChatMessage>> = vm.activeMessages
            override val chatState: StateFlow<ExperienceChatState> = chatStateFlow
            override val draftsByConversation: StateFlow<Map<String?, String>> = vm.draftsByConversation

            override fun selectConversation(id: String?) = vm.chatCoordinator.selectConversation(id)
            override fun startNewChat() = vm.chatCoordinator.startNewChat()
            override fun startTemporaryChat() = vm.startTemporaryChat()
            override fun branchFromMessage(messageId: String) = vm.branchFromMessage(messageId)
            override fun openParentConversation(conversationId: String) = vm.openParentConversation(conversationId)
            override fun sendPrompt(prompt: String, useWebSearch: Boolean) = vm.sendChatPrompt(prompt, useWebSearch)
            override fun regenerateMessage(message: ChatMessage, useWebSearch: Boolean) =
                vm.regenerateMessage(message, useWebSearch)
            override fun stopGeneration() = vm.stopGeneration()
            override fun setFeedback(messageId: String, feedback: MessageFeedback) = vm.setFeedback(messageId, feedback)
            override fun renameConversation(id: String, newTitle: String) =
                vm.chatCoordinator.renameConversation(id, newTitle)
            override fun deleteConversation(id: String) = vm.chatCoordinator.deleteConversation(id)
            override fun dismissNotice() = vm.chatCoordinator.clearNotice()
            override fun updateDraft(conversationId: String?, text: String) = vm.updateDraft(conversationId, text)
            override fun clearDraft(conversationId: String?) = vm.clearDraft(conversationId)
        },
        models = object : ExperienceModelPort {
            override val models: StateFlow<List<ModelState>> = vm.models
            override val benchmarkRunning: StateFlow<Boolean> = vm.benchmarkRunning
            override val benchmarkResult: StateFlow<BenchmarkResult?> = vm.benchmarkResult
            override val benchmarkSweepReport: StateFlow<BenchmarkSweepReport?> = vm.benchmarkSweepReport

            override fun availableStorageBytes(): Long = vm.availableStorageBytes()
            override fun estimatedFreeRamMb(): Long = vm.estimatedFreeRamMb()
            override fun reconcileModels() = vm.reconcileModels()
            override fun downloadModel(modelId: ModelId) = vm.downloadModel(modelId)
            override fun pauseDownload(modelId: ModelId) = vm.pauseDownload(modelId)
            override fun cancelDownload(modelId: ModelId) = vm.cancelDownload(modelId)
            override fun deleteModel(modelId: ModelId) = vm.deleteModel(modelId)
            override fun selectActiveModel(modelId: ModelId) = vm.selectActiveModel(modelId)
            override fun importLocalGguf(modelId: ModelId, uriString: String) {
                val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
                vm.importLocalGguf(modelId, parsed)
            }
            override fun runBenchmark() = vm.runBenchmark()
            override fun runBenchmarkSweep() = vm.runBenchmarkSweep()
            override fun applyBenchmarkConfig(result: BenchmarkResult) = vm.applyBenchmarkConfig(result)
        },
        memory = object : ExperienceMemoryPort {
            override val profile: StateFlow<UserMemoryProfile> = vm.memoryProfile
            override val notes: StateFlow<List<MemoryNote>> = vm.memoryNotes
            override val pendingSensitiveCandidate: StateFlow<MemoryCandidate?> = vm.pendingSensitiveCandidate

            override fun saveProfile(profile: UserMemoryProfile) = vm.saveMemoryProfile(profile)
            override fun upsertNote(id: String?, title: String, content: String) =
                vm.upsertMemoryNote(id, title, content)
            override fun deleteNote(id: String) = vm.deleteMemoryNote(id)
            override fun resolveConflict(noteId: String, keepNew: Boolean) =
                vm.resolveMemoryConflict(noteId, keepNew)
            override fun confirmSensitiveCandidate() = vm.confirmSensitiveCandidate()
            override fun dismissSensitiveCandidate() = vm.dismissSensitiveCandidate()
            override fun setAutoMemoryEnabled(enabled: Boolean) = vm.setAutoMemoryEnabled(enabled)
            override fun clearAllMemory() = vm.clearAllMemory()
        },
        media = object : ExperienceMediaPort {
            override val state: StateFlow<ExperienceMediaState> = vm.mediaState

            override fun registerPickedMedia(
                uriStrings: List<String>,
                labels: List<String>,
                mimeTypes: List<String>
            ) = vm.registerPickedMedia(uriStrings, labels, mimeTypes)
            override fun refreshDeviceGallery() = vm.refreshDeviceGallery()
            override fun onGalleryPermissionResult(granted: Boolean) = vm.onGalleryPermissionResult(granted)
            override fun removeMediaItem(mediaId: String) = vm.removeMediaItem(mediaId)
            override fun validateTrackedItems() = vm.validateTrackedMedia()
            override fun applyLocalImageEdit(mediaId: String, params: ImageEditParams) =
                vm.applyLocalImageEdit(mediaId, params)
            override fun cancelImageEdit() = vm.cancelImageEdit()
            override fun clearImageEditState() = vm.clearImageEditState()
            override fun clearMediaNotice() = vm.clearMediaNotice()
            override fun openReadStream(uriString: String): InputStream? = vm.openMediaReadStream(uriString)
        },
        settings = object : ExperienceSettingsPort {
            override val settings: StateFlow<ExperienceSettingsSnapshot> = settingsSnapshotFlow

            override fun requestVisualSystemSwitch(request: SystemSwitchRequest) = onSwitchRequested(request)
            override fun setThemeMode(mode: AppThemeMode) = vm.setThemeMode(mode)
            override fun setLanguage(language: AppLanguage) = vm.setLanguage(language)
            override fun updateInferenceSettings(transform: (InferenceSettings) -> InferenceSettings) =
                vm.updateInference(transform)
            override fun applyRmx3834Preset() = vm.applyRmx3834Preset()
            override fun setWebSearchEnabled(enabled: Boolean) = vm.setWebSearchEnabled(enabled)
            override fun setOfflineOnlyMode(enabled: Boolean) = vm.setOfflineOnlyMode(enabled)
            override fun saveBraveApiKey(apiKey: String) = vm.saveBraveKey(apiKey)
            override fun clearBraveApiKey() = vm.clearBraveApiKey()
        },
        runtime = object : ExperienceRuntimePort {
            override val signal: StateFlow<ExperienceRuntimeSignal> = runtimeSignalFlow
        },
        voice = vm.voicePort,
        imageGen = vm.imageGenPort,
        attachments = vm.attachmentPort,
        vision = vm.visionPort,
        dataControl = vm.dataControlPort
    )

    private fun ChatUiSessionState.toExperienceState(): ExperienceChatState {
        val mapped = when (val p = progress) {
            ChatProgressPhase.Idle -> ExperienceProgressState.Idle
            ChatProgressPhase.SearchingWeb -> ExperienceProgressState.SearchingWeb
            ChatProgressPhase.LoadingModel -> ExperienceProgressState.LoadingModel
            is ChatProgressPhase.RunningInference -> ExperienceProgressState.RunningInference(
                phase = p.phase,
                generatedTokens = p.generatedTokens
            )
        }
        return ExperienceChatState(
            activeConversationId = activeConversationId,
            progress = mapped,
            latestWebResults = latestWebResults,
            transientNotice = transientNotice
        )
    }
}
