package com.solson.experience.fiber.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.solson.core.experience.api.ExperienceDataControlPort
import com.solson.core.experience.api.ExperienceModelPort
import com.solson.core.experience.api.ExperienceRuntimePort
import com.solson.core.experience.api.ExperienceSettingsPort
import com.solson.core.experience.api.ExperienceVoicePort
import com.solson.core.experience.api.SystemEntryHint
import com.solson.core.experience.api.SystemSwitchRequest
import com.solson.core.experience.api.VoiceEngineMode
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.KvCacheType
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.DeviceTier
import com.solson.experience.fiber.icons.FiberOpticIcons
import com.solson.experience.fiber.primitives.FiberAnchorButton
import com.solson.experience.fiber.primitives.FiberDialog
import com.solson.experience.fiber.primitives.FiberOrbIconButton
import com.solson.experience.fiber.primitives.FiberRecessedTextField
import com.solson.experience.fiber.primitives.FiberSecondaryButton
import com.solson.experience.fiber.primitives.FiberSegmentedControl
import com.solson.experience.fiber.primitives.FiberTitaniumSwitch
import com.solson.experience.fiber.primitives.FiberVernierSlider
import com.solson.experience.fiber.primitives.fiberPlate
import com.solson.experience.fiber.primitives.fiberRecessedWell
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberTypography
import kotlin.math.roundToInt

/**
 * Fiber Settings screen.
 * Exposes Visual System selector with live miniature previews,
 * independent Theme/Language controls, vernier inference tuning,
 * localized 3-column benchmark card, write-only Brave API key configuration,
 * and local privacy ledger.
 */
@Composable
fun FiberSettingsScreen(
    settingsPort: ExperienceSettingsPort,
    modelPort: ExperienceModelPort,
    runtimePort: ExperienceRuntimePort,
    voicePort: ExperienceVoicePort,
    dataControlPort: ExperienceDataControlPort? = null,
    onBack: () -> Unit,
    onOpenModels: () -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    val settings by settingsPort.settings.collectAsState()
    val models by modelPort.models.collectAsState()
    val runtimeSignal by runtimePort.signal.collectAsState()
    val voiceState by voicePort.state.collectAsState()
    val benchmarkRunning by modelPort.benchmarkRunning.collectAsState()
    val benchmarkResult by modelPort.benchmarkResult.collectAsState()
    val benchmarkSweepReport by modelPort.benchmarkSweepReport.collectAsState()
    val storageSummary = dataControlPort?.storageSummary?.collectAsState()?.value

    val activeModelState = remember(models, settings.inference.activeModelId) {
        models.firstOrNull { it.spec.id == settings.inference.activeModelId }
    }

    // Write-only key editor: never prefilled with any secret from state.
    var editingBraveKey by remember { mutableStateOf(false) }
    var braveKeyDraft by remember { mutableStateOf("") }
    var exportStatusText by remember { mutableStateOf<String?>(null) }
    var pendingDeleteKind by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(dataControlPort) {
        dataControlPort?.refreshSummary()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.m0Canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FiberOrbIconButton(
                icon = FiberOpticIcons.Back,
                contentDescription = stringResource(R.string.nav_back),
                onClick = onBack,
                size = 42.dp
            )
            Text(
                text = stringResource(R.string.settings_title),
                style = typography.titlePage,
                color = palette.inkPrimary
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Active Model Summary
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.nav_models),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    val statusLabel = activeModelState?.let { state ->
                        when (state.status) {
                            ModelDownloadStatus.NOT_DOWNLOADED -> stringResource(R.string.models_status_not_downloaded)
                            ModelDownloadStatus.QUEUED -> stringResource(R.string.models_status_queued)
                            ModelDownloadStatus.DOWNLOADING -> stringResource(R.string.models_status_downloading)
                            ModelDownloadStatus.PAUSED -> stringResource(R.string.models_status_paused)
                            ModelDownloadStatus.VERIFYING -> stringResource(R.string.models_status_verifying)
                            ModelDownloadStatus.READY -> stringResource(R.string.settings_model_status_ready)
                            ModelDownloadStatus.FAILED -> stringResource(R.string.models_status_failed)
                        }
                    } ?: stringResource(R.string.models_status_not_downloaded)
                    val activeSummary = activeModelState?.let {
                        "${it.spec.shortCode} · ${it.spec.displayName} · $statusLabel"
                    } ?: "${settings.inference.activeModelId.name} · $statusLabel"
                    Text(
                        text = activeSummary,
                        style = typography.monoTelemetry,
                        color = if (activeModelState?.isReady == true) palette.dispersionCyan else palette.statusWarn
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.chat_open_models),
                        onClick = onOpenModels
                    )
                }
            }

            // Visual System Selector (Fiber / Classic live previews)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_visual_system),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_visual_system_hint),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        VisualSystemPreviewCard(
                            title = stringResource(R.string.settings_visual_system_fiber),
                            description = stringResource(R.string.settings_visual_system_fiber_desc),
                            selected = settings.visualSystem == AppVisualSystem.FIBER,
                            isFiberPreview = true,
                            onClick = {
                                if (settings.visualSystem != AppVisualSystem.FIBER) {
                                    settingsPort.requestVisualSystemSwitch(
                                        SystemSwitchRequest(
                                            targetSystem = AppVisualSystem.FIBER,
                                            entryHint = SystemEntryHint.SETTINGS
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        VisualSystemPreviewCard(
                            title = stringResource(R.string.settings_visual_system_classic),
                            description = stringResource(R.string.settings_visual_system_classic_desc),
                            selected = settings.visualSystem == AppVisualSystem.CLASSIC,
                            isFiberPreview = false,
                            onClick = {
                                if (settings.visualSystem != AppVisualSystem.CLASSIC) {
                                    settingsPort.requestVisualSystemSwitch(
                                        SystemSwitchRequest(
                                            targetSystem = AppVisualSystem.CLASSIC,
                                            entryHint = SystemEntryHint.SETTINGS
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Appearance & Language (independent of Visual System)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_appearance),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    FiberSegmentedControl(
                        options = listOf(
                            AppThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                            AppThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                            AppThemeMode.DARK to stringResource(R.string.settings_theme_dark)
                        ),
                        selected = settings.themeMode,
                        onSelect = settingsPort::setThemeMode
                    )
                    Text(
                        text = stringResource(R.string.settings_language_label),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    FiberSegmentedControl(
                        options = listOf(
                            AppLanguage.EN to stringResource(R.string.settings_lang_en),
                            AppLanguage.AR to stringResource(R.string.settings_lang_ar)
                        ),
                        selected = settings.language,
                        onSelect = settingsPort::setLanguage
                    )
                }
            }

            // Inference & Hardware Tuning
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_inference),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    FiberSecondaryButton(
                        text = stringResource(R.string.settings_preset_rmx),
                        onClick = settingsPort::applyRmx3834Preset,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = stringResource(R.string.settings_threads, settings.inference.nThreads),
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.nThreads.toFloat(),
                        valueRange = 1f..8f,
                        tickCount = 8,
                        onValueChange = { v ->
                            settingsPort.updateInferenceSettings { it.copy(nThreads = v.roundToInt().coerceIn(1, 8)) }
                        }
                    )

                    Text(
                        text = "${stringResource(R.string.settings_threads_batch_label)}: ${settings.inference.nThreadsBatch}",
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.nThreadsBatch.toFloat(),
                        valueRange = 1f..8f,
                        tickCount = 8,
                        onValueChange = { v ->
                            settingsPort.updateInferenceSettings { it.copy(nThreadsBatch = v.roundToInt().coerceIn(1, 8)) }
                        }
                    )

                    Text(
                        text = stringResource(R.string.settings_context, settings.inference.nContext),
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.nContext.toFloat(),
                        valueRange = 512f..4096f,
                        tickCount = 15,
                        onValueChange = { v ->
                            val rounded = ((v / 256f).roundToInt() * 256).coerceIn(512, 4096)
                            settingsPort.updateInferenceSettings { it.copy(nContext = rounded) }
                        }
                    )

                    Text(
                        text = stringResource(R.string.settings_batch, settings.inference.nBatch),
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.nBatch.toFloat(),
                        valueRange = 32f..512f,
                        tickCount = 16,
                        onValueChange = { v ->
                            val rounded = ((v / 32f).roundToInt() * 32)
                                .coerceIn(32, minOf(512, settings.inference.nContext))
                            settingsPort.updateInferenceSettings {
                                it.copy(nBatch = rounded, nUbatch = minOf(it.nUbatch, rounded))
                            }
                        }
                    )

                    Text(
                        text = "${stringResource(R.string.settings_ubatch_label)}: ${settings.inference.nUbatch}",
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.nUbatch.toFloat(),
                        valueRange = 32f..256f,
                        tickCount = 8,
                        onValueChange = { v ->
                            val rounded = ((v / 32f).roundToInt() * 32)
                                .coerceIn(32, minOf(256, settings.inference.nBatch))
                            settingsPort.updateInferenceSettings { it.copy(nUbatch = rounded) }
                        }
                    )

                    Text(
                        text = stringResource(R.string.settings_kv_cache_label),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    FiberSegmentedControl(
                        options = KvCacheType.entries.map { it to it.label },
                        selected = settings.inference.kvCacheType,
                        onSelect = { kv ->
                            settingsPort.updateInferenceSettings { it.copy(kvCacheType = kv) }
                        }
                    )

                    Text(
                        text = stringResource(R.string.settings_max_tokens, settings.inference.maxTokens),
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.maxTokens.toFloat(),
                        valueRange = 64f..2048f,
                        tickCount = 16,
                        onValueChange = { v ->
                            val rounded = ((v / 64f).roundToInt() * 64).coerceIn(64, 2048)
                            settingsPort.updateInferenceSettings { it.copy(maxTokens = rounded) }
                        }
                    )

                    Text(
                        text = stringResource(R.string.settings_temperature, settings.inference.temperature),
                        style = typography.monoTelemetry,
                        color = palette.inkPrimary
                    )
                    FiberVernierSlider(
                        value = settings.inference.temperature,
                        valueRange = 0f..1.2f,
                        tickCount = 13,
                        onValueChange = { v ->
                            settingsPort.updateInferenceSettings { it.copy(temperature = v.coerceIn(0f, 1.2f)) }
                        }
                    )

                    ToggleRow(
                        label = stringResource(R.string.settings_prefix_cache_label),
                        checked = settings.inference.enablePrefixCache,
                        onCheckedChange = { checked ->
                            settingsPort.updateInferenceSettings { it.copy(enablePrefixCache = checked) }
                        }
                    )
                    ToggleRow(
                        label = stringResource(R.string.settings_thinking_toggle),
                        checked = settings.inference.enableThinking,
                        onCheckedChange = { checked ->
                            settingsPort.updateInferenceSettings { it.copy(enableThinking = checked) }
                        }
                    )
                    ToggleRow(
                        label = stringResource(R.string.settings_memory_toggle),
                        checked = settings.inference.includeMemoryInPrompt,
                        onCheckedChange = { checked ->
                            settingsPort.updateInferenceSettings { it.copy(includeMemoryInPrompt = checked) }
                        }
                    )

                    FiberAnchorButton(
                        text = stringResource(
                            if (benchmarkRunning) R.string.settings_benchmark_running
                            else R.string.settings_benchmark_run
                        ),
                        enabled = !benchmarkRunning && activeModelState?.isReady == true,
                        onClick = modelPort::runBenchmark,
                        modifier = Modifier.fillMaxWidth()
                    )

                    benchmarkResult?.let { result ->
                        if (result.success) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fiberRecessedWell(cornerRadius = 12.dp)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    BenchmarkStat(
                                        label = stringResource(R.string.settings_benchmark_load_label),
                                        value = "${result.loadMs} ms"
                                    )
                                    BenchmarkStat(
                                        label = stringResource(R.string.settings_benchmark_prompt_label),
                                        value = stringResource(R.string.chat_tps_format, result.promptTokensPerSec)
                                    )
                                    BenchmarkStat(
                                        label = stringResource(R.string.settings_benchmark_decode_label),
                                        value = stringResource(R.string.chat_tps_format, result.generateTokensPerSec)
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.bench_sweep_rss, result.peakRssMb) +
                                        " · " + stringResource(R.string.bench_sweep_thermal, result.thermalStatusLabel),
                                    style = typography.monoTelemetry,
                                    color = palette.inkSecondary
                                )
                                if (result.simdFeatures.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.bench_sweep_simd, result.simdFeatures),
                                        style = typography.monoTelemetry,
                                        color = palette.inkTertiary
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = result.error ?: stringResource(R.string.models_status_failed),
                                style = typography.captionMicro,
                                color = palette.statusDanger
                            )
                        }
                    }

                    // Multi-config Performance Sweep & Auto-Tune
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fiberRecessedWell(cornerRadius = 12.dp)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.bench_sweep_title),
                            style = typography.labelControl,
                            color = palette.inkPrimary
                        )
                        FiberSecondaryButton(
                            text = stringResource(
                                if (benchmarkRunning) R.string.bench_sweep_running
                                else R.string.bench_sweep_action
                            ),
                            enabled = !benchmarkRunning && activeModelState?.isReady == true,
                            onClick = modelPort::runBenchmarkSweep,
                            modifier = Modifier.fillMaxWidth()
                        )
                        benchmarkSweepReport?.let { report ->
                            if (report.abortedForThermalOrMemory) {
                                Text(
                                    text = stringResource(R.string.bench_sweep_aborted),
                                    style = typography.captionMicro,
                                    color = palette.statusWarn
                                )
                            }
                            report.candidates.forEach { cand ->
                                val isRec = report.recommended == cand
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fiberPlate(
                                            cornerRadius = 8.dp,
                                            accentRim = if (isRec) palette.statusReady.copy(alpha = 0.6f) else null
                                        )
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cand.configLabel.ifBlank { "${cand.nThreads}T/${cand.nBatch}" },
                                            style = typography.captionMicro,
                                            color = if (isRec) palette.statusReady else palette.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = stringResource(R.string.bench_sweep_rss, cand.peakRssMb) +
                                                " · " + cand.thermalStatusLabel,
                                            style = typography.monoTelemetry,
                                            color = palette.inkTertiary
                                        )
                                    }
                                    Text(
                                        text = if (cand.success) {
                                            stringResource(R.string.chat_tps_format, cand.generateTokensPerSec)
                                        } else {
                                            stringResource(R.string.models_status_failed)
                                        },
                                        style = typography.monoTelemetry,
                                        color = if (cand.success) palette.dispersionCyan else palette.statusDanger
                                    )
                                }
                            }
                            report.recommended?.let { rec ->
                                FiberAnchorButton(
                                    text = stringResource(R.string.bench_sweep_apply),
                                    onClick = { modelPort.applyBenchmarkConfig(rec) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // Offline-Only & Web Search Provider (write-only Brave API key)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_search),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    ToggleRow(
                        label = stringResource(R.string.settings_offline_only_title),
                        checked = settings.offlineOnlyMode,
                        onCheckedChange = settingsPort::setOfflineOnlyMode
                    )
                    Text(
                        text = stringResource(R.string.settings_offline_only_desc),
                        style = typography.captionMicro,
                        color = if (settings.offlineOnlyMode) palette.statusReady else palette.inkTertiary
                    )
                    ToggleRow(
                        label = stringResource(R.string.settings_search_enable),
                        checked = settings.webSearchEnabled && !settings.offlineOnlyMode,
                        onCheckedChange = { enabled ->
                            if (!settings.offlineOnlyMode) {
                                settingsPort.setWebSearchEnabled(enabled)
                            }
                        }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fiberRecessedWell(cornerRadius = 10.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (settings.braveSearchConfigured) {
                                FiberOpticIcons.VerifiedSeal
                            } else {
                                FiberOpticIcons.SearchWeb
                            },
                            contentDescription = null,
                            tint = if (settings.braveSearchConfigured) palette.statusReady else palette.inkTertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                if (settings.braveSearchConfigured) R.string.settings_brave_status_configured
                                else R.string.settings_brave_status_not_configured
                            ),
                            style = typography.captionMicro,
                            color = if (settings.braveSearchConfigured) palette.statusReady else palette.inkSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (editingBraveKey) {
                        FiberRecessedTextField(
                            value = braveKeyDraft,
                            onValueChange = { braveKeyDraft = it },
                            placeholder = stringResource(R.string.settings_brave_input_hint),
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FiberAnchorButton(
                                text = stringResource(R.string.chat_save),
                                onClick = {
                                    settingsPort.saveBraveApiKey(braveKeyDraft.trim())
                                    braveKeyDraft = ""
                                    editingBraveKey = false
                                }
                            )
                            FiberSecondaryButton(
                                text = stringResource(R.string.chat_cancel),
                                onClick = {
                                    braveKeyDraft = ""
                                    editingBraveKey = false
                                }
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FiberSecondaryButton(
                                text = stringResource(R.string.settings_brave_replace),
                                onClick = { editingBraveKey = true }
                            )
                            if (settings.braveSearchConfigured) {
                                FiberSecondaryButton(
                                    text = stringResource(R.string.settings_brave_remove),
                                    tint = palette.statusDanger,
                                    onClick = settingsPort::clearBraveApiKey
                                )
                            }
                        }
                    }
                }
            }

            // Adaptive Runtime & Memory Telemetry
            item {
                val workloadLabel = when (runtimeSignal.activeWorkload) {
                    ActiveWorkloadKind.IDLE -> stringResource(R.string.workload_idle)
                    ActiveWorkloadKind.TEXT_INFERENCE -> stringResource(R.string.workload_text)
                    ActiveWorkloadKind.VISION_INFERENCE -> stringResource(R.string.workload_vision)
                    ActiveWorkloadKind.OCR_EXTRACTION -> stringResource(R.string.workload_ocr)
                    ActiveWorkloadKind.IMAGE_GENERATION -> stringResource(R.string.workload_imggen)
                    ActiveWorkloadKind.IMAGE_EDIT -> stringResource(R.string.workload_imgedit)
                    ActiveWorkloadKind.MODEL_BENCHMARK -> stringResource(R.string.workload_benchmark)
                }
                val tierLabel = when (runtimeSignal.deviceTier) {
                    DeviceTier.LOW_4GB -> "4 GB"
                    DeviceTier.MID_6GB -> "6 GB"
                    DeviceTier.HIGH_8GB_PLUS -> "8 GB+"
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_runtime),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryCell(
                            label = stringResource(R.string.settings_runtime_ram),
                            value = if (runtimeSignal.freeRamMb > 0L) "${runtimeSignal.freeRamMb} MB" else "—",
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryCell(
                            label = stringResource(R.string.settings_runtime_tier),
                            value = tierLabel,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryCell(
                            label = stringResource(R.string.settings_runtime_workload),
                            value = workloadLabel,
                            accent = if (runtimeSignal.activeWorkload != ActiveWorkloadKind.IDLE) palette.dispersionCyan else palette.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        TelemetryCell(
                            label = stringResource(R.string.settings_runtime_pressure),
                            value = runtimeSignal.pressureLevel.name,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Voice & Audio Capabilities
            item {
                val modeLabel = when (voiceState.recognitionMode) {
                    VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE -> stringResource(R.string.voice_mode_on_device)
                    VoiceEngineMode.ANDROID_SYSTEM_SERVICE -> stringResource(R.string.voice_mode_system)
                    VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> stringResource(R.string.voice_mode_external)
                    VoiceEngineMode.UNAVAILABLE -> stringResource(R.string.voice_mode_unavailable)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_voice),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    TelemetryCell(
                        label = stringResource(R.string.settings_voice_mode_label),
                        value = modeLabel,
                        accent = when (voiceState.recognitionMode) {
                            VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE -> palette.statusReady
                            VoiceEngineMode.ANDROID_SYSTEM_SERVICE -> palette.dispersionCyan
                            VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> palette.statusWarn
                            VoiceEngineMode.UNAVAILABLE -> palette.statusDanger
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TelemetryCell(
                        label = stringResource(R.string.settings_voice_tts_label),
                        value = stringResource(
                            if (voiceState.ttsReady || voiceState.ttsAvailable) R.string.voice_tts_ready
                            else R.string.voice_tts_unavailable
                        ),
                        accent = if (voiceState.ttsReady || voiceState.ttsAvailable) palette.statusReady else palette.statusWarn,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Privacy & Storage Ledger
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_privacy),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_privacy_body),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrivacyCell(stringResource(R.string.settings_privacy_backup), Modifier.weight(1f))
                        PrivacyCell(stringResource(R.string.settings_privacy_analytics), Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrivacyCell(stringResource(R.string.settings_privacy_cloud), Modifier.weight(1f))
                        PrivacyCell(stringResource(R.string.settings_privacy_accounts), Modifier.weight(1f))
                    }
                }
            }

            // Rights, Privacy & Data Ownership
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fiberPlate(cornerRadius = 16.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_rights),
                        style = typography.titleSection,
                        color = palette.inkPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_ip_title),
                        style = typography.labelControl,
                        color = palette.dispersionCyan
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_ip_body),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_expression_title),
                        style = typography.labelControl,
                        color = palette.dispersionCyan
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_expression_body),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_network_title),
                        style = typography.labelControl,
                        color = palette.dispersionCyan
                    )
                    Text(
                        text = stringResource(R.string.settings_rights_network_body),
                        style = typography.captionMicro,
                        color = palette.inkSecondary
                    )

                    if (storageSummary != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fiberRecessedWell(cornerRadius = 10.dp)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.settings_data_summary_title),
                                style = typography.labelControl,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = stringResource(
                                    R.string.settings_data_summary_counts,
                                    storageSummary.conversationCount,
                                    storageSummary.messageCount,
                                    storageSummary.memoryNoteCount,
                                    storageSummary.attachmentCount,
                                    LocaleController.formatBytes(storageSummary.attachmentBytes)
                                ),
                                style = typography.monoTelemetry,
                                color = palette.inkSecondary
                            )
                        }
                    }

                    if (dataControlPort != null) {
                        Text(
                            text = stringResource(R.string.settings_data_export_note),
                            style = typography.captionMicro,
                            color = palette.inkTertiary
                        )
                        val exportOkFmt = stringResource(R.string.settings_data_export_success, "%1\$s", "%2\$s")
                        val exportErrFmt = stringResource(R.string.settings_data_export_failed, "%1\$s")
                        FiberSecondaryButton(
                            text = stringResource(R.string.settings_data_export_action),
                            onClick = {
                                dataControlPort.exportUserDataJson { result ->
                                    exportStatusText = if (result.success) {
                                        exportOkFmt
                                            .replace("%1\$s", result.filePath.orEmpty().substringAfterLast('/'))
                                            .replace("%2\$s", LocaleController.formatBytes(result.bytesWritten))
                                    } else {
                                        exportErrFmt.replace("%1\$s", result.error.orEmpty())
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!exportStatusText.isNullOrBlank()) {
                            Text(
                                text = exportStatusText.orEmpty(),
                                style = typography.monoTelemetry,
                                color = palette.dispersionCyan
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FiberSecondaryButton(
                                text = stringResource(R.string.settings_data_delete_chats),
                                tint = palette.statusDanger,
                                onClick = { pendingDeleteKind = "chats" },
                                modifier = Modifier.weight(1f)
                            )
                            FiberSecondaryButton(
                                text = stringResource(R.string.settings_data_delete_memory),
                                tint = palette.statusDanger,
                                onClick = { pendingDeleteKind = "memory" },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FiberSecondaryButton(
                                text = stringResource(R.string.settings_data_delete_attachments),
                                tint = palette.statusDanger,
                                onClick = { pendingDeleteKind = "attachments" },
                                modifier = Modifier.weight(1f)
                            )
                            FiberAnchorButton(
                                text = stringResource(R.string.settings_data_delete_all),
                                onClick = { pendingDeleteKind = "all" },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }

    pendingDeleteKind?.let { kind ->
        val (titleRes, bodyRes) = when (kind) {
            "chats" -> R.string.settings_data_delete_chats to R.string.settings_data_delete_chats_confirm
            "memory" -> R.string.settings_data_delete_memory to R.string.settings_data_delete_memory_confirm
            "attachments" -> R.string.settings_data_delete_attachments to R.string.settings_data_delete_attachments_confirm
            else -> R.string.settings_data_delete_all_title to R.string.settings_data_delete_all_confirm
        }
        FiberDialog(
            title = stringResource(titleRes),
            onDismiss = { pendingDeleteKind = null },
            body = {
                Text(
                    text = stringResource(bodyRes),
                    style = typography.bodyCompact,
                    color = palette.inkSecondary
                )
            },
            confirmText = stringResource(R.string.chat_delete),
            onConfirm = {
                when (kind) {
                    "chats" -> dataControlPort?.deleteAllConversations()
                    "memory" -> dataControlPort?.deleteAllMemory()
                    "attachments" -> dataControlPort?.deleteAllAttachments()
                    "all" -> dataControlPort?.deleteAllUserData()
                }
                pendingDeleteKind = null
            },
            dismissText = stringResource(R.string.chat_cancel),
            destructive = true
        )
    }
}

@Composable
private fun VisualSystemPreviewCard(
    title: String,
    description: String,
    selected: Boolean,
    isFiberPreview: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .fiberPlate(
                cornerRadius = 14.dp,
                accentRim = if (selected) palette.dispersionCyan else null
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isFiberPreview) Color(0xFF090B0E) else Color(0xFF1A1E25))
                .border(
                    1.dp,
                    if (selected) palette.dispersionCyan.copy(alpha = 0.7f) else palette.dividerHairline,
                    RoundedCornerShape(10.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isFiberPreview) {
                Canvas(modifier = Modifier.size(36.dp)) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color(0xFF9AC9EE),
                                Color(0xFFE9EEF4),
                                Color(0xFFE3BD96),
                                Color(0xFF8C91C4),
                                Color(0xFF9AC9EE)
                            ),
                            center = center
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.55f),
                                Color(0xFF14181F).copy(alpha = 0.72f)
                            ),
                            center = Offset(size.width * 0.35f, size.height * 0.3f),
                            radius = size.minDimension * 0.58f
                        )
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(7.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFFC8CFD8).copy(alpha = 0.75f))
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF8F9AA8))
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(9.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFF5A6573))
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = typography.labelControl,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (selected) {
                Icon(
                    imageVector = FiberOpticIcons.Check,
                    contentDescription = null,
                    tint = palette.dispersionCyan,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        Text(
            text = description,
            style = typography.captionMicro,
            color = palette.inkTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = typography.bodyCompact,
            color = palette.inkPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        FiberTitaniumSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = label
        )
    }
}

@Composable
private fun BenchmarkStat(label: String, value: String) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = typography.captionMicro, color = palette.inkTertiary)
        Text(text = value, style = typography.monoTelemetry, color = palette.statusReady)
    }
}

@Composable
private fun PrivacyCell(text: String, modifier: Modifier = Modifier) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Row(
        modifier = modifier
            .fiberRecessedWell(cornerRadius = 9.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = FiberOpticIcons.VerifiedSeal,
            contentDescription = null,
            tint = palette.statusReady,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = text,
            style = typography.captionMicro,
            color = palette.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TelemetryCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val palette = LocalFiberPalette.current
    val typography = LocalFiberTypography.current
    Column(
        modifier = modifier
            .fiberRecessedWell(cornerRadius = 10.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = typography.captionMicro,
            color = palette.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = typography.monoTelemetry,
            color = accent ?: palette.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
