package com.solson.feature.chat

import android.content.Context
import com.solson.core.database.ChatRepository
import com.solson.core.database.MemoryRepository
import com.solson.core.database.ModelRecordRepository
import com.solson.core.localization.R
import com.solson.core.model.ChatMessage
import com.solson.core.model.ConversationBranching
import com.solson.core.model.MemoryCandidate
import com.solson.core.model.MessageFeedback
import com.solson.core.model.MessageRole
import com.solson.core.model.ModelState
import com.solson.core.model.MemoryEmbeddingProvider
import com.solson.core.model.PromptContextBuilder
import com.solson.core.model.SmartMemoryEngine
import com.solson.core.model.WebSearchResult
import com.solson.core.settings.AppSettings
import com.solson.feature.websearch.WebSearchClient
import com.solson.inference.api.ChatPromptTurn
import com.solson.inference.api.GenerationPhase
import com.solson.inference.api.GenerationRequest
import com.solson.inference.api.InferenceEngineStatus
import com.solson.inference.api.LocalInferenceEngine
import com.solson.inference.api.ModelLoadRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

sealed class ChatProgressPhase {
    data object Idle : ChatProgressPhase()
    data object SearchingWeb : ChatProgressPhase()
    data object LoadingModel : ChatProgressPhase()
    data class RunningInference(val phase: GenerationPhase, val generatedTokens: Int) : ChatProgressPhase()
}

data class ChatUiSessionState(
    val activeConversationId: String? = null,
    val progress: ChatProgressPhase = ChatProgressPhase.Idle,
    val latestWebResults: Map<String, List<WebSearchResult>> = emptyMap(),
    val transientNotice: String? = null
) {
    val isBusy: Boolean get() = progress != ChatProgressPhase.Idle
}

class ChatCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val chatRepository: ChatRepository,
    private val memoryRepository: MemoryRepository,
    private val modelRecordRepository: ModelRecordRepository,
    private val inferenceEngine: LocalInferenceEngine,
    private val webSearchClient: WebSearchClient,
    private val braveApiKeyProvider: suspend () -> String = { "" },
    private val onUserMessagePersisted: suspend (conversationId: String, messageId: String) -> List<String> = { _, _ -> emptyList() },
    private val onConversationDeleted: suspend (conversationId: String) -> Unit = {},
    private val attachmentContextProvider: suspend (conversationId: String) -> String = { "" },
    private val visualAnalyzer: (suspend (prompt: String, attachmentIds: List<String>) -> Pair<Boolean, String>)? = null,
    private val exclusiveExecutionGuard: (suspend (block: suspend () -> Unit) -> Boolean)? = null,
    private val onBranchAttachmentsClone: suspend (srcConvId: String, dstConvId: String, messageIdMap: Map<String, String>) -> Unit = { _, _, _ -> },
    private val memoryEmbeddingProvider: MemoryEmbeddingProvider? = null
) {
    private val _session = MutableStateFlow(ChatUiSessionState())
    val session: StateFlow<ChatUiSessionState> = _session.asStateFlow()

    private val _pendingSensitiveCandidate = MutableStateFlow<MemoryCandidate?>(null)
    val pendingSensitiveCandidate: StateFlow<MemoryCandidate?> = _pendingSensitiveCandidate.asStateFlow()

    private var activeJob: Job? = null

    fun selectConversation(conversationId: String?) {
        if (!_session.value.isBusy) {
            _session.value = _session.value.copy(
                activeConversationId = conversationId,
                transientNotice = null
            )
        }
    }

    fun startNewChat() {
        if (!_session.value.isBusy) {
            _session.value = _session.value.copy(
                activeConversationId = null,
                transientNotice = null
            )
        }
    }

    fun startTemporaryChat(activeModelWireId: String?) {
        if (_session.value.isBusy) return
        scope.launch {
            val created = chatRepository.createConversation(
                titleFormatter = { seq -> context.getString(R.string.chat_temporary_title, seq) },
                activeModelWireId = activeModelWireId,
                isTemporary = true
            )
            _session.value = _session.value.copy(
                activeConversationId = created.id,
                transientNotice = context.getString(R.string.chat_temporary_banner)
            )
        }
    }

    fun branchFromMessage(targetMessageId: String, activeModelWireId: String?) {
        val currentConvId = _session.value.activeConversationId ?: return
        if (_session.value.isBusy) return
        scope.launch {
            val parent = chatRepository.getConversation(currentConvId) ?: return@launch
            val allMsgs = chatRepository.getMessages(currentConvId)
            val slice = ConversationBranching.sliceUpToMessage(allMsgs, targetMessageId) ?: return@launch
            val branchTitle = context.getString(R.string.chat_branch_title_format, parent.title)
            val (branch, idMap) = chatRepository.createBranchedConversation(
                parentConversation = parent,
                parentMessageId = targetMessageId,
                messagesToCopy = slice.includedMessages,
                branchedFromSummary = slice.summaryForLongContext,
                branchTitle = branchTitle,
                activeModelWireId = activeModelWireId
            )
            runCatching { onBranchAttachmentsClone(parent.id, branch.id, idMap) }
            _session.value = _session.value.copy(
                activeConversationId = branch.id,
                transientNotice = context.getString(R.string.chat_branch_created_notice)
            )
        }
    }

    fun openParentConversation(parentConversationId: String) {
        if (_session.value.isBusy) return
        scope.launch {
            val exists = chatRepository.getConversation(parentConversationId)
            if (exists != null) {
                _session.value = _session.value.copy(
                    activeConversationId = exists.id,
                    transientNotice = null
                )
            } else {
                _session.value = _session.value.copy(
                    transientNotice = context.getString(R.string.chat_branch_parent_missing)
                )
            }
        }
    }

    fun confirmSensitiveCandidate() {
        val cand = _pendingSensitiveCandidate.value ?: return
        _pendingSensitiveCandidate.value = null
        scope.launch {
            memoryRepository.upsertNote(
                id = null,
                title = cand.title,
                content = cand.content,
                topic = cand.topic,
                importance = cand.importance,
                conflictWithNoteId = cand.conflictWithNoteId,
                conflictSummary = cand.conflictSummary,
                autoCaptured = false
            )
        }
    }

    fun dismissSensitiveCandidate() {
        _pendingSensitiveCandidate.value = null
    }

    fun clearNotice() {
        _session.value = _session.value.copy(transientNotice = null)
    }

    fun postNotice(message: String) {
        val trimmed = message.trim()
        if (trimmed.isNotEmpty()) {
            _session.value = _session.value.copy(transientNotice = trimmed)
        }
    }

    fun sendUserMessage(
        promptText: String,
        useWebSearch: Boolean,
        settings: AppSettings
    ) {
        val cleaned = promptText.trim()
        if (cleaned.isEmpty() || _session.value.isBusy) return

        activeJob = scope.launch {
            try {
                val activeModelState = modelRecordRepository.getModelState(settings.inference.activeModelId)
                if (!activeModelState.isReady || activeModelState.localFilePath.isNullOrBlank()) {
                    _session.value = _session.value.copy(
                        transientNotice = context.getString(R.string.chat_no_active_model_ready)
                    )
                    return@launch
                }

                val convId = _session.value.activeConversationId ?: run {
                    val created = chatRepository.createConversation(
                        titleFormatter = { seq -> context.getString(R.string.chat_title_default, seq) },
                        activeModelWireId = settings.inference.activeModelId.wireId
                    )
                    _session.value = _session.value.copy(activeConversationId = created.id)
                    created.id
                }

                val userMsgId = UUID.randomUUID().toString()
                val userMsg = ChatMessage(
                    id = userMsgId,
                    conversationId = convId,
                    role = MessageRole.USER,
                    content = cleaned,
                    createdAtMillis = System.currentTimeMillis()
                )
                chatRepository.appendMessage(userMsg, settings.inference.activeModelId.wireId)
                val attachedIds = onUserMessagePersisted(convId, userMsgId)

                val conversation = chatRepository.getConversation(convId)
                val isTemp = conversation?.isTemporary == true
                if (!isTemp && settings.inference.autoMemoryEnabled) {
                    val existingNotes = memoryRepository.getNotes()
                    val candidate = SmartMemoryEngine.analyzeCandidate(cleaned, existingNotes)
                    if (candidate != null && candidate.duplicateOfNoteId == null) {
                        when {
                            candidate.isSensitive -> {
                                // Never auto-store sensitive credentials or secrets without explicit approval.
                                _pendingSensitiveCandidate.value = candidate
                            }
                            candidate.conflictWithNoteId != null -> {
                                memoryRepository.upsertNote(
                                    id = null,
                                    title = candidate.title,
                                    content = candidate.content,
                                    topic = candidate.topic,
                                    importance = candidate.importance,
                                    conflictWithNoteId = candidate.conflictWithNoteId,
                                    conflictSummary = candidate.conflictSummary,
                                    autoCaptured = true
                                )
                            }
                            else -> {
                                memoryRepository.upsertNote(
                                    id = null,
                                    title = candidate.title,
                                    content = candidate.content,
                                    topic = candidate.topic,
                                    importance = candidate.importance,
                                    autoCaptured = true
                                )
                            }
                        }
                    }
                }

                runAssistantCompletion(
                    conversationId = convId,
                    latestUserPrompt = cleaned,
                    attachedIds = attachedIds,
                    useWebSearch = useWebSearch,
                    settings = settings,
                    activeModelState = activeModelState
                )
            } finally {
                activeJob = null
            }
        }
    }

    fun regenerateAssistantMessage(
        assistantMessage: ChatMessage,
        useWebSearch: Boolean,
        settings: AppSettings
    ) {
        if (_session.value.isBusy) return

        activeJob = scope.launch {
            try {
                val activeModelState = modelRecordRepository.getModelState(settings.inference.activeModelId)
                if (!activeModelState.isReady || activeModelState.localFilePath.isNullOrBlank()) {
                    _session.value = _session.value.copy(
                        transientNotice = context.getString(R.string.chat_no_active_model_ready)
                    )
                    return@launch
                }

                val history = chatRepository.getMessages(assistantMessage.conversationId)
                val targetIdx = history.indexOfFirst { it.id == assistantMessage.id }
                if (targetIdx < 0) return@launch

                val precedingUser = history.take(targetIdx).lastOrNull { it.role == MessageRole.USER }
                    ?: return@launch

                // Remove target assistant message (and anything after it) cleanly before regenerating
                // so retry/regenerate never creates duplicate prompts or stale trailing turns.
                chatRepository.deleteFromTimestamp(
                    conversationId = assistantMessage.conversationId,
                    fromCreatedAt = assistantMessage.createdAtMillis
                )

                runAssistantCompletion(
                    conversationId = assistantMessage.conversationId,
                    latestUserPrompt = precedingUser.content,
                    attachedIds = emptyList(),
                    useWebSearch = useWebSearch,
                    settings = settings,
                    activeModelState = activeModelState
                )
            } finally {
                activeJob = null
            }
        }
    }

    fun stopGeneration() {
        inferenceEngine.cancelGeneration()
    }

    fun setFeedback(messageId: String, feedback: MessageFeedback) {
        scope.launch {
            chatRepository.setFeedback(messageId, feedback)
        }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        scope.launch {
            chatRepository.renameConversation(conversationId, newTitle)
        }
    }

    fun deleteConversation(conversationId: String) {
        scope.launch {
            onConversationDeleted(conversationId)
            chatRepository.deleteConversation(conversationId)
            if (_session.value.activeConversationId == conversationId) {
                _session.value = _session.value.copy(activeConversationId = null)
            }
        }
    }

    private suspend fun runAssistantCompletion(
        conversationId: String,
        latestUserPrompt: String,
        attachedIds: List<String>,
        useWebSearch: Boolean,
        settings: AppSettings,
        activeModelState: ModelState
    ) {
        try {
            // If fresh image/video attachments are included, route through real local Vision Engine first
            // so text-only LLM models never pretend they can inspect images.
            if (attachedIds.isNotEmpty() && visualAnalyzer != null) {
                val (visionOk, visionOutput) = visualAnalyzer.invoke(latestUserPrompt, attachedIds)
                if (visionOk && visionOutput.isNotBlank()) {
                    chatRepository.appendMessage(
                        ChatMessage(
                            id = UUID.randomUUID().toString(),
                            conversationId = conversationId,
                            role = MessageRole.ASSISTANT,
                            content = visionOutput,
                            createdAtMillis = System.currentTimeMillis(),
                            modelShortCode = "VIS"
                        ),
                        activeModelWireId = settings.inference.activeModelId.wireId
                    )
                    return
                }
                _session.value = _session.value.copy(
                    transientNotice = visionOutput.ifBlank { "Local Vision model not ready for direct image inspection." }
                )
            }

            val allowWebSearch = useWebSearch && settings.webSearchEnabled && !settings.offlineOnlyMode
            if (useWebSearch && settings.offlineOnlyMode) {
                _session.value = _session.value.copy(
                    transientNotice = "Offline-only mode is active — web search disabled."
                )
            }

            val webResults: List<WebSearchResult> = if (allowWebSearch) {
                _session.value = _session.value.copy(
                    progress = ChatProgressPhase.SearchingWeb,
                    transientNotice = null
                )
                val response = webSearchClient.search(
                    query = latestUserPrompt,
                    braveApiKey = braveApiKeyProvider(),
                    language = settings.language
                )
                when {
                    !response.errorMessage.isNullOrBlank() -> {
                        _session.value = _session.value.copy(
                            transientNotice = context.getString(
                                R.string.chat_web_search_failed,
                                response.errorMessage!!
                            )
                        )
                    }
                    response.results.isEmpty() -> {
                        _session.value = _session.value.copy(
                            transientNotice = context.getString(R.string.chat_web_search_no_results)
                        )
                    }
                }
                response.results
            } else {
                emptyList()
            }

            val runLlmSection: suspend () -> Unit = llmSection@{
                // Ensure strictly the selected model is loaded in RAM (unloads any prior model first).
                val engineState = inferenceEngine.engineState.value
                val needsLoad = engineState.status != InferenceEngineStatus.READY ||
                    engineState.activeModelId != settings.inference.activeModelId ||
                    engineState.activeModelPath != activeModelState.localFilePath

                if (needsLoad) {
                    _session.value = _session.value.copy(progress = ChatProgressPhase.LoadingModel)
                    val loadResult = inferenceEngine.loadModel(
                        ModelLoadRequest(
                            modelId = settings.inference.activeModelId,
                            modelPath = activeModelState.localFilePath!!,
                            settings = settings.inference
                        )
                    )
                    if (!loadResult.success) {
                        chatRepository.appendMessage(
                            ChatMessage(
                                id = UUID.randomUUID().toString(),
                                conversationId = conversationId,
                                role = MessageRole.ASSISTANT,
                                content = loadResult.error ?: "Failed to load model",
                                createdAtMillis = System.currentTimeMillis(),
                                modelShortCode = activeModelState.spec.shortCode,
                                isError = true
                            ),
                            activeModelWireId = settings.inference.activeModelId.wireId
                        )
                        return@llmSection
                    }
                    if (loadResult.actualKvCacheType.isNotBlank() &&
                        !loadResult.actualKvCacheType.equals(settings.inference.kvCacheType.wireValue, ignoreCase = true)
                    ) {
                        _session.value = _session.value.copy(
                            transientNotice = "KV cache fell back to ${loadResult.actualKvCacheType.uppercase()} (requested ${settings.inference.kvCacheType.wireValue.uppercase()})."
                        )
                    }
                }

            val convMeta = chatRepository.getConversation(conversationId)
            val isTemp = convMeta?.isTemporary == true
            val profile = if (isTemp) com.solson.core.model.UserMemoryProfile() else memoryRepository.getProfile()
            val allNotes = if (isTemp) emptyList() else memoryRepository.getNotes()
            val relevantNotes = if (isTemp || !settings.inference.includeMemoryInPrompt) {
                emptyList()
            } else {
                val matched = SmartMemoryEngine.retrieveRelevant(
                    query = latestUserPrompt,
                    notes = allNotes,
                    maxItems = 5,
                    embeddingProvider = memoryEmbeddingProvider
                )
                val persistentLanguagePrefs = allNotes.filter {
                    !it.hasConflict &&
                        it.topic == com.solson.core.model.MemoryTopic.LANGUAGE &&
                        it.importance == com.solson.core.model.MemoryImportance.HIGH
                }
                (persistentLanguagePrefs + matched).distinctBy { it.id }.take(5)
            }
            val baseSystem = PromptContextBuilder.buildSystemPrompt(
                profile = profile,
                notes = relevantNotes,
                includeMemory = settings.inference.includeMemoryInPrompt && !isTemp,
                language = settings.language,
                branchSummary = convMeta?.branchedFromSummary,
                isTemporaryChat = isTemp
            )

            val attachmentContext = runCatching { attachmentContextProvider(conversationId) }.getOrDefault("")
            val systemPrompt = buildString {
                append(baseSystem)
                if (attachmentContext.isNotBlank()) {
                    append("\n\n[Attached Media Context]\n")
                    append(attachmentContext)
                }
                if (webResults.isNotEmpty()) {
                    append("\n\n[Web Search Context]\n")
                    webResults.forEachIndexed { idx, r ->
                        append("[${idx + 1}] ${r.title}: ${r.snippet} (${r.url})\n")
                    }
                }
            }.trim()

            val allMessages = chatRepository.getMessages(conversationId)
            val boundedHistory = PromptContextBuilder.trimRecentHistory(allMessages)
            val turns = buildList {
                add(ChatPromptTurn("system", systemPrompt))
                boundedHistory.forEach { msg ->
                    add(ChatPromptTurn(msg.role.wireValue, msg.content))
                }
            }

            _session.value = _session.value.copy(
                progress = ChatProgressPhase.RunningInference(GenerationPhase.PREPARING_PROMPT, 0)
            )

            val startedAt = System.currentTimeMillis()
            val genResult = inferenceEngine.generateResponse(
                request = GenerationRequest(turns = turns, settings = settings.inference),
                onProgress = { phase, tokCount ->
                    _session.value = _session.value.copy(
                        progress = ChatProgressPhase.RunningInference(phase, tokCount)
                    )
                }
            )
            val latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)

            val assistantMsgId = UUID.randomUUID().toString()
            if (genResult.success) {
                val finalContent = if (genResult.visibleText.isBlank() && genResult.wasCancelled) {
                    context.getString(R.string.chat_stopped_notice)
                } else {
                    genResult.visibleText.ifBlank { "(No output generated)" }
                }

                chatRepository.appendMessage(
                    ChatMessage(
                        id = assistantMsgId,
                        conversationId = conversationId,
                        role = MessageRole.ASSISTANT,
                        content = finalContent,
                        reasoningContent = genResult.thinkingText,
                        createdAtMillis = System.currentTimeMillis(),
                        modelShortCode = activeModelState.spec.shortCode,
                        tokensPerSecond = genResult.tokensPerSecond,
                        latencyMs = latencyMs
                    ),
                    activeModelWireId = settings.inference.activeModelId.wireId
                )

                    if (genResult.promptTruncated && genResult.droppedPromptTokens > 0) {
                        _session.value = _session.value.copy(
                            transientNotice = "Context window full: trimmed ${genResult.droppedPromptTokens} middle prompt tokens to fit."
                        )
                    }

                    if (webResults.isNotEmpty()) {
                        _session.value = _session.value.copy(
                            latestWebResults = _session.value.latestWebResults + (assistantMsgId to webResults)
                        )
                    }
                } else {
                    chatRepository.appendMessage(
                        ChatMessage(
                            id = assistantMsgId,
                            conversationId = conversationId,
                            role = MessageRole.ASSISTANT,
                            content = genResult.error ?: "Inference failed",
                            createdAtMillis = System.currentTimeMillis(),
                            modelShortCode = activeModelState.spec.shortCode,
                            isError = true
                        ),
                        activeModelWireId = settings.inference.activeModelId.wireId
                    )
                }
            }

            if (exclusiveExecutionGuard != null) {
                val acquired = exclusiveExecutionGuard.invoke(runLlmSection)
                if (!acquired) {
                    _session.value = _session.value.copy(
                        transientNotice = "Another heavy on-device task is active. Wait or stop it before sending."
                    )
                }
            } else {
                runLlmSection()
            }
        } catch (_: CancellationException) {
            inferenceEngine.cancelGeneration()
        } finally {
            _session.value = _session.value.copy(progress = ChatProgressPhase.Idle)
        }
    }
}
