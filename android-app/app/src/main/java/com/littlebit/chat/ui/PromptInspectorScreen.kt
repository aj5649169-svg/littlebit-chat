package com.littlebit.chat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.prompt.AssembledPrompt
import com.littlebit.chat.engine.SamplerPreset
import com.littlebit.chat.engine.SamplerPresets
import com.littlebit.chat.engine.TokenEstimator
import kotlinx.coroutines.launch

/**
 * Read-only Prompt Inspector driven directly by [ChatViewModel.assemblePrompt].
 * Shows the exact system block, matched lore, Author's Note, summary, turn
 * breakdown, per-section token estimates, and KV cache hash.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptInspectorScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val buzz = hapticAction()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var labTab by remember { mutableStateOf(false) }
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
        // Reachable from the drawer with no model loaded and with no messages.
        // Assembly reads the engine's chat template, so a failure renders an
        // empty preview instead of crashing the screen (and the process).
        runCatching { vm.assemblePrompt(previewInput, prior) }
            .getOrElse { AssembledPrompt(system = "", turns = emptyList(), text = "", promptHash = "") }
    }
    val activeBook = vm.lorebooks.firstOrNull { it.id == vm.settings.activeLorebookId }?.takeIf { it.enabled }
    val matchedLore = remember(activeBook, prior, previewInput) {
        activeBook?.let { book -> vm.previewLoreMatches(book, prior, previewInput) }.orEmpty()
    }
    val systemTokens = remember(assembled.system) { TokenEstimator.estimate(assembled.system) }
    val turnTokens = remember(assembled.turns) {
        assembled.turns.sumOf { TokenEstimator.estimate(it.content) }
    }
    val totalTokens = systemTokens + turnTokens

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Prompt Inspector", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            item(key = "inspector-tabs") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TonalPillButton(
                        text = "Inspector",
                        primary = !labTab,
                        onClick = { labTab = false },
                    )
                    TonalPillButton(
                        text = "Prompt Lab",
                        primary = labTab,
                        onClick = { labTab = true },
                    )
                }
            }
            if (labTab) {
                item(key = "prompt-lab") { PromptLabPanel(vm) }
            } else {
            item(key = "inspector-overview") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Assembly overview", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            BadgeChip("~$totalTokens tok", MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            "Template: ${vm.settings.chatTemplate} · ${if (vm.fastMode) "Fast" else "Think"} · ${assembled.turns.size} turns",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "KV hash: ${assembled.promptHash.take(20)}…",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TonalPillButton(
                                text = "Copy hash",
                                icon = Icons.Default.ContentCopy,
                                onClick = {
                                    buzz()
                                    clipboard.setText(AnnotatedString(assembled.promptHash))
                                    scope.launch { snackbarHostState.showSnackbar("Copied prompt hash") }
                                },
                            )
                            if (assembled.text.isNotBlank()) {
                                TonalPillButton(
                                    text = "Copy prompt",
                                    primary = true,
                                    onClick = {
                                        buzz()
                                        clipboard.setText(AnnotatedString(assembled.text))
                                        scope.launch { snackbarHostState.showSnackbar("Copied assembled prompt") }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (!vm.isLoaded) {
                item(key = "inspector-unloaded") {
                    InspectorSection(
                        title = "Model not loaded",
                        tokens = 0,
                        body = "Load a GGUF model to preview the rendered prompt. " +
                            "The section breakdown below is still available.",
                    )
                }
            }

            item(key = "inspector-system") {
                InspectorSection(
                    title = "System block",
                    tokens = systemTokens,
                    body = assembled.system.ifBlank { "(empty)" },
                )
            }

            item(key = "inspector-lore") {
                val loreSummary = if (matchedLore.isEmpty()) {
                    "No lorebook entries matched."
                } else {
                    matchedLore.joinToString("\n\n") { match ->
                        "[${match.entry.position.id}] ${match.entry.comment.ifBlank { match.entry.keys.joinToString(", ") }}\n${match.content}"
                    }
                }
                val loreTok = matchedLore.sumOf { TokenEstimator.estimate(it.content) }
                InspectorSection(
                    title = "Matched lore (${matchedLore.size})",
                    tokens = loreTok,
                    body = loreSummary,
                )
            }

            if (!vm.authorNote.isBlank || !vm.currentSession?.summaryText.isNullOrBlank()) {
                item(key = "inspector-notes") {
                    val notesBody = buildString {
                        if (!vm.authorNote.isBlank) {
                            append("Author's Note (depth ${vm.authorNote.depth}):\n")
                            append(vm.authorNote.text)
                        }
                        val sum = vm.currentSession?.summaryText
                        if (!sum.isNullOrBlank()) {
                            if (isNotEmpty()) append("\n\n")
                            append("Rolling Summary (through ${vm.currentSession?.summarizedUntilOrdinal ?: 0} turns):\n")
                            append(sum)
                        }
                    }
                    InspectorSection(
                        title = "Author's Note & Summary",
                        tokens = TokenEstimator.estimate(notesBody),
                        body = notesBody,
                    )
                }
            }

            itemsIndexed(assembled.turns, key = { idx, _ -> "turn-$idx" }) { index, turn ->
                InspectorSection(
                    title = "Turn ${index + 1} · ${turn.role}",
                    tokens = TokenEstimator.estimate(turn.content),
                    body = turn.content,
                )
            }

            }
            item(key = "inspector-footer") { Spacer(Modifier.height(20.dp)) }
        }
        }
    }
}

/**
 * FEAT-03 Prompt Lab: one test prompt, two sampler presets, compared on TTFT,
 * decode speed and token count. The run is sequential because only one
 * `generate` may own llama.cpp at a time, and the active chat is never touched.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromptLabPanel(vm: ChatViewModel) {
    var prompt by remember { mutableStateOf("Explain what a KV cache is in two sentences.") }
    var presetA by remember { mutableStateOf(SamplerPresets.entries.first()) }
    var presetB by remember {
        mutableStateOf(SamplerPresets.byId("precise") ?: SamplerPresets.entries.last())
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Prompt Lab", style = MaterialTheme.typography.titleMedium)
            Text(
                "Run one test prompt against two sampler presets. Your chat history is not touched.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Test prompt") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            LabPresetRow("Run A", presetA) { presetA = it }
            LabPresetRow("Run B", presetB) { presetB = it }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TonalPillButton(
                    text = when {
                        vm.labStage == "Cancelling…" -> "Cancelling…"
                        vm.labRunning -> "Running ${vm.labStage.ifBlank { "A" }}…"
                        else -> "Run A vs B"
                    },
                    primary = true,
                    enabled = !vm.labRunning,
                    onClick = { vm.runPromptLab(prompt, presetA, presetB) },
                )
                if (vm.labRunning) {
                    TonalPillButton(
                        text = "Cancel",
                        destructive = true,
                        onClick = vm::cancelPromptLab,
                    )
                }
            }
            // REG-04: refusals and failures belong to the lab, not to the chat
            // banner, and name the owner that is actually in the way.
            vm.labError?.let { error ->
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (vm.labRunning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        if (vm.labStage == "Cancelling…") {
                            "Cancelling — waiting for the native call to return…"
                        } else {
                            "Running ${vm.labStage.ifBlank { "A" }}, then B…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LabResultCard("A", vm.labRunA)
            LabResultCard("B", vm.labRunB)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabPresetRow(label: String, selected: SamplerPreset, onSelect: (SamplerPreset) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SamplerPresets.entries.forEach { preset ->
                FilterChip(
                    selected = preset.id == selected.id,
                    onClick = { onSelect(preset) },
                    label = {
                        Text(
                            preset.label,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun LabResultCard(side: String, run: ChatViewModel.LabRun?) {
    if (run == null) return
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$side · ${run.label}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BadgeChip("%d tok".format(run.tokens), MaterialTheme.colorScheme.primary)
            }
            Text(
                "TTFT %.0f ms · %.1f t/s".format(run.ttftMs, run.tokensPerSec),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            run.error?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            // REG-07-04: the lab stores raw engine output. Render its reasoning
            // block through the same parser the chat uses, so structural tags
            // never appear as answer text.
            val split = com.littlebit.chat.engine.ThinkBlocks.split(
                com.littlebit.chat.engine.ThinkBlocks.normalizeChannels(run.output),
            )
            split.think?.let { reasoning ->
                Text(
                    "Reasoning",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    reasoning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                split.answer.ifBlank { if (split.think == null) "(no output)" else "(no answer)" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun InspectorSection(title: String, tokens: Int, body: String) {
    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                BadgeChip("~$tokens tok", MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
