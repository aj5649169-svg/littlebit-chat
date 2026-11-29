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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.prompt.AssembledPrompt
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

            item(key = "inspector-footer") { Spacer(Modifier.height(20.dp)) }
        }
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
