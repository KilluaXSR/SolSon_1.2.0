package com.solson.experience.fiber.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.text.ClickableText
import com.solson.core.experience.api.ChatAttachmentDraft
import com.solson.core.experience.api.ExperiencePorts
import com.solson.core.experience.api.ExperienceProgressState
import com.solson.core.experience.api.InlineSegment
import com.solson.core.experience.api.LightweightMarkdownParser
import com.solson.core.experience.api.MessageBlock
import com.solson.core.experience.api.VoiceEngineMode
import com.solson.core.experience.api.VoiceErrorKind
import com.solson.core.localization.R
import com.solson.core.model.AttachmentKind
import com.solson.core.model.ChatAttachment
import com.solson.core.model.ChatMessage
import com.solson.core.model.MessageFeedback
import com.solson.core.model.MessageRole
import com.solson.core.model.WebSearchResult
import com.solson.experience.fiber.icons.FiberOpticIcons
import com.solson.experience.fiber.primitives.FiberAnchorButton
import com.solson.experience.fiber.primitives.FiberOrbIconButton
import com.solson.experience.fiber.primitives.FiberPhaseBeam
import com.solson.experience.fiber.primitives.fiberDatumRail
import com.solson.experience.fiber.primitives.fiberGlassBar
import com.solson.experience.fiber.primitives.fiberPlate
import com.solson.experience.fiber.primitives.fiberRecessedWell
import com.solson.experience.fiber.signature.SolSonSignatureVisual
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberTypography
import com.solson.inference.api.GenerationPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val OctagonShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val c = minOf(w, h) * 0.28f
    moveTo(c, 0f)
    lineTo(w - c, 0f)
    lineTo(w, c)
    lineTo(w, h - c)
    lineTo(w - c, h)
    lineTo(c, h)
    lineTo(0f, h - c)
    lineTo(0f, c)
    close()
}

@Composable
fun FiberChatScreen(
    ports: ExperiencePorts,
    onOpenDrawer: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val settings by ports.settings.settings.collectAsState()
    val conversations by ports.chat.conversations.collectAsState()
    val messages by ports.chat.activeMessages.collectAsState()
    val chatState by ports.chat.chatState.collectAsState()
    val drafts by ports.chat.draftsByConversation.collectAsState()
    val models by ports.models.models.collectAsState()
    val profile by ports.memory.profile.collectAsState()
    val attachmentState by ports.attachments.state.collectAsState()
    val visionState by ports.vision.state.collectAsState()

    val activeConvoId = chatState.activeConversationId
    val activeConversation = remember(conversations, activeConvoId) {
        conversations.firstOrNull { it.id == activeConvoId }
    }
    val draftText = drafts[activeConvoId].orEmpty()
    val activeModelState = remember(models, settings.inference.activeModelId) {
        models.firstOrNull { it.spec.id == settings.inference.activeModelId }
    }
    val isActiveModelReady = activeModelState?.isReady == true
    val useWebSearch = settings.webSearchEnabled && !settings.offlineOnlyMode

    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var copiedToast by remember { mutableStateOf(false) }
    LaunchedEffect(copiedToast) {
        if (copiedToast) {
            delay(1600)
            copiedToast = false
        }
    }

    val voiceState by ports.voice.state.collectAsState()

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val mimeTypes = uris.map { uri -> context.contentResolver.getType(uri).orEmpty() }
            ports.attachments.stagePickedMedia(
                uriStrings = uris.map { it.toString() },
                mimeTypes = mimeTypes
            )
        }
    }

    LaunchedEffect(Unit) {
        ports.voice.refreshCapabilities()
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        ports.voice.onRecordPermissionResult(granted)
    }

    LaunchedEffect(voiceState.finalTranscript) {
        val transcript = voiceState.finalTranscript
        if (!transcript.isNullOrBlank()) {
            val consumed = ports.voice.consumeFinalTranscript()
            if (!consumed.isNullOrBlank()) {
                val merged = if (draftText.isBlank()) consumed else "$draftText $consumed"
                ports.chat.updateDraft(activeConvoId, merged)
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                val merged = if (draftText.isBlank()) spoken else "$draftText $spoken"
                ports.chat.updateDraft(activeConvoId, merged)
            }
        }
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        ports.voice.onRecordPermissionResult(granted)
        if (granted) {
            ports.voice.startListening(settings.language.tag)
        }
    }

    val launchVoice: () -> Unit = {
        ports.voice.clearError()
        if (voiceState.isListening) {
            ports.voice.stopListening()
        } else if (voiceState.recognitionMode == VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language.tag)
            }
            try {
                voiceLauncher.launch(intent)
            } catch (_: Throwable) {
                ports.voice.startListening(settings.language.tag)
            }
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            ports.voice.onRecordPermissionResult(hasPerm)
            if (hasPerm) {
                ports.voice.startListening(settings.language.tag)
            } else {
                recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val submitPrompt: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        val hasDraftMedia = attachmentState.pendingDrafts.isNotEmpty()
        if ((trimmed.isNotEmpty() || hasDraftMedia) && !chatState.isBusy) {
            val effectivePrompt = trimmed.ifEmpty { context.getString(R.string.attach_analyze_vision) }
            ports.chat.sendPrompt(effectivePrompt, useWebSearch)
            ports.chat.clearDraft(activeConvoId)
        }
    }

    val isOpeningScene = messages.isEmpty() && !chatState.isBusy
    val listState = rememberLazyListState()
    val showJumpToLatest by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && lastVisible < total - 2
        }
    }

    LaunchedEffect(messages.size, chatState.progress) {
        if (messages.isNotEmpty() && !showJumpToLatest) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    // Single-owner WindowInsets strategy: Scaffold consumes zero insets.
    Scaffold(
        containerColor = palette.m0Canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(palette.m0Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Header bar with docked Signature Visual when inside an active conversation
            FiberTopHeader(
                dockedVisual = !isOpeningScene,
                activeModelCode = activeModelState?.spec?.shortCode ?: settings.inference.activeModelId.name,
                modelReady = isActiveModelReady,
                isBusy = chatState.isBusy,
                isTemporary = activeConversation?.isTemporary == true,
                onOpenDrawer = onOpenDrawer,
                onOpenModels = onOpenModels,
                onNewChat = { ports.chat.startNewChat() },
                onTemporaryChat = { ports.chat.startTemporaryChat() },
                onOpenSettings = onOpenSettings
            )

            // Active progress notice + Optical Phase Beam
            val phaseLabel = progressLabel(chatState.progress)
            AnimatedVisibility(
                visible = phaseLabel != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    FiberPhaseBeam()
                    if (phaseLabel != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.m1Inset)
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = phaseLabel,
                                style = typography.monoTelemetry,
                                color = palette.dispersionCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (!chatState.transientNotice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.WarningShard,
                        contentDescription = null,
                        tint = palette.statusWarn,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = chatState.transientNotice.orEmpty(),
                        style = typography.captionMicro,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { ports.chat.dismissNotice() }
                            .semantics { contentDescription = context.getString(R.string.fiber_close) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = FiberOpticIcons.Close,
                            contentDescription = null,
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            if (activeConversation?.isTemporary == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.Memory,
                        contentDescription = null,
                        tint = palette.statusWarn,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.chat_temporary_banner),
                        style = typography.captionMicro,
                        color = palette.statusWarn,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (activeConversation?.isBranch == true && !activeConversation.parentConversationId.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.chat_branched_from_label),
                        style = typography.captionMicro,
                        color = palette.inkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.chat_open_parent),
                        style = typography.monoTelemetry,
                        color = palette.dispersionCyan,
                        modifier = Modifier.clickable(role = Role.Button) {
                            ports.chat.openParentConversation(activeConversation.parentConversationId!!)
                        }
                    )
                }
            }

            if (!isActiveModelReady) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.WarningShard,
                        contentDescription = null,
                        tint = palette.statusWarn,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.chat_model_missing_banner),
                        style = typography.captionMicro,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    FiberAnchorButton(
                        text = stringResource(R.string.chat_open_models),
                        onClick = onOpenModels
                    )
                }
            }

            // Central workspace: Opening Scene OR Active Editorial Thread
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (isOpeningScene) {
                    FiberOpeningScene(
                        userName = profile.name,
                        activeModelName = activeModelState?.spec?.displayName ?: settings.inference.activeModelId.name,
                        activeModelCode = activeModelState?.spec?.shortCode ?: settings.inference.activeModelId.name,
                        modelReady = activeModelState?.isReady == true,
                        onSuggestionClick = { prompt -> submitPrompt(prompt) },
                        onVoiceClick = launchVoice,
                        onMemoryClick = onOpenMemory,
                        onModelsClick = onOpenModels,
                        onLibraryClick = onOpenMedia
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            if (msg.role == MessageRole.USER) {
                                FiberUserMessageRow(
                                    text = msg.content,
                                    attachments = attachmentState.attachmentsByMessage[msg.id].orEmpty(),
                                    isBusy = chatState.isBusy,
                                    onAttachmentClick = { previewAttachment = it },
                                    onBranch = { ports.chat.branchFromMessage(msg.id) }
                                )
                            } else {
                                FiberAssistantMessageBlock(
                                    message = msg,
                                    isStreaming = chatState.isBusy && msg.id == messages.lastOrNull()?.id,
                                    isSpeaking = voiceState.isSpeaking && voiceState.speakingMessageId == msg.id,
                                    sources = chatState.latestWebResults[msg.id].orEmpty(),
                                    onCopy = { text ->
                                        clipboard.setText(AnnotatedString(text))
                                        copiedToast = true
                                    },
                                    onSpeakToggle = {
                                        if (voiceState.isSpeaking && voiceState.speakingMessageId == msg.id) {
                                            ports.voice.stopSpeaking()
                                        } else {
                                            ports.voice.speak(msg.id, msg.content, settings.language.tag)
                                        }
                                    },
                                    onRegenerate = {
                                        if (!chatState.isBusy) {
                                            ports.chat.regenerateMessage(msg, useWebSearch)
                                        }
                                    },
                                    onBranch = {
                                        if (!chatState.isBusy) {
                                            ports.chat.branchFromMessage(msg.id)
                                        }
                                    },
                                    onFeedback = { fb ->
                                        ports.chat.setFeedback(msg.id, fb)
                                    },
                                    onOpenUrl = { url -> openSafeCustomTab(context, url) }
                                )
                            }
                        }
                    }

                    if (showJumpToLatest) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .fiberGlassBar(cornerRadius = 18.dp)
                                .clickable(role = Role.Button) {
                                    scope.launch {
                                        if (messages.isNotEmpty()) {
                                            listState.animateScrollToItem(messages.lastIndex)
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = FiberOpticIcons.ArrowDown,
                                contentDescription = null,
                                tint = palette.inkPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.fiber_jump_latest),
                                style = typography.captionMicro,
                                color = palette.inkPrimary
                            )
                        }
                    }
                }

                if (copiedToast) {
                    Text(
                        text = stringResource(R.string.chat_copied),
                        style = typography.captionMicro,
                        color = palette.inkOnAnchor,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.anchorSurface)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Active voice recognition / error strip above composer
            if (voiceState.isListening) {
                val modeBadge = when (voiceState.recognitionMode) {
                    VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE -> stringResource(R.string.voice_mode_on_device)
                    VoiceEngineMode.ANDROID_SYSTEM_SERVICE -> stringResource(R.string.voice_mode_system)
                    VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> stringResource(R.string.voice_mode_external)
                    VoiceEngineMode.UNAVAILABLE -> stringResource(R.string.voice_mode_unavailable)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.7f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.Mic,
                        contentDescription = null,
                        tint = palette.dispersionCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (voiceState.partialTranscript.isNotBlank()) {
                                voiceState.partialTranscript
                            } else {
                                stringResource(R.string.voice_listening)
                            },
                            style = typography.bodyCompact,
                            color = palette.inkPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = modeBadge,
                            style = typography.monoTelemetry,
                            color = palette.dispersionCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ActionIcon(
                        icon = FiberOpticIcons.Stop,
                        contentDescription = stringResource(R.string.voice_stop_listening),
                        tint = palette.dispersionCyan,
                        onClick = { ports.voice.stopListening() }
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.chat_cancel),
                        tint = palette.inkSecondary,
                        onClick = { ports.voice.cancelListening() }
                    )
                }
            } else if (voiceState.errorKind != VoiceErrorKind.NONE) {
                val errText = when (voiceState.errorKind) {
                    VoiceErrorKind.PERMISSION_DENIED -> stringResource(R.string.voice_perm_needed)
                    VoiceErrorKind.NO_MATCH -> stringResource(R.string.voice_error_no_match)
                    VoiceErrorKind.NETWORK_REQUIRED -> if (settings.offlineOnlyMode) {
                        stringResource(R.string.settings_offline_only_voice_blocked)
                    } else {
                        stringResource(R.string.voice_error_network)
                    }
                    VoiceErrorKind.LANGUAGE_UNSUPPORTED -> stringResource(R.string.voice_error_lang)
                    VoiceErrorKind.AUDIO_ERROR -> stringResource(R.string.voice_error_audio)
                    VoiceErrorKind.RECOGNIZER_BUSY -> stringResource(R.string.voice_error_busy)
                    VoiceErrorKind.TTS_UNAVAILABLE -> stringResource(R.string.voice_error_tts)
                    else -> stringResource(R.string.voice_error_unavailable)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.WarningShard,
                        contentDescription = null,
                        tint = palette.statusWarn,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = errText,
                        style = typography.captionMicro,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.fiber_close),
                        tint = palette.inkSecondary,
                        onClick = { ports.voice.clearError() }
                    )
                }
            }

            // Attachment import / error strip
            if (attachmentState.isImporting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.attach_importing),
                        style = typography.monoTelemetry,
                        color = palette.dispersionCyan
                    )
                    FiberPhaseBeam(height = 2.dp)
                }
            } else if (!attachmentState.lastError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = attachmentState.lastError.orEmpty(),
                        style = typography.captionMicro,
                        color = palette.statusWarn,
                        modifier = Modifier.weight(1f)
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.fiber_close),
                        tint = palette.inkSecondary,
                        onClick = { ports.attachments.clearError() }
                    )
                }
            }

            // Vision Engine busy / result / error strip
            if (visionState.isBusy) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.dispersionCyan.copy(alpha = 0.7f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.vision_status_busy),
                        style = typography.monoTelemetry,
                        color = palette.dispersionCyan,
                        modifier = Modifier.weight(1f)
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Stop,
                        contentDescription = stringResource(R.string.vision_cancel),
                        tint = palette.statusDanger,
                        onClick = { ports.vision.cancelAnalysis() }
                    )
                }
            } else if (!visionState.lastError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusWarn.copy(alpha = 0.7f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = visionState.lastError.orEmpty(),
                        style = typography.captionMicro,
                        color = palette.statusWarn,
                        modifier = Modifier.weight(1f)
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.fiber_close),
                        tint = palette.inkSecondary,
                        onClick = { ports.vision.clearError() }
                    )
                }
            } else if (visionState.lastResult != null && visionState.lastResult?.answerText?.isNotBlank() == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .fiberPlate(cornerRadius = 12.dp, accentRim = palette.statusReady.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = visionState.lastResult?.answerText.orEmpty(),
                        style = typography.captionMicro,
                        color = palette.inkPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    ActionIcon(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.fiber_close),
                        tint = palette.inkSecondary,
                        onClick = { ports.vision.clearLastResult() }
                    )
                }
            }

            // Floating smoked-sapphire / ceramic composer
            FiberComposer(
                text = draftText,
                onTextChange = { ports.chat.updateDraft(activeConvoId, it) },
                pendingDrafts = attachmentState.pendingDrafts,
                onAttachClick = {
                    mediaPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                onRemoveDraft = { ports.attachments.removePendingDraft(it) },
                webSearchEnabled = useWebSearch,
                offlineOnlyMode = settings.offlineOnlyMode,
                onToggleWebSearch = {
                    if (!settings.offlineOnlyMode) {
                        ports.settings.setWebSearchEnabled(!useWebSearch)
                    }
                },
                isBusy = chatState.isBusy,
                isListening = voiceState.isListening,
                onVoiceClick = launchVoice,
                onSendClick = { submitPrompt(draftText) },
                onStopClick = { ports.chat.stopGeneration() }
            )
        }
    }

    previewAttachment?.let { att ->
        Dialog(
            onDismissRequest = { previewAttachment = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val previewBmp = remember(att.localPath, att.thumbnailPath) {
                loadBoundedBitmap(
                    path = if (att.kind == AttachmentKind.VIDEO) att.thumbnailPath ?: att.localPath else att.localPath,
                    maxEdgePx = 1024
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.scrim)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = att.displayName,
                        style = typography.labelControl,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    FiberOrbIconButton(
                        icon = FiberOpticIcons.Close,
                        contentDescription = stringResource(R.string.attach_preview_close),
                        onClick = { previewAttachment = null },
                        size = 40.dp
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .fiberRecessedWell(cornerRadius = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewBmp != null) {
                        Image(
                            bitmap = previewBmp.asImageBitmap(),
                            contentDescription = att.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = att.mimeType.ifBlank { att.kind.name },
                            style = typography.monoTelemetry,
                            color = palette.inkSecondary
                        )
                    }
                    if (att.kind == AttachmentKind.VIDEO) {
                        Text(
                            text = stringResource(R.string.attach_video_badge),
                            style = typography.monoTelemetry,
                            color = palette.inkOnAnchor,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.anchorSurface.copy(alpha = 0.85f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                if (!att.visualSummary.isNullOrBlank()) {
                    Text(
                        text = att.visualSummary.orEmpty(),
                        style = typography.captionMicro,
                        color = palette.inkSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fiberPlate(cornerRadius = 10.dp)
                            .padding(10.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FiberAnchorButton(
                        text = stringResource(R.string.attach_analyze_vision),
                        enabled = !visionState.isBusy,
                        onClick = {
                            ports.vision.analyzeAttachments(
                                prompt = draftText.ifBlank { context.getString(R.string.attach_analyze_vision) },
                                attachmentIds = listOf(att.id),
                                languageTag = settings.language.tag
                            )
                            previewAttachment = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (att.kind == AttachmentKind.IMAGE) {
                        ActionIcon(
                            icon = FiberOpticIcons.SearchHistory,
                            contentDescription = stringResource(R.string.attach_extract_ocr),
                            tint = palette.dispersionCyan,
                            onClick = {
                                ports.vision.extractOcrFromAttachment(att.id)
                                previewAttachment = null
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FiberTopHeader(
    dockedVisual: Boolean,
    activeModelCode: String,
    modelReady: Boolean,
    isBusy: Boolean,
    isTemporary: Boolean = false,
    onOpenDrawer: () -> Unit,
    onOpenModels: () -> Unit,
    onNewChat: () -> Unit,
    onTemporaryChat: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FiberOrbIconButton(
            icon = FiberOpticIcons.Menu,
            contentDescription = stringResource(R.string.nav_open_menu),
            onClick = onOpenDrawer,
            size = 42.dp
        )

        Spacer(modifier = Modifier.weight(1f))

        // Central optical telemetry capsule (with docked Signature Visual inside active chats)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp))
                .fiberPlate(
                    cornerRadius = 22.dp,
                    accentRim = if (isBusy) palette.dispersionCyan.copy(alpha = 0.6f) else null
                )
                .clickable(role = Role.Button, onClick = onOpenModels)
                .padding(horizontal = if (dockedVisual) 10.dp else 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (dockedVisual) {
                SolSonSignatureVisual(size = 24.dp, docked = true)
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (modelReady) palette.statusReady else palette.statusWarn)
                )
            }
            Text(
                text = stringResource(R.string.app_name),
                style = typography.labelControl,
                color = palette.inkPrimary
            )
            Text(
                text = activeModelCode,
                style = typography.monoTelemetry,
                color = if (modelReady) palette.dispersionCyan else palette.statusWarn
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        FiberOrbIconButton(
            icon = FiberOpticIcons.Memory,
            contentDescription = stringResource(R.string.chat_temporary_action),
            onClick = { if (!isBusy) onTemporaryChat() },
            tint = if (isTemporary) palette.statusWarn else palette.inkSecondary,
            size = 38.dp
        )

        if (dockedVisual) {
            FiberOrbIconButton(
                icon = FiberOpticIcons.NewChat,
                contentDescription = stringResource(R.string.nav_new_chat),
                onClick = { if (!isBusy) onNewChat() },
                size = 40.dp
            )
        }

        FiberOrbIconButton(
            icon = FiberOpticIcons.Settings,
            contentDescription = stringResource(R.string.nav_settings),
            onClick = onOpenSettings,
            size = 42.dp
        )
    }
}

@Composable
private fun FiberOpeningScene(
    userName: String,
    activeModelName: String,
    activeModelCode: String,
    modelReady: Boolean,
    onSuggestionClick: (String) -> Unit,
    onVoiceClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onModelsClick: () -> Unit,
    onLibraryClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    val greeting = if (userName.isNotBlank()) {
        stringResource(R.string.fiber_greeting_named, userName.trim())
    } else {
        stringResource(R.string.fiber_greeting_default)
    }

    val draftPrompt = stringResource(R.string.fiber_starter_draft_prompt)
    val reasonPrompt = stringResource(R.string.fiber_starter_reason_prompt)
    val webPrompt = stringResource(R.string.fiber_starter_web_prompt)
    val codePrompt = stringResource(R.string.fiber_starter_code_prompt)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                SolSonSignatureVisual(size = 188.dp, docked = false)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = greeting,
                    style = typography.displayHero,
                    color = palette.inkPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "$activeModelCode · $activeModelName · " +
                        stringResource(
                            if (modelReady) R.string.settings_model_status_ready
                            else R.string.models_status_not_downloaded
                        ),
                    style = typography.monoTelemetry,
                    color = palette.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 2x2 sculptural starter plates (real prompts, zero fake capabilities)
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StarterPlate(
                        title = stringResource(R.string.fiber_starter_draft_title),
                        subtitle = stringResource(R.string.fiber_starter_draft_sub),
                        icon = FiberOpticIcons.Edit,
                        onClick = { onSuggestionClick(draftPrompt) },
                        modifier = Modifier.weight(1f)
                    )
                    StarterPlate(
                        title = stringResource(R.string.fiber_starter_reason_title),
                        subtitle = stringResource(R.string.fiber_starter_reason_sub),
                        icon = FiberOpticIcons.Models,
                        onClick = { onSuggestionClick(reasonPrompt) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StarterPlate(
                        title = stringResource(R.string.fiber_starter_web_title),
                        subtitle = stringResource(R.string.fiber_starter_web_sub),
                        icon = FiberOpticIcons.SearchWeb,
                        onClick = { onSuggestionClick(webPrompt) },
                        modifier = Modifier.weight(1f)
                    )
                    StarterPlate(
                        title = stringResource(R.string.fiber_starter_code_title),
                        subtitle = stringResource(R.string.fiber_starter_code_sub),
                        icon = FiberOpticIcons.Memory,
                        onClick = { onSuggestionClick(codePrompt) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4-tool optical capability rail
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberPlate(cornerRadius = 14.dp)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CapabilityRailItem(
                    icon = FiberOpticIcons.Mic,
                    label = stringResource(R.string.fiber_tool_voice),
                    onClick = onVoiceClick
                )
                CapabilityRailItem(
                    icon = FiberOpticIcons.Memory,
                    label = stringResource(R.string.fiber_tool_memory),
                    onClick = onMemoryClick
                )
                CapabilityRailItem(
                    icon = FiberOpticIcons.Models,
                    label = stringResource(R.string.fiber_tool_models),
                    onClick = onModelsClick
                )
                CapabilityRailItem(
                    icon = FiberOpticIcons.MediaLibrary,
                    label = stringResource(R.string.fiber_tool_library),
                    onClick = onLibraryClick
                )
            }
        }
    }
}

@Composable
private fun StarterPlate(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .fiberPlate(cornerRadius = 14.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.m1Inset),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.inkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Icon(
                imageVector = FiberOpticIcons.LaunchDiagonal,
                contentDescription = null,
                tint = palette.inkTertiary,
                modifier = Modifier.size(15.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = typography.labelControl,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = typography.captionMicro,
                color = palette.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CapabilityRailItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.inkPrimary,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = typography.captionMicro,
            color = palette.inkSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun FiberUserMessageRow(
    text: String,
    attachments: List<ChatAttachment> = emptyList(),
    isBusy: Boolean = false,
    onAttachmentClick: (ChatAttachment) -> Unit = {},
    onBranch: () -> Unit = {}
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                attachments.forEach { att ->
                    val thumb = remember(att.thumbnailPath, att.localPath) {
                        loadBoundedBitmap(att.thumbnailPath ?: att.localPath, maxEdgePx = 256)
                    }
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .fiberPlate(cornerRadius = 10.dp)
                            .clickable(role = Role.Button) { onAttachmentClick(att) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (thumb != null) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = att.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = FiberOpticIcons.MediaLibrary,
                                contentDescription = att.displayName,
                                tint = palette.inkSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (att.kind == AttachmentKind.VIDEO) {
                            Text(
                                text = stringResource(R.string.attach_video_badge),
                                style = typography.captionMicro.copy(fontSize = 8.sp),
                                color = palette.inkOnAnchor,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(3.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(palette.anchorSurface.copy(alpha = 0.85f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .fiberPlate(cornerRadius = 16.dp, elevated = true)
                .padding(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Text(
                text = text,
                style = typography.bodyEditorial,
                color = palette.inkPrimary
            )
        }
        if (!isBusy) {
            Text(
                text = stringResource(R.string.chat_branch_action),
                style = typography.captionMicro,
                color = palette.inkTertiary,
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .clickable(role = Role.Button, onClick = onBranch)
            )
        }
    }
}

@Composable
private fun FiberAssistantMessageBlock(
    message: ChatMessage,
    isStreaming: Boolean,
    isSpeaking: Boolean,
    sources: List<WebSearchResult>,
    onCopy: (String) -> Unit,
    onSpeakToggle: () -> Unit,
    onRegenerate: () -> Unit,
    onBranch: () -> Unit = {},
    onFeedback: (MessageFeedback) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val blocks = remember(message.content) { LightweightMarkdownParser.parse(message.content) }
    var reasoningOpen by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fiberDatumRail(active = isStreaming)
            .padding(start = 14.dp, end = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header telemetry stamp
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message.modelShortCode ?: stringResource(R.string.app_name),
                style = typography.monoTelemetry,
                color = if (message.isError) palette.statusDanger else palette.dispersionCyan
            )
            message.tokensPerSecond?.takeIf { it > 0f }?.let { tps ->
                Text(
                    text = stringResource(R.string.chat_tps_format, tps),
                    style = typography.monoTelemetry,
                    color = palette.inkTertiary
                )
            }
        }

        // Collapsible Reasoning Trace caliper accordion
        if (!message.reasoningContent.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fiberRecessedWell(cornerRadius = 10.dp)
                    .clickable(role = Role.Button) { reasoningOpen = !reasoningOpen }
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.chat_thinking_header),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Icon(
                        imageVector = FiberOpticIcons.CaliperChevron,
                        contentDescription = null,
                        tint = palette.inkSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(if (reasoningOpen) 180f else 0f)
                    )
                }
                if (reasoningOpen) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = message.reasoningContent.orEmpty(),
                        style = typography.bodyCompact,
                        color = palette.inkTertiary
                    )
                }
            }
        }

        // Editorial borderless message body rendered via LightweightMarkdownParser + inline spans
        val baseInk = if (message.isError) palette.statusDanger else palette.inkPrimary
        blocks.forEach { block ->
            when (block) {
                is MessageBlock.Heading -> {
                    val fontSize = when (block.level) {
                        1 -> 19.sp
                        2 -> 17.sp
                        else -> 15.5.sp
                    }
                    InlineMarkdownText(
                        raw = block.text,
                        style = typography.bodyEditorial.copy(
                            fontSize = fontSize,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.inkPrimary
                        ),
                        onOpenUrl = onOpenUrl
                    )
                }
                is MessageBlock.Paragraph -> {
                    InlineMarkdownText(
                        raw = block.text,
                        style = typography.bodyEditorial.copy(color = baseInk),
                        onOpenUrl = onOpenUrl
                    )
                }
                is MessageBlock.BulletItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = typography.bodyEditorial,
                            color = palette.dispersionCyan
                        )
                        InlineMarkdownText(
                            raw = block.text,
                            style = typography.bodyEditorial.copy(color = baseInk),
                            onOpenUrl = onOpenUrl,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MessageBlock.CodeBlock -> {
                    FiberCodePlate(
                        language = block.language,
                        code = block.code,
                        onCopy = { onCopy(block.code) }
                    )
                }
            }
        }

        if (message.content.isEmpty() && isStreaming) {
            Text(
                text = "▍",
                style = typography.monoCode,
                color = palette.dispersionCyan
            )
        }

        // Web references micro-plates
        if (sources.isNotEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.chat_sources_header),
                style = typography.captionMicro,
                color = palette.inkTertiary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sources.forEach { src ->
                    Column(
                        modifier = Modifier
                            .widthIn(min = 148.dp, max = 210.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .fiberPlate(cornerRadius = 10.dp)
                            .clickable(role = Role.Button) { onOpenUrl(src.url) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = src.title,
                            style = typography.captionMicro,
                            color = palette.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = src.source,
                            style = typography.monoTelemetry,
                            color = palette.dispersionCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Compact precision action rail
        if (!isStreaming) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionIcon(
                    icon = FiberOpticIcons.Copy,
                    contentDescription = stringResource(R.string.chat_action_copy),
                    tint = palette.inkTertiary,
                    onClick = { onCopy(message.content) }
                )
                ActionIcon(
                    icon = if (isSpeaking) FiberOpticIcons.Stop else FiberOpticIcons.Speaker,
                    contentDescription = stringResource(
                        if (isSpeaking) R.string.voice_stop_speaking else R.string.voice_speak
                    ),
                    tint = if (isSpeaking) palette.dispersionCyan else palette.inkTertiary,
                    onClick = onSpeakToggle
                )
                ActionIcon(
                    icon = FiberOpticIcons.Regenerate,
                    contentDescription = stringResource(R.string.chat_action_regenerate),
                    tint = palette.inkTertiary,
                    onClick = onRegenerate
                )
                if (!message.isError) {
                    ActionIcon(
                        icon = FiberOpticIcons.NewChat,
                        contentDescription = stringResource(R.string.chat_branch_action),
                        tint = palette.inkTertiary,
                        onClick = onBranch
                    )
                }
                ActionIcon(
                    icon = FiberOpticIcons.ThumbUp,
                    contentDescription = stringResource(R.string.chat_action_like),
                    tint = if (message.feedback == MessageFeedback.LIKE) palette.statusReady else palette.inkTertiary,
                    onClick = {
                        val next = if (message.feedback == MessageFeedback.LIKE) MessageFeedback.NONE else MessageFeedback.LIKE
                        onFeedback(next)
                    }
                )
                ActionIcon(
                    icon = FiberOpticIcons.ThumbDown,
                    contentDescription = stringResource(R.string.chat_action_dislike),
                    tint = if (message.feedback == MessageFeedback.DISLIKE) palette.statusDanger else palette.inkTertiary,
                    onClick = {
                        val next = if (message.feedback == MessageFeedback.DISLIKE) MessageFeedback.NONE else MessageFeedback.DISLIKE
                        onFeedback(next)
                    }
                )
            }
        }
    }
}

@Composable
private fun FiberCodePlate(
    language: String,
    code: String,
    onCopy: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.codeWell)
                .border(1.dp, palette.dividerHairline, RoundedCornerShape(10.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.m1Inset)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = language.ifBlank { "code" },
                    style = typography.monoTelemetry,
                    color = palette.inkTertiary
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onCopy)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.Copy,
                        contentDescription = null,
                        tint = palette.inkSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(R.string.fiber_copy_code),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                }
            }
            Text(
                text = code,
                style = typography.monoCode,
                color = palette.inkPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            )
        }
    }
}

@Composable
private fun ActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun FiberComposer(
    text: String,
    onTextChange: (String) -> Unit,
    pendingDrafts: List<ChatAttachmentDraft>,
    onAttachClick: () -> Unit,
    onRemoveDraft: (String) -> Unit,
    webSearchEnabled: Boolean,
    offlineOnlyMode: Boolean,
    onToggleWebSearch: () -> Unit,
    isBusy: Boolean,
    isListening: Boolean,
    onVoiceClick: () -> Unit,
    onSendClick: () -> Unit,
    onStopClick: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    val sendDesc = stringResource(R.string.chat_send)
    val stopDesc = stringResource(R.string.chat_stop)
    val voiceDesc = stringResource(R.string.chat_voice_input)
    val webDesc = stringResource(R.string.chat_web_search_toggle)
    val attachDesc = stringResource(R.string.attach_media)
    val removeDesc = stringResource(R.string.attach_remove)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .fiberGlassBar(cornerRadius = 20.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (pendingDrafts.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pendingDrafts.forEach { draft ->
                    val bmp = remember(draft.thumbnailPath, draft.localPath) {
                        loadBoundedBitmap(draft.thumbnailPath ?: draft.localPath, maxEdgePx = 192)
                    }
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.m1Inset)
                            .border(1.dp, palette.dividerHairline, RoundedCornerShape(10.dp))
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = draft.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = FiberOpticIcons.MediaLibrary,
                                contentDescription = draft.displayName,
                                tint = palette.inkSecondary,
                                modifier = Modifier
                                    .size(20.dp)
                                    .align(Alignment.Center)
                            )
                        }
                        if (draft.kind == AttachmentKind.VIDEO) {
                            Text(
                                text = stringResource(R.string.attach_video_badge),
                                style = typography.captionMicro.copy(fontSize = 8.sp),
                                color = palette.inkOnAnchor,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(2.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(palette.anchorSurface.copy(alpha = 0.85f))
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(2.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(palette.scrim)
                                .clickable(role = Role.Button) { onRemoveDraft(draft.id) }
                                .semantics { contentDescription = removeDesc },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = FiberOpticIcons.Close,
                                contentDescription = null,
                                tint = palette.inkPrimary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            if (text.isEmpty()) {
                Text(
                    text = stringResource(R.string.chat_input_hint),
                    style = typography.bodyEditorial,
                    color = palette.inkTertiary
                )
            }
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                textStyle = typography.bodyEditorial.copy(color = palette.inkPrimary),
                cursorBrush = SolidColor(palette.m5FocusRim),
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.m1Inset)
                        .border(1.dp, palette.dividerHairline, RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onAttachClick)
                        .semantics { contentDescription = attachDesc },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.MediaLibrary,
                        contentDescription = null,
                        tint = palette.inkSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (webSearchEnabled) palette.dispersionCyan.copy(alpha = 0.16f)
                            else palette.m1Inset
                        )
                        .border(
                            1.dp,
                            if (webSearchEnabled) palette.dispersionCyan.copy(alpha = 0.55f)
                            else palette.dividerHairline,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(enabled = !offlineOnlyMode, role = Role.Switch, onClick = onToggleWebSearch)
                        .semantics { contentDescription = webDesc }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.SearchWeb,
                        contentDescription = null,
                        tint = when {
                            offlineOnlyMode -> palette.inkTertiary
                            webSearchEnabled -> palette.dispersionCyan
                            else -> palette.inkSecondary
                        },
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.fiber_web_search_short),
                        style = typography.captionMicro,
                        color = when {
                            offlineOnlyMode -> palette.inkTertiary
                            webSearchEnabled -> palette.dispersionCyan
                            else -> palette.inkSecondary
                        }
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isListening) palette.dispersionCyan.copy(alpha = 0.2f)
                            else palette.m1Inset
                        )
                        .border(
                            1.dp,
                            if (isListening) palette.dispersionCyan else palette.dividerHairline,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(role = Role.Button, onClick = onVoiceClick)
                        .semantics { contentDescription = voiceDesc },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isListening) FiberOpticIcons.Stop else FiberOpticIcons.Mic,
                        contentDescription = null,
                        tint = if (isListening) palette.dispersionCyan else palette.inkSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (isBusy) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(OctagonShape)
                        .background(palette.statusDangerSurface)
                        .border(1.5.dp, palette.statusDanger, OctagonShape)
                        .clickable(role = Role.Button, onClick = onStopClick)
                        .semantics { contentDescription = stopDesc },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.Stop,
                        contentDescription = null,
                        tint = palette.statusDanger,
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                val canSend = text.isNotBlank() || pendingDrafts.isNotEmpty()
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canSend) palette.anchorSurface else palette.m1Inset)
                        .border(
                            1.dp,
                            if (canSend) palette.anchorSurface else palette.dividerHairline,
                            CircleShape
                        )
                        .clickable(enabled = canSend, role = Role.Button, onClick = onSendClick)
                        .semantics { contentDescription = sendDesc },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FiberOpticIcons.Send,
                        contentDescription = null,
                        tint = if (canSend) palette.inkOnAnchor else palette.inkTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun loadBoundedBitmap(path: String?, maxEdgePx: Int): Bitmap? {
    if (path.isNullOrBlank()) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdgePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(path, opts)
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun InlineMarkdownText(
    raw: String,
    style: androidx.compose.ui.text.TextStyle,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalFiberPalette.current
    val segments = remember(raw) { LightweightMarkdownParser.parseInline(raw) }
    val hasLinks = remember(segments) { segments.any { it is InlineSegment.Link } }

    val annotated = remember(segments, palette) {
        buildAnnotatedString {
            segments.forEach { seg ->
                when (seg) {
                    is InlineSegment.Plain -> append(seg.text)
                    is InlineSegment.Bold -> {
                        val start = length
                        append(seg.text)
                        addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, length)
                    }
                    is InlineSegment.Italic -> {
                        val start = length
                        append(seg.text)
                        addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                    }
                    is InlineSegment.Code -> {
                        val start = length
                        append(" ${seg.text} ")
                        addStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = palette.codeWell,
                                color = palette.dispersionCyan
                            ),
                            start,
                            length
                        )
                    }
                    is InlineSegment.Link -> {
                        val start = length
                        append(seg.label)
                        addStyle(
                            SpanStyle(
                                color = palette.dispersionCyan,
                                textDecoration = TextDecoration.Underline
                            ),
                            start,
                            length
                        )
                        addStringAnnotation(
                            tag = "URL",
                            annotation = seg.url,
                            start = start,
                            end = length
                        )
                    }
                }
            }
        }
    }

    if (hasLinks) {
        @Suppress("DEPRECATION")
        ClickableText(
            text = annotated,
            style = style,
            modifier = modifier,
            onClick = { offset ->
                annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                    .firstOrNull()
                    ?.let { onOpenUrl(it.item) }
            }
        )
    } else {
        Text(
            text = annotated,
            style = style,
            modifier = modifier
        )
    }
}

@Composable
private fun progressLabel(progress: ExperienceProgressState): String? = when (progress) {
    ExperienceProgressState.Idle -> null
    ExperienceProgressState.SearchingWeb -> stringResource(R.string.chat_phase_searching)
    ExperienceProgressState.LoadingModel -> stringResource(R.string.chat_phase_loading)
    is ExperienceProgressState.RunningInference -> {
        val base = when (progress.phase) {
            GenerationPhase.PREPARING_PROMPT -> stringResource(R.string.chat_phase_preparing)
            GenerationPhase.PREFILLING -> stringResource(R.string.chat_phase_prefilling)
            GenerationPhase.GENERATING -> stringResource(R.string.chat_phase_generating, progress.generatedTokens)
            GenerationPhase.FINALIZING -> stringResource(R.string.chat_phase_finalizing)
        }
        if (progress.phase == GenerationPhase.GENERATING) base
        else stringResource(R.string.fiber_phase_tokens, base, progress.generatedTokens)
    }
}

private fun openSafeCustomTab(context: android.content.Context, rawUrl: String) {
    val parsed = try {
        Uri.parse(rawUrl)
    } catch (_: Throwable) {
        return
    }
    val scheme = parsed.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return
    try {
        CustomTabsIntent.Builder().build().launchUrl(context, parsed)
    } catch (_: Throwable) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, parsed))
        } catch (_: Throwable) {
            // No handler installed
        }
    }
}
