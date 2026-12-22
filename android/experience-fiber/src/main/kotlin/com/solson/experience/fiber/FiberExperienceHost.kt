package com.solson.experience.fiber

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.solson.core.experience.api.ExperiencePorts
import com.solson.core.experience.api.ExperienceSystemBars
import com.solson.core.experience.api.SystemEntryHint
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.resources.MemoryPressureLevel
import com.solson.experience.fiber.screens.FiberChatScreen
import com.solson.experience.fiber.screens.FiberDrawerContent
import com.solson.experience.fiber.screens.FiberMediaLibraryScreen
import com.solson.experience.fiber.screens.FiberMediaThumbnailCache
import com.solson.experience.fiber.screens.FiberMemoryScreen
import com.solson.experience.fiber.screens.FiberModelManagerScreen
import com.solson.experience.fiber.screens.FiberSettingsScreen
import com.solson.experience.fiber.signature.SignatureCacheManager
import com.solson.experience.fiber.theme.FiberDarkPalette
import com.solson.experience.fiber.theme.FiberLightPalette
import com.solson.experience.fiber.theme.FiberRenderTierResolver
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberRenderTier
import com.solson.experience.fiber.theme.LocalFiberTypography
import com.solson.experience.fiber.theme.fiberTypography
import com.solson.experience.fiber.theme.rememberMotionEnabled
import kotlinx.coroutines.launch

private object FiberRoutes {
    const val HOME = "fiber_home"
    const val MODELS = "fiber_models"
    const val MEMORY = "fiber_memory"
    const val MEDIA = "fiber_media"
    const val SETTINGS = "fiber_settings"
}

/**
 * Fully independent Fiber application experience host.
 * Zero dependency on :core:ui or any Classic :feature:* UI module.
 */
@Composable
fun FiberExperienceHost(
    ports: ExperiencePorts,
    entryHint: SystemEntryHint,
    onSystemBarsChange: (ExperienceSystemBars) -> Unit,
    onSystemReady: () -> Unit
) {
    val settings by ports.settings.settings.collectAsState()
    val runtimeSignal by ports.runtime.signal.collectAsState()
    val conversations by ports.chat.conversations.collectAsState()
    val chatState by ports.chat.chatState.collectAsState()
    val models by ports.models.models.collectAsState()

    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemDark
    }
    val isArabic = settings.language == AppLanguage.AR
    val palette = if (isDark) FiberDarkPalette else FiberLightPalette
    val typography = remember(isArabic) { fiberTypography(isArabic) }
    val motionEnabled = rememberMotionEnabled()
    val renderTier = remember(runtimeSignal, motionEnabled) {
        FiberRenderTierResolver.resolve(
            signal = runtimeSignal,
            motionEnabled = motionEnabled
        )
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

    LaunchedEffect(runtimeSignal.pressureLevel, runtimeSignal.lowMemoryCallbackActive) {
        SignatureCacheManager.applyPressure(
            level = runtimeSignal.pressureLevel,
            lowMemoryActive = runtimeSignal.lowMemoryCallbackActive
        )
        if (runtimeSignal.lowMemoryCallbackActive ||
            runtimeSignal.pressureLevel == MemoryPressureLevel.RUNNING_LOW ||
            runtimeSignal.pressureLevel == MemoryPressureLevel.RUNNING_CRITICAL ||
            runtimeSignal.pressureLevel == MemoryPressureLevel.BACKGROUND_MODERATE ||
            runtimeSignal.pressureLevel == MemoryPressureLevel.BACKGROUND_COMPLETE
        ) {
            FiberMediaThumbnailCache.clear()
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        onSystemReady()
    }

    DisposableEffect(Unit) {
        onDispose {
            SignatureCacheManager.releaseAll()
            FiberMediaThumbnailCache.clear()
        }
    }

    val startDestination = remember(entryHint) {
        if (entryHint == SystemEntryHint.SETTINGS) FiberRoutes.SETTINGS else FiberRoutes.HOME
    }
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val activeModelShortCode = remember(models, settings.inference.activeModelId) {
        models.firstOrNull { it.spec.id == settings.inference.activeModelId }?.spec?.shortCode
            ?: settings.inference.activeModelId.name
    }

    CompositionLocalProvider(
        LocalFiberPalette provides palette,
        LocalFiberTypography provides typography,
        LocalFiberRenderTier provides renderTier,
        LocalLayoutDirection provides if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = palette.scrim,
            drawerContent = {
                FiberDrawerContent(
                    conversations = conversations,
                    activeConversationId = chatState.activeConversationId,
                    activeModelShortCode = activeModelShortCode,
                    isBusy = chatState.isBusy,
                    onNewChat = {
                        ports.chat.startNewChat()
                        scope.launch { drawerState.close() }
                        navController.popBackStack(FiberRoutes.HOME, inclusive = false)
                    },
                    onSelectConversation = { id ->
                        ports.chat.selectConversation(id)
                        scope.launch { drawerState.close() }
                        navController.popBackStack(FiberRoutes.HOME, inclusive = false)
                    },
                    onRenameConversation = ports.chat::renameConversation,
                    onDeleteConversation = ports.chat::deleteConversation,
                    onNavigateModels = {
                        scope.launch { drawerState.close() }
                        navController.navigate(FiberRoutes.MODELS) { launchSingleTop = true }
                    },
                    onNavigateMemory = {
                        scope.launch { drawerState.close() }
                        navController.navigate(FiberRoutes.MEMORY) { launchSingleTop = true }
                    },
                    onNavigateMedia = {
                        scope.launch { drawerState.close() }
                        navController.navigate(FiberRoutes.MEDIA) { launchSingleTop = true }
                    },
                    onNavigateSettings = {
                        scope.launch { drawerState.close() }
                        navController.navigate(FiberRoutes.SETTINGS) { launchSingleTop = true }
                    }
                )
            }
        ) {
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.m0Canvas)
            ) {
                composable(FiberRoutes.HOME) {
                    FiberChatScreen(
                        ports = ports,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onOpenModels = { navController.navigate(FiberRoutes.MODELS) { launchSingleTop = true } },
                        onOpenMemory = { navController.navigate(FiberRoutes.MEMORY) { launchSingleTop = true } },
                        onOpenMedia = { navController.navigate(FiberRoutes.MEDIA) { launchSingleTop = true } },
                        onOpenSettings = { navController.navigate(FiberRoutes.SETTINGS) { launchSingleTop = true } }
                    )
                }
                composable(FiberRoutes.MODELS) {
                    FiberModelManagerScreen(
                        modelPort = ports.models,
                        imageGenPort = ports.imageGen,
                        visionPort = ports.vision,
                        settingsPort = ports.settings,
                        dataControlPort = ports.dataControl,
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(FiberRoutes.HOME) { launchSingleTop = true }
                            }
                        }
                    )
                }
                composable(FiberRoutes.MEMORY) {
                    FiberMemoryScreen(
                        memoryPort = ports.memory,
                        settingsPort = ports.settings,
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(FiberRoutes.HOME) { launchSingleTop = true }
                            }
                        }
                    )
                }
                composable(FiberRoutes.MEDIA) {
                    FiberMediaLibraryScreen(
                        mediaPort = ports.media,
                        imageGenPort = ports.imageGen,
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(FiberRoutes.HOME) { launchSingleTop = true }
                            }
                        }
                    )
                }
                composable(FiberRoutes.SETTINGS) {
                    FiberSettingsScreen(
                        settingsPort = ports.settings,
                        modelPort = ports.models,
                        runtimePort = ports.runtime,
                        voicePort = ports.voice,
                        dataControlPort = ports.dataControl,
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(FiberRoutes.HOME) { launchSingleTop = true }
                            }
                        },
                        onOpenModels = {
                            navController.navigate(FiberRoutes.MODELS) { launchSingleTop = true }
                        }
                    )
                }
            }
        }
    }
}
