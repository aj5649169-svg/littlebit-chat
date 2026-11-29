package com.littlebit.chat.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.engine.ThermalGuard
import com.littlebit.chat.engine.ThinkBlocks
import kotlinx.coroutines.delay

private val Suggestions = mapOf(
    "Summarize" to "Summarize the following text: ",
    "Explain simply" to "Explain this in simple terms: ",
    "Debug code" to "Help me debug this code: ",
    "Write" to "Help me write ",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    onMenu: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val listState = rememberLazyListState()
    var autoScrollEnabled by remember(vm.currentSession?.id) { mutableStateOf(true) }
    var touchingList by remember { mutableStateOf(false) }
    // Reading layoutInfo through a derived state keeps scrolling out of
    // composition: the FAB only recomposes when "at the bottom" flips.
    val atBottom by remember(listState, vm.currentSession?.id) {
        derivedStateOf { !listState.canScrollForward }
    }
    val manualScroll = remember(listState, vm.currentSession?.id) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Track the position after actual drag/fling movement. Content
                // growth alone can move the sentinel without changing intent.
                if (consumed.y != 0f) autoScrollEnabled = !listState.canScrollForward
                return Offset.Zero
            }
        }
    }
    val totalItemCount =
        (if (vm.chatError != null) 1 else 0) +
            (if (vm.hasOlderMessages) 1 else 0) +
            vm.currentMessages.size +
            (if (vm.streamActive) 1 else 0) +
            (if (vm.currentMessages.isEmpty() && !vm.streamActive) 1 else 0) + 1

    LaunchedEffect(listState, vm.currentSession?.id, totalItemCount) {
        // Layout, including IME resize, tells us when the sentinel moves out
        // of reach. No token text is observed by the screen scaffold.
        snapshotFlow {
            autoScrollEnabled && !touchingList && !listState.isScrollInProgress &&
                listState.canScrollForward
        }.collect { follow ->
            if (follow && autoScrollEnabled && !touchingList && !listState.isScrollInProgress)
                listState.scrollToItem(totalItemCount - 1)
        }
    }

    val scrollScope = rememberCoroutineScope()
    var actionIndex by remember(vm.currentSession?.id) { mutableStateOf<Int?>(null) }
    val buzz = hapticAction()
    actionIndex?.let { MessageActions(vm, it) { actionIndex = null } }
    Scaffold(
        floatingActionButton = {
            AnimatedVisibility(!atBottom) {
                androidx.compose.material3.SmallFloatingActionButton(shape = CircleShape, onClick = {
                    autoScrollEnabled = true
                    scrollScope.launch { listState.animateScrollToItem(totalItemCount - 1) }
                }) { Icon(Icons.Default.KeyboardArrowDown, "Jump to bottom") }
            }
        },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    ModelSelectorPill(
                        modelName = vm.modelName ?: vm.lastModelName?.let { "Reload " + modelTitle(it) },
                        loaded = vm.isLoaded,
                        status = when { vm.isPrefilling && vm.promptDecoded -> "Starting reply"; vm.isPrefilling -> "Reading history"; vm.streamActive -> "Writing"; vm.isLoaded -> if (vm.isUsingVulkan) "Vulkan" else "CPU"; else -> "Model Hub" },
                        onClick = if (!vm.isLoaded && vm.lastModelName != null) vm::reloadLastModel else onOpenModelHub,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onMenu) {
                        Icon(Icons.Default.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    IconButton(onClick = vm::newChatFromMeter) { Icon(Icons.Default.Add, "New chat") }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = { InputBar(vm) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
                .nestedScroll(manualScroll)
                .pointerInput(listState) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touchingList = true
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            touchingList = false
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (vm.chatError != null) {
                item(key = "chat-error") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                vm.chatError.orEmpty(),
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = vm::dismissChatError) { Text("Dismiss") }
                        }
                    }
                }
            }
            if (vm.hasOlderMessages) {
                item(key = "older-messages") {
                    TextButton(
                        onClick = {
                            autoScrollEnabled = false
                            vm.loadEarlierMessages()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Load earlier messages") }
                }
            }
            items(
                count = vm.currentMessages.size,
                key = { index -> vm.messageKey(index) },
            ) { index ->
                if (vm.streamActive && vm.regeneratingIndex == index) return@items
                val message = vm.currentMessages[index]
                MessageRow(
                    message = message,
                    messageKey = vm.messageKey(index),
                    actions = { buzz(); if (vm.streamActive) autoScrollEnabled = false; actionIndex = index },
                    isLast = index == vm.currentMessages.size - 1,
                    showStats = index == vm.currentMessages.size - 1 && !vm.streamActive,
                    index = index,
                    vm = vm,
                )
                if (message.sources.isNotEmpty() || message.searchQuery.isNotBlank()) {
                    var expanded by remember(message) { mutableStateOf(false) }
                    TextButton(onClick = { expanded = true }) {
                        Text(if (message.sources.isEmpty()) "Searched · ${message.searchQuery}" else "Sources · ${message.sources.size}")
                    }
                    if (expanded) SourcesSheet(message) { expanded = false }
                }
            }
            if (vm.searchQuery.isNotEmpty()) item { Text("Searching web… ${vm.searchQuery}", modifier = Modifier.padding(12.dp)) }
            if (vm.streamActive) {
                item(key = "streaming") { StreamingRow(vm) }
            }
            if (vm.currentMessages.isEmpty() && !vm.streamActive) {
                item(key = "empty") {
                    Box(Modifier.fillParentMaxSize()) {
                        EmptyState(
                            modelLoaded = vm.isLoaded,
                            onOpenModelHub = onOpenModelHub,
                            onSuggestion = vm::onInputChange,
                            lastModelName = vm.lastModelName,
                            onReloadLastModel = vm::reloadLastModel,
                        )
                    }
                }
            }
            item(key = "bottom_spacer") { Spacer(Modifier.height(1.dp)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: ChatMessage,
    messageKey: String,
    actions: () -> Unit,
    isLast: Boolean,
    showStats: Boolean,
    index: Int,
    vm: ChatViewModel,
) {
    val isUser = message.role == "user"
    Box(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = actions),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (isUser) {
            Text(
                text = message.content,
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = vm.settings.font.sp,
            )
        } else {
            val split = remember(message.visibleContent) { ThinkBlocks.split(message.visibleContent) }
            Column(
                modifier = Modifier
                    .fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
            ) {
                SelectionContainer {
                    Column {
                        if (split.think != null) {
                            ThinkAccordion(split.think)
                        }
                        if (split.answer.isNotBlank()) MarkdownText(split.answer)
                    }
                }
                // Swipe picker: only once a reply has been regenerated, and only
                // on the live reply where regenerate is reachable.
                if (isLast && message.hasSwipes) {
                    VariantSwitcher(
                        active = message.activeVariant + 1,
                        total = message.variantCount,
                        enabled = !vm.busy,
                        onPrevious = { vm.prevVariant(index) },
                        onNext = { vm.nextVariant(index) },
                    )
                }
                if (isLast && showStats) {
                    val clipboard = LocalClipboardManager.current
                    val buzz = hapticAction()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { buzz(); clipboard.setText(AnnotatedString(message.visibleContent)) }) {
                            Icon(Icons.Default.ContentCopy, "Copy reply", Modifier.size(18.dp))
                        }
                        IconButton(enabled = !vm.busy, onClick = { buzz(); vm.regenerate(vm.currentMessages.lastIndex) }) {
                            Icon(Icons.Default.Refresh, "Regenerate reply", Modifier.size(20.dp))
                        }
                        IconButton(onClick = actions) { Icon(Icons.Default.MoreVert, "More message actions") }
                        val speaking by vm.tts.speakingId.collectAsState()
                        if (speaking == messageKey) {
                            IconButton(onClick = vm::stopSpeaking) {
                                Icon(Icons.Default.Stop, "Stop reading aloud", Modifier.size(18.dp))
                            }
                        } else {
                            IconButton(onClick = { buzz(); vm.speak(messageKey, message.visibleContent) }) {
                                Icon(Icons.Default.VolumeUp, "Read reply aloud", Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.weight(1f))

                    }
                }
                message.timing?.let { Telemetry(vm, it, message.backend) }
            }
        }
    }
}

/**
 * `< 1 / 3 >` swipe picker. Deliberately quiet: a hairline pill, 36.dp targets
 * and no chrome, so it never competes with the reply it switches.
 */
@Composable
private fun VariantSwitcher(
    active: Int,
    total: Int,
    enabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    if (total < 2) return
    Row(
        modifier = Modifier
            .padding(top = 2.dp, bottom = 4.dp)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onPrevious,
            enabled = enabled && active > 1,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Previous reply",
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = "$active / $total",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        IconButton(
            onClick = onNext,
            enabled = enabled && active < total,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Next reply",
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun StreamingRow(vm: ChatViewModel) {
    val split = remember(vm.rawStream) { ThinkBlocks.split(vm.rawStream) }
    Column(
        modifier = Modifier
            .fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
    ) {
        if (vm.isPrefilling && vm.rawStream.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (vm.promptDecoded) "Waiting for first token…" else "Reading prompt… ${vm.promptProgress}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            if (split.think != null) ThinkAccordion(split.think)
            MarkdownText(split.answer)
            if (vm.settings.captionMode != "Off" && vm.lastTps > 0) Text("%.1f t/s".format(vm.lastTps), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Collapsible "Thought process" card (ChatGPT / Gemini style). */
@Composable
private fun ThinkAccordion(think: String) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Thought process",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                val rotation by androidx.compose.animation.core.animateFloatAsState(
                    if (expanded) 180f else 0f, androidx.compose.animation.core.tween(170), label = "Reasoning")
                Icon(Icons.Default.KeyboardArrowDown, modifier = Modifier.rotate(rotation),
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 6.dp)) {
                Text(
                    text = think,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                }
            }
        }
    }
}

/** Expandable source list. The searched query stays at the very top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcesSheet(message: ChatMessage, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Sources", style = MaterialTheme.typography.titleMedium)
            if (message.searchQuery.isNotBlank()) {
                Text(
                    "Searched: \"${message.searchQuery}\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (url in message.sources) MarkdownText(url)
            if (message.sources.isEmpty()) {
                Text(
                    "No source links were attached for this turn.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Live tokens/sec badge + copy button under a completed assistant reply. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(
    modelLoaded: Boolean,
    onOpenModelHub: () -> Unit,
    onSuggestion: (String) -> Unit,
    lastModelName: String?,
    onReloadLastModel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("What’s on your mind?", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (modelLoaded) {
                "On-device AI — your messages never leave this phone."
            } else {
                "Load a model to start chatting. Everything runs offline."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        if (!modelLoaded) {
            Button(onClick = onOpenModelHub) { Text("Open Model Hub") }
            if (lastModelName != null) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = onReloadLastModel) {
                    Text("Reload ${modelTitle(lastModelName)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((s, prompt) in Suggestions) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 4.dp)
                        .clickable(enabled = modelLoaded) { onSuggestion(prompt) },
                ) {
                    Text(
                        text = s,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (modelLoaded) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InputBar(vm: ChatViewModel) {
    var showSheet by remember { mutableStateOf(false) }
    val ttsMessage by vm.tts.message.collectAsState()
    val buzz = hapticAction()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attach(uri)
    }
    val sheetState = rememberModalBottomSheetState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        AnimatedVisibility(vm.attachment != null) {
            val file = vm.attachment ?: return@AnimatedVisibility
            androidx.compose.material3.InputChip(selected = true, onClick = vm::clearAttachment,
                modifier = Modifier.padding(horizontal = 14.dp),
                label = { Text(file.name + if (file.truncated) " · first 12 KiB" else "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Default.Close, "Remove attachment") })
        }
        if (vm.preWarming) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Pre-warming…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (ttsMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ttsMessage.orEmpty(),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = vm::dismissTtsMessage) { Text("Dismiss") }
                }
            }
        }
        if (vm.idleUnloaded && !vm.isLoaded) {
            StatusPill(
                text = "Model unloaded to save RAM",
                action = "Reload",
                onAction = { vm.dismissIdleUnloaded(); vm.reloadLastModel() },
                onDismiss = vm::dismissIdleUnloaded,
            )
        }
        if (vm.isLoaded && !vm.cloudMode) {
            ThermalNotice()
        }
        if (vm.settings.showContextBar && vm.isLoaded && vm.capacity > 0 && !vm.cloudMode) {
            ContextUsageBar(vm.used, vm.capacity)
        }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                TextField(
                    value = vm.input,
                    onValueChange = vm::onInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            if (vm.isLoaded) "Message" else "Load a model to chat…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    maxLines = 5,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showSheet = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Attachments and plugins")
                    }
                    Surface(
                        onClick = { buzz(); vm.updateFastMode(!vm.fastMode) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            if (vm.fastMode) "Fast" else "Think",
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (vm.cloudSupported) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            onClick = { buzz(); vm.updateCloudMode(!vm.cloudMode) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (vm.cloudMode) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                if (vm.cloudMode) "Cloud" else "Local",
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (vm.cloudMode) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (com.littlebit.chat.BuildConfig.WEB_SEARCH && !vm.cloudMode) {
                        androidx.compose.material3.IconToggleButton(checked = vm.searchOnce, enabled = !vm.busy,
                            onCheckedChange = { vm.searchOnce = it; vm.invalidateDraft() }) {
                            Icon(Icons.Default.Language, contentDescription = "Search the web for this message")
                        }
                    }
                    var estimatedTokens by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                    LaunchedEffect(vm.input) {
                        if (vm.input.isBlank()) {
                            estimatedTokens = 0
                        } else {
                            delay(120)
                            estimatedTokens = com.littlebit.chat.engine.TokenEstimator.estimate(vm.input)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (estimatedTokens > 0) {
                        Text(
                            text = "~$estimatedTokens tok",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    val canSend = !vm.busy && (
                        (vm.cloudSupported && vm.cloudMode && vm.input.isNotBlank()) ||
                            ((vm.isLoaded || vm.lastModelName != null) && (vm.input.isNotBlank() || vm.attachment != null)) ||
                            (vm.attachment == null && vm.settings.calculator && vm.input.trimStart().startsWith("/calc "))
                        )
                    Surface(
                        enabled = vm.isGenerating || canSend,
                        onClick = {
                            buzz()
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (vm.isGenerating) vm.stopGeneration() else if (canSend) vm.send()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.alpha(if (vm.isGenerating || canSend) 1f else 0.4f),
                    ) {
                        AnimatedContent(vm.isGenerating, transitionSpec = {
                            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)) togetherWith
                                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
                        }, label = "Send or stop") { generating ->
                        Icon(
                            if (generating) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                            contentDescription = if (vm.isGenerating) "Stop generation" else "Send",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(12.dp),
                        )
                        }
                    }
                }
            }
        }
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Attachments & Plugins",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                )
                SheetActionRow(
                    icon = Icons.Default.Description,
                    title = "Attach text or code file",
                    subtitle = "TXT, MD, JSON, CSV, Kotlin, Python, C++, log",
                    enabled = !vm.busy,
                ) { showSheet = false; picker.launch(arrayOf("*/*")) }
                SheetActionRow(
                    icon = Icons.Default.Notes,
                    title = "Summarize",
                    subtitle = "Condense the current draft",
                ) { vm.onInputChange("Summarize the following:\n" + vm.input); showSheet = false }
                SheetActionRow(
                    icon = Icons.Default.Lightbulb,
                    title = "Explain Simply",
                    subtitle = "Plain-language explanation",
                ) { vm.onInputChange("Explain this in simple language:\n" + vm.input); showSheet = false }
                SheetActionRow(
                    icon = Icons.Default.BugReport,
                    title = "Debug Code",
                    subtitle = "Find and explain the bug",
                ) { vm.onInputChange("Find and explain the bug in this code:\n" + vm.input); showSheet = false }
                SheetActionRow(
                    icon = Icons.Default.FormatListBulleted,
                    title = "Bullet Points",
                    subtitle = "Turn it into a clean list",
                ) { vm.onInputChange("Turn this into bullet points:\n" + vm.input); showSheet = false }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Telemetry(vm: ChatViewModel, timing: com.littlebit.chat.engine.ReplyTiming, backend: String) {
    if (vm.settings.captionMode == "Off") return
    var details by remember { mutableStateOf(false) }
    val ratio = timing.used.toFloat() / timing.capacity.coerceAtLeast(1)
    TextButton(onClick = { details = true }) {
        Text(timing.caption(vm.settings.captionMode), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (details) ModalBottomSheet(onDismissRequest = { details = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(backend, style = MaterialTheme.typography.titleLarge)
            Text("First token   %.0f ms".format(timing.firstMs))
            Text("Prompt   ${timing.promptTokens} tokens · %.1f p/s".format(timing.promptRate))
            Text("Generation   ${timing.tokens} tokens · %.1f t/s".format(timing.genRate))
            Text("Context   ${timing.used} / ${timing.capacity} tokens")
            if (vm.kvResumeMillis >= 0) Text(
                "Resumed in %.1f s (cache hit)".format(vm.kvResumeMillis / 1000.0),
                color = MaterialTheme.colorScheme.primary,
            )
            androidx.compose.material3.LinearProgressIndicator(progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (ratio >= .8f) TextButton(onClick = { details = false; vm.newChatFromMeter() }) { Text("New chat") }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Compact, non-blocking status strip above the composer. */
@Composable
private fun StatusPill(text: String, action: String, onAction: () -> Unit, onDismiss: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onAction) { Text(action, style = MaterialTheme.typography.labelMedium) }
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** "Device warm — throttling likely" pill. Never blocks: one tap dismisses it. */
@Composable
private fun ThermalNotice() {
    val context = LocalContext.current
    var level by remember { mutableStateOf(ThermalGuard.Level.NONE) }
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            val signal = ThermalGuard.read(context)
            level = ThermalGuard.classify(signal.thermalStatus, signal.headroom)
            delay(15_000)
        }
    }
    LaunchedEffect(level) { if (level == ThermalGuard.Level.NONE) dismissed = false }
    if (level != ThermalGuard.Level.NONE && !dismissed) {
        StatusPill(
            text = ThermalGuard.message(level),
            action = "Run anyway",
            onAction = { dismissed = true },
            onDismiss = null,
        )
    }
}
