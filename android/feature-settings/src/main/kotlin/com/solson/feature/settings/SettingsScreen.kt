package com.solson.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.solson.core.experience.api.ExperienceRuntimeSignal
import com.solson.core.experience.api.UserDataExportResult
import com.solson.core.experience.api.UserDataStorageSummary
import com.solson.core.experience.api.VoiceEngineMode
import com.solson.core.experience.api.VoiceState
import com.solson.core.localization.LocaleController
import com.solson.core.localization.R
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.InferenceSettings
import com.solson.core.model.KvCacheType
import com.solson.core.model.ModelDownloadStatus
import com.solson.core.model.ModelState
import com.solson.core.resources.ActiveWorkloadKind
import com.solson.core.resources.DeviceTier
import com.solson.core.settings.AppSettings
import com.solson.core.ui.LocalSolSonPalette
import com.solson.core.ui.MetallicCard
import com.solson.core.ui.SolSonTopBar
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.BenchmarkSweepReport
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    models: List<ModelState>,
    benchmarkRunning: Boolean,
    benchmarkResult: BenchmarkResult?,
    onBackClick: () -> Unit,
    onOpenModelManager: () -> Unit,
    onThemeChange: (AppThemeMode) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onInferenceChange: ((InferenceSettings) -> InferenceSettings) -> Unit,
    onApplyRmxPreset: () -> Unit,
    onRunBenchmark: () -> Unit,
    onWebSearchToggle: (Boolean) -> Unit,
    onBraveKeySave: (String) -> Unit,
    onBraveKeyClear: () -> Unit = { onBraveKeySave("") },
    onVisualSystemChange: (AppVisualSystem) -> Unit = {},
    runtimeSignal: ExperienceRuntimeSignal? = null,
    voiceState: VoiceState? = null,
    benchmarkSweepReport: BenchmarkSweepReport? = null,
    onRunBenchmarkSweep: () -> Unit = {},
    onApplyBenchmarkConfig: (BenchmarkResult) -> Unit = {},
    onOfflineOnlyToggle: (Boolean) -> Unit = {},
    storageSummary: UserDataStorageSummary? = null,
    onRefreshStorageSummary: () -> Unit = {},
    onExportDataJson: ((UserDataExportResult) -> Unit) -> Unit = {},
    onDeleteAllChats: () -> Unit = {},
    onDeleteAllMemory: () -> Unit = {},
    onDeleteAllAttachments: () -> Unit = {},
    onDeleteAllUserData: () -> Unit = {}
) {
    val palette = LocalSolSonPalette.current
    // Write-only API key editor: never echoes saved secret back into the UI tree.
    var editingBraveKey by remember { mutableStateOf(false) }
    var braveKeyDraft by remember { mutableStateOf("") }
    val braveConfigured = settings.braveSearchConfigured
    val activeModelState = models.firstOrNull { it.spec.id == settings.inference.activeModelId }
    var exportStatusText by remember { mutableStateOf<String?>(null) }
    var pendingDeleteKind by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        onRefreshStorageSummary()
    }

    Scaffold(
        containerColor = palette.backgroundCanvas,
        topBar = {
            SolSonTopBar(
                title = stringResource(R.string.settings_title),
                isRootScreen = false,
                onMenuOrBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.backgroundCanvas)
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.nav_models),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        val statusText = when {
                            activeModelState == null -> stringResource(R.string.models_status_not_downloaded)
                            activeModelState.isReady -> stringResource(R.string.settings_model_status_ready)
                            activeModelState.status == ModelDownloadStatus.DOWNLOADING -> stringResource(R.string.models_status_downloading)
                            activeModelState.status == ModelDownloadStatus.QUEUED -> stringResource(R.string.models_status_queued)
                            activeModelState.status == ModelDownloadStatus.PAUSED -> stringResource(R.string.models_status_paused)
                            activeModelState.status == ModelDownloadStatus.VERIFYING -> stringResource(R.string.models_status_verifying)
                            activeModelState.status == ModelDownloadStatus.FAILED -> stringResource(R.string.models_status_failed)
                            else -> stringResource(R.string.models_status_not_downloaded)
                        }
                        val activeLabel = activeModelState?.let {
                            "${it.spec.shortCode} • ${it.spec.displayName} ($statusText)"
                        } ?: settings.inference.activeModelId.name
                        Text(
                            text = activeLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Button(
                            onClick = onOpenModelManager,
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

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_appearance),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.settings_theme_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.themeMode == AppThemeMode.SYSTEM,
                                onClick = { onThemeChange(AppThemeMode.SYSTEM) },
                                label = { Text(stringResource(R.string.settings_theme_system)) }
                            )
                            FilterChip(
                                selected = settings.themeMode == AppThemeMode.LIGHT,
                                onClick = { onThemeChange(AppThemeMode.LIGHT) },
                                label = { Text(stringResource(R.string.settings_theme_light)) }
                            )
                            FilterChip(
                                selected = settings.themeMode == AppThemeMode.DARK,
                                onClick = { onThemeChange(AppThemeMode.DARK) },
                                label = { Text(stringResource(R.string.settings_theme_dark)) }
                            )
                        }

                        Text(
                            text = stringResource(R.string.settings_language_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.language == AppLanguage.EN,
                                onClick = { onLanguageChange(AppLanguage.EN) },
                                label = { Text(stringResource(R.string.settings_lang_en)) }
                            )
                            FilterChip(
                                selected = settings.language == AppLanguage.AR,
                                onClick = { onLanguageChange(AppLanguage.AR) },
                                label = { Text(stringResource(R.string.settings_lang_ar)) }
                            )
                        }
                    }
                }
            }

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_visual_system),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.settings_visual_system_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF0A0B0E))
                                        .border(
                                            width = if (settings.visualSystem == AppVisualSystem.FIBER) 1.5.dp else 1.dp,
                                            color = if (settings.visualSystem == AppVisualSystem.FIBER) {
                                                palette.accentSilver
                                            } else {
                                                palette.hairlineBorder
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(modifier = Modifier.size(34.dp)) {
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
                                                    Color(0xFF1A1E24).copy(alpha = 0.72f)
                                                ),
                                                center = Offset(size.width * 0.35f, size.height * 0.3f),
                                                radius = size.minDimension * 0.6f
                                            )
                                        )
                                    }
                                }
                                FilterChip(
                                    selected = settings.visualSystem == AppVisualSystem.FIBER,
                                    onClick = { onVisualSystemChange(AppVisualSystem.FIBER) },
                                    label = { Text(stringResource(R.string.settings_visual_system_fiber)) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = stringResource(R.string.settings_visual_system_fiber_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.inkSecondary
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.platePrimary)
                                        .border(
                                            width = if (settings.visualSystem == AppVisualSystem.CLASSIC) 1.5.dp else 1.dp,
                                            color = if (settings.visualSystem == AppVisualSystem.CLASSIC) {
                                                palette.accentSilver
                                            } else {
                                                palette.hairlineBorder
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .padding(10.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.7f)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(palette.chromeHighlight.copy(alpha = 0.7f))
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .size(12.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accentSilver.copy(alpha = 0.6f))
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(10.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(palette.inkSecondary.copy(alpha = 0.35f))
                                            )
                                        }
                                    }
                                }
                                FilterChip(
                                    selected = settings.visualSystem == AppVisualSystem.CLASSIC,
                                    onClick = { onVisualSystemChange(AppVisualSystem.CLASSIC) },
                                    label = { Text(stringResource(R.string.settings_visual_system_classic)) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = stringResource(R.string.settings_visual_system_classic_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.inkSecondary
                                )
                            }
                        }
                    }
                }
            }

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_inference),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        OutlinedButton(onClick = onApplyRmxPreset) {
                            Text(stringResource(R.string.settings_preset_rmx))
                        }

                        Text(
                            text = stringResource(R.string.settings_threads, settings.inference.nThreads),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.nThreads.toFloat(),
                            onValueChange = { v -> onInferenceChange { it.copy(nThreads = v.roundToInt()) } },
                            valueRange = 1f..8f,
                            steps = 6
                        )

                        Text(
                            text = "${stringResource(R.string.settings_threads_batch_label)}: ${settings.inference.nThreadsBatch}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.nThreadsBatch.toFloat(),
                            onValueChange = { v -> onInferenceChange { it.copy(nThreadsBatch = v.roundToInt()) } },
                            valueRange = 1f..8f,
                            steps = 6
                        )

                        Text(
                            text = stringResource(R.string.settings_context, settings.inference.nContext),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.nContext.toFloat(),
                            onValueChange = { v ->
                                val rounded = ((v / 256f).roundToInt() * 256).coerceIn(512, 4096)
                                onInferenceChange { it.copy(nContext = rounded) }
                            },
                            valueRange = 512f..4096f,
                            steps = 13
                        )

                        Text(
                            text = stringResource(R.string.settings_batch, settings.inference.nBatch),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.nBatch.toFloat(),
                            onValueChange = { v ->
                                val rounded = ((v / 32f).roundToInt() * 32).coerceIn(32, minOf(512, settings.inference.nContext))
                                onInferenceChange { it.copy(nBatch = rounded, nUbatch = minOf(it.nUbatch, rounded)) }
                            },
                            valueRange = 32f..512f
                        )

                        Text(
                            text = "${stringResource(R.string.settings_ubatch_label)}: ${settings.inference.nUbatch}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.nUbatch.toFloat(),
                            onValueChange = { v ->
                                val rounded = ((v / 32f).roundToInt() * 32).coerceIn(32, minOf(256, settings.inference.nBatch))
                                onInferenceChange { it.copy(nUbatch = rounded) }
                            },
                            valueRange = 32f..256f
                        )

                        Text(
                            text = stringResource(R.string.settings_kv_cache_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KvCacheType.entries.forEach { kv ->
                                FilterChip(
                                    selected = settings.inference.kvCacheType == kv,
                                    onClick = { onInferenceChange { it.copy(kvCacheType = kv) } },
                                    label = { Text(kv.label) }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.settings_max_tokens, settings.inference.maxTokens),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.maxTokens.toFloat(),
                            onValueChange = { v ->
                                val rounded = ((v / 64f).roundToInt() * 64).coerceIn(64, 2048)
                                onInferenceChange { it.copy(maxTokens = rounded) }
                            },
                            valueRange = 64f..2048f
                        )

                        Text(
                            text = stringResource(R.string.settings_temperature, settings.inference.temperature),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkPrimary
                        )
                        Slider(
                            value = settings.inference.temperature,
                            onValueChange = { v -> onInferenceChange { it.copy(temperature = v) } },
                            valueRange = 0.0f..1.2f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_prefix_cache_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = settings.inference.enablePrefixCache,
                                onCheckedChange = { checked ->
                                    onInferenceChange { it.copy(enablePrefixCache = checked) }
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_thinking_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = settings.inference.enableThinking,
                                onCheckedChange = { checked ->
                                    onInferenceChange { it.copy(enableThinking = checked) }
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_memory_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = settings.inference.includeMemoryInPrompt,
                                onCheckedChange = { checked ->
                                    onInferenceChange { it.copy(includeMemoryInPrompt = checked) }
                                }
                            )
                        }

                        Button(
                            onClick = onRunBenchmark,
                            enabled = !benchmarkRunning && activeModelState?.isReady == true
                        ) {
                            Text(
                                stringResource(
                                    if (benchmarkRunning) R.string.settings_benchmark_running
                                    else R.string.settings_benchmark_run
                                )
                            )
                        }

                        if (benchmarkResult != null) {
                            val summary = if (benchmarkResult.success) {
                                stringResource(
                                    R.string.settings_benchmark_summary,
                                    benchmarkResult.loadMs,
                                    benchmarkResult.promptTokensPerSec,
                                    benchmarkResult.generateTokensPerSec,
                                    benchmarkResult.modelDescription,
                                    benchmarkResult.backendDescription
                                ) + "\n" + stringResource(R.string.bench_sweep_rss, benchmarkResult.peakRssMb) +
                                    " · " + stringResource(R.string.bench_sweep_thermal, benchmarkResult.thermalStatusLabel) +
                                    if (benchmarkResult.simdFeatures.isNotBlank()) {
                                        " · " + stringResource(R.string.bench_sweep_simd, benchmarkResult.simdFeatures)
                                    } else ""
                            } else {
                                benchmarkResult.error ?: stringResource(R.string.models_status_failed)
                            }
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (benchmarkResult.success) palette.successInk else palette.dangerInk
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.bench_sweep_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.inkPrimary
                        )
                        OutlinedButton(
                            onClick = onRunBenchmarkSweep,
                            enabled = !benchmarkRunning && activeModelState?.isReady == true
                        ) {
                            Text(
                                stringResource(
                                    if (benchmarkRunning) R.string.bench_sweep_running
                                    else R.string.bench_sweep_action
                                )
                            )
                        }
                        if (benchmarkSweepReport != null) {
                            if (benchmarkSweepReport.abortedForThermalOrMemory) {
                                Text(
                                    text = stringResource(R.string.bench_sweep_aborted),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.warningInk
                                )
                            }
                            benchmarkSweepReport.candidates.forEach { cand ->
                                val isRec = benchmarkSweepReport.recommended == cand
                                Text(
                                    text = "${if (isRec) "★ " else ""}${cand.configLabel.ifBlank { "${cand.nThreads}T/${cand.nBatch}" }}: " +
                                        (if (cand.success) stringResource(R.string.chat_tps_format, cand.generateTokensPerSec) else stringResource(R.string.models_status_failed)) +
                                        " · " + stringResource(R.string.bench_sweep_rss, cand.peakRssMb) + " · ${cand.thermalStatusLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isRec) palette.successInk else palette.inkSecondary
                                )
                            }
                            benchmarkSweepReport.recommended?.let { rec ->
                                Button(onClick = { onApplyBenchmarkConfig(rec) }) {
                                    Text(stringResource(R.string.bench_sweep_apply))
                                }
                            }
                        }
                    }
                }
            }

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_search),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_offline_only_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.inkPrimary
                                )
                                Text(
                                    text = stringResource(R.string.settings_offline_only_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.inkSecondary
                                )
                            }
                            Switch(
                                checked = settings.offlineOnlyMode,
                                onCheckedChange = onOfflineOnlyToggle
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.settings_search_enable),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.inkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = settings.webSearchEnabled && !settings.offlineOnlyMode,
                                enabled = !settings.offlineOnlyMode,
                                onCheckedChange = { enabled ->
                                    if (!settings.offlineOnlyMode) onWebSearchToggle(enabled)
                                }
                            )
                        }
                        Text(
                            text = stringResource(
                                if (braveConfigured) R.string.settings_brave_status_configured
                                else R.string.settings_brave_status_not_configured
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (braveConfigured) palette.successInk else palette.inkSecondary
                        )
                        if (editingBraveKey) {
                            OutlinedTextField(
                                value = braveKeyDraft,
                                onValueChange = { braveKeyDraft = it },
                                label = { Text(stringResource(R.string.settings_brave_input_hint)) },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val trimmed = braveKeyDraft.trim()
                                        if (trimmed.isNotEmpty()) {
                                            onBraveKeySave(trimmed)
                                        }
                                        braveKeyDraft = ""
                                        editingBraveKey = false
                                    }
                                ) {
                                    Text(stringResource(R.string.chat_save))
                                }
                                OutlinedButton(
                                    onClick = {
                                        braveKeyDraft = ""
                                        editingBraveKey = false
                                    }
                                ) {
                                    Text(stringResource(R.string.chat_cancel))
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        braveKeyDraft = ""
                                        editingBraveKey = true
                                    }
                                ) {
                                    Text(stringResource(R.string.settings_brave_replace))
                                }
                                if (braveConfigured) {
                                    OutlinedButton(onClick = onBraveKeyClear) {
                                        Text(stringResource(R.string.settings_brave_remove))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (runtimeSignal != null) {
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
                    MetallicCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.settings_section_runtime),
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = "${stringResource(R.string.settings_runtime_ram)}: ${if (runtimeSignal.freeRamMb > 0L) "${runtimeSignal.freeRamMb} MB" else "—"} · ${stringResource(R.string.settings_runtime_tier)}: $tierLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                            Text(
                                text = "${stringResource(R.string.settings_runtime_workload)}: $workloadLabel · ${stringResource(R.string.settings_runtime_pressure)}: ${runtimeSignal.pressureLevel.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.chromeHighlight
                            )
                        }
                    }
                }
            }

            if (voiceState != null) {
                item {
                    val modeLabel = when (voiceState.recognitionMode) {
                        VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE -> stringResource(R.string.voice_mode_on_device)
                        VoiceEngineMode.ANDROID_SYSTEM_SERVICE -> stringResource(R.string.voice_mode_system)
                        VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT -> stringResource(R.string.voice_mode_external)
                        VoiceEngineMode.UNAVAILABLE -> stringResource(R.string.voice_mode_unavailable)
                    }
                    MetallicCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.settings_section_voice),
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.inkPrimary
                            )
                            Text(
                                text = "${stringResource(R.string.settings_voice_mode_label)}: $modeLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                            Text(
                                text = "${stringResource(R.string.settings_voice_tts_label)}: " + stringResource(
                                    if (voiceState.ttsReady || voiceState.ttsAvailable) R.string.voice_tts_ready
                                    else R.string.voice_tts_unavailable
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (voiceState.ttsReady || voiceState.ttsAvailable) palette.successInk else palette.warningInk
                            )
                        }
                    }
                }
            }

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_privacy),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.settings_privacy_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.inkSecondary
                        )
                    }
                }
            }

            item {
                MetallicCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_section_rights),
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_ip_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.chromeHighlight
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_ip_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_expression_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.chromeHighlight
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_expression_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_network_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.chromeHighlight
                        )
                        Text(
                            text = stringResource(R.string.settings_rights_network_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary
                        )

                        if (storageSummary != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.settings_data_summary_title),
                                style = MaterialTheme.typography.titleSmall,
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
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkSecondary
                            )
                        }

                        Text(
                            text = stringResource(R.string.settings_data_export_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.inkSecondary
                        )
                        val exportOkFmt = stringResource(R.string.settings_data_export_success, "%1\$s", "%2\$s")
                        val exportErrFmt = stringResource(R.string.settings_data_export_failed, "%1\$s")
                        OutlinedButton(
                            onClick = {
                                onExportDataJson { result ->
                                    exportStatusText = if (result.success) {
                                        exportOkFmt
                                            .replace("%1\$s", result.filePath.orEmpty().substringAfterLast('/'))
                                            .replace("%2\$s", LocaleController.formatBytes(result.bytesWritten))
                                    } else {
                                        exportErrFmt.replace("%1\$s", result.error.orEmpty())
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.settings_data_export_action))
                        }
                        if (!exportStatusText.isNullOrBlank()) {
                            Text(
                                text = exportStatusText.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.chromeHighlight
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pendingDeleteKind = "chats" }) {
                                Text(stringResource(R.string.settings_data_delete_chats), color = palette.dangerInk)
                            }
                            OutlinedButton(onClick = { pendingDeleteKind = "memory" }) {
                                Text(stringResource(R.string.settings_data_delete_memory), color = palette.dangerInk)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pendingDeleteKind = "attachments" }) {
                                Text(stringResource(R.string.settings_data_delete_attachments), color = palette.dangerInk)
                            }
                            Button(
                                onClick = { pendingDeleteKind = "all" },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.dangerInk,
                                    contentColor = palette.backgroundCanvas
                                )
                            ) {
                                Text(stringResource(R.string.settings_data_delete_all))
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    pendingDeleteKind?.let { kind ->
        val (titleRes, bodyRes) = when (kind) {
            "chats" -> R.string.settings_data_delete_chats to R.string.settings_data_delete_chats_confirm
            "memory" -> R.string.settings_data_delete_memory to R.string.settings_data_delete_memory_confirm
            "attachments" -> R.string.settings_data_delete_attachments to R.string.settings_data_delete_attachments_confirm
            else -> R.string.settings_data_delete_all_title to R.string.settings_data_delete_all_confirm
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteKind = null },
            title = { Text(stringResource(titleRes)) },
            text = { Text(stringResource(bodyRes)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (kind) {
                            "chats" -> onDeleteAllChats()
                            "memory" -> onDeleteAllMemory()
                            "attachments" -> onDeleteAllAttachments()
                            "all" -> onDeleteAllUserData()
                        }
                        pendingDeleteKind = null
                    }
                ) {
                    Text(stringResource(R.string.chat_delete), color = palette.dangerInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteKind = null }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            }
        )
    }
}
