package com.littlebit.chat.ui.v4

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import kotlinx.coroutines.delay

/**
 * The v4 main chat workspace.
 *
 * Presentation only: every model load, prompt evaluation, token batch, error,
 * cancellation and download is owned by [ChatViewModel]. The screen renders the
 * state it observes and forwards intents; the processing bars and sweeps run on
 * Compose's frame clock and are never gated on, or driven by, engine callbacks.
 *
 * Truthful states only: `CANCELLING` appears while a stop is acknowledged,
 * `STILL EVALUATING` is a notice rather than invented progress, measured tok/s
 * comes from the reply timing the engine reported, and a modal is never used
 * for a recoverable inference error.
 */
@Composable
fun V4ChatScreen(
    vm: ChatViewModel,
    onMenu: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onToggleTheme: (Offset) -> Unit,
) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by vm.uiState.collectAsState()
    val listState = rememberLazyListState()
    var telemetryOpen by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var busySince by remember { mutableLongStateOf(0L) }
    val partialTranscript by vm.asr.partial.collectAsState()

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attach(uri)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.attachImage(uri)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startDictation()
    }

    // Slow-processing notice timer: elapsed time only, never used as progress.
    LaunchedEffect(state.busy) {
        if (!state.busy) {
            busySince = 0L
            elapsedSeconds = 0
        } else {
            busySince = System.currentTimeMillis()
            elapsedSeconds = 0
            while (true) {
                delay(1000)
                elapsedSeconds = ((System.currentTimeMillis() - busySince) / 1000L).toInt()
            }
        }
    }

    LaunchedEffect(state.messages.size, state.stream.length, state.busy) {
        if (state.messages.isNotEmpty() || state.stream.isNotEmpty()) {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            if (total == 0 || last >= total - 2) {
                listState.animateScrollToItem((total - 1).coerceAtLeast(0))
            }
        }
    }

    Column(Modifier.fillMaxSize().background(palette.background)) {
        Column(Modifier.statusBarsPadding()) {
            V4ScreenHeader(
                title = "LittleBit",
                subtitle = buildString {
                    append(if (vm.cloudMode && !vm.isLoaded) "STANDARD · CLOUD" else "OFFLINE · LOCAL GGUF")
                    val model = state.modelName ?: vm.modelName
                    if (model != null) append(" · ").append(modelLabel(model))
                },
                onMenu = onMenu,
                actions = {
                    V4Chip(
                        text = if (vm.lastTps > 0) String.format("%.1f tok/s", vm.lastTps) else "TELEMETRY",
                        selected = telemetryOpen,
                        onClick = { telemetryOpen = !telemetryOpen },
                    )
                    V4IconButton(
                        LbIcons.Theme,
                        "Switch theme edition",
                        onClick = { onToggleTheme(Offset(0f, 0f)) },
                    )
                },
            )
            if (telemetryOpen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLowest)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    V4Telemetry("BACKEND", vm.activeBackendLabel, Modifier.weight(1f))
                    V4Telemetry(
                        "TTFT",
                        if (vm.ttft > 0) "${vm.ttft.toInt()} ms" else "—",
                        Modifier.weight(1f),
                    )
                    V4Telemetry(
                        "CONTEXT",
                        if (vm.capacity > 0) "${vm.used} / ${vm.capacity}" else "—",
                        Modifier.weight(1f),
                        tone = if (state.contextFraction > 0.75f) V4Tone.WARNING else V4Tone.NEUTRAL,
                    )
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))
            } else {
                Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))
            }
        }

        Box(Modifier.weight(1f)) {
            if (state.messages.isEmpty() && state.stream.isEmpty() && !state.busy) {
                EmptyConversation(
                    onPrompt = { prompt -> vm.onInputChange(prompt) },
                    onOpenModelHub = onOpenModelHub,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 12.dp,
                        bottom = 12.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (vm.hasOlderMessages) {
                        item(key = "older") {
                            V4Button(
                                "LOAD EARLIER",
                                onClick = { vm.loadEarlierMessages() },
                                variant = V4ButtonVariant.OUTLINE,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    itemsIndexed(
                        items = state.messages,
                        key = { _, message -> message.id },
                        contentType = { _, message -> message.role },
                    ) { index, message ->
                        if (message.isUserTurn()) {
                            UserTurn(
                                message = message,
                                index = index,
                                onCopy = { clipboard.setText(AnnotatedString(message.visibleContent)) },
                                onEdit = {
                                    editingIndex = index
                                    editDraft = message.visibleContent
                                },
                                onDelete = { vm.removeMessage(index) },
                            )
                        } else {
                            AssistantTurn(
                                message = message,
                                index = index,
                                isLast = index == state.messages.lastIndex,
                                thinkingSeconds = vm.lastThinkingSeconds,
                                onCopy = { clipboard.setText(AnnotatedString(message.visibleContent)) },
                                onRetry = { vm.regenerate(index) },
                                onContinue = { vm.continueReply(index) },
                                onDelete = { vm.removeMessage(index) },
                                onListen = { vm.speak(message.id, message.visibleContent) },
                                onStopListen = { vm.stopSpeaking() },
                                onVariant = { delta -> if (delta < 0) vm.prevVariant(index) else vm.nextVariant(index) },
                                onOpenInspector = onOpenInspector,
                            )
                        }
                    }
                    if (state.streaming || (state.busy && state.hasStream)) {
                        item(key = "live-stream") {
                            StreamingTurn(
                                text = state.stream,
                                cancelling = vm.isStopping,
                                elapsedSeconds = elapsedSeconds,
                                onStop = { vm.stopGeneration() },
                            )
                        }
                    }
                    if (state.busy && !state.hasStream) {
                        item(key = "processing") {
                            ProcessingTurn(
                                label = when {
                                    vm.isStopping -> "CANCELLING"
                                    state.isPrefilling -> "EVALUATING PROMPT"
                                    else -> "WAITING FOR FIRST TOKEN"
                                },
                                detail = state.promptProgress,
                                slow = elapsedSeconds >= 8 && !state.isPrefilling,
                                elapsedSeconds = elapsedSeconds,
                                onStop = { vm.stopGeneration() },
                            )
                        }
                    }
                    state.chatError?.let { error ->
                        item(key = "chat-error") {
                            V4ErrorModule(
                                title = "Inference error",
                                message = error,
                                actions = {
                                    V4Button(
                                        "RETRY",
                                        onClick = { vm.chatErrorRetry?.invoke() ?: vm.retryLastSend() },
                                        compact = true,
                                    )
                                    V4Button(
                                        "DIAGNOSTICS",
                                        onClick = { vm.dismissChatError(); onOpenDiagnostics() },
                                        variant = V4ButtonVariant.OUTLINE,
                                        compact = true,
                                    )
                                },
                            )
                        }
                    }
                    if (state.contextFraction > 0.75f && vm.capacity > 0) {
                        item(key = "context-warning") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, palette.warning, RoundedCornerShape(4.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "CONTEXT ${(state.contextFraction * 100).toInt()}% — compaction available",
                                    style = V4Type.monoSm,
                                    color = palette.warning,
                                    modifier = Modifier.weight(1f),
                                )
                                V4Button("COMPACT", { vm.summarizeChat(force = true) }, variant = V4ButtonVariant.OUTLINE, compact = true)
                            }
                        }
                    }
                }
            }
        }

        Composer(
            vm = vm,
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickDocument = { documentPicker.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
            onMic = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (vm.dictating) vm.stopDictation() else if (granted) vm.startDictation()
                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            },
            partialTranscript = partialTranscript,
        )
    }

    editingIndex?.let { index ->
        EditMessageSheet(
            initial = editDraft,
            onDismiss = { editingIndex = null },
            onSave = { text ->
                vm.editMessage(index, text)
                editingIndex = null
            },
        )
    }
}

private fun ChatMessage.isUserTurn(): Boolean = role.equals("user", true) || role.equals("human", true)

private fun modelLabel(raw: String): String {
    val name = raw.substringAfterLast('/').substringAfterLast('\\')
    return if (name.length > 28) name.take(25) + "…" else name
}

// ---------------------------------------------------------------- message rows

@Composable
private fun UserTurn(
    message: ChatMessage,
    index: Int,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    var menu by remember { mutableStateOf(false) }
    V4Slab(
        modifier = Modifier.fillMaxWidth().v4StaggerEnter(index.coerceAtMost(6)),
        frame = V4Frame.FLAT,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(2.dp).height(12.dp).background(palette.onSurface))
            Spacer(Modifier.width(6.dp))
            V4Badge("USER")
            Spacer(Modifier.weight(1f))
            Box {
                V4IconButton(LbIcons.More, "Prompt actions", onClick = { menu = true }, iconSize = 16.dp)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Copy", style = V4Type.bodyMd) }, onClick = { menu = false; onCopy() })
                    DropdownMenuItem(text = { Text("Edit", style = V4Type.bodyMd) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete", style = V4Type.bodyMd) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = message.visibleContent,
            style = V4Type.bodyLg,
            color = palette.onSurface,
        )
        if (message.cutOff) {
            Spacer(Modifier.height(4.dp))
            Text("CUT OFF BY CONTEXT LIMIT", style = V4Type.monoSm, color = palette.warning)
        }
    }
}

@Composable
private fun AssistantTurn(
    message: ChatMessage,
    index: Int,
    isLast: Boolean,
    thinkingSeconds: Double?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
    onDelete: () -> Unit,
    onListen: () -> Unit,
    onStopListen: () -> Unit,
    onVariant: (Int) -> Unit,
    onOpenInspector: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val clipboard = LocalClipboardManager.current
    var reasoningOpen by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1200)
            copied = false
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .v4StaggerEnter(index.coerceAtMost(6)),
    ) {
        Box(Modifier.width(2.dp).heightIn(min = 40.dp).background(palette.primary))
        Spacer(Modifier.width(8.dp))
        Column(
            Modifier
                .weight(1f)
                .background(palette.surfaceLowest, RoundedCornerShape(4.dp))
                .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                V4Badge("ASSISTANT", V4Tone.PRIMARY)
                Spacer(Modifier.weight(1f))
                message.timing?.let { timing ->
                    Text(
                        text = timing.hudText(),
                        style = V4Type.monoSm,
                        color = palette.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Box {
                    V4IconButton(LbIcons.More, "Reply actions", onClick = { menu = true }, iconSize = 16.dp)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Copy", style = V4Type.bodyMd) }, onClick = { menu = false; onCopy(); copied = true; clipboard.setText(AnnotatedString(message.visibleContent)) })
                        DropdownMenuItem(text = { Text("Continue", style = V4Type.bodyMd) }, onClick = { menu = false; onContinue() })
                        DropdownMenuItem(text = { Text("Regenerate", style = V4Type.bodyMd) }, onClick = { menu = false; onRetry() })
                        DropdownMenuItem(text = { Text("Delete", style = V4Type.bodyMd) }, onClick = { menu = false; onDelete() })
                    }
                }
            }

            if (isLast && thinkingSeconds != null && thinkingSeconds > 0) {
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { reasoningOpen = !reasoningOpen }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "REASONING TRACE (${String.format("%.1f", thinkingSeconds)}s)",
                        style = V4Type.control.copy(fontSize = 10.sp),
                        color = palette.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        if (reasoningOpen) LbIcons.ChevronDown else LbIcons.ChevronRight,
                        contentDescription = if (reasoningOpen) "Collapse reasoning" else "Expand reasoning",
                        tint = palette.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
                if (reasoningOpen) {
                    Text(
                        "The model evaluated this prompt for ${String.format("%.1f", thinkingSeconds)}s before the first token. " +
                            "Raw reasoning text is only available when the model template emits it.",
                        style = V4Type.monoSm,
                        color = palette.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.surfaceLow)
                            .padding(8.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            V4Markdown(message.visibleContent)
            if (message.cutOff) {
                Spacer(Modifier.height(4.dp))
                Text("REPLY CUT OFF", style = V4Type.monoSm, color = palette.warning)
            }
            if (message.sources.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (source in message.sources.take(4)) {
                        Text(
                            text = "↗ ${message.sourceTitles[source] ?: source}",
                            style = V4Type.monoSm,
                            color = palette.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (message.hasSwipes) {
                    V4IconButton(LbIcons.Back, "Previous reply", onClick = { onVariant(-1) }, iconSize = 14.dp, target = 32.dp)
                    Text(
                        "${message.activeVariant + 1} / ${message.variantCount}",
                        style = V4Type.monoSm,
                        color = palette.onSurfaceVariant,
                    )
                    V4IconButton(LbIcons.ChevronRight, "Next reply", onClick = { onVariant(1) }, iconSize = 14.dp, target = 32.dp)
                }
                Spacer(Modifier.weight(1f))
                V4Chip(if (copied) "COPIED ✓" else "COPY", selected = copied, onClick = {
                    clipboard.setText(AnnotatedString(message.visibleContent))
                    copied = true
                })
                V4Chip("RETRY", selected = false, onClick = onRetry)
                V4Chip(if (listening) "STOP" else "LISTEN", selected = listening, onClick = {
                    listening = !listening
                    if (listening) onListen() else onStopListen()
                })
                V4Chip("INSPECT", selected = false, onClick = onOpenInspector)
            }
        }
    }
}

@Composable
private fun StreamingTurn(text: String, cancelling: Boolean, elapsedSeconds: Int, onStop: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceLowest, RoundedCornerShape(4.dp))
            .border(2.dp, palette.primary, RoundedCornerShape(4.dp))
            .padding(12.dp),
    ) {
        Box(Modifier.width(2.dp).heightIn(min = 40.dp).background(palette.primary))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                V4Badge(if (cancelling) "CANCELLING" else "STREAMING", if (cancelling) V4Tone.WARNING else V4Tone.PRIMARY)
                Spacer(Modifier.weight(1f))
                Text("${elapsedSeconds}s", style = V4Type.monoSm, color = palette.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            V4Markdown(text)
            Spacer(Modifier.height(8.dp))
            V4ProgressTrack(fraction = null, active = !cancelling)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                V4ProcessingBars(active = !cancelling)
                Spacer(Modifier.weight(1f))
                V4Button(
                    if (cancelling) "CANCELLING" else "STOP",
                    onClick = onStop,
                    variant = V4ButtonVariant.ERROR,
                    compact = true,
                    enabled = !cancelling,
                )
            }
        }
    }
}

@Composable
private fun ProcessingTurn(
    label: String,
    detail: String,
    slow: Boolean,
    elapsedSeconds: Int,
    onStop: () -> Unit,
) {
    val palette = LocalV4Palette.current
    V4Slab(frame = V4Frame.PRIMARY, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            V4ProcessingBars(active = true)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = V4Type.control.copy(fontSize = 11.sp), color = palette.onPrimaryContainer)
                if (detail.isNotBlank()) {
                    Text(detail, style = V4Type.monoSm, color = palette.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (slow) {
                    Text(
                        "STILL EVALUATING · ${elapsedSeconds}s · UI stays responsive",
                        style = V4Type.monoSm.copy(fontSize = 10.sp),
                        color = palette.warning,
                    )
                }
            }
            V4Button("STOP", onStop, variant = V4ButtonVariant.ERROR, compact = true)
        }
        Spacer(Modifier.height(8.dp))
        V4ProgressTrack(fraction = null, active = true)
    }
}

// ------------------------------------------------------------------- composer

@Composable
private fun Composer(
    vm: ChatViewModel,
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onMic: () -> Unit,
    partialTranscript: String,
) {
    val palette = LocalV4Palette.current
    val state by vm.uiState.collectAsState()
    var utilityOpen by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceHigh)
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))

        if (vm.dictating) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceLowest)
                    .border(1.dp, palette.primary, RoundedCornerShape(4.dp))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (partialTranscript.isBlank()) "LISTENING…" else partialTranscript,
                    style = V4Type.monoSm,
                    color = palette.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // No measured amplitude is exposed by the current ASR controller,
                // so this is the A108 idle rule, never a synthetic waveform.
                V4RmsMeter(rms = null, modifier = Modifier.width(56.dp))
                Spacer(Modifier.width(8.dp))
                V4Button("CANCEL", vm::cancelDictation, variant = V4ButtonVariant.OUTLINE, compact = true)
            }
        }

        vm.dictationNotice?.let { notice ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceLowest)
                    .border(1.dp, palette.warning, RoundedCornerShape(4.dp))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(notice, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
                V4Chip("DISMISS", selected = false, onClick = vm::dismissDictationNotice)
            }
        }

        vm.attachment?.let { attachment ->
            AttachmentChip(name = attachment.name, onRemove = vm::clearAttachment)
        }
        vm.imageAttachment?.let { image ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceLowest)
                    .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(LbIcons.Vision, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "IMAGE · ${image.name}",
                    style = V4Type.monoSm,
                    color = palette.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                V4Chip("REMOVE", selected = false, onClick = vm::clearImage)
            }
        }

        if (state.input.startsWith("/") || utilityOpen) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V4Chip("+ VISION", selected = false, onClick = onPickImage, icon = LbIcons.Vision)
                V4Chip("+ FILE", selected = false, onClick = onPickDocument, icon = LbIcons.Attach)
                V4Chip("FAST", selected = state.fastMode, onClick = { vm.updateFastMode(!state.fastMode) })
                if (vm.cloudSupported) {
                    V4Chip(
                        if (vm.cloudMode) "CLOUD" else "LOCAL",
                        selected = vm.cloudMode,
                        onClick = { vm.updateCloudMode(!vm.cloudMode) },
                        icon = if (vm.cloudMode) LbIcons.Cloud else LbIcons.LocalAi,
                    )
                }
                V4Chip("MIC", selected = vm.dictating, onClick = onMic, icon = LbIcons.Mic)
            }
        }

        Row(verticalAlignment = Alignment.Bottom) {
            V4IconButton(
                if (utilityOpen) LbIcons.Close else LbIcons.Attach,
                if (utilityOpen) "Close tools" else "Composer tools",
                onClick = { utilityOpen = !utilityOpen },
            )
            Spacer(Modifier.width(6.dp))
            V4Field(
                value = state.input,
                onValueChange = vm::onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = if (vm.isLoaded || vm.cloudMode) "Message LittleBit…" else "Load a model to start",
                minHeight = 48.dp,
                enabled = vm.isLoaded || vm.cloudMode,
            )
            Spacer(Modifier.width(6.dp))
            if (state.busy) {
                V4IconButton(
                    LbIcons.Stop,
                    if (vm.isStopping) "Cancelling" else "Stop generation",
                    onClick = { vm.stopGeneration() },
                    selected = true,
                    enabled = !vm.isStopping,
                    iconSize = 18.dp,
                )
            } else {
                var sendPressed by remember { mutableStateOf(false) }
                LaunchedEffect(sendPressed) {
                    if (sendPressed) {
                        delay(60)
                        sendPressed = false
                    }
                }
                V4IconButton(
                    LbIcons.Send,
                    "Send message",
                    onClick = {
                        sendPressed = true
                        vm.send()
                    },
                    selected = state.canSend,
                    enabled = state.canSend,
                    iconSize = 18.dp,
                )
            }
        }
        if (vm.used > 0 && vm.capacity > 0 && vm.settings.showContextBar) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                V4ProgressTrack(
                    fraction = state.contextFraction,
                    modifier = Modifier.weight(1f),
                    active = false,
                    height = 3.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${vm.used} / ${vm.capacity}",
                    style = V4Type.monoSm.copy(fontSize = 10.sp),
                    color = if (state.contextFraction > 0.75f) palette.warning else palette.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(name: String, onRemove: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceLowest)
            .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LbIcons.Attach, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            "FILE · $name",
            style = V4Type.monoSm,
            color = palette.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        V4Chip("REMOVE", selected = false, onClick = onRemove)
    }
}

// ----------------------------------------------------------------- empty state

@Composable
private fun EmptyConversation(onPrompt: (String) -> Unit, onOpenModelHub: () -> Unit) {
    val palette = LocalV4Palette.current
    val prompts = listOf(
        "Explain the trade-offs of Q8_0 KV cache on mobile GPUs.",
        "Draft a terse incident note for a Vulkan fallback to CPU.",
        "Summarise this document into five architectural decisions.",
    )
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CantileverSlice(size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("NEW WORKSPACE", style = V4Type.titleMd, color = palette.onSurface)
                Text(
                    "LOCAL GGUF · NO TELEMETRY",
                    style = V4Type.monoSm.copy(fontSize = 10.sp),
                    color = palette.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        V4SectionRule("Suggested prompts")
        prompts.forEachIndexed { index, prompt ->
            V4Slab(
                modifier = Modifier
                    .fillMaxWidth()
                    .v4StaggerEnter(index),
                frame = V4Frame.FLAT,
                onClick = { onPrompt(prompt) },
            ) {
                Text(prompt, style = V4Type.bodyMd, color = palette.onSurface)
                Spacer(Modifier.height(4.dp))
                Text("TAP TO INSERT", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
            }
        }
        Spacer(Modifier.weight(1f))
        V4Button("MODEL HUB →", onOpenModelHub, variant = V4ButtonVariant.OUTLINE, modifier = Modifier.fillMaxWidth())
    }
}

// ------------------------------------------------------------ edit message

@Composable
private fun EditMessageSheet(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val palette = LocalV4Palette.current
    var draft by remember(initial) { mutableStateOf(initial) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Text("EDIT PROMPT", style = V4Type.titleMd, color = palette.onSurface)
            Spacer(Modifier.height(8.dp))
            V4Field(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                minHeight = 120.dp,
                singleLine = false,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button("SAVE", { onSave(draft) }, compact = true, enabled = draft.isNotBlank())
                V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.OUTLINE, compact = true)
            }
        }
    }
}
