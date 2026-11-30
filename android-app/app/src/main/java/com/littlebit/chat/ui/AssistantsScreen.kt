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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.CharacterJson
import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.Assistants
import com.littlebit.chat.data.ContextNote
import com.littlebit.chat.engine.ChatTemplate
import com.littlebit.chat.engine.SamplerPresets
import java.util.UUID

/**
 * Assistants, Character Cards V2 (.png/.json), and pinned context notes.
 * Supports linking Template, Sampler Preset, and Model URI directly on an
 * assistant so switching personas auto-applies the complete setup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantsScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenLorebooks: () -> Unit = {},
) {
    var editing by remember { mutableStateOf<Assistant?>(null) }
    var editingNote by remember { mutableStateOf<ContextNote?>(null) }
    var linking by remember { mutableStateOf<CharacterCard?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Assistants & Characters", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "assistants-title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Assistants", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Select an assistant to apply its persona, linked character card, template, sampler preset, or model.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(vm.assistants, key = { it.id }) { assistant ->
                AssistantCard(
                    assistant = assistant,
                    linkedCardName = vm.characters.firstOrNull { it.id == assistant.linkedCharacterId }?.label,
                    selected = assistant.id == vm.activeAssistantId,
                    canSelect = vm.canSelectAssistant(assistant),
                    canDelete = assistant.id != Assistants.GENERAL_ID,
                    onSelect = { vm.selectAssistant(assistant.id) },
                    onEdit = { editing = assistant },
                    onDelete = { vm.deleteAssistant(assistant.id) },
                )
            }
            item(key = "create-assistant") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TonalPillButton(
                        text = "New assistant",
                        icon = Icons.Default.Add,
                        primary = true,
                        onClick = { editing = Assistant(UUID.randomUUID().toString(), "", "") },
                        modifier = Modifier.weight(1f),
                    )
                    TonalPillButton(
                        text = "Lorebooks",
                        onClick = onOpenLorebooks,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item(key = "characters-title") {
                Spacer(Modifier.height(6.dp))
                Text("Character cards", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Import SillyTavern V1/V2 cards (.json or .png) and link them to an assistant.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "characters-import") {
                CharacterImportRow(vm)
            }
            if (vm.characters.isEmpty()) {
                item(key = "characters-empty") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Text(
                            "No character cards imported yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(vm.characters, key = { it.id }) { card ->
                    CharacterCardRow(
                        card = card,
                        linkedTo = vm.assistants.firstOrNull { it.linkedCharacterId == card.id }?.name,
                        onLink = { linking = card },
                        onDelete = { vm.deleteCharacter(card.id) },
                    )
                }
            }

            item(key = "notes-title") {
                Spacer(Modifier.height(6.dp))
                Text("Pinned context notes", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Global notes apply to every chat; per-chat notes only to the current conversation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(vm.notes, key = { it.id }) { note ->
                NoteCard(
                    note = note,
                    chatTitle = vm.currentSession?.title,
                    onToggle = { vm.toggleNote(note.id, it) },
                    onEdit = { editingNote = note },
                    onDelete = { vm.deleteNote(note.id) },
                )
            }
            item(key = "create-note") {
                TonalPillButton(
                    text = "Add pinned note",
                    icon = Icons.Default.Add,
                    onClick = {
                        editingNote = ContextNote(UUID.randomUUID().toString(), "", "", enabled = true, chatId = null)
                    },
                )
            }
            item(key = "footer") { Spacer(Modifier.height(20.dp)) }
        }
    }

    editing?.let { assistant ->
        AssistantEditor(
            assistant = assistant,
            vm = vm,
            onDismiss = { editing = null },
            onSave = { if (vm.saveAssistant(it)) editing = null },
        )
    }
    editingNote?.let { note ->
        NoteEditor(
            note = note,
            currentChatId = vm.currentSession?.id,
            canScopeToCurrentChat = vm.isCurrentSessionPersisted,
            onDismiss = { editingNote = null },
            onSave = { vm.saveNote(it); editingNote = null },
        )
    }
    linking?.let { card ->
        LinkCharacterDialog(card = card, vm = vm, onDismiss = { linking = null })
    }
}

@Composable
private fun CharacterImportRow(vm: ChatViewModel) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "card"
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            message = "Could not read that file."
            return@rememberLauncherForActivityResult
        }
        when (val result = vm.importCharacter(bytes, name)) {
            is CharacterJson.Result.Success -> message = "Imported ${result.card.name}"
            is CharacterJson.Result.Failure -> message = result.message
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TonalPillButton(
            text = "Import card (.json / .png)",
            icon = Icons.Default.Add,
            onClick = { picker.launch(arrayOf("image/png", "application/json", "text/plain", "*/*")) },
        )
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CharacterCardRow(
    card: CharacterCard,
    linkedTo: String?,
    onLink: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(card.id) { mutableStateOf(false) }
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (card.description.isNotBlank()) {
                        Text(
                            card.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Character actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Delete card") }, onClick = { menuOpen = false; onDelete() })
                    }
                }
            }
            if (card.tags.isNotEmpty()) {
                Text(
                    card.tags.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TonalPillButton(
                    text = if (linkedTo == null) "Link to assistant" else "Linked · $linkedTo",
                    primary = linkedTo != null,
                    onClick = onLink,
                )
            }
        }
    }
}

@Composable
private fun LinkCharacterDialog(
    card: CharacterCard,
    vm: ChatViewModel,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text("Link ${card.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Picking an assistant binds this card to that persona.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                vm.assistants.forEach { assistant ->
                    FilterChip(
                        selected = assistant.linkedCharacterId == card.id,
                        onClick = { vm.linkCharacter(assistant.id, card.id); onDismiss() },
                        label = { Text(assistant.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
        confirmButton = { TonalPillButton(text = "Done", primary = true, onClick = onDismiss) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantCard(
    assistant: Assistant,
    linkedCardName: String?,
    selected: Boolean,
    canSelect: Boolean,
    canDelete: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(assistant.id) { mutableStateOf(false) }
    Card(
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.padding(5.dp))
                Column(Modifier.weight(1f)) {
                    Text(assistant.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        assistant.systemPrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (selected) BadgeChip("Active", MaterialTheme.colorScheme.primary)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Assistant actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; onEdit() })
                        if (canDelete) {
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menuOpen = false; onDelete() })
                        }
                    }
                }
            }
            val badges = buildList {
                linkedCardName?.let { add("Card: $it") }
                assistant.templateId.takeIf { it.isNotBlank() }?.let { add("Template: $it") }
                assistant.samplerPresetId.takeIf { it.isNotBlank() }?.let { add("Sampler: $it") }
                assistant.modelUri.takeIf { it.isNotBlank() }?.let { uri ->
                    add("Model: ${modelTitle(uri.substringAfterLast('/'))}")
                }
            }
            if (badges.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    badges.forEach { badge -> BadgeChip(badge, MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TonalPillButton(text = "Edit", onClick = onEdit)
                TonalPillButton(
                    text = if (selected) "Selected" else "Use",
                    primary = !selected,
                    enabled = !selected && canSelect,
                    onClick = onSelect,
                )
            }
        }
    }
}

@Composable
private fun NoteCard(
    note: ContextNote,
    chatTitle: String?,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(note.id) { mutableStateOf(false) }
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Default.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.padding(5.dp))
            Column(Modifier.weight(1f)) {
                Text(note.title.ifBlank { "Untitled note" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    note.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (note.isGlobal) "Global" else "This chat" + (chatTitle?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(checked = note.enabled, onCheckedChange = onToggle)
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Note actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantEditor(
    assistant: Assistant,
    vm: ChatViewModel,
    onDismiss: () -> Unit,
    onSave: (Assistant) -> Unit,
) {
    var name by remember(assistant.id) { mutableStateOf(assistant.name) }
    var prompt by remember(assistant.id) { mutableStateOf(assistant.systemPrompt) }
    var customTemperature by remember(assistant.id) { mutableStateOf(assistant.temperature != null) }
    var temperature by remember(assistant.id) { mutableFloatStateOf(assistant.temperature?.toFloat() ?: 0.7f) }
    var customTokens by remember(assistant.id) { mutableStateOf(assistant.maxTokens != null) }
    var maxTokens by remember(assistant.id) { mutableFloatStateOf((assistant.maxTokens ?: 1024).toFloat()) }
    var think by remember(assistant.id) { mutableStateOf(assistant.preferThinkMode) }
    var templateId by remember(assistant.id) { mutableStateOf(assistant.templateId) }
    var samplerPresetId by remember(assistant.id) { mutableStateOf(assistant.samplerPresetId) }
    var modelUri by remember(assistant.id) { mutableStateOf(assistant.modelUri) }

    val availableModels = remember(vm.localModels, vm.linkedModels) {
        vm.localModels.map { it.absolutePath to modelTitle(it.name) } +
            vm.linkedModels.map { it.first to modelTitle(it.second) }
    }

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text(if (assistant.name.isBlank()) "New assistant" else "Edit assistant") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(prompt, { prompt = it }, label = { Text("System prompt") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("Reasoning mode", style = MaterialTheme.typography.labelLarge)
                // UI-01: a fixed three-chip row overflowed at 390 dp / large font.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(selected = think == null, onClick = { think = null }, label = { Text("Default", maxLines = 1, softWrap = false) })
                    FilterChip(selected = think == true, onClick = { think = true }, label = { Text("Think", maxLines = 1, softWrap = false) })
                    FilterChip(selected = think == false, onClick = { think = false }, label = { Text("Fast", maxLines = 1, softWrap = false) })
                }
                Text("Chat template", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = templateId.isBlank(), onClick = { templateId = "" }, label = { Text("Keep current", maxLines = 1, softWrap = false) })
                    ChatTemplate.entries.forEach { t ->
                        FilterChip(
                            selected = templateId == t.id,
                            onClick = { templateId = t.id },
                            label = { Text(t.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
                Text("Sampler preset", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = samplerPresetId.isBlank(), onClick = { samplerPresetId = "" }, label = { Text("Keep current", maxLines = 1, softWrap = false) })
                    SamplerPresets.entries.forEach { preset ->
                        FilterChip(
                            selected = samplerPresetId == preset.id,
                            onClick = { samplerPresetId = preset.id },
                            label = { Text(preset.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
                if (availableModels.isNotEmpty() || modelUri.isNotBlank()) {
                    Text("Preferred model", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = modelUri.isBlank(), onClick = { modelUri = "" }, label = { Text("Any", maxLines = 1, softWrap = false) })
                        availableModels.forEach { (uri, label) ->
                            FilterChip(
                                selected = modelUri == uri,
                                onClick = { modelUri = uri },
                                label = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Custom temperature", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = customTemperature, onCheckedChange = { customTemperature = it })
                }
                if (customTemperature) {
                    LittleBitSlider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0f..2f,
                        steps = 39,
                        display = "%.2f".format(temperature),
                        contentDescription = "Temperature",
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Limit output tokens", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = customTokens, onCheckedChange = { customTokens = it })
                }
                if (customTokens) {
                    LittleBitSlider(
                        value = maxTokens,
                        onValueChange = { maxTokens = it },
                        valueRange = 128f..4096f,
                        steps = 30,
                        display = maxTokens.toInt().toString(),
                        contentDescription = "Output token limit",
                    )
                }
            }
        },
        confirmButton = {
            TonalPillButton(
                text = "Save",
                primary = true,
                enabled = name.isNotBlank() && prompt.isNotBlank(),
                onClick = {
                    onSave(
                        assistant.copy(
                            name = name.trim().take(60),
                            systemPrompt = prompt.trim(),
                            temperature = if (customTemperature) temperature.toDouble() else null,
                            maxTokens = if (customTokens) maxTokens.toInt() else null,
                            preferThinkMode = think,
                            templateId = templateId,
                            samplerPresetId = samplerPresetId,
                            modelUri = modelUri,
                        ),
                    )
                },
            )
        },
        dismissButton = { TonalPillButton(text = "Cancel", onClick = onDismiss) },
    )
}

@Composable
private fun NoteEditor(
    note: ContextNote,
    currentChatId: String?,
    canScopeToCurrentChat: Boolean,
    onDismiss: () -> Unit,
    onSave: (ContextNote) -> Unit,
) {
    var title by remember(note.id) { mutableStateOf(note.title) }
    var text by remember(note.id) { mutableStateOf(note.text) }
    var global by remember(note.id) { mutableStateOf(note.chatId == null) }
    var enabled by remember(note.id) { mutableStateOf(note.enabled) }
    val allowCurrentChatOption = currentChatId != null && (canScopeToCurrentChat || note.chatId == currentChatId)

    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text(if (note.text.isBlank()) "New pinned note" else "Edit pinned note") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(text, { text = it }, label = { Text("Context") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = global, onClick = { global = true }, label = { Text("Global", maxLines = 1, softWrap = false) })
                    FilterChip(
                        selected = !global,
                        enabled = allowCurrentChatOption,
                        onClick = { global = false },
                        label = { Text("This chat", maxLines = 1, softWrap = false) },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
        },
        confirmButton = {
            TonalPillButton(
                text = "Save",
                primary = true,
                enabled = text.isNotBlank(),
                onClick = {
                    onSave(
                        note.copy(
                            title = title.trim().take(60),
                            text = text.trim(),
                            enabled = enabled,
                            chatId = if (global) null else currentChatId,
                        ),
                    )
                },
            )
        },
        dismissButton = { TonalPillButton(text = "Cancel", onClick = onDismiss) },
    )
}
