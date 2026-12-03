package com.littlebit.chat.ui.v4

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.CharacterJson
import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.Assistants
import com.littlebit.chat.data.ContextNote
import com.littlebit.chat.engine.ChatTemplate
import com.littlebit.chat.engine.SamplerPresets
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.modelTitle
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import java.util.UUID

/**
 * Assistants, Character Cards and pinned context notes on v4.
 *
 * The same view-model owners and import parsers as the v3 screen; the list is a
 * document of hairline rows, selection is a 2dp primary rule, and the editors
 * are inset sheets rather than boxed dialogs. No capability was dropped:
 * assistant template/sampler/model bindings, card import and linking, and
 * global/per-chat note scoping are all still here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun V4AssistantsScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenLorebooks: () -> Unit = {},
) {
    val palette = LocalV4Palette.current
    var editing by remember { mutableStateOf<Assistant?>(null) }
    var editingNote by remember { mutableStateOf<ContextNote?>(null) }
    var linking by remember { mutableStateOf<CharacterCard?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        V4ScreenHeader(
            title = "Characters",
            subtitle = "assistants · cards · pinned notes",
            onBack = onBack,
            actions = {
                V4IconButton(LbIcons.Lorebook, "Open lorebooks", onOpenLorebooks)
                V4IconButton(
                    LbIcons.Attach,
                    "New assistant",
                    onClick = { editing = Assistant(UUID.randomUUID().toString(), "", "") },
                )
            },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 32.dp,
            ),
        ) {
            item(key = "assistants-head") {
                V4SectionRule("Assistants")
                Text(
                    "Select an assistant to apply its persona, linked card, template, sampler preset or model.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
            }
            items(vm.assistants, key = { it.id }) { assistant ->
                AssistantRow(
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
            item(key = "assistants-actions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Button(
                        "NEW ASSISTANT",
                        { editing = Assistant(UUID.randomUUID().toString(), "", "") },
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                    )
                    V4Button("LOREBOOKS", onOpenLorebooks, variant = V4ButtonVariant.OUTLINE, compact = true)
                }
            }

            item(key = "cards-head") {
                V4SectionRule("Character cards")
                Text(
                    "Import SillyTavern V1/V2 cards (.json or .png) and bind a card to an assistant.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
                CardImportRow(vm)
            }
            if (vm.characters.isEmpty()) {
                item(key = "cards-empty") {
                    Text(
                        "No character cards imported yet.",
                        style = V4Type.bodySm,
                        color = palette.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
            } else {
                // Namespaced keys: a card whose stored id is "cards-head" must not
                // collide with the static section header in the same list.
                items(vm.characters, key = { "card-${it.id}" }) { card ->
                    CharacterRow(
                        card = card,
                        linkedTo = vm.assistants.firstOrNull { it.linkedCharacterId == card.id }?.name,
                        onLink = { linking = card },
                        onDelete = { vm.deleteCharacter(card.id) },
                    )
                }
            }

            item(key = "notes-head") {
                V4SectionRule("Pinned notes")
                Text(
                    "Global notes apply to every chat; per-chat notes only to the current conversation.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
            }
            items(vm.notes, key = { it.id }) { note ->
                NoteRow(
                    note = note,
                    chatTitle = vm.currentSession?.title,
                    onToggle = { vm.toggleNote(note.id, it) },
                    onEdit = { editingNote = note },
                    onDelete = { vm.deleteNote(note.id) },
                )
            }
            item(key = "notes-action") {
                V4Button(
                    "ADD PINNED NOTE",
                    { editingNote = ContextNote(UUID.randomUUID().toString(), "", "", enabled = true, chatId = null) },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    editing?.let { assistant ->
        AssistantEditor(assistant, vm, onDismiss = { editing = null }) {
            if (vm.saveAssistant(it)) editing = null
        }
    }
    editingNote?.let { note ->
        NoteEditor(
            note = note,
            currentChatId = vm.currentSession?.id,
            canScopeToCurrentChat = vm.isCurrentSessionPersisted,
            onDismiss = { editingNote = null },
            onSave = {
                vm.saveNote(it)
                editingNote = null
            },
        )
    }
    linking?.let { card ->
        LinkCardDialog(card, vm) { linking = null }
    }
}

@Composable
private fun CardImportRow(vm: ChatViewModel) {
    val context = LocalContext.current
    val palette = LocalV4Palette.current
    var message by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "card"
        val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            message = "Could not read that file."
            return@rememberLauncherForActivityResult
        }
        message = when (val result = vm.importCharacter(bytes, name)) {
            is CharacterJson.Result.Success -> "Imported ${result.card.name}"
            is CharacterJson.Result.Failure -> result.message
        }
    }
    Column(Modifier.padding(top = 4.dp)) {
        V4Button(
            "IMPORT CARD (.JSON / .PNG)",
            { picker.launch(arrayOf("image/png", "application/json", "text/plain", "*/*")) },
            variant = V4ButtonVariant.OUTLINE,
            compact = true,
        )
        message?.let {
            Text(it, style = V4Type.bodySm, color = palette.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantRow(
    assistant: Assistant,
    linkedCardName: String?,
    selected: Boolean,
    canSelect: Boolean,
    canDelete: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A29: selecting a character stamps the focus rule in from the centre.
    val ruleScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.18f,
        animationSpec = if (motion.reduced) tween(0) else spring(dampingRatio = 0.75f, stiffness = 480f),
        label = "character-focus-rule",
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .padding(end = 10.dp)
                .width(2.dp)
                .height(44.dp)
                .graphicsLayer { scaleY = ruleScale }
                .background(if (selected) palette.primary else androidx.compose.ui.graphics.Color.Transparent),
        )
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    assistant.name.ifBlank { "Untitled assistant" },
                    style = V4Type.titleSm,
                    color = palette.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) V4Badge("ACTIVE", tone = V4Tone.PRIMARY)
            }
            if (assistant.systemPrompt.isNotBlank()) {
                Text(
                    assistant.systemPrompt,
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val bindings = buildList {
                linkedCardName?.let { add("Card: $it") }
                assistant.templateId.takeIf { it.isNotBlank() }?.let { add("Template: $it") }
                assistant.samplerPresetId.takeIf { it.isNotBlank() }?.let { add("Sampler: $it") }
                assistant.modelUri.takeIf { it.isNotBlank() }?.let { add("Model: ${modelTitle(it.substringAfterLast('/'))}") }
            }
            if (bindings.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    // A binding is status, not a control: a chip announced an
                    // unchecked checkbox that did nothing when activated.
                    for (binding in bindings) V4Badge(binding, tone = V4Tone.NEUTRAL)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                V4Button(
                    if (selected) "SELECTED" else "USE",
                    onSelect,
                    variant = if (selected) V4ButtonVariant.OUTLINE else V4ButtonVariant.PRIMARY,
                    compact = true,
                    enabled = !selected && canSelect,
                )
                V4Button("EDIT", onEdit, variant = V4ButtonVariant.GHOST, compact = true)
                if (canDelete) {
                    V4Button("DELETE", onDelete, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
    }
    V4Divider()
}

@Composable
private fun CharacterRow(
    card: CharacterCard,
    linkedTo: String?,
    onLink: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(card.label, style = V4Type.titleSm, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (card.description.isNotBlank()) {
            Text(card.description, style = V4Type.bodySm, color = palette.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (card.tags.isNotEmpty()) {
            Text(
                card.tags.joinToString(" · "),
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = palette.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Button(
                if (linkedTo == null) "LINK TO ASSISTANT" else "LINKED · $linkedTo",
                onLink,
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
            )
            V4Button("DELETE", onDelete, variant = V4ButtonVariant.GHOST, compact = true)
        }
    }
    V4Divider()
}

@Composable
private fun NoteRow(
    note: ContextNote,
    chatTitle: String?,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                note.title.ifBlank { "Untitled note" },
                style = V4Type.titleSm,
                color = palette.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(note.text, style = V4Type.bodySm, color = palette.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (note.isGlobal) "Global" else "This chat" + (chatTitle?.let { " · $it" } ?: ""),
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = palette.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                V4Chip("EDIT", false, onEdit)
                V4Chip("DELETE", false, onDelete)
            }
        }
        V4Toggle(checked = note.enabled, onCheckedChange = onToggle)
    }
    V4Divider()
}

@Composable
private fun LinkCardDialog(card: CharacterCard, vm: ChatViewModel, onDismiss: () -> Unit) {
    val palette = LocalV4Palette.current
    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Text("LINK ${card.label}".uppercase(), style = V4Type.titleMd, color = palette.onSurface)
            Text(
                "Choosing an assistant binds this card to that persona.",
                style = V4Type.bodySm,
                color = palette.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (assistant in vm.assistants) {
                    V4Chip(
                        assistant.name,
                        assistant.linkedCharacterId == card.id,
                        onClick = {
                            vm.linkCharacter(assistant.id, card.id)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            V4Button("DONE", onDismiss, variant = V4ButtonVariant.PRIMARY, compact = true)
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
    val palette = LocalV4Palette.current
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

    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (assistant.name.isBlank()) "NEW ASSISTANT" else "EDIT ASSISTANT",
                    style = V4Type.titleMd,
                    color = palette.onSurface,
                )
                V4Field(name, { name = it }, label = "Name", singleLine = true)
                V4Field(prompt, { prompt = it }, label = "System prompt", minHeight = 84.dp)
                Text("REASONING MODE", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    V4Chip("DEFAULT", think == null, { think = null })
                    V4Chip("THINK", think == true, { think = true })
                    V4Chip("FAST", think == false, { think = false })
                }
                Text("CHAT TEMPLATE", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    V4Chip("KEEP CURRENT", templateId.isBlank(), { templateId = "" })
                    ChatTemplate.entries.forEach { template ->
                        V4Chip(template.label, templateId == template.id, { templateId = template.id })
                    }
                }
                Text("SAMPLER PRESET", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    V4Chip("KEEP CURRENT", samplerPresetId.isBlank(), { samplerPresetId = "" })
                    SamplerPresets.entries.forEach { preset ->
                        V4Chip(preset.label, samplerPresetId == preset.id, { samplerPresetId = preset.id })
                    }
                }
                if (availableModels.isNotEmpty() || modelUri.isNotBlank()) {
                    Text("PREFERRED MODEL", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        V4Chip("ANY", modelUri.isBlank(), { modelUri = "" })
                        availableModels.forEach { (uri, label) ->
                            V4Chip(label, modelUri == uri, { modelUri = uri })
                        }
                    }
                }
                V4SettingRow(
                    title = "Custom temperature",
                    control = { V4Toggle(customTemperature, { customTemperature = it }) },
                )
                if (customTemperature) {
                    V4SliderRow(
                        "Temperature",
                        temperature,
                        "%.2f".format(temperature),
                        { temperature = it },
                        valueRange = 0f..2f,
                        steps = 39,
                    )
                }
                V4SettingRow(
                    title = "Limit output tokens",
                    control = { V4Toggle(customTokens, { customTokens = it }) },
                )
                if (customTokens) {
                    V4SliderRow(
                        "Output tokens",
                        maxTokens,
                        maxTokens.toInt().toString(),
                        { maxTokens = it },
                        valueRange = 128f..4096f,
                        steps = 30,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
                    V4Button(
                        "SAVE",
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
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                        enabled = name.isNotBlank() && prompt.isNotBlank(),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteEditor(
    note: ContextNote,
    currentChatId: String?,
    canScopeToCurrentChat: Boolean,
    onDismiss: () -> Unit,
    onSave: (ContextNote) -> Unit,
) {
    val palette = LocalV4Palette.current
    var title by remember(note.id) { mutableStateOf(note.title) }
    var text by remember(note.id) { mutableStateOf(note.text) }
    var global by remember(note.id) { mutableStateOf(note.chatId == null) }
    var enabled by remember(note.id) { mutableStateOf(note.enabled) }
    val allowCurrentChatOption = currentChatId != null && (canScopeToCurrentChat || note.chatId == currentChatId)

    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (note.text.isBlank()) "NEW PINNED NOTE" else "EDIT PINNED NOTE",
                    style = V4Type.titleMd,
                    color = palette.onSurface,
                )
                V4Field(title, { title = it }, label = "Title", singleLine = true)
                V4Field(text, { text = it }, label = "Context", minHeight = 84.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    V4Chip("GLOBAL", global, { global = true })
                    V4Chip("THIS CHAT", !global, { if (allowCurrentChatOption) global = false }, enabled = allowCurrentChatOption)
                }
                V4SettingRow(
                    title = "Enabled",
                    control = { V4Toggle(enabled, { enabled = it }) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
                    V4Button(
                        "SAVE",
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
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                        enabled = text.isNotBlank(),
                    )
                }
            }
        }
    }
}
