package com.littlebit.chat.ui.v4

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.data.prompt.AssembledPrompt
import com.littlebit.chat.engine.SamplerPreset
import com.littlebit.chat.engine.SamplerPresets
import com.littlebit.chat.engine.ThinkBlocks
import com.littlebit.chat.engine.TokenEstimator
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type

/**
 * Prompt Inspector and Prompt Lab, rebuilt on v4.
 *
 * Assembly is still read from [ChatViewModel.assemblePrompt] under the same
 * remember keys and with the same empty-preview fallback, so the screen shows
 * the engine's actual prompt rather than a reimplementation. Sections are
 * hairline-separated strata with token counts; nothing is wrapped in a card.
 */
@Composable
fun V4InspectorScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    val clipboard = LocalClipboardManager.current
    var labTab by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf("") }
    val previewInput = vm.input.ifBlank { "(next user message)" }
    val prior = vm.currentMessages.toList()
    val assembled = remember(
        vm.settings.systemPrompt,
        vm.settings.persona,
        vm.settings.chatTemplate,
        vm.settings.activeLorebookId,
        vm.authorNote,
        vm.currentSession?.id,
        vm.currentSession?.summaryText,
        prior,
        previewInput,
        vm.fastMode,
        vm.isLoaded,
    ) {
        runCatching { vm.assemblePrompt(previewInput, prior) }
            .getOrElse { AssembledPrompt(system = "", turns = emptyList(), text = "", promptHash = "") }
    }
    val activeBook = vm.lorebooks.firstOrNull { it.id == vm.settings.activeLorebookId }?.takeIf { it.enabled }
    val matchedLore = remember(activeBook, prior, previewInput) {
        activeBook?.let { book -> vm.previewLoreMatches(book, prior, previewInput) }.orEmpty()
    }
    val systemTokens = remember(assembled.system) { TokenEstimator.estimate(assembled.system) }
    val turnTokens = remember(assembled.turns) { assembled.turns.sumOf { TokenEstimator.estimate(it.content) } }
    val totalTokens = systemTokens + turnTokens

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        V4ScreenHeader(
            title = "Prompt Inspector",
            subtitle = if (labTab) "lab · A/B samplers" else "assembly · strata · budget",
            onBack = onBack,
            actions = {
                if (copied.isNotEmpty()) {
                    Text(copied.uppercase(), style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary)
                }
            },
        )
        V4Segmented(
            options = listOf("INSPECTOR", "PROMPT LAB"),
            selectedIndex = if (labTab) 1 else 0,
            onSelect = { labTab = it == 1 },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 32.dp,
            ),
        ) {
            if (labTab) {
                item(key = "lab") { PromptLab(vm) }
            } else {
                item(key = "overview") {
                    V4SectionRule("Assembly")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${vm.settings.chatTemplate} · ${if (vm.fastMode) "Fast" else "Think"} · ${assembled.turns.size} turns",
                                style = V4Type.bodySm,
                                color = palette.onSurface,
                            )
                            Text(
                                "KV hash · ${assembled.promptHash.take(20)}…",
                                style = V4Type.monoSm.copy(fontSize = 9.sp),
                                color = palette.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        V4Badge("≈ $totalTokens TOK", tone = V4Tone.PRIMARY)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp)) {
                        V4Chip("COPY HASH", false, {
                            clipboard.setText(AnnotatedString(assembled.promptHash))
                            copied = "hash copied"
                        })
                        if (assembled.text.isNotBlank()) {
                            V4Chip("COPY PROMPT", false, {
                                clipboard.setText(AnnotatedString(assembled.text))
                                copied = "prompt copied"
                            })
                        }
                    }
                }

                if (!vm.isLoaded) {
                    item(key = "unloaded") {
                        InspectorStratum(
                            title = "Model not loaded",
                            tokens = 0,
                            body = "Load a GGUF model to preview the rendered prompt. The section breakdown below is still available.",
                        )
                    }
                }

                item(key = "system") {
                    InspectorStratum("System block", systemTokens, assembled.system.ifBlank { "(empty)" })
                }
                item(key = "lore") {
                    val loreBody = if (matchedLore.isEmpty()) {
                        "No lorebook entries matched."
                    } else {
                        matchedLore.joinToString("\n\n") { match ->
                            "[${match.entry.position.id}] ${match.entry.comment.ifBlank { match.entry.keys.joinToString(", ") }}\n${match.content}"
                        }
                    }
                    InspectorStratum(
                        "Matched lore (${matchedLore.size})",
                        matchedLore.sumOf { TokenEstimator.estimate(it.content) },
                        loreBody,
                    )
                }
                if (!vm.authorNote.isBlank || !vm.currentSession?.summaryText.isNullOrBlank()) {
                    item(key = "notes") {
                        val notes = buildString {
                            if (!vm.authorNote.isBlank) {
                                append("Author's Note (depth ${vm.authorNote.depth}):\n")
                                append(vm.authorNote.text)
                            }
                            val summary = vm.currentSession?.summaryText
                            if (!summary.isNullOrBlank()) {
                                if (isNotEmpty()) append("\n\n")
                                append("Rolling Summary (through ${vm.currentSession?.summarizedUntilOrdinal ?: 0} turns):\n")
                                append(summary)
                            }
                        }
                        InspectorStratum("Author's Note & Summary", TokenEstimator.estimate(notes), notes)
                    }
                }
                itemsIndexed(assembled.turns, key = { index, _ -> "turn-$index" }) { index, turn ->
                    InspectorStratum(
                        "Turn ${index + 1} · ${turn.role}",
                        TokenEstimator.estimate(turn.content),
                        turn.content,
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectorStratum(title: String, tokens: Int, body: String) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), style = V4Type.control.copy(fontSize = 10.sp), color = palette.onSurface, modifier = Modifier.weight(1f))
            Text("~$tokens tok", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Text(body, style = V4Type.bodySm, color = palette.onSurfaceVariant)
    }
    V4Divider()
}

/**
 * Prompt Lab: one test prompt, two sampler presets, sequential because only one
 * generate may own llama.cpp. Chat history is never touched; the run reports
 * the same measured TTFT and decode rate as before.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromptLab(vm: ChatViewModel) {
    val palette = LocalV4Palette.current
    var prompt by remember { mutableStateOf("Explain what a KV cache is in two sentences.") }
    var presetA by remember { mutableStateOf(SamplerPresets.entries.first()) }
    var presetB by remember { mutableStateOf(SamplerPresets.byId("precise") ?: SamplerPresets.entries.last()) }

    V4SectionRule("Prompt Lab")
    Text(
        "One test prompt against two sampler presets. Your chat history is not touched.",
        style = V4Type.bodySm,
        color = palette.onSurfaceVariant,
    )
    V4Field(
        value = prompt,
        onValueChange = { prompt = it },
        label = "Test prompt",
        semanticsLabel = "Test prompt",
        minHeight = 64.dp,
    )
    PresetChooser("Run A", presetA) { presetA = it }
    PresetChooser("Run B", presetB) { presetB = it }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        V4Button(
            when {
                vm.labStage == "Cancelling…" -> "CANCELLING…"
                vm.labRunning -> "RUNNING ${vm.labStage.ifBlank { "A" }}…"
                else -> "RUN A vs B"
            },
            { vm.runPromptLab(prompt, presetA, presetB) },
            variant = V4ButtonVariant.PRIMARY,
            compact = true,
            enabled = !vm.labRunning,
        )
        if (vm.labRunning) {
            V4Button("CANCEL", vm::cancelPromptLab, variant = V4ButtonVariant.ERROR, compact = true)
        }
    }
    if (vm.labRunning) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            V4ProcessingBars(active = true)
            Text(
                if (vm.labStage == "Cancelling…") {
                    "Cancelling — waiting for the native call to return…"
                } else {
                    "Running ${vm.labStage.ifBlank { "A" }}, then B…"
                },
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = palette.onSurfaceVariant,
            )
        }
    }
    vm.labError?.let { message ->
        Spacer(Modifier.height(8.dp))
        V4ErrorModule(title = "Prompt Lab", message = message, actions = {})
    }
    LabResult("A", vm.labRunA)
    LabResult("B", vm.labRunB)
    Spacer(Modifier.height(24.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetChooser(label: String, selected: SamplerPreset, onSelect: (SamplerPreset) -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.padding(top = 6.dp)) {
        Text(label.uppercase(), style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (preset in SamplerPresets.entries) {
                V4Chip(preset.label, preset.id == selected.id, { onSelect(preset) })
            }
        }
    }
}

@Composable
private fun LabResult(side: String, run: ChatViewModel.LabRun?) {
    if (run == null) return
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$side · ${run.label}",
                style = V4Type.titleSm,
                color = palette.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            V4Badge("${run.tokens} TOK", tone = V4Tone.PRIMARY)
        }
        Text(
            "TTFT %.0f ms · %.1f t/s".format(run.ttftMs, run.tokensPerSec),
            style = V4Type.monoSm.copy(fontSize = 9.sp, fontFamily = FontFamily.Monospace),
            color = palette.onSurfaceVariant,
        )
        run.error?.let { message ->
            Text(message, style = V4Type.bodySm, color = v4StatusInk(V4Tone.ERROR))
        }
        val split = ThinkBlocks.split(ThinkBlocks.normalizeChannels(run.output))
        split.think?.let { reasoning ->
            Text("REASONING", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
            Text(reasoning, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        }
        Text(
            split.answer.ifBlank { if (split.think == null) "(no output)" else "(no answer)" },
            style = V4Type.bodySm,
            color = palette.onSurface,
        )
    }
    V4Divider()
}
