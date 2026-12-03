package com.littlebit.chat.ui.v4

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import com.littlebit.chat.engine.SamplerConfig
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.rememberV4Haptics
import kotlinx.coroutines.delay

/**
 * Dedicated chat controls.
 *
 * The main workspace keeps only the conversation, the composer and a single
 * entry point into this screen. Everything that shapes generation, context,
 * voice or the live session lives here, split into four tabs so no single view
 * becomes a wall of switches.
 *
 * Every control writes the same [com.littlebit.chat.data.SettingsStore] or
 * [ChatViewModel] field the engine already reads. Nothing here drives, delays or
 * imitates inference: the session tab reports values the engine measured, and
 * "applies on next model load" is stated where that is the truth.
 */
private enum class ControlsTab(val label: String) {
    GENERATION("GENERATION"),
    CONTEXT("CONTEXT"),
    VOICE("VOICE"),
    SESSION("SESSION"),
}

@Composable
fun V4ChatControlsScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val settings = vm.settings
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = ControlsTab.entries[tabIndex.coerceIn(0, ControlsTab.entries.lastIndex)]
    val partialTranscript by vm.asr.partial.collectAsState()

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Chat controls",
            subtitle = "generation · context · voice · session",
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when (tab) {
                ControlsTab.GENERATION -> GenerationTab(vm, settings)
                ControlsTab.CONTEXT -> ContextTab(vm, settings)
                ControlsTab.VOICE -> VoiceTab(vm, partialTranscript)
                ControlsTab.SESSION -> SessionTab(vm, settings, onOpenDiagnostics, onOpenInspector, onOpenModelHub)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun GenerationTab(vm: ChatViewModel, settings: com.littlebit.chat.data.SettingsStore) {
    val palette = LocalV4Palette.current
    V4SectionRule("Reply behaviour")
    V4SettingRow(
        "Fast mode",
        "Shorter replies and a tighter token budget",
        control = { V4Toggle(checked = vm.fastMode, onCheckedChange = { vm.updateFastMode(it) }) },
    )
    V4Divider()
    V4SettingRow(
        "Instant reply",
        "Skip the pre-token settling pause",
        control = { V4Toggle(checked = vm.instantReply, onCheckedChange = { vm.updateInstantReply(it) }) },
    )
    V4Divider()

    V4SectionRule("Sampling")
    V4SliderRow(
        label = "Temperature",
        value = settings.temperature.toFloat(),
        display = String.format("%.2f", settings.temperature),
        onValueChange = { settings.temperature = it.toDouble() },
        valueRange = 0f..2f,
        steps = 39,
        detail = "0 deterministic · 2 exploratory",
    )
    V4Divider()
    V4SliderRow(
        label = "Top-K",
        value = settings.topK.toFloat(),
        display = settings.topK.toString(),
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
    // A46: reasoning is the engine's thinking budget, not a UI flag. Off maps to
    // the exact "Off" value the sampler path reads; on restores the unlimited
    // budget (-1) the engine understands.
    V4SettingRow(
        "Reasoning mode",
        if (settings.thinkingBudget == "Off") {
            "Disabled · generation skips the thinking budget"
        } else {
            "Enabled · thinking budget ${settings.thinkingBudget.lowercase()}"
        },
        control = {
            V4Toggle(
                checked = settings.thinkingBudget != "Off",
                onCheckedChange = { settings.thinkingBudget = if (it) "Unlimited" else "Off" },
            )
        },
    )
    V4Divider()
    // A119: the secondary samplers live behind one unfold. Opening it is a real
    // layout change; the values stay the ones the engine reads.
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    V4Expander(
        title = "Advanced sampling",
        subtitle = "Min-P and DRY, secondary to the main sampler",
        expanded = advancedOpen,
        onToggle = { advancedOpen = !advancedOpen },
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
            label = "DRY multiplier",
            value = settings.dryMultiplier.toFloat(),
            display = String.format("%.2f", settings.dryMultiplier),
            onValueChange = { settings.dryMultiplier = it.toDouble() },
            valueRange = 0f..2f,
            steps = 19,
            detail = "Repetition suppression on long context",
        )
    }
    V4Divider()
    V4SliderRow(
        label = "Repeat penalty",
        value = settings.repeatPenalty.toFloat(),
        display = String.format("%.2f", settings.repeatPenalty),
        onValueChange = { settings.repeatPenalty = it.toDouble() },
        valueRange = 1f..2f,
        steps = 19,
    )
    V4Divider()
    // A117: a real stepper, 64 tokens per detent, one tick per step.
    val haptics = rememberV4Haptics()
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
    // A125/A130: the flash fires only after the defaults were written.
    var resetFlash by remember { mutableStateOf(0) }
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
    V4Divider()
    Spacer(Modifier.height(8.dp))
    Text(
        "Sampling changes apply to the next token batch. A reply already in flight keeps the settings it started with.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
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
        delay(1400)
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
    // `threads` and `contextSize` are plain SharedPreferences reads (they are
    // consumed by the loader, not by any Compose surface), so the local drafts
    // are what make this tab redraw when they change.
    var contextDraft by remember { mutableIntStateOf(settings.contextSize) }
    var threadsDraft by remember { mutableIntStateOf(settings.threads) }
    V4SectionRule("Loaded context")
    Text(
        if (vm.isLoaded) "A model is loaded. Context and thread changes apply on the next load." else "No model loaded. These values are used for the next load.",
        style = V4Type.bodySm,
        color = palette.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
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
    Spacer(Modifier.height(10.dp))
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
                selected = settings.batch == batch,
                onClick = { settings.batch = batch },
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
    V4Divider()

    V4SectionRule("Conversation memory")
    V4SettingRow(
        "Auto-compaction",
        "Summarise older turns when the window fills",
        control = { V4Toggle(checked = settings.autoSummarize, onCheckedChange = { settings.autoSummarize = it }) },
    )
    V4Divider()
    V4SettingRow(
        // Enabling this does not write after every turn: it restores saved caches
        // and enables the explicit SAVE action.
        "Keep KV cache on disk",
        "Restores saved caches and enables the explicit SAVE action; uses storage per session",
        control = { V4Toggle(checked = settings.saveKvCache, onCheckedChange = { settings.saveKvCache = it }) },
    )
    V4Divider()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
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
    V4Divider()
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    Spacer(Modifier.height(8.dp))
    Text(
        "Compaction and KV writes are owned by the view model; they are never triggered by a visual animation.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
}

@Composable
private fun VoiceTab(vm: ChatViewModel, partialTranscript: String) {
    val palette = LocalV4Palette.current
    V4SectionRule("Dictation")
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
    V4Divider()
    if (vm.dictating) {
        Text(
            if (partialTranscript.isBlank()) "LISTENING… THE TRANSCRIPT APPEARS IN THE COMPOSER" else partialTranscript,
            style = V4Type.monoSm,
            color = palette.onSurface,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        // A107: the platform recogniser publishes a real RMS; only a recogniser
        // that reports none falls back to the idle rule.
        val microphoneRms by vm.asr.rms.collectAsState()
        V4RmsMeter(rms = microphoneRms)
        Text(
            "The meter reports the platform recogniser's measured level, or its idle rule when none is available.",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
        )
        V4Divider()
    }
    vm.dictationNotice?.let { notice ->
        Text(notice, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.padding(vertical = 8.dp))
        V4Divider()
    }

    V4SectionRule("Reading aloud")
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
    V4Divider()
    Text(
        "Speech mirrors the generated text only after it exists; it never gates token generation.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun SessionTab(
    vm: ChatViewModel,
    settings: com.littlebit.chat.data.SettingsStore,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A31: the telemetry drawer unfolds from its top edge once when the session tab
    // opens; every value inside is read from the ViewModel, none is inferred.
    val unfold = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!motion.reduced) unfold.animateTo(1f, tween(motion.duration(240), easing = V4Ease.Arch))
    }
    V4SectionRule("Live session")
    Column(
        Modifier.graphicsLayer {
            scaleY = 0.55f + 0.45f * unfold.value
            transformOrigin = TransformOrigin(0.5f, 0f)
            alpha = unfold.value.coerceIn(0f, 1f)
        },
    ) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        V4Telemetry("BACKEND", if (vm.isLoaded) vm.activeBackendLabel else "—", Modifier.weight(1f))
        V4Telemetry("TTFT", if (vm.ttft > 0) "${vm.ttft.toInt()} ms" else "—", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        V4Telemetry("THROUGHPUT", if (vm.lastTps > 0) String.format("%.1f tok/s", vm.lastTps) else "—", Modifier.weight(1f))
        V4Telemetry("TOKENS", if (vm.lastTokens > 0) vm.lastTokens.toString() else "—", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        V4Telemetry(
            "CONTEXT",
            if (vm.capacity > 0) "${vm.used} / ${vm.capacity}" else "—",
            Modifier.weight(1f),
            tone = if (vm.used > 0 && vm.capacity > 0 && vm.used.toFloat() / vm.capacity > 0.75f) V4Tone.WARNING else V4Tone.NEUTRAL,
        )
        V4Telemetry("GPU LAYERS", vm.modelInfo?.gpuLayers?.toString() ?: "—", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        V4Telemetry("KV CACHE", if (vm.kvCacheBytes > 0) "%.1f MB".format(vm.kvCacheBytes / 1_000_000.0) else "—", Modifier.weight(1f))
        V4Telemetry("PREFILL", if (vm.prefill > 0) "${vm.prefill.toInt()} ms" else "—", Modifier.weight(1f))
    }
    }
    V4Divider()

    V4SectionRule("Overlay detail")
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
    Text(
        "Controls the performance overlay in corner telemetry only. It never changes engine behaviour.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    V4Divider()

    V4SectionRule("Inspect")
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
    Spacer(Modifier.height(8.dp))
    Text(
        "Measured values only. A dash means the engine has not reported the figure for this session.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
}
