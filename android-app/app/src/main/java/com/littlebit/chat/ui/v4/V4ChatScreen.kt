package com.littlebit.chat.ui.v4

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.v4RuleDraw
import kotlinx.coroutines.launch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import com.littlebit.chat.engine.ThermalGuard
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * The v4 main chat workspace.
 *
 * Presentation only: every model load, prompt evaluation, token batch, error,
 * cancellation and download is owned by [ChatViewModel]. The screen renders the
 * state it observes and forwards intents; the processing bars and sweeps run on
 * Compose's frame clock and are never gated on, or driven by, engine callbacks.
 *
 * The workspace is deliberately quiet. Advanced controls (sampling, context,
 * voice, session telemetry) live in [V4ChatControlsScreen]; per-message actions
 * live in one overflow menu; attachments and mode switches live in a single
 * composer sheet. The conversation itself is typography on the drafting canvas,
 * separated by spacing and hairlines rather than a rectangle per message.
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
    onOpenControls: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenInspector: () -> Unit,
    onToggleTheme: (Offset) -> Unit,
) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val motion = LocalV4Motion.current
    val state by vm.uiState.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // A53: the title stays, the subtitle goes once the transcript is scrolled, so
    // the reading column regains that line instead of pinning stale context.
    val listScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var busySince by remember { mutableLongStateOf(0L) }
    var micDenied by remember { mutableStateOf(false) }
    val partialTranscript by vm.asr.partial.collectAsState()
    val microphoneRms by vm.asr.rms.collectAsState()
    val tts = vm.tts
    val speakingId by tts.speakingId.collectAsState()
    val speechPreparing by tts.preparing.collectAsState()
    val speechPaused by tts.paused.collectAsState()
    val speechNeedsInstall by tts.needsInstall.collectAsState()
    val speechNotice by tts.message.collectAsState()

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attach(uri)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.attachImage(uri)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        if (granted) vm.startDictation()
    }
    val onMic: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (vm.dictating) vm.stopDictation() else if (granted) vm.startDictation()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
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

    // Scrolling follows the motion policy: a reduced-motion session jumps to the
    // tail instead of animating a long list under the compositor.
    LaunchedEffect(state.messages.size, state.stream.length, state.busy) {
        if (state.messages.isNotEmpty() || state.stream.isNotEmpty()) {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            if (total == 0 || last >= total - 2) {
                val target = (total - 1).coerceAtLeast(0)
                if (motion.reduced) listState.scrollToItem(target) else listState.animateScrollToItem(target)
            }
        }
    }

    LaunchedEffect(state.activeSessionId) {
        val last = state.messages.lastIndex
        if (last >= 0) listState.scrollToItem(last)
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
                compact = listScrolled,
                actions = {
                    V4IconButton(
                        LbIcons.Settings,
                        "Chat controls",
                        onClick = onOpenControls,
                    )
                    V4IconButton(
                        LbIcons.Theme,
                        "Switch theme edition",
                        onClick = { onToggleTheme(Offset(0f, 0f)) },
                    )
                },
            )
        }

        UnloadNotice(vm, onOpenModelHub)

        Box(Modifier.weight(1f)) {
            if (state.messages.isEmpty() && state.stream.isEmpty() && !state.busy) {
                EmptyConversation(
                    modelLoaded = state.modelLoaded,
                    onPrompt = { prompt -> vm.onInputChange(prompt) },
                    onOpenModelHub = onOpenModelHub,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 16.dp,
                    ),
                ) {
                    if (vm.hasOlderMessages) {
                        item(key = "older") {
                            V4Button(
                                "LOAD EARLIER",
                                onClick = { vm.loadEarlierMessages() },
                                variant = V4ButtonVariant.GHOST,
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
                                editing = editingIndex == index,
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
                                onEdit = {
                                    editingIndex = index
                                    editDraft = message.visibleContent
                                },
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
                                    // A100: a vision turn's prompt processing carries the
                                    // image embeddings, so the phase is named for the real
                                    // work and still reports native prefill progress.
                                    vm.visionTurn && state.isPrefilling -> "ENCODING IMAGE"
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
                                        variant = V4ButtonVariant.GHOST,
                                        compact = true,
                                    )
                                },
                            )
                        }
                    }
                    if (state.contextFraction > 0.75f && vm.capacity > 0) {
                        item(key = "context-warning") {
                            // A26: the pressure readout is a shortcut into the context
                            // controls, and it pops in so a rising fill is noticed.
                            var shown by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { shown = true }
                            val pop by animateFloatAsState(
                                targetValue = if (shown) 1f else 0.92f,
                                animationSpec = tween(motion.duration(180)),
                                label = "contextShortcutPop",
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .clickable(onClickLabel = "Open context controls") { onOpenControls() }
                                    .graphicsLayer { scaleX = pop; scaleY = pop },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "CONTEXT ${(state.contextFraction * 100).toInt()}% USED",
                                    style = V4Type.monoSm,
                                    color = v4StatusInk(V4Tone.WARNING),
                                    modifier = Modifier.weight(1f),
                                )
                                V4Button("COMPACT", { vm.summarizeChat(force = true) }, variant = V4ButtonVariant.GHOST, compact = true)
                            }
                        }
                    }

                }
            }

            // A27: the jump-to-latest control is an overlay above the list, never a
            // LazyListScope child. Reading it through derivedStateOf means a scroll
            // re-evaluates one boolean instead of recomposing the conversation.
            val atTail by remember {
                derivedStateOf {
                    val info = listState.layoutInfo
                    if (info.totalItemsCount == 0) {
                        true
                    } else {
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                        lastVisible >= info.totalItemsCount - 1
                    }
                }
            }
            val jumpAlpha by animateFloatAsState(
                targetValue = if (atTail) 0f else 1f,
                animationSpec = if (motion.reduced) snap() else tween(motion.duration(160), easing = V4Ease.Struct),
                label = "v4-jump-latest",
            )
            if (jumpAlpha > 0.01f) {
                V4IconButton(
                    LbIcons.ChevronRight,
                    "Scroll to latest message",
                    onClick = {
                        val last = listState.layoutInfo.totalItemsCount - 1
                        if (last >= 0) {
                            scope.launch {
                                if (motion.reduced) listState.scrollToItem(last)
                                else listState.animateScrollToItem(last)
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp)
                        .graphicsLayer {
                            alpha = jumpAlpha
                            translationY = (1f - jumpAlpha) * 12.dp.toPx()
                        },
                    iconSize = 16.dp,
                )
            }
        }

        ThermalNotice()

        SpeechPlaybackBar(
            speaking = speakingId != null,
            preparing = speechPreparing,
            paused = speechPaused,
            needsInstall = speechNeedsInstall,
            notice = speechNotice,
            onStop = vm::stopSpeaking,
            onInstall = { installTtsVoice(context) },
            onDismissNotice = { tts.dismissMessage() },
        )

        Composer(
            vm = vm,
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickDocument = { documentPicker.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
            onMic = onMic,
            partialTranscript = partialTranscript,
            rms = microphoneRms,
            micDenied = micDenied,
            onOpenAppSettings = { openAppSettings(context) },
            onOpenControls = onOpenControls,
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
    return if (name.length > 26) name.take(23) + "…" else name
}

// ---------------------------------------------------------------- message rows

/**
 * A user turn is a compact block aligned to the trailing edge, tinted with the
 * low surface step and closed by no stroke at all. It is the only message type
 * that carries a fill: the assistant voice is the document itself.
 */
@Composable
private fun UserTurn(
    message: ChatMessage,
    index: Int,
    editing: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .v4StaggerEnter(index.coerceAtMost(6))
            .padding(top = 14.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "YOU",
                style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = palette.onSurfaceVariant,
            )
            V4IconButton(LbIcons.More, "Prompt actions", onClick = { menu = true }, iconSize = 14.dp)
            if (menu) {
                V4ActionGrid(
                    actions = listOf(
                        V4GridAction("Copy", onClick = { menu = false; onCopy() }),
                        V4GridAction("Edit", onClick = { menu = false; onEdit() }),
                        V4GridAction("Delete", tone = V4Tone.ERROR, onClick = { menu = false; onDelete() }),
                    ),
                    onDismiss = { menu = false },
                )
            }
        }
        val bubbleShape = RoundedCornerShape(3.dp)
        Box(
            Modifier
                .widthIn(max = 320.dp)
                // A48: the turn under edit is locked by a 2.dp primary edge, so the
                // sheet and the prompt it edits stay visually bound. A zero-alpha
                // edge at rest keeps the row from shifting when the lock appears.
                .border(2.dp, palette.primary.copy(alpha = if (editing) 1f else 0f), bubbleShape)
                .background(palette.surfaceLow, bubbleShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = message.visibleContent,
                style = V4Type.bodyLg,
                color = palette.onSurface,
            )
        }
        if (message.cutOff) {
            Spacer(Modifier.height(4.dp))
            Text("CUT OFF BY CONTEXT LIMIT", style = V4Type.monoSm, color = v4StatusInk(V4Tone.WARNING))
        }
    }
}

/**
 * An assistant turn is set like a technical document: a small attribution line,
 * the markdown body at full measure, then metadata. All secondary actions are in
 * one overflow menu, so the reading column stays free of controls.
 */
@Composable
private fun AssistantTurn(
    message: ChatMessage,
    index: Int,
    isLast: Boolean,
    thinkingSeconds: Double?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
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
    // A35: the policy is captured during composition. A CompositionLocal may not
    // be read from a remember factory or from the LaunchedEffect coroutine.
    val motion = LocalV4Motion.current
    val ruleProgress = remember(motion.reduced) { Animatable(if (motion.reduced) 1f else 0f) }
    // A40: a regeneration adds a variant and a swipe changes the active one, so this
    // key replays the sweep for both. The first arrival keeps its own entrance.
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(message.variants.size, message.activeVariant) {
        if (message.variants.isEmpty()) return@LaunchedEffect
        if (motion.reduced) {
            sweep.snapTo(1f)
        } else {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(motion.duration(420), easing = V4Ease.Arch))
        }
    }

    LaunchedEffect(isLast, motion.reduced) {
        if (motion.reduced) {
            ruleProgress.snapTo(1f)
        } else {
            ruleProgress.animateTo(1f, tween(motion.duration(200), easing = V4Ease.Struct))
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1200)
            copied = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .v4StaggerEnter(index.coerceAtMost(6))
            .padding(top = 12.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(12.dp)
                    .height(2.dp)
                    .graphicsLayer { scaleY = ruleProgress.value }
                    .background(palette.primary),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (copied) "COPIED" else "LITTLEBIT",
                style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = palette.primary,
            )
            message.timing?.let { timing ->
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timing.hudText(),
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (message.hasSwipes) {
                V4IconButton(LbIcons.Back, "Previous reply", onClick = { onVariant(-1) }, iconSize = 13.dp)
                Text(
                    "${message.activeVariant + 1}/${message.variantCount}",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
                V4IconButton(LbIcons.ChevronRight, "Next reply", onClick = { onVariant(1) }, iconSize = 13.dp)
            }
            V4IconButton(LbIcons.More, "Reply actions", onClick = { menu = true }, iconSize = 14.dp)
            if (menu) {
                V4ActionGrid(
                    actions = listOf(
                        V4GridAction(
                            "Copy",
                            onClick = {
                                menu = false
                                onCopy()
                                copied = true
                                clipboard.setText(AnnotatedString(message.visibleContent))
                            },
                        ),
                        V4GridAction("Edit", onClick = { menu = false; onEdit() }),
                        V4GridAction("Continue", onClick = { menu = false; onContinue() }),
                        V4GridAction("Regenerate", onClick = { menu = false; onRetry() }),
                        V4GridAction(
                            if (listening) "Stop reading" else "Read aloud",
                            onClick = {
                                menu = false
                                listening = !listening
                                if (listening) onListen() else onStopListen()
                            },
                        ),
                        V4GridAction("Inspect prompt", onClick = { menu = false; onOpenInspector() }),
                        V4GridAction("Delete", tone = V4Tone.ERROR, onClick = { menu = false; onDelete() }),
                    ),
                    onDismiss = { menu = false },
                )
            }
        }

        if (isLast && thinkingSeconds != null && thinkingSeconds > 0) {
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { reasoningOpen = !reasoningOpen }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "REASONING · ${String.format("%.1f", thinkingSeconds)}s",
                    style = V4Type.control.copy(fontSize = 9.sp),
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
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
            }
        }

        // A40: the replaced reply announces itself with a rule that travels across the
        // measure and fades, read in draw so the sweep costs no recomposition.
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .drawBehind {
                    val progress = sweep.value
                    if (progress > 0f && progress < 1f) {
                        drawLine(
                            color = palette.primary.copy(alpha = (1f - progress) * 0.55f),
                            start = Offset(0f, size.height / 2f),
                            end = Offset(size.width * progress, size.height / 2f),
                            strokeWidth = size.height,
                        )
                    }
                },
        )
        Spacer(Modifier.height(8.dp))
        V4Markdown(message.visibleContent)
        if (message.cutOff) {
            Spacer(Modifier.height(4.dp))
            Text("REPLY CUT OFF", style = V4Type.monoSm, color = v4StatusInk(V4Tone.WARNING))
        }
        if (message.sources.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // A50: a reply's sources arrive one after another instead of as a
                // block, so each badge reads as a separate citation.
                message.sources.take(4).forEachIndexed { sourceIndex, source ->
                    Text(
                        text = "↗ ${message.sourceTitles[source] ?: source}",
                        style = V4Type.monoSm.copy(fontSize = 10.sp),
                        color = palette.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.v4StaggerEnter(sourceIndex),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        V4Divider()
    }
}

@Composable
private fun StreamingTurn(text: String, cancelling: Boolean, elapsedSeconds: Int, onStop: () -> Unit) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A36: every appended chunk steps the body in from 0.82 alpha. The value is
    // read inside graphicsLayer, so the reveal costs the draw phase only.
    val reveal = remember { Animatable(1f) }
    var revealedLength by remember { mutableIntStateOf(text.length) }
    LaunchedEffect(text.length) {
        if (text.length > revealedLength && !motion.reduced) {
            reveal.snapTo(0.82f)
            reveal.animateTo(1f, tween(motion.duration(100), easing = V4Ease.Struct))
        }
        revealedLength = text.length
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 10.dp),
    ) {
        // A59: the first token replaces the processing block and ignites this rule.
        Box(Modifier.fillMaxWidth().height(2.dp).v4RuleDraw().background(palette.primary))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (cancelling) "CANCELLING" else "STREAMING",
                style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = if (cancelling) v4StatusInk(V4Tone.WARNING) else palette.primary,
            )
            Spacer(Modifier.width(8.dp))
            V4ProcessingBars(active = !cancelling)
            Spacer(Modifier.weight(1f))
            Text("${elapsedSeconds}s", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.graphicsLayer { alpha = reveal.value }) {
            V4Markdown(text)
        }
        Spacer(Modifier.height(12.dp))
        V4ProgressTrack(fraction = null, active = !cancelling)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            V4Button(
                if (cancelling) "CANCELLING" else "STOP",
                onClick = onStop,
                variant = V4ButtonVariant.GHOST,
                compact = true,
                enabled = !cancelling,
            )
        }
        V4Divider()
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
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            V4ProcessingBars(active = true)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = V4Type.control.copy(fontSize = 10.sp), color = palette.onSurface)
                if (detail.isNotBlank()) {
                    Text(detail, style = V4Type.monoSm, color = palette.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (slow) {
                    Text(
                        "STILL EVALUATING · ${elapsedSeconds}s · UI stays responsive",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = v4StatusInk(V4Tone.WARNING),
                    )
                }
            }
            V4Button("STOP", onStop, variant = V4ButtonVariant.GHOST, compact = true)
        }
        Spacer(Modifier.height(10.dp))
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
    rms: Float?,
    micDenied: Boolean,
    onOpenAppSettings: () -> Unit,
    onOpenControls: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val state by vm.uiState.collectAsState()
    var toolsOpen by remember { mutableStateOf(false) }
    // A33: the send glyph recoils once when the message is committed.
    val sendScope = rememberCoroutineScope()
    val sendScale = remember { Animatable(1f) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.background)
            .imePadding()
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        V4StructuralRule()
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (vm.dictating) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(6.dp).height(6.dp).background(palette.primary, RoundedCornerShape(0.dp)))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (partialTranscript.isBlank()) "LISTENING…" else partialTranscript,
                        style = V4Type.monoSm,
                        color = palette.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    // A107: the platform recogniser reports real RMS; when the armed
                    // engine reports none the meter falls back to its idle rule.
                    V4RmsMeter(rms = rms, modifier = Modifier.width(56.dp))
                    Spacer(Modifier.width(6.dp))
                    V4Chip("CANCEL", selected = false, onClick = vm::cancelDictation)
                }
            }

            vm.dictationNotice?.let { notice ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
                    V4Chip("DISMISS", selected = false, onClick = vm::dismissDictationNotice)
                }
            }

            vm.attachment?.let { attachment ->
                AttachmentRow(name = attachment.name, onRemove = vm::clearAttachment)
            }
            vm.imageAttachment?.let { image ->
                AttachmentRow(name = "IMAGE · ${image.name}", icon = LbIcons.Vision, onRemove = vm::clearImage)
            }

            // A69: pre-warm is a real background pass started from the typed draft;
            // this line reports the ViewModel's own flag instead of implying it.
            if (vm.preWarming) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(6.dp).height(6.dp).background(palette.primary, RoundedCornerShape(0.dp)))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "PRE-WARMING DRAFT · 2 THREADS",
                        style = V4Type.monoSm,
                        color = palette.primary,
                        maxLines = 1,
                    )
                }
            }

            // A111: a refused microphone request gets a real recovery path instead
            // of a silent no-op; the system dialog remains the actual prompt.
            if (micDenied && !vm.dictating) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "MICROPHONE PERMISSION DENIED",
                        style = V4Type.monoSm,
                        color = v4StatusInk(V4Tone.WARNING),
                        modifier = Modifier.weight(1f),
                    )
                    V4Chip("SETTINGS", selected = false, onClick = onOpenAppSettings)
                }
            }

            Row(verticalAlignment = Alignment.Bottom) {
                V4IconButton(LbIcons.Attach, "Composer tools", onClick = { toolsOpen = true })
                // A42: the composer grows with its content instead of jumping.
                Box(
                    Modifier
                        .weight(1f)
                        .then(if (motion.reduced) Modifier else Modifier.animateContentSize()),
                ) {
                    V4Field(
                        value = state.input,
                        onValueChange = vm::onInputChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = if (vm.isLoaded || vm.cloudMode) "Message LittleBit…" else "Load a model to start",
                        minHeight = 44.dp,
                        enabled = vm.isLoaded || vm.cloudMode,
                    )
                }
                V4IconButton(
                    LbIcons.Mic,
                    if (vm.dictating) "Stop dictation" else "Dictate",
                    onClick = onMic,
                    selected = vm.dictating,
                    iconSize = 18.dp,
                )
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
                    Box(Modifier.graphicsLayer { scaleX = sendScale.value; scaleY = sendScale.value }) {
                        V4IconButton(
                            LbIcons.Send,
                            "Send message",
                            onClick = {
                                if (!motion.reduced) {
                                    sendScope.launch {
                                        sendScale.snapTo(0.82f)
                                        sendScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 700f))
                                    }
                                }
                                vm.send()
                            },
                            selected = state.canSend,
                            enabled = state.canSend,
                            iconSize = 18.dp,
                        )
                    }
                }
            }
            if (vm.used > 0 && vm.capacity > 0 && vm.settings.showContextBar) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    V4ProgressTrack(
                        fraction = state.contextFraction,
                        modifier = Modifier.weight(1f),
                        active = false,
                        height = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${vm.used} / ${vm.capacity}",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = if (state.contextFraction > 0.75f) v4StatusInk(V4Tone.WARNING) else palette.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (toolsOpen) {
        ComposerToolsSheet(
            vm = vm,
            state = state,
            onDismiss = { toolsOpen = false },
            onPickImage = { toolsOpen = false; onPickImage() },
            onPickDocument = { toolsOpen = false; onPickDocument() },
            onOpenControls = { toolsOpen = false; onOpenControls() },
        )
    }
}

@Composable
private fun AttachmentRow(
    name: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector = LbIcons.Attach,
    onRemove: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            name,
            style = V4Type.monoSm,
            color = palette.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        V4Chip("REMOVE", selected = false, onClick = onRemove)
    }
}

/**
 * The one place composer-adjacent modes live. Keeping vision, file, dictation,
 * fast mode and cloud routing in a sheet means the main composer can stay a
 * single line of typography plus send.
 */
@Composable
private fun ComposerToolsSheet(
    vm: ChatViewModel,
    state: com.littlebit.chat.ui.ChatUiState,
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onOpenControls: () -> Unit,
) {
    val palette = LocalV4Palette.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("COMPOSER", style = V4Type.titleSm, color = palette.onSurface, modifier = Modifier.weight(1f))
                V4IconButton(LbIcons.Close, "Close composer tools", onDismiss, iconSize = 16.dp)
            }
            Spacer(Modifier.height(4.dp))
            ComposerToolRow("IMAGE", "Attach a picture for a vision model", LbIcons.Vision, onPickImage)
            ComposerToolRow("DOCUMENT", "Attach a text or JSON file", LbIcons.Attach, onPickDocument)
            V4SettingRow(
                "Fast mode",
                "Shorter replies, lower token budget",
                control = { V4Toggle(checked = state.fastMode, onCheckedChange = { vm.updateFastMode(it) }) },
            )
            V4Divider()
            if (vm.cloudSupported) {
                V4SettingRow(
                    "Route to cloud",
                    if (vm.cloudMode) "Requests leave this device" else "Local GGUF only",
                    control = { V4Toggle(checked = vm.cloudMode, onCheckedChange = { vm.updateCloudMode(it) }) },
                )
                V4Divider()
            }
            // Standard edition only; the offline build compiles the same call but
            // the flag is false, and no networking code exists in that source set.
            if (com.littlebit.chat.BuildConfig.WEB_SEARCH && !vm.cloudMode) {
                V4SettingRow(
                    "Search the web",
                    if (vm.searchOnce) {
                        "This message queries ${vm.settings.searchProvider}"
                    } else {
                        "Next message stays local · ${vm.settings.searchProvider} is off for it"
                    },
                    control = { V4Toggle(checked = vm.searchOnce, onCheckedChange = { vm.searchOnce = it }) },
                )
                V4Divider()
            }
            Spacer(Modifier.height(8.dp))
            V4Button(
                "ALL CHAT CONTROLS →",
                onClick = onOpenControls,
                variant = V4ButtonVariant.GHOST,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ComposerToolRow(title: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = V4Type.control.copy(fontSize = 10.sp), color = palette.onSurface)
            Text(detail, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        }
        Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
    V4Divider()
}

/**
 * The v3 thermal guard, kept intact: it samples the platform signal itself and
 * only offers the same "run anyway" acknowledgement. It never changes engine
 * behaviour, so it cannot be mistaken for an inference control.
 */
@Composable
private fun ThermalNotice() {
    val context = LocalContext.current
    val palette = LocalV4Palette.current
    var level by remember { mutableStateOf(ThermalGuard.Level.NONE) }
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            val signal = ThermalGuard.read(context)
            level = ThermalGuard.classify(signal.thermalStatus, signal.headroom)
            delay(15_000.milliseconds)
        }
    }
    LaunchedEffect(level) { if (level == ThermalGuard.Level.NONE) dismissed = false }
    if (level == ThermalGuard.Level.NONE || dismissed) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(2.dp).height(20.dp).background(v4StatusInk(V4Tone.WARNING)))
        Spacer(Modifier.width(10.dp))
        Text(
            ThermalGuard.message(level),
            style = V4Type.bodySm,
            color = palette.onSurface,
            modifier = Modifier.weight(1f),
        )
        V4Button(
            "RUN ANYWAY",
            onClick = { dismissed = true },
            variant = V4ButtonVariant.GHOST,
            compact = true,
        )
    }
}

/**
 * The engine's own idle-unload fact, with the real reload/dismiss calls. Kept
 * as one inline rule so it reads as system status, not as another card.
 */
@Composable
private fun UnloadNotice(vm: ChatViewModel, onOpenModelHub: () -> Unit) {
    if (vm.isLoaded) return
    val palette = LocalV4Palette.current
    val unloadText = vm.unloadBannerReason ?: if (vm.idleUnloaded) "Model unloaded to save RAM" else null
    if (unloadText == null) return
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(2.dp).height(28.dp).background(v4StatusInk(V4Tone.WARNING)))
            Spacer(Modifier.width(10.dp))
            Text(unloadText, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
            V4Button(
                if (vm.lastModelName != null) "RELOAD" else "MODEL HUB",
                onClick = {
                    vm.dismissUnloadBanner()
                    vm.dismissIdleUnloaded()
                    if (vm.lastModelName != null) vm.reloadLastModel() else onOpenModelHub()
                },
                variant = V4ButtonVariant.GHOST,
                compact = true,
            )
            V4IconButton(
                LbIcons.Close,
                "Dismiss unloaded notice",
                onClick = {
                    vm.dismissUnloadBanner()
                    vm.dismissIdleUnloaded()
                },
                iconSize = 14.dp,
            )
        }
        V4Divider()
    }
}

// ----------------------------------------------------------------- empty state

@Composable
private fun EmptyConversation(
    modelLoaded: Boolean,
    onPrompt: (String) -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val prompts = listOf(
        "Explain the trade-offs of Q8_0 KV cache on mobile GPUs.",
        "Draft a terse incident note for a Vulkan fallback to CPU.",
        "Summarise this document into five architectural decisions.",
    )
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CantileverSlice(size = 44.dp)
        Spacer(Modifier.height(14.dp))
        Text("NEW WORKSPACE", style = V4Type.displayLgMobile, color = palette.onSurface)
        Text(
            "Local GGUF · no telemetry · your drafts stay on this device",
            style = V4Type.bodySm,
            color = palette.onSurfaceVariant,
        )
        // A136: an empty workspace without a loaded model states the escape instead
        // of offering prompts that would immediately fail.
        if (!modelLoaded) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "NO MODEL LOADED",
                    style = V4Type.monoSm,
                    color = v4StatusInk(V4Tone.WARNING),
                    modifier = Modifier.weight(1f),
                )
                V4Button("OPEN MODEL HUB", onOpenModelHub, variant = V4ButtonVariant.GHOST, compact = true)
            }
        }
        Spacer(Modifier.height(20.dp))
        V4SectionRule("Suggested prompts")
        prompts.forEachIndexed { index, prompt ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .v4StaggerEnter(index)
                    .clickable { onPrompt(prompt) }
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(prompt, style = V4Type.bodyMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
            V4Divider()
        }
        Spacer(Modifier.weight(1f))
        V4Button(
            "MODEL HUB →",
            onOpenModelHub,
            variant = V4ButtonVariant.OUTLINE,
            modifier = Modifier.fillMaxWidth(),
        )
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
            // A48: the edit surface locks to the accent for the whole edit session.
            Box(Modifier.fillMaxWidth().border(2.dp, palette.primary)) {
                V4Field(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = 120.dp,
                    singleLine = false,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button("SAVE", { onSave(draft) }, compact = true, enabled = draft.isNotBlank())
                V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
            }
        }
    }
}

// --------------------------------------------------------------- speech output

/**
 * A54/A111–A115: the read-aloud transport, driven only by controller state.
 *
 * The rule is an acknowledgement that a session is open, never a position: the
 * speech controller exposes no offset or duration, so no percentage is drawn.
 */
@Composable
private fun SpeechPlaybackBar(
    speaking: Boolean,
    preparing: Boolean,
    paused: Boolean,
    needsInstall: Boolean,
    notice: String?,
    onStop: () -> Unit,
    onInstall: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    if (!speaking && notice == null) return
    val palette = LocalV4Palette.current
    val label = when {
        needsInstall -> "VOICE DATA MISSING"
        preparing -> "PREPARING VOICE"
        paused -> "PAUSED · AUDIO FOCUS HELD"
        else -> "READING ALOUD"
    }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .v4RuleDraw(drawn = speaking && !preparing)
                .background(if (needsInstall) v4StatusInk(V4Tone.WARNING) else palette.primary),
        )
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = if (needsInstall) v4StatusInk(V4Tone.WARNING) else palette.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (needsInstall) {
                V4Chip("INSTALL", selected = false, onClick = onInstall)
            }
            if (speaking) {
                V4Button("STOP", onStop, variant = V4ButtonVariant.GHOST, compact = true)
            }
        }
        notice?.let { message ->
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message,
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                V4Chip("DISMISS", selected = false, onClick = onDismissNotice)
            }
        }
    }
}

/** Opens the platform's offline voice installer; does nothing if unavailable. */
private fun installTtsVoice(context: android.content.Context) {
    val intent = Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
    runCatching { context.startActivity(intent) }
}

/** A111 recovery: the app's own permission page, not a second system prompt. */
private fun openAppSettings(context: android.content.Context) {
    val intent = Intent(
        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
    runCatching { context.startActivity(intent) }
}
