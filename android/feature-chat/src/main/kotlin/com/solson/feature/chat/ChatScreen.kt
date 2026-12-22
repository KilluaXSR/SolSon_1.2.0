package com.solson.feature.chat

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.OutlinedButton
import com.solson.core.experience.api.AttachmentState
import com.solson.core.experience.api.VisionState
import com.solson.core.experience.api.VoiceEngineMode
import com.solson.core.experience.api.VoiceErrorKind
import com.solson.core.experience.api.VoiceState
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.AttachmentKind
import com.solson.core.model.ChatAttachment
import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.MessageFeedback
import com.solson.core.model.MessageRole
import com.solson.core.model.ModelState
import com.solson.core.model.WebSearchResult
import com.solson.core.settings.AppSettings
import com.solson.core.ui.LocalSolSonPalette
import com.solson.core.ui.MetallicCard
import com.solson.core.ui.SolSonEmblem
import com.solson.core.ui.SolSonIcons
import com.solson.core.ui.SolSonTopBar
import com.solson.inference.api.GenerationPhase

@Composable
fun ChatScreen(
    title: String,
    messages: List<ChatMessage>,
    session: ChatUiSessionState,
    settings: AppSettings,
    activeModelState: ModelState?,
    onOpenMenu: () -> Unit,
    onOpenModels: () -> Unit,
    onNewChatClick: () -> Unit,
    onSend: (prompt: String, useWebSearch: Boolean) -> Unit,
    onStop: () -> Unit,
    onRegenerate: (ChatMessage, Boolean) -> Unit,
    onFeedback: (String, MessageFeedback) -> Unit,
    onWebSearchToggle: (Boolean) -> Unit = {},
    onDismissNotice: () -> Unit,
    voiceState: VoiceState? = null,
    onVoiceRefresh: () -> Unit = {},
    onVoicePermissionResult: (Boolean) -> Unit = {},
    onVoiceStart: (String) -> Unit = {},
    onVoiceStop: () -> Unit = {},
    onVoiceCancel: () -> Unit = {},
    onVoiceConsumeTranscript: () -> String? = { null },
    onVoiceSpeak: (messageId: String, text: String, languageTag: String) -> Unit = { _, _, _ -> },
    onVoiceStopSpeaking: () -> Unit = {},
    onVoiceClearError: () -> Unit = {},
    attachmentState: AttachmentState? = null,
    onStageMedia: (uriStrings: List<String>, mimeTypes: List<String>) -> Unit = { _, _ -> },
    onRemoveDraftAttachment: (String) -> Unit = {},
    onClearAttachmentError: () -> Unit = {},
    visionState: VisionState? = null,
    onAnalyzeVision: (prompt: String, attachmentIds: List<String>, languageTag: String) -> Unit = { _, _, _ -> },
    onExtractOcr: (attachmentId: String) -> Unit = {},
    onCancelVision: () -> Unit = {},
    onClearVisionError: () -> Unit = {},
    onClearVisionResult: () -> Unit = {},
    activeConversation: Conversation? = null,
    onStartTemporaryChat: () -> Unit = {},
    onBranchFromMessage: (String) -> Unit = {},
    onOpenParentConversation: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalSolSonPalette.current
    var draftPrompt by remember { mutableStateOf("") }
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    val useWebSearch = settings.webSearchEnabled && !settings.offlineOnlyMode
    var copiedBanner by remember { mutableStateOf(false) }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(4)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val mimeTypes = uris.map { uri -> context.contentResolver.getType(uri).orEmpty() }
            onStageMedia(uris.map { it.toString() }, mimeTypes)
        }
    }

    val voiceIntent = remember(settings.language) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language.tag)
        }
    }
    val hasExternalRecognizer = remember(context, voiceIntent) {
        context.packageManager.resolveActivity(voiceIntent, PackageManager.MATCH_DEFAULT_ONLY) != null
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                draftPrompt = if (draftPrompt.isBlank()) spoken else "$draftPrompt $spoken"
            }
        }
    }
    val recordPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onVoicePermissionResult(granted)
        if (granted) onVoiceStart(settings.language.tag)
    }

    LaunchedEffect(Unit) {
        onVoiceRefresh()
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        onVoicePermissionResult(granted)
    }

    LaunchedEffect(voiceState?.finalTranscript) {
        if (!voiceState?.finalTranscript.isNullOrBlank()) {
            val spoken = onVoiceConsumeTranscript()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                draftPrompt = if (draftPrompt.isBlank()) spoken else "$draftPrompt $spoken"
            }
        }
    }

    val micAvailable = when {
        voiceState == null -> hasExternalRecognizer
        voiceState.recognitionMode != VoiceEngineMode.UNAVAILABLE -> true
        else -> hasExternalRecognizer
    }
    val triggerVoice: () -> Unit = {
        onVoiceClearError()
        when {
            voiceState?.isListening == true -> onVoiceStop()
            voiceState == null || voiceState.recognitionMode == VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> {
                if (hasExternalRecognizer) {
                    runCatching { voiceLauncher.launch(voiceIntent) }
                } else {
                    onVoiceStart(settings.language.tag)
                }
            }
            else -> {
                val hasPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                onVoicePermissionResult(hasPerm)
                if (hasPerm) onVoiceStart(settings.language.tag)
                else recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = palette.backgroundCanvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            SolSonTopBar(
                title = title,
                isRootScreen = true,
                onMenuOrBackClick = onOpenMenu,
                actions = {
                    IconButton(onClick = onStartTemporaryChat, enabled = !session.isBusy) {
                        Icon(
                            imageVector = SolSonIcons.Memory,
                            contentDescription = stringResource(R.string.chat_temporary_action),
                            tint = if (activeConversation?.isTemporary == true) palette.warningInk else palette.inkSecondary
                        )
                    }
                    IconButton(onClick = onNewChatClick, enabled = !session.isBusy) {
                        Icon(
                            imageVector = SolSonIcons.NewChat,
                            contentDescription = stringResource(R.string.nav_new_chat),
                            tint = palette.inkPrimary
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
        ) {
            if (activeModelState == null || !activeModelState.isReady) {
                MetallicCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.chat_model_missing_banner),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.warningInk
                        )
                        Button(
                            onClick = onOpenModels,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentSilver,
                                contentColor = palette.backgroundCanvas
                            )
                        ) {
                            Text(stringResource(R.string.chat_open_models))
                        }
                    }
                }
            }

            if (!session.transientNotice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.plateElevated)
                        .clickable { onDismissNotice() }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = session.transientNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.warningInk,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (activeConversation?.isTemporary == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.plateElevated)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.chat_temporary_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningInk,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (activeConversation?.isBranch == true && !activeConversation.parentConversationId.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.plateElevated)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.chat_branched_from_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.chat_open_parent),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.chromeHighlight,
                        modifier = Modifier.clickable {
                            onOpenParentConversation(activeConversation.parentConversationId!!)
                        }
                    )
                }
            }

            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SolSonEmblem()
                        Text(
                            text = stringResource(R.string.chat_welcome_headline),
                            style = MaterialTheme.typography.headlineMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.chat_welcome_sub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        if (activeModelState != null && activeModelState.isReady) {
                            Text(
                                text = "${activeModelState.spec.shortCode} • ${activeModelState.spec.displayName} (${activeModelState.spec.quantization})",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.chromeHighlight
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageItem(
                            message = msg,
                            attachments = attachmentState?.attachmentsByMessage?.get(msg.id).orEmpty(),
                            onAttachmentClick = { previewAttachment = it },
                            webResults = session.latestWebResults[msg.id].orEmpty(),
                            settings = settings,
                            isBusy = session.isBusy,
                            isSpeaking = voiceState?.isSpeaking == true && voiceState.speakingMessageId == msg.id,
                            onCopy = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("SolSon", msg.content))
                                copiedBanner = true
                            },
                            onSpeakToggle = {
                                if (voiceState?.isSpeaking == true && voiceState.speakingMessageId == msg.id) {
                                    onVoiceStopSpeaking()
                                } else {
                                    onVoiceSpeak(msg.id, msg.content, settings.language.tag)
                                }
                            },
                            onRegenerate = { onRegenerate(msg, useWebSearch) },
                            onBranch = { onBranchFromMessage(msg.id) },
                            onFeedback = { fb -> onFeedback(msg.id, fb) },
                            onOpenUrl = { url ->
                                val parsed = runCatching { Uri.parse(url) }.getOrNull()
                                val scheme = parsed?.scheme?.lowercase()
                                if (parsed != null && (scheme == "http" || scheme == "https")) {
                                    runCatching {
                                        CustomTabsIntent.Builder().build().launchUrl(context, parsed)
                                    }
                                }
                            }
                        )
                    }
                }
            }

            if (session.isBusy) {
                val statusLabel = when (val p = session.progress) {
                    ChatProgressPhase.Idle -> ""
                    ChatProgressPhase.SearchingWeb -> stringResource(R.string.chat_phase_searching)
                    ChatProgressPhase.LoadingModel -> stringResource(R.string.chat_phase_loading)
                    is ChatProgressPhase.RunningInference -> when (p.phase) {
                        GenerationPhase.PREPARING_PROMPT -> stringResource(R.string.chat_phase_preparing)
                        GenerationPhase.PREFILLING -> stringResource(R.string.chat_phase_prefilling)
                        GenerationPhase.GENERATING -> stringResource(R.string.chat_phase_generating, p.generatedTokens)
                        GenerationPhase.FINALIZING -> stringResource(R.string.chat_phase_finalizing)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateSecondary)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                        Button(
                            onClick = onStop,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.dangerInk,
                                contentColor = palette.backgroundCanvas
                            )
                        ) {
                            Icon(SolSonIcons.Stop, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.chat_stop))
                        }
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            if (copiedBanner) {
                Text(
                    text = stringResource(R.string.chat_copied),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.successInk,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }

            if (voiceState?.isListening == true) {
                val modeLabel = when (voiceState.recognitionMode) {
                    VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE -> stringResource(R.string.voice_mode_on_device)
                    VoiceEngineMode.ANDROID_SYSTEM_SERVICE -> stringResource(R.string.voice_mode_system)
                    VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> stringResource(R.string.voice_mode_external)
                    VoiceEngineMode.UNAVAILABLE -> stringResource(R.string.voice_mode_unavailable)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateElevated)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = voiceState.partialTranscript.ifBlank { stringResource(R.string.voice_listening) },
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.chromeHighlight
                        )
                    }
                    IconButton(onClick = onVoiceStop) {
                        Icon(SolSonIcons.Stop, contentDescription = stringResource(R.string.voice_stop_listening), tint = palette.chromeHighlight)
                    }
                    IconButton(onClick = onVoiceCancel) {
                        Icon(SolSonIcons.Close, contentDescription = stringResource(R.string.chat_cancel), tint = palette.inkSecondary)
                    }
                }
            } else if (voiceState != null && voiceState.errorKind != VoiceErrorKind.NONE) {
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
                        .background(palette.plateElevated)
                        .clickable { onVoiceClearError() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = errText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningInk,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (attachmentState?.isImporting == true) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.attach_importing),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.chromeHighlight,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            } else if (!attachmentState?.lastError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateElevated)
                        .clickable { onClearAttachmentError() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = attachmentState?.lastError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningInk,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (visionState?.isBusy == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateElevated)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.vision_status_busy),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.chromeHighlight,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onCancelVision) {
                        Icon(SolSonIcons.Stop, contentDescription = stringResource(R.string.vision_cancel), tint = palette.dangerInk)
                    }
                }
            } else if (!visionState?.lastError.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateElevated)
                        .clickable { onClearVisionError() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = visionState?.lastError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warningInk,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (visionState?.lastResult?.answerText?.isNotBlank() == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.plateElevated)
                        .clickable { onClearVisionResult() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = visionState.lastResult?.answerText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkPrimary,
                        maxLines = 4,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Composer bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.platePrimary)
                    .border(width = 0.5.dp, color = palette.hairlineBorder)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val pendingDrafts = attachmentState?.pendingDrafts.orEmpty()
                if (pendingDrafts.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pendingDrafts.forEach { draft ->
                            val bmp = remember(draft.thumbnailPath, draft.localPath) {
                                decodeBoundedAttachmentBitmap(draft.thumbnailPath ?: draft.localPath, 192)
                            }
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.plateElevated)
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
                                        SolSonIcons.MediaLibrary,
                                        contentDescription = draft.displayName,
                                        tint = palette.inkSecondary,
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }
                                if (draft.kind == AttachmentKind.VIDEO) {
                                    Text(
                                        text = stringResource(R.string.attach_video_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.inkPrimary,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .background(palette.backgroundCanvas.copy(alpha = 0.8f))
                                            .padding(horizontal = 3.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(palette.backgroundCanvas.copy(alpha = 0.85f))
                                        .clickable { onRemoveDraftAttachment(draft.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        SolSonIcons.Close,
                                        contentDescription = stringResource(R.string.attach_remove),
                                        tint = palette.inkPrimary,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                FilterChip(
                    selected = useWebSearch,
                    enabled = !settings.offlineOnlyMode,
                    onClick = { if (!settings.offlineOnlyMode) onWebSearchToggle(!useWebSearch) },
                    leadingIcon = { Icon(SolSonIcons.SearchWeb, contentDescription = null) },
                    label = { Text(stringResource(R.string.chat_web_search_toggle)) }
                )

                val canSend = !session.isBusy && (draftPrompt.isNotBlank() || pendingDrafts.isNotEmpty())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            mediaPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        }
                    ) {
                        Icon(
                            imageVector = SolSonIcons.MediaLibrary,
                            contentDescription = stringResource(R.string.attach_media),
                            tint = palette.inkSecondary
                        )
                    }
                    OutlinedTextField(
                        value = draftPrompt,
                        onValueChange = {
                            draftPrompt = it
                            copiedBanner = false
                        },
                        placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                        maxLines = 4,
                        modifier = Modifier.weight(1f)
                    )
                    if (micAvailable) {
                        IconButton(
                            onClick = triggerVoice,
                            enabled = !session.isBusy || voiceState?.isListening == true
                        ) {
                            Icon(
                                imageVector = if (voiceState?.isListening == true) SolSonIcons.Stop else SolSonIcons.Mic,
                                contentDescription = stringResource(R.string.chat_voice_input),
                                tint = palette.chromeHighlight
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            val toSend = draftPrompt.trim()
                            if (toSend.isNotEmpty() || pendingDrafts.isNotEmpty()) {
                                val effective = toSend.ifEmpty { context.getString(R.string.attach_analyze_vision) }
                                draftPrompt = ""
                                onSend(effective, useWebSearch)
                            }
                        },
                        enabled = canSend
                    ) {
                        Icon(
                            imageVector = SolSonIcons.Send,
                            contentDescription = stringResource(R.string.chat_send),
                            tint = if (canSend) palette.inkPrimary else palette.inkSecondary
                        )
                    }
                }
            }
        }
    }

    previewAttachment?.let { att ->
        Dialog(
            onDismissRequest = { previewAttachment = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val previewBmp = remember(att.localPath, att.thumbnailPath) {
                decodeBoundedAttachmentBitmap(
                    if (att.kind == AttachmentKind.VIDEO) att.thumbnailPath ?: att.localPath else att.localPath,
                    1024
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.backgroundCanvas)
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
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { previewAttachment = null }) {
                        Icon(SolSonIcons.Close, contentDescription = stringResource(R.string.attach_preview_close), tint = palette.inkPrimary)
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.plateSecondary),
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
                            color = palette.inkSecondary
                        )
                    }
                }
                if (!att.visualSummary.isNullOrBlank()) {
                    Text(
                        text = att.visualSummary.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkSecondary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onAnalyzeVision(
                                draftPrompt.ifBlank { context.getString(R.string.attach_analyze_vision) },
                                listOf(att.id),
                                settings.language.tag
                            )
                            previewAttachment = null
                        },
                        enabled = visionState?.isBusy != true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.attach_analyze_vision))
                    }
                    if (att.kind == AttachmentKind.IMAGE) {
                        OutlinedButton(
                            onClick = {
                                onExtractOcr(att.id)
                                previewAttachment = null
                            }
                        ) {
                            Text(stringResource(R.string.attach_extract_ocr))
                        }
                    }
                }
            }
        }
    }
}

private fun decodeBoundedAttachmentBitmap(path: String?, maxEdgePx: Int): Bitmap? {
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
private fun MessageItem(
    message: ChatMessage,
    attachments: List<ChatAttachment> = emptyList(),
    onAttachmentClick: (ChatAttachment) -> Unit = {},
    webResults: List<WebSearchResult>,
    settings: AppSettings,
    isBusy: Boolean,
    isSpeaking: Boolean,
    onCopy: () -> Unit,
    onSpeakToggle: () -> Unit,
    onRegenerate: () -> Unit,
    onBranch: () -> Unit = {},
    onFeedback: (MessageFeedback) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val palette = LocalSolSonPalette.current
    val isUser = message.role == MessageRole.USER
    var showThinking by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    attachments.forEach { att ->
                        val bmp = remember(att.thumbnailPath, att.localPath) {
                            decodeBoundedAttachmentBitmap(att.thumbnailPath ?: att.localPath, 256)
                        }
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.plateElevated)
                                .clickable { onAttachmentClick(att) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = att.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(SolSonIcons.MediaLibrary, contentDescription = att.displayName, tint = palette.inkSecondary)
                            }
                            if (att.kind == AttachmentKind.VIDEO) {
                                Text(
                                    text = stringResource(R.string.attach_video_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.inkPrimary,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .background(palette.backgroundCanvas.copy(alpha = 0.8f))
                                        .padding(horizontal = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.userBubbleBackground)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.userBubbleInk
                )
            }
            if (!isBusy) {
                Text(
                    text = stringResource(R.string.chat_branch_action),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.inkSecondary,
                    modifier = Modifier
                        .padding(top = 4.dp, end = 6.dp)
                        .clickable { onBranch() }
                )
            }
        } else {
            MetallicCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val header = buildString {
                            append("SolSon")
                            if (!message.modelShortCode.isNullOrBlank()) {
                                append(" • ").append(message.modelShortCode)
                            }
                        }
                        Text(
                            text = header,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                        if (message.tokensPerSecond != null && message.tokensPerSecond!! > 0f) {
                            Text(
                                text = stringResource(R.string.chat_tps_format, message.tokensPerSecond!!),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.inkSecondary
                            )
                        }
                    }

                    if (!message.reasoningContent.isNullOrBlank()) {
                        Text(
                            text = if (showThinking) {
                                "${stringResource(R.string.chat_thinking_header)} [-]"
                            } else {
                                "${stringResource(R.string.chat_thinking_header)} [+]"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight,
                            modifier = Modifier.clickable { showThinking = !showThinking }
                        )
                        if (showThinking) {
                            Text(
                                text = message.reasoningContent!!,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkSecondary
                            )
                        }
                    }

                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (message.isError) palette.dangerInk else palette.inkPrimary
                    )

                    if (webResults.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.chat_sources_header),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.chromeHighlight
                        )
                        webResults.forEach { res ->
                            Text(
                                text = "• ${res.title} (${res.source})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.chromeHighlight,
                                modifier = Modifier.clickable { onOpenUrl(res.url) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = LocaleController.formatTimestamp(message.createdAtMillis, settings.language),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.inkSecondary
                        )
                        Row {
                            IconButton(onClick = onCopy) {
                                Icon(
                                    SolSonIcons.Copy,
                                    contentDescription = stringResource(R.string.chat_action_copy),
                                    tint = palette.inkSecondary
                                )
                            }
                            IconButton(onClick = onSpeakToggle) {
                                Icon(
                                    if (isSpeaking) SolSonIcons.Stop else SolSonIcons.Speaker,
                                    contentDescription = stringResource(
                                        if (isSpeaking) R.string.voice_stop_speaking else R.string.voice_speak
                                    ),
                                    tint = if (isSpeaking) palette.chromeHighlight else palette.inkSecondary
                                )
                            }
                            IconButton(onClick = onRegenerate, enabled = !isBusy) {
                                Icon(
                                    SolSonIcons.Regenerate,
                                    contentDescription = stringResource(
                                        if (message.isError) R.string.chat_action_retry
                                        else R.string.chat_action_regenerate
                                    ),
                                    tint = palette.inkSecondary
                                )
                            }
                            if (!message.isError) {
                                IconButton(onClick = onBranch, enabled = !isBusy) {
                                    Icon(
                                        SolSonIcons.NewChat,
                                        contentDescription = stringResource(R.string.chat_branch_action),
                                        tint = palette.inkSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val next = if (message.feedback == MessageFeedback.LIKE) {
                                            MessageFeedback.NONE
                                        } else {
                                            MessageFeedback.LIKE
                                        }
                                        onFeedback(next)
                                    }
                                ) {
                                    Icon(
                                        SolSonIcons.ThumbUp,
                                        contentDescription = stringResource(R.string.chat_action_like),
                                        tint = if (message.feedback == MessageFeedback.LIKE) {
                                            palette.successInk
                                        } else {
                                            palette.inkSecondary
                                        }
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val next = if (message.feedback == MessageFeedback.DISLIKE) {
                                            MessageFeedback.NONE
                                        } else {
                                            MessageFeedback.DISLIKE
                                        }
                                        onFeedback(next)
                                    }
                                ) {
                                    Icon(
                                        SolSonIcons.ThumbDown,
                                        contentDescription = stringResource(R.string.chat_action_dislike),
                                        tint = if (message.feedback == MessageFeedback.DISLIKE) {
                                            palette.dangerInk
                                        } else {
                                            palette.inkSecondary
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
