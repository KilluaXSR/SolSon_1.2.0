package com.solson.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.solson.core.experience.api.ExperienceSystemBars
import com.solson.core.experience.api.SystemEntryHint
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.ui.SolSonTheme
import com.solson.experience.fiber.FiberExperienceHost
import com.solson.feature.chat.ChatScreen
import com.solson.feature.chat.SolSonDrawerContent
import com.solson.feature.media.MediaLibraryScreen
import com.solson.feature.memory.MemoryScreen
import com.solson.feature.modelmanager.ModelManagerScreen
import com.solson.feature.settings.SettingsScreen
import kotlinx.coroutines.launch

private object SolSonRoutes {
    const val CHAT = "chat"
    const val MODELS = "models"
    const val MEMORY = "memory"
    const val MEDIA = "media"
    const val SETTINGS = "settings"
}

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: SolSonViewModel = viewModel()
            SolSonRootApp(
                vm = vm,
                onApplySystemBars = { bars ->
                    val statusStyle = if (bars.useLightStatusBarIcons) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                    val navStyle = if (bars.useLightNavBarIcons) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = statusStyle, navigationBarStyle = navStyle)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? SolSonApplication)?.onForegroundResume()
    }
}

@Composable
private fun SolSonRootApp(
    vm: SolSonViewModel,
    onApplySystemBars: (ExperienceSystemBars) -> Unit
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val visualSystemResolved by vm.visualSystemResolved.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var pendingEntryHint by remember { mutableStateOf(SystemEntryHint.DEFAULT) }

    LaunchedEffect(Unit) {
        vm.ensureVisualSystemInitialized()
    }

    LaunchedEffect(settings.language) {
        LocaleController.applyLanguage(settings.language)
    }

    val adapter = remember(vm, scope) {
        SolSonExperienceAdapter(
            vm = vm,
            scope = scope,
            onSwitchRequested = { req ->
                pendingEntryHint = req.entryHint
                vm.setVisualSystem(req.targetSystem)
            }
        )
    }

    SystemShellHost(
        resolved = visualSystemResolved,
        persistedSystem = settings.visualSystem,
        themeMode = settings.themeMode,
        pendingEntryHint = pendingEntryHint,
        onConsumeEntryHint = { pendingEntryHint = SystemEntryHint.DEFAULT },
        onPersistSystemDefault = { vm.setVisualSystem(it) },
        fiberContent = { entryHint, onReady ->
            FiberExperienceHost(
                ports = adapter.ports,
                entryHint = entryHint,
                onSystemBarsChange = onApplySystemBars,
                onSystemReady = onReady
            )
        },
        classicContent = { entryHint, onReady ->
            ClassicExperienceHost(
                vm = vm,
                entryHint = entryHint,
                onSystemBarsChange = onApplySystemBars,
                onSwitchToSystem = { target ->
                    pendingEntryHint = SystemEntryHint.SETTINGS
                    vm.setVisualSystem(target)
                },
                onReady = onReady
            )
        }
    )
}

@Composable
private fun ClassicExperienceHost(
    vm: SolSonViewModel,
    entryHint: SystemEntryHint,
    onSystemBarsChange: (ExperienceSystemBars) -> Unit,
    onSwitchToSystem: (AppVisualSystem) -> Unit,
    onReady: () -> Unit
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val chatSession by vm.chatSession.collectAsStateWithLifecycle()
    val messages by vm.activeMessages.collectAsStateWithLifecycle()
    val memoryProfile by vm.memoryProfile.collectAsStateWithLifecycle()
    val memoryNotes by vm.memoryNotes.collectAsStateWithLifecycle()
    val benchmarkRunning by vm.benchmarkRunning.collectAsStateWithLifecycle()
    val benchmarkResult by vm.benchmarkResult.collectAsStateWithLifecycle()
    val benchmarkSweepReport by vm.benchmarkSweepReport.collectAsStateWithLifecycle()
    val mediaState by vm.mediaState.collectAsStateWithLifecycle()
    val voiceState by vm.voiceState.collectAsStateWithLifecycle()
    val imageGenState by vm.imageGenState.collectAsStateWithLifecycle()
    val attachmentState by vm.attachmentPort.state.collectAsStateWithLifecycle()
    val visionState by vm.visionPort.state.collectAsStateWithLifecycle()
    val runtimeSignal by vm.runtimeSignal.collectAsStateWithLifecycle()
    val pendingSensitiveCandidate by vm.pendingSensitiveCandidate.collectAsStateWithLifecycle()
    val storageSummary by vm.storageSummary.collectAsStateWithLifecycle()
    val unifiedAssets by vm.unifiedAssets.collectAsStateWithLifecycle()

    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemDark
    }

    LaunchedEffect(isDark) {
        onSystemBarsChange(
            ExperienceSystemBars(
                edgeToEdge = true,
                useLightStatusBarIcons = !isDark,
                useLightNavBarIcons = !isDark
            )
        )
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        onReady()
    }

    SolSonTheme(themeMode = settings.themeMode) {
        val startDestination = remember(entryHint) {
            if (entryHint == SystemEntryHint.SETTINGS) SolSonRoutes.SETTINGS else SolSonRoutes.CHAT
        }
        val navController = rememberNavController()
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        val activeConv = conversations.firstOrNull { it.id == chatSession.activeConversationId }
        val activeModelState = models.firstOrNull { it.spec.id == settings.inference.activeModelId }
        val chatTitle = activeConv?.title ?: stringResource(R.string.app_name)

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                SolSonDrawerContent(
                    conversations = conversations,
                    activeConversationId = chatSession.activeConversationId,
                    onNewChatClick = {
                        vm.chatCoordinator.startNewChat()
                        scope.launch { drawerState.close() }
                        navController.popBackStack(SolSonRoutes.CHAT, inclusive = false)
                    },
                    onMediaClick = {
                        scope.launch { drawerState.close() }
                        navController.navigate(SolSonRoutes.MEDIA) { launchSingleTop = true }
                    },
                    onMemoryClick = {
                        scope.launch { drawerState.close() }
                        navController.navigate(SolSonRoutes.MEMORY) { launchSingleTop = true }
                    },
                    onModelsClick = {
                        scope.launch { drawerState.close() }
                        navController.navigate(SolSonRoutes.MODELS) { launchSingleTop = true }
                    },
                    onSettingsClick = {
                        scope.launch { drawerState.close() }
                        navController.navigate(SolSonRoutes.SETTINGS) { launchSingleTop = true }
                    },
                    onSelectConversation = { convId ->
                        vm.chatCoordinator.selectConversation(convId)
                        scope.launch { drawerState.close() }
                        navController.popBackStack(SolSonRoutes.CHAT, inclusive = false)
                    },
                    onRenameConversation = { id, title ->
                        vm.chatCoordinator.renameConversation(id, title)
                    },
                    onDeleteConversation = { id ->
                        vm.chatCoordinator.deleteConversation(id)
                    }
                )
            }
        ) {
            NavHost(
                navController = navController,
                startDestination = startDestination
            ) {
                composable(SolSonRoutes.CHAT) {
                    ChatScreen(
                        title = chatTitle,
                        messages = messages,
                        session = chatSession,
                        settings = settings,
                        activeModelState = activeModelState,
                        onOpenMenu = { scope.launch { drawerState.open() } },
                        onOpenModels = {
                            navController.navigate(SolSonRoutes.MODELS) { launchSingleTop = true }
                        },
                        onNewChatClick = { vm.chatCoordinator.startNewChat() },
                        onSend = { prompt, useWeb -> vm.sendChatPrompt(prompt, useWeb) },
                        onStop = { vm.stopGeneration() },
                        onRegenerate = { msg, useWeb -> vm.regenerateMessage(msg, useWeb) },
                        onFeedback = { id, fb -> vm.setFeedback(id, fb) },
                        onWebSearchToggle = { vm.setWebSearchEnabled(it) },
                        onDismissNotice = { vm.chatCoordinator.clearNotice() },
                        voiceState = voiceState,
                        onVoiceRefresh = { vm.voicePort.refreshCapabilities() },
                        onVoicePermissionResult = { vm.voicePort.onRecordPermissionResult(it) },
                        onVoiceStart = { vm.voicePort.startListening(it) },
                        onVoiceStop = { vm.voicePort.stopListening() },
                        onVoiceCancel = { vm.voicePort.cancelListening() },
                        onVoiceConsumeTranscript = { vm.voicePort.consumeFinalTranscript() },
                        onVoiceSpeak = { id, text, tag -> vm.voicePort.speak(id, text, tag) },
                        onVoiceStopSpeaking = { vm.voicePort.stopSpeaking() },
                        onVoiceClearError = { vm.voicePort.clearError() },
                        attachmentState = attachmentState,
                        onStageMedia = { uris, mimes ->
                            vm.attachmentPort.stagePickedMedia(uriStrings = uris, mimeTypes = mimes)
                        },
                        onRemoveDraftAttachment = { vm.attachmentPort.removePendingDraft(it) },
                        onClearAttachmentError = { vm.attachmentPort.clearError() },
                        visionState = visionState,
                        onAnalyzeVision = { prompt, ids, tag ->
                            vm.visionPort.analyzeAttachments(prompt, ids, tag)
                        },
                        onExtractOcr = { vm.visionPort.extractOcrFromAttachment(it) },
                        onCancelVision = { vm.visionPort.cancelAnalysis() },
                        onClearVisionError = { vm.visionPort.clearError() },
                        onClearVisionResult = { vm.visionPort.clearLastResult() },
                        activeConversation = activeConv,
                        onStartTemporaryChat = { vm.startTemporaryChat() },
                        onBranchFromMessage = { vm.branchFromMessage(it) },
                        onOpenParentConversation = { vm.openParentConversation(it) }
                    )
                }

                composable(SolSonRoutes.MODELS) {
                    ModelManagerScreen(
                        models = models,
                        activeModelId = settings.inference.activeModelId,
                        availableStorageBytes = vm.availableStorageBytes(),
                        estimatedFreeRamMb = vm.estimatedFreeRamMb(),
                        onBackClick = {
                            if (!navController.popBackStack()) {
                                navController.navigate(SolSonRoutes.CHAT) { launchSingleTop = true }
                            }
                        },
                        onDownloadClick = { vm.downloadModel(it) },
                        onPauseClick = { vm.pauseDownload(it) },
                        onCancelClick = { vm.cancelDownload(it) },
                        onDeleteClick = { vm.deleteModel(it) },
                        onSelectActive = { vm.selectActiveModel(it) },
                        onImportLocalGguf = { id, uri -> vm.importLocalGguf(id, uri) },
                        onReconcile = { vm.reconcileModels() },
                        visionState = visionState,
                        onRefreshVision = { vm.visionPort.refreshStatus() },
                        onSelectVisionModel = { vm.visionPort.selectModel(it) },
                        onImportVisionFile = { id, slot, uri ->
                            vm.visionPort.importModelFile(id, slot, uri.toString())
                        },
                        onDeleteVisionFiles = { vm.visionPort.deleteModelFiles(it) },
                        onDownloadOcrData = { vm.visionPort.downloadOcrLanguageData() },
                        onDeleteOcrData = { vm.visionPort.deleteOcrLanguageData() },
                        unifiedAssets = unifiedAssets
                    )
                }

                composable(SolSonRoutes.MEMORY) {
                    MemoryScreen(
                        profile = memoryProfile,
                        notes = memoryNotes,
                        onBackClick = {
                            if (!navController.popBackStack()) {
                                navController.navigate(SolSonRoutes.CHAT) { launchSingleTop = true }
                            }
                        },
                        onSaveProfile = { vm.saveMemoryProfile(it) },
                        onUpsertNote = { id, title, content -> vm.upsertMemoryNote(id, title, content) },
                        onDeleteNote = { vm.deleteMemoryNote(it) },
                        onClearAll = { vm.clearAllMemory() },
                        autoMemoryEnabled = settings.inference.autoMemoryEnabled,
                        onAutoMemoryToggle = { vm.setAutoMemoryEnabled(it) },
                        pendingSensitiveCandidate = pendingSensitiveCandidate,
                        onConfirmSensitiveCandidate = { vm.confirmSensitiveCandidate() },
                        onDismissSensitiveCandidate = { vm.dismissSensitiveCandidate() },
                        onResolveConflict = { id, keepNew -> vm.resolveMemoryConflict(id, keepNew) }
                    )
                }

                composable(SolSonRoutes.MEDIA) {
                    MediaLibraryScreen(
                        state = mediaState,
                        onBackClick = {
                            if (!navController.popBackStack()) {
                                navController.navigate(SolSonRoutes.CHAT) { launchSingleTop = true }
                            }
                        },
                        onRegisterPicked = { uris, labels, mimes ->
                            vm.registerPickedMedia(uris, labels, mimes)
                        },
                        onRefreshGallery = { vm.refreshDeviceGallery() },
                        onPermissionResult = { vm.onGalleryPermissionResult(it) },
                        onRemoveItem = { vm.removeMediaItem(it) },
                        onValidateItems = { vm.validateTrackedMedia() },
                        onApplyLocalEdit = { id, params -> vm.applyLocalImageEdit(id, params) },
                        onCancelEdit = { vm.cancelImageEdit() },
                        onClearEditState = { vm.clearImageEditState() },
                        onOpenReadStream = { vm.openMediaReadStream(it) },
                        imageGenState = imageGenState,
                        onRefreshImageGen = { vm.imageGenPort.refreshStatus() },
                        onSelectImageGenModel = { vm.imageGenPort.selectModel(it) },
                        onImportImageGenModel = { id, uri -> vm.imageGenPort.importLocalModel(id, uri) },
                        onDeleteImageGenModel = { vm.imageGenPort.deleteInstalledModel(it) },
                        onGenerateImage = { vm.imageGenPort.generate(it) },
                        onCancelImageGen = { vm.imageGenPort.cancelGeneration() },
                        onClearImageGenError = { vm.imageGenPort.clearError() },
                        onClearLastGenerated = { vm.imageGenPort.clearLastGenerated() }
                    )
                }

                composable(SolSonRoutes.SETTINGS) {
                    SettingsScreen(
                        settings = settings,
                        models = models,
                        benchmarkRunning = benchmarkRunning,
                        benchmarkResult = benchmarkResult,
                        onBackClick = {
                            if (!navController.popBackStack()) {
                                navController.navigate(SolSonRoutes.CHAT) { launchSingleTop = true }
                            }
                        },
                        onOpenModelManager = {
                            navController.navigate(SolSonRoutes.MODELS) { launchSingleTop = true }
                        },
                        onThemeChange = { vm.setThemeMode(it) },
                        onLanguageChange = { vm.setLanguage(it) },
                        onInferenceChange = { vm.updateInference(it) },
                        onApplyRmxPreset = { vm.applyRmx3834Preset() },
                        onRunBenchmark = { vm.runBenchmark() },
                        onWebSearchToggle = { vm.setWebSearchEnabled(it) },
                        onBraveKeySave = { vm.saveBraveKey(it) },
                        onBraveKeyClear = { vm.clearBraveApiKey() },
                        onVisualSystemChange = { target ->
                            if (target != settings.visualSystem) {
                                onSwitchToSystem(target)
                            }
                        },
                        runtimeSignal = runtimeSignal,
                        voiceState = voiceState,
                        benchmarkSweepReport = benchmarkSweepReport,
                        onRunBenchmarkSweep = { vm.runBenchmarkSweep() },
                        onApplyBenchmarkConfig = { vm.applyBenchmarkConfig(it) },
                        onOfflineOnlyToggle = { vm.setOfflineOnlyMode(it) },
                        storageSummary = storageSummary,
                        onRefreshStorageSummary = { vm.refreshStorageSummary() },
                        onExportDataJson = { cb -> vm.exportUserDataJson(cb) },
                        onDeleteAllChats = { vm.deleteAllConversationsAndAttachments() },
                        onDeleteAllMemory = { vm.clearAllMemory() },
                        onDeleteAllAttachments = { vm.deleteAllChatAttachments() },
                        onDeleteAllUserData = { vm.deleteAllUserData() }
                    )
                }
            }
        }
    }
}
