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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.v4RuleDraw
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import kotlinx.coroutines.launch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.engine.ThermalGuard
import com.littlebit.chat.engine.ThinkBlocks
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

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
@OptIn(ExperimentalLayoutApi::class)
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
    val sessionId = state.activeSessionId
    val listState = key(sessionId) { rememberLazyListState() }
    var positionedAtLatest by rememberSaveable(sessionId) { mutableStateOf(false) }
    var pendingSendScroll by remember { mutableStateOf(false) }
    var modelControlOpen by rememberSaveable { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    val hasOlderMessages = vm.hasOlderMessages
    val scope = rememberCoroutineScope()
    // A53: the title stays, the subtitle goes once the transcript is scrolled, so
    // the reading column regains that line instead of pinning stale context.
    val listScrolled by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    // The edit target is the message id, not its position: a committed reply can
    // trim the loaded list and shift every later index.
    var editingId by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    // A160: the Reading tab's saved size applies to message bodies; the system
    // font scale still stacks on top of it.
    val bodySize = vm.settings.font.sp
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
    val speechClauseProgress by tts.clauseProgress.collectAsState()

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
        if (vm.dictating) {
            vm.stopDictation()
        } else if (granted) {
            // Permission granted outside the dialog (app settings) still retires a
            // stale denial notice.
            micDenied = false
            vm.startDictation()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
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
                delay(1000.milliseconds)
                elapsedSeconds = ((System.currentTimeMillis() - busySince) / 1000L).toInt()
            }
        }
    }

    // Start at the newest message once the list exists, scroll to newly accepted sends,
    // and follow updates only while the reader remains near the tail.
    LaunchedEffect(sessionId, state.messages.size, state.stream.length, state.busy, pendingSendScroll, imeVisible) {
        if (!positionedAtLatest && state.messages.isNotEmpty()) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
            val newestMessage = state.messages.lastIndex + if (hasOlderMessages) 1 else 0
            listState.scrollToItem(newestMessage)
            positionedAtLatest = true
        } else if (pendingSendScroll && state.messages.isNotEmpty()) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
            val layout = listState.layoutInfo
            val target = (layout.totalItemsCount - 1).coerceAtLeast(0)
            if (motion.reduced) listState.scrollToItem(target) else listState.animateScrollToItem(target)
            pendingSendScroll = false
            positionedAtLatest = true
        } else if (positionedAtLatest && !listState.isScrollInProgress) {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
            if (lastVisible.index >= layout.totalItemsCount - 2) {
                val target = (layout.totalItemsCount - 1).coerceAtLeast(0)
                val viewportH = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(0)
                if (lastVisible.index == target && lastVisible.size > viewportH && viewportH > 0) {
                    listState.scrollToItem(target, (lastVisible.size - viewportH).coerceAtLeast(0))
                } else if (motion.reduced || state.streaming) {
                    // During active token streaming, jump without spawning a new
                    // scroll animation coroutine on every 32 ms flush.
                    listState.scrollToItem(target)
                } else {
                    listState.animateScrollToItem(target)
                }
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
                compact = listScrolled,
                actions = {
                    // A22: the edition badge flips to its other face when the
                    // session moves between the offline engine and the cloud path.
                    EditionBadge(standard = vm.cloudMode && !vm.isLoaded)
                    // Preserved model-control chip icon -> quick model switch / Hub / Engine settings.
                    V4IconButton(
                        LbIcons.ModelControl,
                        "Model controls",
                        onClick = { modelControlOpen = true },
                    )
                    // Existing header Settings gear -> opens the normal Settings interface.
                    V4IconButton(
                        LbIcons.Settings,
                        "Settings",
                        onClick = onOpenSettings,
                    )
                    // A78: the theme control turns half a revolution as the
                    // polarity flips, so the edition change is legible on the
                    // control itself, synchronised with the theme cinematic.
                    val themeTurn = remember { Animatable(0f) }
                    LaunchedEffect(palette.isDark) {
                        if (motion.reduced) return@LaunchedEffect
                        themeTurn.snapTo(0f)
                        themeTurn.animateTo(1f, tween(motion.duration(460), easing = V4Ease.Arch))
                    }
                    Box(Modifier.graphicsLayer { rotationZ = 180f * themeTurn.value }) {
                        V4IconButton(
                            LbIcons.Theme,
                            "Switch theme edition",
                            onClick = { onToggleTheme(Offset(0f, 0f)) },
                        )
                    }
                },
            )
        }

        UnloadNotice(vm, onOpenModelHub)

        Box(Modifier.weight(1f)) {
            // A21: a new chat empties the workspace, so one rule travels down the
            // old measure and fades, read in draw and skipped under reduced motion.
            val clearSweep = remember { Animatable(1f) }
            var previousSession by remember { mutableStateOf(state.activeSessionId) }
            LaunchedEffect(state.activeSessionId) {
                val switched = state.activeSessionId != previousSession
                previousSession = state.activeSessionId
                if (switched && !motion.reduced) {
                    clearSweep.snapTo(0f)
                    clearSweep.animateTo(1f, tween(motion.duration(360), easing = V4Ease.Struct))
                }
            }
            // An error on an otherwise empty conversation must still be visible:
            // it is rendered as an item of the list branch below.
            if (state.messages.isEmpty() && state.stream.isEmpty() && !state.busy && state.chatError == null) {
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
                    if (hasOlderMessages) {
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
                                bodySize = bodySize,
                                editing = editingId == message.id,
                                onCopy = { clipboard.setText(AnnotatedString(message.visibleContent)) },
                                onEdit = {
                                    editingId = message.id
                                    editDraft = message.visibleContent
                                },
                                onDelete = { vm.removeMessage(index) },
                            )
                        } else {
                            val split = remember(message.visibleContent) {
                                ThinkBlocks.split(message.visibleContent)
                            }
                            val copyable = split.answer.ifBlank { split.think.orEmpty() }
                            val persistedThinking = remember(message.id, message.activeVariant, message.timing, message.variants) {
                                val variantTiming = if (message.variants.isNotEmpty()) {
                                    com.littlebit.chat.data.db.ChatSql.timingFromJson(
                                        message.variants[message.activeVariant.coerceIn(message.variants.indices)].timingJson,
                                    )
                                } else {
                                    null
                                }
                                (variantTiming ?: message.timing)?.thinkingSeconds
                            }
                            val ownedThinkingSeconds = persistedThinking ?: if (
                                vm.lastThinkingOwner == (message.id to message.activeVariant)
                            ) {
                                vm.lastThinkingSeconds
                            } else {
                                null
                            }
                            AssistantTurn(
                                message = message,
                                index = index,
                                bodySize = bodySize,
                                speaking = speakingId == message.id,
                                isLast = index == state.messages.lastIndex,
                                thinkingSeconds = ownedThinkingSeconds,
                                onCopy = { clipboard.setText(AnnotatedString(copyable)) },
                                onRetry = { vm.regenerate(index) },
                                onContinue = { vm.continueReply(index) },
                                onDelete = { vm.removeMessage(index) },
                                onEdit = {
                                    editingId = message.id
                                    editDraft = copyable.ifBlank { message.visibleContent }
                                },
                                onListen = { vm.speak(message.id, copyable) },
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
                                reasoningText = state.streamReasoning,
                                answerText = state.streamAnswer,
                                hasSplit = state.streamHasSplit,
                                bodySize = bodySize,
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
            Box(
                Modifier.matchParentSize().drawWithContent {
                    val progress = clearSweep.value
                    if (progress > 0f && progress < 1f) {
                        val y = size.height * progress
                        drawLine(
                            color = palette.primary.copy(alpha = (1f - progress) * 0.5f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                },
            )

            // A27: the jump-to-latest control is an overlay above the list, never a
            // LazyListScope child. Reading it through derivedStateOf means a scroll
            // re-evaluates one boolean instead of recomposing the conversation.
            val atTail by remember(listState) {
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
            progress = speechClauseProgress,
            preparing = speechPreparing,
            paused = speechPaused,
            needsInstall = speechNeedsInstall,
            notice = speechNotice,
            onStop = vm::stopSpeaking,
            onInstall = { installTtsVoice(context) },
            onDismissNotice = { tts.dismissMessage() },
        )

        // A133: a failure thrown by the inference dispatcher itself cannot be
        // retried by the next tap, so the composer is replaced by a lock surface
        // with an explicit recovery. It lifts as soon as a model is loaded again.
        val engineLock = vm.engineFailure?.takeIf { !vm.isLoaded }
        if (engineLock != null) {
            EngineLockSurface(
                failure = engineLock,
                canReload = vm.lastModelName != null,
                onRecover = {
                    vm.dismissEngineFailure()
                    if (vm.lastModelName != null) vm.reloadLastModel() else onOpenModelHub()
                },
                onModelHub = {
                    vm.dismissEngineFailure()
                    onOpenModelHub()
                },
                onDismiss = vm::dismissEngineFailure,
            )
        } else {
            Composer(
                vm = vm,
                onAcceptedSend = { pendingSendScroll = true },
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
    }

    if (modelControlOpen) {
        ChatModelControlDialog(
            vm = vm,
            onDismiss = { modelControlOpen = false },
            onOpenModelHub = { modelControlOpen = false; onOpenModelHub() },
            onOpenControls = { modelControlOpen = false; onOpenControls() },
            onOpenSettings = { modelControlOpen = false; onOpenSettings() },
        )
    }

    editingId?.let { id ->
        EditMessageSheet(
            initial = editDraft,
            onDismiss = { editingId = null },
            onSave = { text ->
                // Keep the sheet open on a refused edit so the draft is not lost.
                val saved = vm.editMessageById(id, text)
                if (saved) editingId = null
                saved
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
    bodySize: androidx.compose.ui.unit.TextUnit,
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
            .padding(top = 6.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        val bubbleShape = RoundedCornerShape(18.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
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
            Box(
                Modifier
                    .widthIn(max = 316.dp)
                    // A48: the turn under edit is locked by a 2.dp primary edge, so the
                    // sheet and the prompt it edits stay visually bound.
                    .then(
                        if (editing) {
                            Modifier.border(2.dp, palette.primary, bubbleShape)
                        } else {
                            Modifier
                        },
                    )
                    .background(palette.surfaceLow, bubbleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    text = message.visibleContent,
                    style = V4Type.bodyLg.copy(fontSize = bodySize),
                    color = palette.onSurface,
                )
            }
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
    bodySize: androidx.compose.ui.unit.TextUnit,
    speaking: Boolean,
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
    var reasoningOpen by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val split = remember(message.visibleContent) { ThinkBlocks.split(message.visibleContent) }
    val reasoning = split.think?.takeIf { it.isNotBlank() }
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
            delay(1200.milliseconds)
            copied = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .v4StaggerEnter(index.coerceAtMost(6))
            .padding(top = 4.dp, bottom = 10.dp),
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
                            },
                        ),
                        V4GridAction("Edit", onClick = { menu = false; onEdit() }),
                        V4GridAction("Continue", onClick = { menu = false; onContinue() }),
                        V4GridAction("Regenerate", onClick = { menu = false; onRetry() }),
                        V4GridAction(
                            // The label follows the controller's active utterance, so a
                            // finished or replaced reply cannot keep claiming "Stop reading".
                            if (speaking) "Stop reading" else "Read aloud",
                            onClick = {
                                menu = false
                                if (speaking) onStopListen() else onListen()
                            },
                        ),
                        V4GridAction("Inspect prompt", onClick = { menu = false; onOpenInspector() }),
                        V4GridAction("Delete", tone = V4Tone.ERROR, onClick = { menu = false; onDelete() }),
                    ),
                    onDismiss = { menu = false },
                )
            }
        }

        if (reasoning != null) {
            val label = if (thinkingSeconds != null && thinkingSeconds > 0.0) {
                "REASONING · ${String.format(java.util.Locale.getDefault(), "%.1f", thinkingSeconds)}s"
            } else {
                "REASONING"
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { reasoningOpen = !reasoningOpen }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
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
                    reasoning,
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLow.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
        Spacer(Modifier.height(4.dp))
        if (split.answer.isNotEmpty()) {
            V4Markdown(split.answer, bodySize = bodySize)
        } else if (reasoning != null) {
            Text(
                "Reasoning captured above; no final answer text emitted.",
                style = V4Type.bodySm,
                color = palette.onSurfaceVariant,
            )
        }
        if (message.cutOff) {
            Spacer(Modifier.height(4.dp))
            Text("REPLY CUT OFF", style = V4Type.monoSm, color = v4StatusInk(V4Tone.WARNING))
        }
        if (message.sources.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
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
    }
}

@Composable
private fun StreamingTurn(
    text: String,
    reasoningText: String,
    answerText: String,
    hasSplit: Boolean,
    bodySize: androidx.compose.ui.unit.TextUnit,
    cancelling: Boolean,
    elapsedSeconds: Int,
    onStop: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val split = if (hasSplit) {
        ThinkBlocks.Split(
            think = reasoningText.trim().takeIf { it.isNotEmpty() },
            answer = answerText,
        )
    } else {
        remember(text) { ThinkBlocks.split(text, streaming = true) }
    }
    val reasoning = split.think?.takeIf { it.isNotBlank() }
    var reasoningExpanded by remember { mutableStateOf(false) }
    // One-shot entrance only: never flash whole-message alpha on every token delta.
    val reveal = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (motion.reduced) {
            reveal.snapTo(1f)
        } else {
            reveal.animateTo(1f, tween(motion.duration(140), easing = V4Ease.Struct))
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = reveal.value }
            .padding(top = 8.dp, bottom = 8.dp),
    ) {
        // A59: the first token replaces the processing block and ignites this rule.
        Box(Modifier.fillMaxWidth().height(2.dp).v4RuleDraw().background(palette.primary))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    cancelling -> "CANCELLING"
                    split.answer.isEmpty() && reasoning != null -> "REASONING"
                    else -> "STREAMING"
                },
                style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                color = if (cancelling) v4StatusInk(V4Tone.WARNING) else palette.primary,
            )
            Spacer(Modifier.width(8.dp))
            V4ProcessingBars(active = !cancelling)
            Spacer(Modifier.weight(1f))
            Text("${elapsedSeconds}s", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        }
        if (reasoning != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { reasoningExpanded = !reasoningExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "REASONING CHANNEL",
                    style = V4Type.control.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (reasoningExpanded || split.answer.isEmpty()) LbIcons.ChevronDown else LbIcons.ChevronRight,
                    contentDescription = if (reasoningExpanded) "Collapse live reasoning" else "Expand live reasoning",
                    tint = palette.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (reasoningExpanded || split.answer.isEmpty()) {
                Text(
                    text = reasoning,
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                    maxLines = if (reasoningExpanded) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLow.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        if (split.answer.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            V4Markdown(split.answer, bodySize = bodySize, streaming = true)
        }
        Spacer(Modifier.height(8.dp))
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
    onAcceptedSend: () -> Unit,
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
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val state by vm.uiState.collectAsState()
    var toolsOpen by remember { mutableStateOf(false) }
    // A33: the send glyph recoils once when the message is committed.
    val sendScope = rememberCoroutineScope()
    val sendScale = remember { Animatable(1f) }
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)

    fun submitMessage() {
        if (state.busy) return
        if (vm.send()) {
            if (!motion.reduced) {
                sendScope.launch {
                    sendScale.snapTo(0.82f)
                    sendScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 700f))
                }
            }
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            onAcceptedSend()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.background)
            .windowInsetsPadding(bottomInsets)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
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

            // A send is valid with text, with an attachment, or with a draft carried
            // across a model reload; the view model makes the final call.
            val canDispatch = state.canDispatch
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceLow, RoundedCornerShape(24.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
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
                        placeholder = if (vm.isLoaded || vm.cloudMode) "Message LittleBit…" else "Draft a message · load a model to send",
                        minHeight = 44.dp,
                        // Drafting is independent of the engine: an idle unload must not
                        // lock the field the next question is typed into.
                        enabled = true,
                        showUnderline = false,
                        keyboardActions = KeyboardActions(onSend = { submitMessage() }),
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
                            onClick = ::submitMessage,
                            // Attachment-only turns and a draft carried across a model
                            // reload are valid; the view model validates, not the button.
                            selected = canDispatch,
                            enabled = canDispatch,
                            iconSize = 18.dp,
                        )
                    }
                }
            }
            if (vm.used > 0 && vm.capacity > 0 && vm.settings.showContextBar) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                "CHAT & ADVANCED SETTINGS →",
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
    val motion = LocalV4Motion.current
    // A70: the model leaving memory is announced by one rule sweeping across the
    // notice, read in draw so the banner costs no recomposition while it runs.
    val unloadSweep = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!motion.reduced) {
            unloadSweep.animateTo(1f, tween(motion.duration(420), easing = V4Ease.Arch))
        }
    }
    Column(
        Modifier.drawBehind {
            val progress = unloadSweep.value
            if (progress > 0f && progress < 1f) {
                drawLine(
                    color = palette.primary.copy(alpha = (1f - progress) * 0.6f),
                    start = Offset(0f, 0f),
                    end = Offset(size.width * progress, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        },
    ) {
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

/**
 * A133: the composer is unavailable while the inference dispatcher holds a
 * failure. Every control is a text action, so nothing spins (A135) while the
 * engine is in an unknown state.
 */
@Composable
private fun EngineLockSurface(
    failure: String,
    canReload: Boolean,
    onRecover: () -> Unit,
    onModelHub: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceLow)
            .windowInsetsPadding(bottomInsets),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        V4StructuralRule()
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                "ENGINE LOCKED",
                style = V4Type.control.copy(fontSize = 10.sp, letterSpacing = 1.sp),
                color = v4StatusInk(V4Tone.ERROR),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                failure,
                style = V4Type.bodySm,
                color = palette.onSurface,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V4Button(
                    if (canReload) "RETRY LOAD" else "MODEL HUB",
                    onRecover,
                    variant = V4ButtonVariant.PRIMARY,
                    compact = true,
                )
                V4Chip("MODEL HUB", selected = false, onClick = onModelHub)
                Spacer(Modifier.weight(1f))
                V4Chip("DISMISS", selected = false, onClick = onDismiss)
            }
        }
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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CantileverSlice(size = 40.dp)
        Spacer(Modifier.height(6.dp))
        Text("LittleBit Chat", style = V4Type.headlineLg, color = palette.onSurface)
        Text(
            "Local GGUF · no telemetry · drafts stay on this device",
            style = V4Type.bodySm,
            color = palette.onSurfaceVariant,
        )
        // A136/A07: an empty workspace without a loaded model states the escape
        // instead of offering prompts that would immediately fail, and the alert
        // drops in rather than appearing mid-layout.
        if (!modelLoaded) {
            val localMotion = LocalV4Motion.current
            var alertShown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { alertShown = true }
            val alertEnter by animateFloatAsState(
                targetValue = if (alertShown) 1f else 0f,
                animationSpec = tween(if (localMotion.reduced) 0 else 180),
                label = "no-model-drop",
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = (1f - alertEnter) * -10.dp.toPx()
                        alpha = alertEnter
                    },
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
        Spacer(Modifier.height(10.dp))
        V4SectionRule("Suggested prompts")
        prompts.forEachIndexed { index, prompt ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .v4StaggerEnter(index)
                    .clickable { onPrompt(prompt) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(prompt, style = V4Type.bodyMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
    }
}

// ------------------------------------------------------------ edit message

@Composable
private fun EditMessageSheet(initial: String, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    val palette = LocalV4Palette.current
    var draft by remember(initial) { mutableStateOf(initial) }
    var rejected by remember(initial) { mutableStateOf(false) }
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
                V4Button(
                    "SAVE",
                    { rejected = !onSave(draft) },
                    compact = true,
                    enabled = draft.isNotBlank(),
                )
                V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
            }
            if (rejected) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "NOT SAVED · generation is busy or this turn no longer exists",
                    style = V4Type.monoSm,
                    color = v4StatusInk(V4Tone.WARNING),
                )
            }
        }
    }
}

// --------------------------------------------------------------- speech output

/**
 * A22: both faces of the edition badge read the same state as the header
 * subtitle. The flip is a half turn: the outgoing face folds edge-on before the
 * incoming one unfolds, and reduced motion swaps the text without the turn.
 */
@Composable
private fun EditionBadge(standard: Boolean) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val turn = remember { Animatable(0f) }
    var face by remember { mutableStateOf(standard) }
    LaunchedEffect(standard) {
        if (standard == face) return@LaunchedEffect
        if (motion.reduced) {
            face = standard
            return@LaunchedEffect
        }
        turn.animateTo(1f, tween(120, easing = V4Ease.Exit))
        face = standard
        turn.snapTo(-1f)
        turn.animateTo(0f, tween(180, easing = V4Ease.Arch))
    }
    Box(Modifier.padding(horizontal = 2.dp)) {
        Text(
            if (face) "STANDARD" else "OFFLINE",
            style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
            color = if (face) palette.onSurfaceVariant else palette.primary,
            modifier = Modifier
                .graphicsLayer {
                    rotationY = 90f * turn.value
                    cameraDistance = 12f * density
                }
                .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun ChatModelControlDialog(
    vm: ChatViewModel,
    onDismiss: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenControls: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val linked = vm.linkedModels
    val currentModel = vm.modelName?.let(::modelLabel)
        ?: vm.lastModelName?.let { "${modelLabel(it)} (unloaded)" }
        ?: "No model loaded"
    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MODEL CONTROL", style = V4Type.titleSm, color = palette.onSurface, modifier = Modifier.weight(1f))
                V4IconButton(LbIcons.Close, "Close model control", onDismiss, iconSize = 16.dp)
            }
            Spacer(Modifier.height(6.dp))
            V4SettingGroup(title = "Active engine") {
                Text(currentModel, style = V4Type.bodyMd, color = palette.onSurface)
                Text(
                    when {
                        vm.isLoaded -> "${vm.activeBackendLabel} · context ${vm.used} / ${vm.capacity}"
                        vm.pocket.chatReady -> "Pocket Station · ${vm.pocket.paired.size} worker(s) · context ${vm.used} / ${vm.capacity}"
                        vm.cloudMode && vm.cloudSupported -> "Standard Cloud routing · ${vm.settings.cloudModel.ifBlank { "select model" }}"
                        vm.lastModelName != null -> "Idle unloaded · tap Reload or switch weights"
                        else -> "Import or select a GGUF model to begin"
                    },
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                )
                if (!vm.isLoaded && vm.lastModelName != null) {
                    Spacer(Modifier.height(6.dp))
                    V4Button(
                        "RELOAD LAST MODEL",
                        onClick = {
                            onDismiss()
                            vm.reloadLastModel()
                        },
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (linked.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                V4SettingGroup(title = "Quick switch") {
                    Column(Modifier.fillMaxWidth()) {
                        linked.take(5).forEach { (path, name) ->
                            val active = path == vm.activeModelPath
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !active && !vm.busy) {
                                        onDismiss()
                                        runCatching { vm.loadModelFromUri(path.toUri()) }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .background(if (active) palette.primary else palette.outline),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    name,
                                    style = V4Type.bodySm,
                                    color = if (active) palette.primary else palette.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (active) {
                                    Text("ACTIVE", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            V4Button(
                "OPEN MODEL HUB →",
                onClick = onOpenModelHub,
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "CHAT SETTINGS",
                    onClick = onOpenControls,
                    variant = V4ButtonVariant.GHOST,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                V4Button(
                    "APP SETTINGS",
                    onClick = onOpenSettings,
                    variant = V4ButtonVariant.GHOST,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * A54/A111–A115: the read-aloud transport, driven only by controller state.
 *
 * The rule is an acknowledgement that a session is open, never a position: the
 * speech controller exposes no offset or duration, so no percentage is drawn.
 */
@Composable
private fun SpeechPlaybackBar(
    speaking: Boolean,
    progress: Float,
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
        // A54: the fill is the platform engine's own word position inside the
        // current clause (onRangeStart), so the bar reports real playback instead
        // of a decorative sweep. The entrance rule still acknowledges the session.
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .v4RuleDraw(drawn = speaking && !preparing)
                .background(palette.outline.copy(alpha = 0.35f)),
        ) {
            if (speaking && !preparing && !needsInstall) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(palette.primary),
                )
            }
        }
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
