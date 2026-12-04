package com.littlebit.chat.ui.v4

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.engine.SamplerConfig
import com.littlebit.chat.ui.BackgroundUnloadPolicy
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import java.util.Locale
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.rememberV4Haptics
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * Chat Settings opened from the header Settings gear.
 *
 * Keeps conversation turns and the composer uncluttered while providing grouped
 * architectural containers for General chat behavior, Context/Memory, Voice,
 * and a dedicated **Advanced Settings** section backed by the exact same
 * [com.littlebit.chat.data.SettingsStore] / [ChatViewModel] state as global
 * Settings.
 */
private enum class ControlsTab(val label: String) {
    GENERAL("GENERAL"),
    CONTEXT("CONTEXT"),
    VOICE("VOICE"),
    ADVANCED("ADVANCED"),
}

@Composable
fun V4ChatControlsScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenEngineSettings: () -> Unit = {},
) {
    val palette = LocalV4Palette.current
    val settings = vm.settings
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = ControlsTab.entries[tabIndex.coerceIn(0, ControlsTab.entries.lastIndex)]
    val partialTranscript by vm.asr.partial.collectAsState()

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Chat settings",
            subtitle = "general · context · voice · advanced settings",
            onBack = onBack,
        )
        Column(Modifier.padding(horizontal = 16.dp)) {
            V4Segmented(
                options = ControlsTab.entries.map { it.label },
                selectedIndex = tabIndex,
                onSelect = { tabIndex = it },
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (tab) {
                ControlsTab.GENERAL -> GeneralTab(
                    vm = vm,
                    settings = settings,
                    onOpenAdvanced = { tabIndex = ControlsTab.ADVANCED.ordinal },
                    onOpenModelHub = onOpenModelHub,
                )
                ControlsTab.CONTEXT -> ContextTab(vm, settings)
                ControlsTab.VOICE -> VoiceTab(vm, partialTranscript)
                ControlsTab.ADVANCED -> AdvancedSettingsTab(
                    vm = vm,
                    settings = settings,
                    onOpenDiagnostics = onOpenDiagnostics,
                    onOpenInspector = onOpenInspector,
                    onOpenModelHub = onOpenModelHub,
                    onOpenEngineSettings = onOpenEngineSettings,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneralTab(
    vm: ChatViewModel,
    settings: com.littlebit.chat.data.SettingsStore,
    onOpenAdvanced: () -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Reply behaviour") {
        V4SettingRow(
            "Fast mode",
            "Shorter replies and `/no_think` skip for Qwen3 / Gemma reasoning chains",
            control = { V4Toggle(checked = vm.fastMode, onCheckedChange = { vm.updateFastMode(it) }) },
        )
        V4Divider()
        V4SettingRow(
            "Instant reply",
            "Skip the pre-token settling pause (speculative pre-warm)",
            control = { V4Toggle(checked = vm.instantReply, onCheckedChange = { vm.updateInstantReply(it) }) },
        )
        V4Divider()
        val budget = settings.thinkingBudget
        val effectiveDetail = when {
            budget == "Off" -> "Off · reasoning chain disabled"
            vm.fastMode -> "Paused while Fast mode is ON (saved budget: ${budget.lowercase()})"
            else -> "Active · thinking budget ${budget.lowercase()}"
        }
        V4SettingRow(
            "Reasoning mode",
            effectiveDetail,
            control = {
                V4Toggle(
                    checked = budget != "Off",
                    onCheckedChange = {
                        settings.thinkingBudget = if (it) "Unlimited" else "Off"
                        vm.invalidateDraft()
                    },
                )
            },
        )
        Text(
            "REASONING BUDGET",
            style = V4Type.control.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (option in listOf("Off", "256", "512", "1024", "Unlimited")) {
                V4Chip(
                    option,
                    selected = budget == option,
                    onClick = {
                        settings.thinkingBudget = option
                        vm.invalidateDraft()
                    },
                )
            }
        }
        if (vm.fastMode && budget != "Off") {
            Text(
                "Fast mode currently suppresses automatic reasoning tags even with a non-Off budget. Turn off Fast mode above for full chain-of-thought.",
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = v4StatusInk(V4Tone.WARNING),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    if (vm.cloudSupported || BuildConfig.WEB_SEARCH) {
        V4SettingGroup("Turn routing & web") {
            if (vm.cloudSupported) {
                V4SettingRow(
                    "Route to cloud",
                    if (vm.cloudMode) "Requests leave this device via Cloud API" else "Local on-device inference only",
                    control = { V4Toggle(checked = vm.cloudMode, onCheckedChange = { vm.updateCloudMode(it) }) },
                )
                if (BuildConfig.WEB_SEARCH && !vm.cloudMode) V4Divider()
            }
            if (BuildConfig.WEB_SEARCH && !vm.cloudMode) {
                V4SettingRow(
                    "Search the web (next turn)",
                    if (vm.searchOnce) "Enabled for next message · ${settings.searchProvider}" else "Off · next turn stays completely offline",
                    control = {
                        V4Toggle(
                            checked = vm.searchOnce,
                            onCheckedChange = { vm.searchOnce = it; vm.invalidateDraft() },
                        )
                    },
                )
            }
        }
    }

    V4SettingGroup("Turn steering & display") {
        var noteText by remember(vm.authorNote.text) { mutableStateOf(vm.authorNote.text) }
        var noteDepth by remember(vm.authorNote.depth) { mutableIntStateOf(vm.authorNote.depth) }
        V4Field(
            value = noteText,
            onValueChange = { noteText = it },
            label = "Author's Note",
            placeholder = "Optional steering instruction injected into chat history…",
            boxed = true,
            minHeight = 56.dp,
            maxLines = 4,
            semanticsLabel = "Author's Note",
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Depth: $noteDepth", style = V4Type.monoSm, color = palette.onSurfaceVariant, modifier = Modifier.weight(1f))
            V4Button("−", { noteDepth = (noteDepth - 1).coerceAtLeast(0) }, variant = V4ButtonVariant.GHOST, compact = true)
            V4Button("+", { noteDepth = (noteDepth + 1).coerceAtMost(16) }, variant = V4ButtonVariant.GHOST, compact = true)
            V4Button(
                "APPLY NOTE",
                onClick = {
                    vm.setAuthorNote(noteText.trim(), noteDepth)
                    vm.invalidateDraft()
                },
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
            )
        }
        V4Divider()
        V4SettingRow(
            "Show context meter",
            "Compact context token bar beneath the composer",
            control = { V4Toggle(checked = settings.showContextBar, onCheckedChange = { settings.showContextBar = it }) },
        )
    }

    V4SettingGroup("Advanced & shortcuts") {
        V4SettingRow(
            "Advanced Settings",
            "Samplers (Temperature, Top-K/P, Min-P, Typical-P, DRY), stop strings, telemetry & engine controls",
            onClick = onOpenAdvanced,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            V4Button(
                "SUMMARIZE CHAT",
                onClick = { vm.summarizeChat(force = true) },
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
                enabled = vm.isLoaded && !vm.busy,
                modifier = Modifier.weight(1f),
            )
            V4Button(
                "MODEL HUB →",
                onClick = onOpenModelHub,
                variant = V4ButtonVariant.GHOST,
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AdvancedSettingsTab(
    vm: ChatViewModel,
    settings: com.littlebit.chat.data.SettingsStore,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenEngineSettings: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val haptics = rememberV4Haptics()
    val sampler = settings.samplerConfig
    var resetFlash by remember { mutableIntStateOf(0) }
    var secondaryOpen by rememberSaveable { mutableStateOf(true) }

    V4SettingGroup(
        title = "Advanced Settings · Sampling",
        subtitle = "Sampling changes apply on the next generated batch; a reply in flight keeps its start settings.",
    ) {
        V4SliderRow(
            label = "Temperature",
            value = sampler.temperature.toFloat(),
            display = String.format(Locale.getDefault(), "%.2f", sampler.temperature),
            onValueChange = { settings.temperature = it.toDouble() },
            valueRange = 0f..2f,
            steps = 39,
            detail = "0 deterministic · 2 exploratory",
        )
        V4Divider()
        V4SliderRow(
            label = "Top-K",
            value = sampler.topK.toFloat(),
            display = sampler.topK.toString(),
            onValueChange = { settings.topK = it.toInt() },
            valueRange = 0f..128f,
            detail = "0 disables the cut-off",
        )
        V4Divider()
        V4SliderRow(
            label = "Top-P",
            value = settings.topPercent.toFloat(),
            display = "${settings.topPercent}%",
            onValueChange = { settings.topPercent = it.toInt() },
            valueRange = 0f..100f,
        )
        V4Divider()
        V4SliderRow(
            label = "Repeat penalty",
            value = sampler.repeatPenalty.toFloat(),
            display = String.format(Locale.getDefault(), "%.2f", sampler.repeatPenalty),
            onValueChange = { settings.repeatPenalty = it.toDouble() },
            valueRange = 1f..2f,
            steps = 19,
        )
        V4Divider()
        V4Expander(
            title = "Secondary samplers",
            subtitle = "Min-P, Typical-P and DRY repetition suppression",
            expanded = secondaryOpen,
            onToggle = { secondaryOpen = !secondaryOpen },
        ) {
            V4SliderRow(
                label = "Min-P",
                value = settings.minPercent.toFloat(),
                display = "${settings.minPercent}%",
                onValueChange = { settings.minPercent = it.toInt() },
                valueRange = 0f..100f,
            )
            V4Divider()
            V4SliderRow(
                label = "Typical-P",
                value = sampler.typicalP.toFloat(),
                display = String.format(Locale.getDefault(), "%.2f", sampler.typicalP),
                onValueChange = { settings.samplerConfig = sampler.copy(typicalP = it.toDouble()) },
                valueRange = 0f..1f,
                steps = 19,
                detail = "1.0 disables typical-p filtering",
            )
            V4Divider()
            V4SliderRow(
                label = "DRY multiplier",
                value = sampler.dryMultiplier.toFloat(),
                display = String.format(Locale.getDefault(), "%.2f", sampler.dryMultiplier),
                onValueChange = { settings.dryMultiplier = it.toDouble() },
                valueRange = 0f..2f,
                steps = 19,
                detail = "Repetition suppression on long context",
            )
        }
        V4SettingRow(
            "Max reply tokens",
            "Rounded to 64-token steps",
            control = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    V4Button(
                        "−",
                        onClick = {
                            settings.maxTokens = (settings.maxTokens - 64).coerceAtLeast(128)
                            haptics.tick()
                        },
                        variant = V4ButtonVariant.GHOST,
                        compact = true,
                    )
                    Text(settings.maxTokens.toString(), style = V4Type.monoSm, color = palette.onSurface)
                    V4Button(
                        "+",
                        onClick = {
                            settings.maxTokens = (settings.maxTokens + 64).coerceAtMost(8192)
                            haptics.tick()
                        },
                        variant = V4ButtonVariant.GHOST,
                        compact = true,
                    )
                }
            },
        )
        V4Divider()
        V4SettingRow(
            "Reset sampling",
            "Restores the shipped sampler defaults for the next token batch",
            control = {
                V4Button(
                    "RESET",
                    onClick = {
                        settings.samplerConfig = SamplerConfig()
                        haptics.confirm()
                        resetFlash += 1
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                )
            },
        )
        SamplingResetFlash(trigger = resetFlash)
    }

    V4SettingGroup("Advanced Settings · Engine & stops") {
        var stopText by remember(settings.stopStrings) { mutableStateOf(settings.stopStrings) }
        V4Field(
            value = stopText,
            onValueChange = {
                stopText = it
                settings.stopStrings = it
            },
            label = "Stop strings (one per line · max 8)",
            placeholder = "<|eot_id|>",
            mono = true,
            boxed = true,
            minLines = 2,
            maxLines = 4,
            semanticsLabel = "Stop strings",
        )
        V4Divider()
        V4SettingRow(
            "Generation notification",
            "Show speed and Stop action during replies",
            control = {
                V4Toggle(
                    checked = settings.notifyGeneration,
                    onCheckedChange = { settings.notifyGeneration = it },
                )
            },
        )
        V4Divider()
        V4SettingRow(
            "Background unload",
            settings.unloadPolicy,
            onClick = {
                val options = BackgroundUnloadPolicy.APPEARANCE_OPTIONS
                val next = options[(options.indexOf(settings.unloadPolicy) + 1).mod(options.size)]
                settings.unloadPolicy = next
            },
            control = { Text("CYCLE →", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary) },
        )
    }

    val unfold = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!motion.reduced) unfold.animateTo(1f, tween(motion.duration(240), easing = V4Ease.Arch))
    }
    V4SettingGroup(
        title = "Advanced Settings · Live session telemetry",
        subtitle = "Measured engine figures only; a dash means nothing has been reported yet.",
    ) {
        Column(
            Modifier.graphicsLayer {
                scaleY = 0.55f + 0.45f * unfold.value
                transformOrigin = TransformOrigin(0.5f, 0f)
                alpha = unfold.value.coerceIn(0f, 1f)
            },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                V4Telemetry("BACKEND", if (vm.isLoaded) vm.activeBackendLabel else "—", Modifier.weight(1f))
                V4Telemetry("TTFT", if (vm.ttft > 0) "${vm.ttft.toInt()} ms" else "—", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                V4Telemetry("THROUGHPUT", if (vm.lastTps > 0) String.format(Locale.getDefault(), "%.1f tok/s", vm.lastTps) else "—", Modifier.weight(1f))
                V4Telemetry("TOKENS", if (vm.lastTokens > 0) vm.lastTokens.toString() else "—", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                V4Telemetry(
                    "CONTEXT",
                    if (vm.capacity > 0) "${vm.used} / ${vm.capacity}" else "—",
                    Modifier.weight(1f),
                    tone = if (vm.used > 0 && vm.capacity > 0 && vm.used.toFloat() / vm.capacity > 0.75f) V4Tone.WARNING else V4Tone.NEUTRAL,
                )
                V4Telemetry("GPU LAYERS", vm.modelInfo?.gpuLayers?.toString() ?: "—", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                V4Telemetry("KV CACHE", if (vm.kvCacheBytes > 0) "%.1f MB".format(vm.kvCacheBytes / 1_000_000.0) else "—", Modifier.weight(1f))
                V4Telemetry("PREFILL", if (vm.prefill > 0) "${vm.prefill.toInt()} ms" else "—", Modifier.weight(1f))
            }
        }
        V4Divider()
        Text(
            "OVERLAY DETAIL",
            style = V4Type.control.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (option in listOf("Off", "Minimal", "Detailed")) {
                V4Chip(
                    option,
                    selected = settings.captionMode.equals(option, true),
                    onClick = { settings.captionMode = option },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    V4SettingGroup("Inspect & global settings") {
        V4SettingRow(
            "Model hub",
            "Load, link and remove GGUF files",
            onClick = onOpenModelHub,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Prompt inspector",
            "System, lore and token budget strata",
            onClick = onOpenInspector,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Diagnostics",
            "Redacted trace, export and clear",
            onClick = onOpenDiagnostics,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Global engine & app settings",
            "All engine, storage, backup and privacy pages",
            onClick = onOpenEngineSettings,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
    }
}

/** A125/A130: the rule and stamp appear for a real write, then leave. */
@Composable
private fun SamplingResetFlash(trigger: Int) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        visible = true
        delay(1400.milliseconds)
        visible = false
    }
    val enter by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (motion.reduced) snap() else tween(motion.duration(160), easing = V4Ease.Struct),
        label = "v4-sampler-reset",
    )
    if (enter > 0.01f) {
        Column(Modifier.fillMaxWidth().padding(top = 6.dp).graphicsLayer { alpha = enter }) {
            Box(Modifier.fillMaxWidth(enter).height(2.dp).background(palette.primary))
            Text(
                "DEFAULTS RESTORED",
                style = V4Type.control.copy(fontSize = 9.sp),
                color = palette.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ContextTab(vm: ChatViewModel, settings: com.littlebit.chat.data.SettingsStore) {
    val palette = LocalV4Palette.current
    var contextDraft by remember(settings.contextSize) { mutableIntStateOf(settings.contextSize) }
    var threadsDraft by remember(settings.threads) { mutableIntStateOf(settings.threads) }
    var batchDraft by remember(settings.batch) { mutableIntStateOf(settings.batch) }

    V4SettingGroup(
        title = "Loaded context & hardware",
        subtitle = if (vm.isLoaded) "A model is loaded. Context and thread changes apply on the next load." else "No model loaded. Applied on next load.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (size in listOf(2048, 4096, 8192, 16384, 32768)) {
                V4Chip(
                    "$size",
                    selected = contextDraft == size,
                    onClick = {
                        contextDraft = size
                        settings.contextSize = size
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !vm.isLoaded,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        V4SliderRow(
            label = "Threads",
            value = threadsDraft.toFloat(),
            display = threadsDraft.toString(),
            onValueChange = {
                threadsDraft = it.toInt().coerceIn(2, 8)
                settings.threads = threadsDraft
            },
            valueRange = 2f..8f,
            detail = "CPU worker threads for prompt evaluation",
            enabled = !vm.isLoaded,
        )
        V4Divider()
        Text("Prefill batch", style = V4Type.bodyMd, color = palette.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (batch in listOf(128, 256, 512, 1024)) {
                V4Chip(
                    "$batch",
                    selected = batchDraft == batch,
                    onClick = {
                        batchDraft = batch
                        settings.batch = batch
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !vm.isLoaded,
                )
            }
        }
        V4Divider()
        V4SettingRow(
            "Flash attention",
            "Kernel-level attention optimisation",
            control = { V4Toggle(checked = settings.flash, onCheckedChange = { settings.flash = it }, enabled = !vm.isLoaded) },
        )
    }

    V4SettingGroup("Conversation memory") {
        V4SettingRow(
            "Auto-compaction",
            "Summarise older turns when the window fills",
            control = { V4Toggle(checked = settings.autoSummarize, onCheckedChange = { settings.autoSummarize = it }) },
        )
        V4Divider()
        V4SettingRow(
            "Keep KV cache on disk",
            "Restores saved caches and enables explicit SAVE; uses storage per session",
            control = { V4Toggle(checked = settings.saveKvCache, onCheckedChange = { settings.saveKvCache = it }) },
        )
        V4Divider()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
            Column(Modifier.weight(1f)) {
                Text("KV cache on disk", style = V4Type.bodyMd, color = palette.onSurface)
                Text(
                    when {
                        vm.kvSaving -> "Writing…"
                        vm.kvSaveStatus != null -> vm.kvSaveStatus.orEmpty()
                        vm.kvCacheBytes > 0 -> "%.1f MB".format(vm.kvCacheBytes / 1_000_000.0)
                        else -> "No saved cache for this session"
                    },
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            V4Chip("SAVE", selected = false, onClick = { vm.saveKvCacheNow() }, enabled = !vm.kvSaving)
            V4Chip("CLEAR", selected = false, onClick = { vm.clearKvCache() }, enabled = !vm.kvSaving)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            V4Button(
                "COMPACT NOW",
                onClick = { vm.summarizeChat(force = true) },
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
                enabled = vm.isLoaded && !vm.busy,
            )
            V4Button(
                "LOAD EARLIER",
                onClick = { vm.loadEarlierMessages() },
                variant = V4ButtonVariant.GHOST,
                compact = true,
                enabled = vm.hasOlderMessages,
            )
        }
    }
}

@Composable
private fun VoiceTab(vm: ChatViewModel, partialTranscript: String) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Dictation") {
        V4SettingRow(
            "Voice input",
            if (vm.dictating) "Listening on-device" else "Offline speech recognition",
            control = {
                V4Toggle(
                    checked = vm.dictating,
                    onCheckedChange = { enabled -> if (enabled) vm.startDictation() else vm.stopDictation() },
                )
            },
        )
        if (vm.dictating) {
            V4Divider()
            Text(
                if (partialTranscript.isBlank()) "LISTENING… THE TRANSCRIPT APPEARS IN THE COMPOSER" else partialTranscript,
                style = V4Type.monoSm,
                color = palette.onSurface,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            val microphoneRms by vm.asr.rms.collectAsState()
            V4RmsMeter(rms = microphoneRms)
        }
        vm.dictationNotice?.let { notice ->
            V4Divider()
            Text(notice, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.padding(vertical = 6.dp))
        }
    }

    V4SettingGroup("Reading aloud") {
        V4SettingRow(
            "Speech output",
            "On-device voice, started from a reply's menu; never a network service",
            control = {
                V4Button(
                    "STOP",
                    onClick = { vm.stopSpeaking() },
                    variant = V4ButtonVariant.GHOST,
                    compact = true,
                )
            },
        )
    }
}
