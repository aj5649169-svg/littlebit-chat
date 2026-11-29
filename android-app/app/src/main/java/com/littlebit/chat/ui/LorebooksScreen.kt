package com.littlebit.chat.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.lore.LoreEntry
import com.littlebit.chat.data.lore.LorePosition
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.data.lore.LorebookJson
import com.littlebit.chat.data.prompt.PromptAssembler
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * World Info / Lorebooks & Author's Note screen.
 *
 * Manages SillyTavern-compatible lorebooks, per-entry keyword/depth/recursion
 * controls, live matched-entry preview against the open chat, and the Author's
 * Note depth injector.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LorebooksScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var editingBook by remember { mutableStateOf<Lorebook?>(null) }
    var editingEntryTarget by remember { mutableStateOf<Pair<Lorebook, LoreEntry>?>(null) }
    var noteText by remember(vm.authorNote.text) { mutableStateOf(vm.authorNote.text) }
    var noteDepth by remember(vm.authorNote.depth) { mutableIntStateOf(vm.authorNote.depth) }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    val activeId = vm.settings.activeLorebookId
    val activeBook = vm.lorebooks.firstOrNull { it.id == activeId }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "lorebook"
            val maxBytes = LorebookJson.MAX_DOC_CHARS.toInt()
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        readBoundedBytes(stream, maxBytes)
                    }
                }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                importFeedback = "Could not read that file."
                return@launch
            }
            val err = vm.importLorebookAsync(bytes, name)
            importFeedback = err ?: "Imported lorebook."
        }
    }

    val historySnapshot = vm.currentMessages.toList()
    val matchedEntries = remember(activeBook, historySnapshot, vm.input) {
        activeBook?.takeIf { it.enabled }?.let { book ->
            vm.previewLoreMatches(book, historySnapshot, vm.input)
        }.orEmpty()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Lorebooks & Author's Note", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
        Box(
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
            item(key = "authors-note") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Author's Note", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Injected $noteDepth turns above the latest message",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            BadgeChip(
                                text = "Depth $noteDepth",
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutlinedTextField(
                            value = noteText,
                            onValueChange = { noteText = it },
                            label = { Text("Editorial guidance or scene framing") },
                            minLines = 2,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        LittleBitSlider(
                            value = noteDepth.toFloat(),
                            onValueChange = { noteDepth = PromptAssembler.normalizeDepth(it.roundToInt()) },
                            valueRange = PromptAssembler.MIN_AUTHOR_NOTE_DEPTH.toFloat()..PromptAssembler.MAX_AUTHOR_NOTE_DEPTH.toFloat(),
                            steps = PromptAssembler.MAX_AUTHOR_NOTE_DEPTH - PromptAssembler.MIN_AUTHOR_NOTE_DEPTH - 1,
                            display = noteDepth.toString(),
                            contentDescription = "Author's Note depth",
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            if (noteText.isNotBlank() || vm.authorNote.text.isNotBlank()) {
                                TonalPillButton(
                                    text = "Clear",
                                    onClick = {
                                        noteText = ""
                                        vm.setAuthorNote("", noteDepth)
                                        scope.launch { snackbarHostState.showSnackbar("Author's Note cleared") }
                                    },
                                )
                            }
                            TonalPillButton(
                                text = "Apply note",
                                primary = true,
                                onClick = {
                                    vm.setAuthorNote(noteText, noteDepth)
                                    scope.launch { snackbarHostState.showSnackbar("Author's Note applied") }
                                },
                            )
                        }
                    }
                }
            }

            item(key = "lore-actions") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TonalPillButton(
                        text = "Import .json",
                        primary = true,
                        icon = Icons.Default.Add,
                        onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f),
                    )
                    TonalPillButton(
                        text = "New book",
                        onClick = {
                            val fresh = Lorebook(
                                id = UUID.randomUUID().toString(),
                                name = "New Lorebook",
                                entries = emptyList(),
                                enabled = true,
                                createdAt = System.currentTimeMillis(),
                            )
                            editingBook = fresh
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                importFeedback?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                vm.chatError?.let { err ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TonalPillButton(text = "Dismiss", onClick = vm::dismissChatError)
                        }
                    }
                }
            }

            if (activeBook != null) {
                item(key = "matched-preview") {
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
                                Text(
                                    "Matched entries preview",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                BadgeChip(
                                    text = "${matchedEntries.size} active",
                                    color = if (matchedEntries.isNotEmpty()) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (matchedEntries.isEmpty()) {
                                Text(
                                    "No entries match the recent turns of this conversation yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    matchedEntries.forEach { match ->
                                        val title = match.entry.comment.ifBlank {
                                            match.entry.keys.firstOrNull() ?: if (match.entry.constant) "Constant" else "Entry"
                                        }
                                        BadgeChip(
                                            text = "$title · ${match.entry.position.id}",
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (vm.lorebooks.isEmpty()) {
                item(key = "empty-lore") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Default.MenuBook,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text("No lorebooks yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Create a world info book or import a SillyTavern character_book JSON file to inject lore dynamically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(vm.lorebooks, key = { it.id }) { book ->
                    val isSelected = book.id == activeId
                    var menuOpen by remember(book.id) { mutableStateOf(false) }
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                        ),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        book.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${book.entryCount} entries · " + if (book.enabled) "Enabled" else "Muted",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    BadgeChip("Active", MaterialTheme.colorScheme.primary)
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "Lorebook actions")
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Rename book") },
                                            onClick = { menuOpen = false; editingBook = book },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (book.enabled) "Mute book" else "Enable book") },
                                            onClick = {
                                                menuOpen = false
                                                vm.saveLorebook(book.copy(enabled = !book.enabled))
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete book") },
                                            onClick = { menuOpen = false; vm.deleteLorebook(book.id) },
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TonalPillButton(
                                    text = if (isSelected) "Active in chat" else "Use in chat",
                                    primary = !isSelected,
                                    onClick = { vm.selectLorebook(if (isSelected) "" else book.id) },
                                )
                                TonalPillButton(
                                    text = "Add entry",
                                    icon = Icons.Default.Add,
                                    onClick = {
                                        editingEntryTarget = book to LoreEntry(
                                            id = UUID.randomUUID().toString(),
                                            keys = emptyList(),
                                            content = "",
                                        )
                                    },
                                )
                            }
                            if (book.entries.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    book.entries.forEach { entry ->
                                        LoreEntryCard(
                                            entry = entry,
                                            onToggle = { enabled ->
                                                val updated = book.entries.map {
                                                    if (it.id == entry.id) it.copy(enabled = enabled) else it
                                                }
                                                vm.saveLorebook(book.copy(entries = updated))
                                            },
                                            onEdit = { editingEntryTarget = book to entry },
                                            onDelete = {
                                                val updated = book.entries.filterNot { it.id == entry.id }
                                                vm.saveLorebook(book.copy(entries = updated))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "lore-footer") { Spacer(Modifier.height(20.dp)) }
        }
        }
    }

    editingBook?.let { book ->
        var name by remember(book.id) { mutableStateOf(book.name) }
        var saveError by remember(book.id) { mutableStateOf<String?>(null) }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onDismissRequest = { editingBook = null },
            title = { Text(if (vm.lorebooks.any { it.id == book.id }) "Rename lorebook" else "New lorebook") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; saveError = null },
                        label = { Text("Book name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    saveError?.let { error ->
                        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TonalPillButton(
                    text = "Save",
                    primary = true,
                    enabled = name.isNotBlank(),
                    onClick = {
                        val saved = book.copy(name = name.trim().take(80))
                        if (vm.saveLorebook(saved)) {
                            if (activeId.isBlank()) vm.selectLorebook(saved.id)
                            editingBook = null
                        } else {
                            saveError = vm.chatError ?: "Could not save that lorebook."
                        }
                    },
                )
            },
            dismissButton = {
                TonalPillButton(text = "Cancel", onClick = { editingBook = null })
            },
        )
    }

    editingEntryTarget?.let { (book, entry) ->
        var entryError by remember(book.id, entry.id) { mutableStateOf<String?>(null) }
        LoreEntryEditorDialog(
            entry = entry,
            errorMessage = entryError,
            onDismiss = { editingEntryTarget = null },
            onSave = { updated ->
                val list = book.entries.toMutableList()
                val idx = list.indexOfFirst { it.id == updated.id }
                if (idx >= 0) list[idx] = updated else list.add(updated)
                if (vm.saveLorebook(book.copy(entries = list))) {
                    editingEntryTarget = null
                } else {
                    entryError = vm.chatError ?: "Could not save that lorebook entry."
                }
            },
        )
    }
}

private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray {
    val limit = maxBytes + 1
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < limit) {
        val toRead = minOf(buf.size, limit - out.size())
        val n = stream.read(buf, 0, toRead)
        if (n <= 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

@Composable
private fun LoreEntryCard(
    entry: LoreEntry,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(entry.id) { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    entry.comment.ifBlank { entry.keys.joinToString(", ").ifBlank { "Constant entry" } },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(entry.position.id)
                        if (entry.constant) append(" · constant")
                        if (entry.selective) append(" · selective")
                        if (entry.position == LorePosition.AT_DEPTH) append(" · depth ${entry.depth}")
                        append(" · order ${entry.insertionOrder}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = entry.enabled, onCheckedChange = onToggle)
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Entry actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit entry") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete entry") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun LoreEntryEditorDialog(
    entry: LoreEntry,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onSave: (LoreEntry) -> Unit,
) {
    var comment by remember(entry.id) { mutableStateOf(entry.comment) }
    var keysText by remember(entry.id) { mutableStateOf(entry.keys.joinToString(", ")) }
    var secondaryText by remember(entry.id) { mutableStateOf(entry.secondaryKeys.joinToString(", ")) }
    var content by remember(entry.id) { mutableStateOf(entry.content) }
    var constant by remember(entry.id) { mutableStateOf(entry.constant) }
    var selective by remember(entry.id) { mutableStateOf(entry.selective) }
    var caseSensitive by remember(entry.id) { mutableStateOf(entry.caseSensitive) }
    var position by remember(entry.id) { mutableStateOf(entry.position) }
    var depthText by remember(entry.id) { mutableStateOf(entry.depth.toString()) }
    var orderText by remember(entry.id) { mutableStateOf(entry.insertionOrder.toString()) }

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text(if (entry.content.isBlank()) "New lore entry" else "Edit lore entry") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(comment, { comment = it }, label = { Text("Title / memo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(keysText, { keysText = it }, label = { Text("Keywords (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(secondaryText, { secondaryText = it }, label = { Text("Secondary keys (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(content, { content = it }, label = { Text("Lore content") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("Injection position", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LorePosition.entries.forEach { pos ->
                        FilterChip(
                            selected = position == pos,
                            onClick = { position = pos },
                            label = {
                                Text(
                                    when (pos) {
                                        LorePosition.BEFORE_CHAR -> "Before"
                                        LorePosition.AFTER_CHAR -> "After"
                                        LorePosition.AT_DEPTH -> "Depth"
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = orderText,
                        onValueChange = { orderText = it },
                        label = { Text("Order") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (position == LorePosition.AT_DEPTH) {
                        OutlinedTextField(
                            value = depthText,
                            onValueChange = { depthText = it },
                            label = { Text("Depth") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Constant (always active)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = constant, onCheckedChange = { constant = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Selective (require secondary keys)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = selective, onCheckedChange = { selective = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Case-sensitive match", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = caseSensitive, onCheckedChange = { caseSensitive = it })
                }
                errorMessage?.let { error ->
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TonalPillButton(
                text = "Save",
                primary = true,
                enabled = content.isNotBlank(),
                onClick = {
                    val keys = keysText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val sec = secondaryText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        entry.copy(
                            comment = comment.trim(),
                            keys = keys,
                            secondaryKeys = sec,
                            content = content.trim(),
                            constant = constant,
                            selective = selective,
                            caseSensitive = caseSensitive,
                            position = position,
                            depth = PromptAssembler.normalizeDepth(depthText.toIntOrNull() ?: entry.depth),
                            insertionOrder = orderText.toIntOrNull() ?: entry.insertionOrder,
                        ),
                    )
                },
            )
        },
        dismissButton = { TonalPillButton(text = "Cancel", onClick = onDismiss) },
    )
}
