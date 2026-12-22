package com.solson.app

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solson.core.experience.api.SystemEntryHint
import com.solson.core.localization.R
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import kotlinx.coroutines.delay

/**
 * Fail-closed 9-state visual-system swap machine guaranteeing:
 * - Zero dual-tree residency (never mounts Fiber and Classic simultaneously).
 * - Frame-committed opaque curtain before unmount (`withFrameNanos`).
 * - 1500 ms readiness watchdog that NEVER reveals an unready UI; logs Log.e,
 *   unmounts the stalled target, and shows a dependency-free recovery panel.
 */
sealed interface ShellSwapState {
    data object Bootstrapping : ShellSwapState
    data class Active(val system: AppVisualSystem, val entryHint: SystemEntryHint) : ShellSwapState
    data class OverlayEntering(
        val from: AppVisualSystem,
        val to: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
    data class OverlayCommitted(
        val from: AppVisualSystem,
        val to: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
    data class SwappingUnmount(
        val from: AppVisualSystem,
        val to: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
    data class MountingTarget(
        val from: AppVisualSystem,
        val to: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
    data class AwaitingTargetReady(
        val from: AppVisualSystem,
        val to: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
    data class OverlayExiting(val system: AppVisualSystem, val entryHint: SystemEntryHint) : ShellSwapState
    data class SwitchFailed(
        val previous: AppVisualSystem,
        val failedTarget: AppVisualSystem,
        val entryHint: SystemEntryHint
    ) : ShellSwapState
}

@Composable
fun SystemShellHost(
    resolved: Boolean,
    persistedSystem: AppVisualSystem,
    themeMode: AppThemeMode,
    pendingEntryHint: SystemEntryHint,
    onConsumeEntryHint: () -> Unit,
    onPersistSystemDefault: (AppVisualSystem) -> Unit,
    fiberContent: @Composable (entryHint: SystemEntryHint, onReady: () -> Unit) -> Unit,
    classicContent: @Composable (entryHint: SystemEntryHint, onReady: () -> Unit) -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val curtainColor = if (isDark) Color(0xFF07080B) else Color(0xFFEEF0F3)

    var swapState by remember { mutableStateOf<ShellSwapState>(ShellSwapState.Bootstrapping) }
    var targetReadyFlag by remember { mutableStateOf(false) }

    // Initial bootstrap once startup migration resolves
    LaunchedEffect(resolved, persistedSystem) {
        if (!resolved) return@LaunchedEffect
        val cur = swapState
        if (cur is ShellSwapState.Bootstrapping) {
            targetReadyFlag = false
            swapState = ShellSwapState.AwaitingTargetReady(
                from = persistedSystem,
                to = persistedSystem,
                entryHint = pendingEntryHint
            )
            onConsumeEntryHint()
        } else if (cur is ShellSwapState.Active && cur.system != persistedSystem) {
            swapState = ShellSwapState.OverlayEntering(
                from = cur.system,
                to = persistedSystem,
                entryHint = pendingEntryHint
            )
            onConsumeEntryHint()
        }
    }

    // Drive deterministic state transitions + frame barriers + 1500ms watchdog
    LaunchedEffect(swapState) {
        when (val s = swapState) {
            is ShellSwapState.OverlayEntering -> {
                withFrameNanos { }
                swapState = ShellSwapState.OverlayCommitted(s.from, s.to, s.entryHint)
            }
            is ShellSwapState.OverlayCommitted -> {
                withFrameNanos { }
                swapState = ShellSwapState.SwappingUnmount(s.from, s.to, s.entryHint)
            }
            is ShellSwapState.SwappingUnmount -> {
                // One full frame with zero system tree mounted so old caches/shaders release cleanly
                withFrameNanos { }
                targetReadyFlag = false
                swapState = ShellSwapState.MountingTarget(s.from, s.to, s.entryHint)
            }
            is ShellSwapState.MountingTarget -> {
                withFrameNanos { }
                swapState = ShellSwapState.AwaitingTargetReady(s.from, s.to, s.entryHint)
            }
            is ShellSwapState.AwaitingTargetReady -> {
                if (targetReadyFlag) {
                    swapState = ShellSwapState.OverlayExiting(s.to, s.entryHint)
                } else {
                    delay(WATCHDOG_TIMEOUT_MS)
                    if (!targetReadyFlag && swapState is ShellSwapState.AwaitingTargetReady) {
                        Log.e(
                            TAG,
                            "Target visual system ${s.to} failed to signal ready within ${WATCHDOG_TIMEOUT_MS}ms; unmounting stalled target."
                        )
                        swapState = ShellSwapState.SwitchFailed(
                            previous = s.from,
                            failedTarget = s.to,
                            entryHint = s.entryHint
                        )
                    }
                }
            }
            is ShellSwapState.OverlayExiting -> {
                withFrameNanos { }
                swapState = ShellSwapState.Active(s.system, s.entryHint)
            }
            ShellSwapState.Bootstrapping,
            is ShellSwapState.Active,
            is ShellSwapState.SwitchFailed -> Unit
        }
    }

    // Fast-path immediate exit if target signals ready while awaiting
    LaunchedEffect(targetReadyFlag, swapState) {
        val s = swapState
        if (targetReadyFlag && s is ShellSwapState.AwaitingTargetReady) {
            swapState = ShellSwapState.OverlayExiting(s.to, s.entryHint)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(curtainColor)
    ) {
        // Strictly ZERO dual-tree residency: at most ONE system is composed at any time.
        when (val s = swapState) {
            is ShellSwapState.Active -> {
                RenderSystem(s.system, s.entryHint, fiberContent, classicContent) {}
            }
            is ShellSwapState.OverlayEntering -> {
                RenderSystem(s.from, s.entryHint, fiberContent, classicContent) {}
            }
            is ShellSwapState.OverlayCommitted -> {
                RenderSystem(s.from, s.entryHint, fiberContent, classicContent) {}
            }
            is ShellSwapState.MountingTarget -> {
                RenderSystem(s.to, s.entryHint, fiberContent, classicContent) {
                    targetReadyFlag = true
                }
            }
            is ShellSwapState.AwaitingTargetReady -> {
                RenderSystem(s.to, s.entryHint, fiberContent, classicContent) {
                    targetReadyFlag = true
                }
            }
            is ShellSwapState.OverlayExiting -> {
                RenderSystem(s.system, s.entryHint, fiberContent, classicContent) {}
            }
            ShellSwapState.Bootstrapping,
            is ShellSwapState.SwappingUnmount,
            is ShellSwapState.SwitchFailed -> Unit
        }

        // Opaque curtain whenever target is not Active
        val showCurtain = swapState !is ShellSwapState.Active
        if (showCurtain) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(curtainColor)
            )
        }

        // Dependency-free pure-Compose recovery panel on SwitchFailed
        val failed = swapState as? ShellSwapState.SwitchFailed
        if (failed != null) {
            RecoveryPanel(
                isDark = isDark,
                failedTarget = failed.failedTarget,
                previous = failed.previous,
                onRetry = {
                    targetReadyFlag = false
                    swapState = ShellSwapState.MountingTarget(
                        from = failed.previous,
                        to = failed.failedTarget,
                        entryHint = failed.entryHint
                    )
                },
                onReturnOrOpenClassic = {
                    val fallback = if (failed.previous != failed.failedTarget) {
                        failed.previous
                    } else {
                        AppVisualSystem.CLASSIC
                    }
                    onPersistSystemDefault(fallback)
                    targetReadyFlag = false
                    swapState = ShellSwapState.MountingTarget(
                        from = failed.previous,
                        to = fallback,
                        entryHint = SystemEntryHint.SETTINGS
                    )
                },
                onKeepClassicDefault = {
                    onPersistSystemDefault(AppVisualSystem.CLASSIC)
                    targetReadyFlag = false
                    swapState = ShellSwapState.MountingTarget(
                        from = failed.previous,
                        to = AppVisualSystem.CLASSIC,
                        entryHint = SystemEntryHint.SETTINGS
                    )
                }
            )
        }
    }
}

@Composable
private fun RenderSystem(
    system: AppVisualSystem,
    entryHint: SystemEntryHint,
    fiberContent: @Composable (SystemEntryHint, () -> Unit) -> Unit,
    classicContent: @Composable (SystemEntryHint, () -> Unit) -> Unit,
    onReady: () -> Unit
) {
    when (system) {
        AppVisualSystem.FIBER -> fiberContent(entryHint, onReady)
        AppVisualSystem.CLASSIC -> classicContent(entryHint, onReady)
    }
}

@Composable
private fun RecoveryPanel(
    isDark: Boolean,
    failedTarget: AppVisualSystem,
    previous: AppVisualSystem,
    onRetry: () -> Unit,
    onReturnOrOpenClassic: () -> Unit,
    onKeepClassicDefault: () -> Unit
) {
    val bg = if (isDark) Color(0xFF07080B) else Color(0xFFEEF0F3)
    val card = if (isDark) Color(0xFF14171E) else Color(0xFFFFFFFF)
    val ink = if (isDark) Color(0xFFF1F4F8) else Color(0xFF10151C)
    val inkSub = if (isDark) Color(0xFF9EA8B6) else Color(0xFF4E5969)
    val border = if (isDark) Color(0x33F2F6FA) else Color(0x2210151C)
    val primaryBg = if (isDark) Color(0xFFE7ECF2) else Color(0xFF161C24)
    val primaryFg = if (isDark) Color(0xFF0B0D11) else Color(0xFFF6F8FA)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(card)
                .border(1.dp, border, RoundedCornerShape(16.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.shell_recovery_title),
                color = ink,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.shell_recovery_body),
                color = inkSub,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(primaryBg)
                        .clickable(role = Role.Button, onClick = onRetry)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.shell_recovery_retry),
                        color = primaryFg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, border, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onReturnOrOpenClassic)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val label = if (previous != failedTarget) {
                        stringResource(R.string.shell_recovery_return_previous)
                    } else {
                        stringResource(R.string.shell_recovery_open_classic)
                    }
                    Text(
                        text = label,
                        color = ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (failedTarget == AppVisualSystem.FIBER && previous == AppVisualSystem.FIBER) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onKeepClassicDefault)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.shell_recovery_keep_classic),
                        color = inkSub,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

private const val TAG = "SystemShellHost"
private const val WATCHDOG_TIMEOUT_MS = 1_500L
