package com.littlebit.chat.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.prompt.PromptAssembler
import com.littlebit.chat.engine.ReplyTiming
import com.littlebit.chat.engine.ThermalGuard
import com.littlebit.chat.engine.ThinkBlocks
import com.littlebit.chat.engine.TokenEstimator
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.MonoTelemetry
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import com.littlebit.chat.web.SearchResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Suggestions = mapOf(
    "Summarize" to "Summarize the following text: ",
    "Explain simply" to "Explain this in simple terms: ",
    "Debug code" to "Help me debug this code: ",
    "Write" to "Help me write ",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    onMenu: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImageStudio: () -> Unit = {},
    onOpenSearchSettings: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    var autoScrollEnabled by remember(vm.currentSession?.id) { mutableStateOf(true) }
    var touchingList by remember { mutableStateOf(false) }
    var showModelSwitcher by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var summaryExpanded by remember(vm.currentSession?.id) { mutableStateOf(false) }
    val reduceMotion = LocalReduceMotion.current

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
    val summaryText = vm.currentSession?.summaryText
    val hasSummary = !summaryText.isNullOrBlank()
    val totalItemCount =
        (if (vm.contextNotice != null) 1 else 0) +
            (if (vm.isSummarizing) 1 else 0) +
            (if (hasSummary) 1 else 0) +
            (if (vm.hasOlderMessages) 1 else 0) +
            vm.currentMessages.size +
            (if (vm.searchQuery.isNotEmpty()) 1 else 0) +
            (if (vm.streamActive) 1 else 0) +
            (if (vm.currentMessages.isEmpty() && !vm.streamActive) 1 else 0) + 1

    LaunchedEffect(listState, vm.currentSession?.id, totalItemCount) {
        // Layout, including IME resize, tells us when the sentinel moves out
        // of reach. No token text is observed by the screen scaffold.
        snapshotFlow {
            autoScrollEnabled && !touchingList && !listState.isScrollInProgress &&
                listState.canScrollForward
        }.collect { follow ->
            if (follow && autoScrollEnabled && !touchingList && !listState.isScrollInProgress) {
                listState.scrollToItem(totalItemCount - 1)
            }
        }
    }

    // UI-03: opening the keyboard shrinks the viewport, so the newest reply can
    // slip under the composer. Follow it only while the user is already
    // auto-scrolling, so reading back never gets yanked to the bottom.
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) {
        if (imeVisible && autoScrollEnabled && !touchingList && totalItemCount > 1) {
            listState.animateScrollToItem(totalItemCount - 1)
        }
    }

    val scrollScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var actionIndex by remember(vm.currentSession?.id) { mutableStateOf<Int?>(null) }
    var actionInitialEdit by remember(vm.currentSession?.id) { mutableStateOf(false) }
    val buzz = hapticAction()
    actionIndex?.let { idx ->
        MessageActions(vm, idx, initialEdit = actionInitialEdit) {
            actionIndex = null
            actionInitialEdit = false
        }
    }
    if (showModelSwitcher) {
        QuickModelSwitcherSheet(
            vm = vm,
            onOpenModelHub = onOpenModelHub,
            onDismiss = { showModelSwitcher = false },
        )
    }
    if (showDiagnostics) {
        DiagnosticsDialog(
            report = vm.diagnosticsReport(),
            onDismiss = { showDiagnostics = false },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            AnimatedVisibility(visible = !atBottom) {
                val borderAlpha = if (vm.streamActive) {
                    if (reduceMotion) {
                        0.85f
                    } else {
                        val pulse by rememberInfiniteTransition(label = "fab-pulse").animateFloat(
                            initialValue = 0.45f,
                            targetValue = 0.95f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(durationMillis = 1000, easing = LinearEasing),
                                repeatMode = RepeatMode.Reverse,
                            ),
                            label = "alpha",
                        )
                        pulse
                    }
                } else {
                    0f
                }
                Surface(
                    shape = CircleShape,
                    border = if (vm.streamActive) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = borderAlpha)) else null,
                    color = Color.Transparent,
                ) {
                    SmallFloatingActionButton(
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (vm.streamActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            autoScrollEnabled = true
                            scrollScope.launch { listState.animateScrollToItem(totalItemCount - 1) }
                        },
                    ) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Jump to bottom")
                    }
                }
            }
        },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    ModelSelectorPill(
                        modelName = vm.modelName ?: vm.lastModelName?.let { "Reload " + modelTitle(it) },
                        loaded = vm.isLoaded,
                        isPrefilling = vm.isPrefilling && !vm.promptDecoded,
                        status = when {
                            vm.isPrefilling && vm.promptDecoded -> "Starting reply"
                            vm.isPrefilling -> "Reading history"
                            vm.streamActive -> "Writing"
                            vm.isLoaded -> if (vm.isUsingVulkan) "Vulkan" else "CPU"
                            vm.cloudSupported && vm.cloudMode -> "Cloud API"
                            else -> "Switch or load"
                        },
                        onClick = { showModelSwitcher = true },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onMenu) {
                        Icon(Icons.Default.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    if (vm.studioBusy || vm.studioResult != null) {
                        Surface(
                            onClick = onOpenImageStudio,
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (vm.studioBusy) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    Icons.Default.Image,
                                    contentDescription = "Open Image Studio",
                                    modifier = Modifier.size(16.dp),
                                    tint = if (vm.studioBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (vm.studioBusy) "${(vm.studioState.progressFraction * 100f).toInt().coerceIn(0, 99)}%" else "Studio",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = if (vm.studioBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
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
        bottomBar = {
            Column {
                // STAB-00-C: critical errors live immediately above the
                // composer. The old banner was the first LazyColumn item, so
                // auto-scroll could move it outside the viewport entirely.
                ChatErrorBanner(vm = vm, onDiagnostics = { showDiagnostics = true })
                InputBar(vm = vm, onOpenModelHub = onOpenModelHub, onOpenSearchSettings = onOpenSearchSettings)
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .nestedScroll(manualScroll)
                .pointerInput(listState) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touchingList = true
                        try {
                            // Kotlin does not carry a `do`-body declaration into
                            // its `while` condition, so the loop is an explicit
                            // break instead of a do/while.
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                if (event.changes.none { it.pressed }) break
                            }
                        } finally {
                            touchingList = false
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (vm.contextNotice != null) {
                item(key = "context-notice") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                vm.contextNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (vm.canCompactNow) {
                                    TonalPillButton(
                                        text = "Compact chat",
                                        primary = true,
                                        enabled = !vm.busy,
                                        onClick = { vm.summarizeChat(force = true) },
                                    )
                                }
                                TonalPillButton(text = "Dismiss", onClick = vm::dismissContextNotice)
                            }
                        }
                    }
                }
            }
            if (vm.isSummarizing) {
                item(key = "compacting") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            "Folding older turns into memory…",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // CTX-04: a 48 dp Cancel that always resets the row.
                        TonalPillButton(text = "Cancel", onClick = vm::cancelCompaction)
                    }
                }
            }
            if (hasSummary) {
                item(key = "summary-pill") {
                    val turns = (vm.currentSession?.summarizedUntilOrdinal ?: 0).coerceAtLeast(0)
                    Surface(
                        onClick = { summaryExpanded = !summaryExpanded },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Context summarized · $turns turns",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (summaryExpanded) "Hide" else "View",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AnimatedVisibility(visible = summaryExpanded) {
                                Text(
                                    summaryText.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (vm.hasOlderMessages) {
                item(key = "older-messages") {
                    TonalPillButton(
                        text = "Load earlier messages",
                        onClick = {
                            autoScrollEnabled = false
                            vm.loadEarlierMessages()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(
                count = vm.currentMessages.size,
                key = { index -> vm.messageKey(index) },
            ) { index ->
                val message = vm.currentMessages[index]
                if (vm.streamActive && vm.regeneratingMessageId == message.id) return@items
                MessageRow(
                    message = message,
                    messageKey = vm.messageKey(index),
                    actions = {
                        buzz()
                        if (vm.streamActive) autoScrollEnabled = false
                        actionInitialEdit = false
                        actionIndex = index
                    },
                    onEdit = {
                        buzz()
                        actionInitialEdit = true
                        actionIndex = index
                    },
                    onCopied = {
                        scrollScope.launch { snackbarHostState.showSnackbar("Copied reply") }
                    },
                    isLast = index == vm.currentMessages.size - 1,
                    showStats = index == vm.currentMessages.size - 1 && !vm.streamActive,
                    index = index,
                    vm = vm,
                )
                if (BuildConfig.WEB_SEARCH && message.role == "assistant" &&
                    (message.sources.isNotEmpty() || message.searchQuery.isNotBlank())
                ) {
                    var expanded by remember(message) { mutableStateOf(false) }
                    QuietOutlinePill(
                        text = if (message.sources.isEmpty()) "Searched · ${message.searchQuery}" else "Sources · ${message.sources.size}",
                        onClick = { expanded = true },
                    )
                    if (expanded) SourcesSheet(message) { expanded = false }
                }
            }
            if (vm.searchQuery.isNotEmpty()) {
                item(key = "web-search-status") {
                    Text(
                        "Searching web… ${vm.searchQuery}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
            if (vm.streamActive) {
                item(key = "streaming") { StreamingRow(vm) }
            }
            if (vm.currentMessages.isEmpty() && !vm.streamActive) {
                item(key = "empty") {
                    Box(Modifier.fillParentMaxSize()) {
                        EmptyState(
                            modelLoaded = vm.isLoaded,
                            cloudMode = vm.cloudSupported && vm.cloudMode,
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: ChatMessage,
    messageKey: String,
    actions: () -> Unit,
    onEdit: () -> Unit,
    onCopied: () -> Unit,
    isLast: Boolean,
    showStats: Boolean,
    index: Int,
    vm: ChatViewModel,
) {
    val isUser = message.role == "user"
    val reduceMotion = LocalReduceMotion.current
    Box(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = actions),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (isUser) {
            Column(horizontalAlignment = Alignment.End) {
                message.imagePath?.let { name ->
                    UserAttachedImage(name)
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = message.content,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = vm.settings.font.sp,
                )
                // STAB-00-D: the accepted turn is visible immediately, before
                // prompt assembly or the engine wait can fail.
                if (vm.pendingSendMessageId == message.id) {
                    Text(
                        "Sending…",
                        modifier = Modifier.padding(top = 4.dp, end = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            ) {
                if (isLast && message.hasSwipes) {
                    AnimatedContent(
                        targetState = message.activeVariant,
                        transitionSpec = {
                            if (reduceMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                val dir = if (targetState >= initialState) 1 else -1
                                (fadeIn(tween(150)) + slideInHorizontally(tween(150)) { it / 12 * dir }) togetherWith
                                    (fadeOut(tween(120)) + slideOutHorizontally(tween(120)) { -it / 12 * dir })
                            }
                        },
                        label = "variant-swipe",
                    ) { variantIdx ->
                        val variantContent = message.variants.getOrNull(variantIdx)?.content ?: message.visibleContent
                        val variantDuration = if (vm.lastThinkingOwner == (message.id to variantIdx)) {
                            vm.lastThinkingSeconds
                        } else {
                            null
                        }
                        AssistantMessageBody(content = variantContent, thinkDurationSeconds = variantDuration)
                    }
                } else {
                    val variantDuration = if (isLast && vm.lastThinkingOwner == (message.id to message.activeVariant)) {
                        vm.lastThinkingSeconds
                    } else {
                        null
                    }
                    AssistantMessageBody(content = message.visibleContent, thinkDurationSeconds = variantDuration)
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
                        IconButton(
                            onClick = {
                                buzz()
                                clipboard.setText(AnnotatedString(message.visibleContent))
                                onCopied()
                            },
                        ) {
                            Icon(Icons.Default.ContentCopy, "Copy reply", Modifier.size(18.dp))
                        }
                        IconButton(enabled = !vm.busy, onClick = onEdit) {
                            Icon(Icons.Default.Edit, "Edit reply", Modifier.size(18.dp))
                        }
                        IconButton(enabled = !vm.busy, onClick = { buzz(); vm.regenerate(vm.currentMessages.lastIndex) }) {
                            Icon(Icons.Default.Refresh, "Regenerate reply", Modifier.size(20.dp))
                        }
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
                        IconButton(onClick = actions) { Icon(Icons.Default.MoreVert, "More message actions") }
                        Spacer(Modifier.weight(1f))
                    }
                }
                message.timing?.let { Telemetry(vm, it, message.backend) }
            }
        }
    }
}

/**
 * The image a user turn was sent with, read back from app-private storage.
 * Decoded off the main thread and downscaled: the stored JPEG is up to 896 px.
 */
@Composable
private fun UserAttachedImage(name: String) {
    val context = LocalContext.current
    // Lint's ProduceStateDoesNotAssignValue detector reports a false positive on
    // this producer even though it assigns `value`, so the bitmap lives in plain
    // observable state filled by an effect instead.
    var bitmap by remember(name) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(name) {
        bitmap = withContext(Dispatchers.IO) {
            com.littlebit.chat.data.AttachmentStore.file(context, name)?.let { stored ->
                runCatching {
                    com.littlebit.chat.engine.vision.VisionImagePreprocessor.decode(stored, 640)
                }.getOrNull()
            }
        }
    }
    val image = bitmap ?: return
    Image(
        bitmap = image.asImageBitmap(),
        contentDescription = "Image sent with this message",
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(180.dp).clip(RoundedCornerShape(16.dp)),
    )
}

@Composable
private fun AssistantMessageBody(content: String, thinkDurationSeconds: Double?) {
    val split = remember(content) { ThinkBlocks.split(content) }
    SelectionContainer {
        Column {
            if (split.think != null) {
                ThinkAccordion(
                    think = split.think,
                    active = false,
                    durationSeconds = thinkDurationSeconds,
                )
            }
            if (split.answer.isNotBlank()) MarkdownText(split.answer)
        }
    }
}

/**
 * `< 1 / 3 >` swipe picker. Quiet hairline pill with full 48 dp height targets.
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
            .padding(top = 4.dp, bottom = 4.dp)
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
            modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 48.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Previous reply",
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = "$active / $total",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        IconButton(
            onClick = onNext,
            enabled = enabled && active < total,
            modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 48.dp),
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
    val reduceMotion = LocalReduceMotion.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (vm.isPrefilling && vm.rawStream.isEmpty()) {
            PrefillSkeletonWave(
                label = if (vm.promptDecoded) "Starting reply…" else "Reading prompt… ${vm.promptProgress}",
                reduceMotion = reduceMotion,
            )
        } else {
            if (split.think != null) {
                val thinkingActive = vm.thinkingStartMs > 0L && vm.lastThinkingSeconds == null
                ThinkAccordion(
                    think = split.think,
                    active = thinkingActive,
                    durationSeconds = vm.lastThinkingSeconds,
                )
            }
            if (split.answer.isNotEmpty()) MarkdownText(split.answer)
            if (vm.settings.captionMode != "Off" && vm.lastTps > 0) {
                Text(
                    "%.1f t/s".format(vm.lastTps),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PrefillSkeletonWave(label: String, reduceMotion: Boolean) {
    val shimmerX = if (reduceMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "prefill-wave")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wave",
        )
        value
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LittleBitEmblem(size = 24.dp, breathing = !reduceMotion)
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val base = MaterialTheme.colorScheme.surfaceVariant
        val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        val widths = listOf(0.92f, 0.78f, 0.54f)
        for (frac in widths) {
            val bg = if (reduceMotion) {
                Brush.horizontalGradient(listOf(base, base))
            } else {
                val start = (shimmerX - 0.35f).coerceAtLeast(0f)
                val end = (shimmerX + 0.35f).coerceAtMost(1f)
                Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to base,
                        start to base,
                        shimmerX.coerceIn(0f, 1f) to highlight,
                        end to base,
                        1f to base,
                    ),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth(frac)
                    .height(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(bg),
            )
        }
    }
}

/** Collapsible "Thought process" card with active thinking indicator & elapsed seconds. */
@Composable
private fun ThinkAccordion(
    think: String,
    active: Boolean = false,
    durationSeconds: Double? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val reduceMotion = LocalReduceMotion.current
    val title = when {
        active -> "Thinking…"
        durationSeconds != null -> "Thought for %.1fs".format(durationSeconds)
        else -> "Thought process"
    }
    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    val dotAlpha = if (reduceMotion) {
                        0.9f
                    } else {
                        val pulse by rememberInfiniteTransition(label = "think-dot").animateFloat(
                            initialValue = 0.35f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(durationMillis = 900, easing = LinearEasing),
                                repeatMode = RepeatMode.Reverse,
                            ),
                            label = "alpha",
                        )
                        pulse
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = dotAlpha)),
                    )
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val rotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = tween(if (reduceMotion) 0 else 170),
                    label = "Reasoning",
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    modifier = Modifier.rotate(rotation),
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(150)),
                exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(120)),
            ) {
                Column(Modifier.padding(top = 8.dp)) {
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
    val uriHandler = LocalUriHandler.current
    var openError by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Sources", style = MaterialTheme.typography.titleMedium)
            if (message.searchQuery.isNotBlank()) {
                Text(
                    message.searchQuery,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (url in message.sources) {
                val link = remember(url) { SearchResult.https(url) }
                val domain = link?.host.orEmpty().removePrefix("www.")
                val title = message.sourceTitles[url].orEmpty().ifBlank { domain.ifBlank { url } }
                Column(
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(
                            enabled = link != null, role = Role.Button, onClickLabel = "Open source link",
                        ) {
                            if (link != null) {
                                openError = runCatching { uriHandler.openUri(link.toString()) }.isFailure
                            }
                        }
                        .padding(vertical = 8.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    if (domain.isNotEmpty() && title != domain) {
                        Text(domain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (message.sources.isEmpty() || openError) {
                Text(
                    if (openError) "Could not open the source link." else "No source links were attached for this turn.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(
    modelLoaded: Boolean,
    cloudMode: Boolean,
    onOpenModelHub: () -> Unit,
    onSuggestion: (String) -> Unit,
    lastModelName: String?,
    onReloadLastModel: () -> Unit,
) {
    val shieldText = when {
        !BuildConfig.WEB_SEARCH -> "Offline · 100% On-Device"
        cloudMode -> "Cloud API · Active"
        else -> "Local · On-Device Privacy"
    }
    val interactive = modelLoaded || cloudMode

    // UI-02: at 390x740 with a 2.0x font the starter grid is taller than the
    // viewport, so it scrolls rather than clipping its action tiles. The inner
    // `heightIn(min = maxHeight)` keeps normal screens vertically centred.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // BoxWithConstraintsScope and ColumnScope share a DSL marker, so a
        // member of the outer scope is only reachable implicitly outside the
        // Column content lambda. Capture it once here instead.
        val viewportHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = viewportHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LittleBitEmblem(
                size = if (viewportHeight < 520.dp) 64.dp else 84.dp,
                breathing = modelLoaded,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "What’s on your mind?",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    text = shieldText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    cloudMode -> "Cloud responses stream directly from your configured endpoint."
                    modelLoaded && BuildConfig.WEB_SEARCH -> "Inference stays on-device · opt-in web search sends only your query."
                    modelLoaded -> "On-device inference ready — your messages never leave this phone."
                    else -> "Load a GGUF model to start chatting privately on this device."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (!interactive) {
                Spacer(Modifier.height(20.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TonalPillButton(
                        text = "Open Model Hub",
                        primary = true,
                        onClick = onOpenModelHub,
                    )
                    if (lastModelName != null) {
                        QuietOutlinePill(
                            text = "Reload ${modelTitle(lastModelName)}",
                            onClick = onReloadLastModel,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            val rows = Suggestions.entries.toList().chunked(2)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (row in rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for ((label, prompt) in row) {
                            Surface(
                                onClick = { onSuggestion(prompt) },
                                enabled = interactive,
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (interactive) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InputBar(vm: ChatViewModel, onOpenModelHub: () -> Unit, onOpenSearchSettings: () -> Unit) {
    var showSheet by remember { mutableStateOf(false) }
    var showAuthorNoteDialog by remember { mutableStateOf(false) }
    val ttsMessage by vm.tts.message.collectAsState()
    val ttsNeedsInstall by vm.tts.needsInstall.collectAsState()
    val partialTranscript by vm.asr.partial.collectAsState()
    val context = LocalContext.current
    val buzz = hapticAction()
    val reduceMotion = LocalReduceMotion.current
    // FEAT-01: the microphone permission is requested on the first mic tap only.
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startDictation()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attach(uri)
    }
    // Photo-picker: no storage permission, no broad media access. The image is
    // copied into app-private storage by the ViewModel before anything is sent.
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.attachImage(uri)
    }
    val sheetState = rememberModalBottomSheetState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        AnimatedVisibility(vm.attachment != null) {
            val file = vm.attachment ?: return@AnimatedVisibility
            InputChip(
                selected = true,
                onClick = vm::clearAttachment,
                modifier = Modifier.padding(horizontal = 16.dp),
                label = {
                    // UI-04: the filename takes line 1, so the truncation warning
                    // keeps its own line and is never the part that ellipsizes away.
                    Column {
                        Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (file.truncated) {
                            Text(
                                "first 12 KiB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                },
                trailingIcon = { Icon(Icons.Default.Close, "Remove attachment") },
            )
        }
        AnimatedVisibility(vm.imageAttachment != null) {
            val pending = vm.imageAttachment ?: return@AnimatedVisibility
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Image(
                    bitmap = pending.preview.asImageBitmap(),
                    contentDescription = "Image attached to this message",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Send with a question about this image",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = vm::clearImage) {
                    Icon(Icons.Default.Close, contentDescription = "Remove image")
                }
            }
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
        // One notice row serves read-aloud and dictation (FEAT-01/02). A missing
        // voice pack gets a one-tap installer instead of a dead-end message.
        val noticeText = ttsMessage ?: vm.dictationNotice
        if (noticeText != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        noticeText,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (ttsMessage != null && ttsNeedsInstall) {
                        TonalPillButton(
                            text = "Install voice",
                            primary = true,
                            onClick = {
                                val installed = runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA,
                                        ),
                                    )
                                }.isSuccess
                                if (!installed) {
                                    // Not every OEM ships the installer activity; the
                                    // system TTS settings page always exists.
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent("com.android.settings.TTS_SETTINGS"),
                                        )
                                    }
                                }
                            },
                        )
                    }
                    TonalPillButton(
                        text = "Dismiss",
                        onClick = if (ttsMessage != null) vm::dismissTtsMessage else vm::dismissDictationNotice,
                    )
                }
            }
        }
        vm.vulkanCrashNotice?.let { notice ->
            StatusPill(
                text = notice,
                action = "Dismiss",
                onAction = vm::dismissVulkanCrashNotice,
                onDismiss = null,
            )
        }
        val unloadText = when {
            vm.unloadBannerReason != null -> vm.unloadBannerReason
            vm.idleUnloaded -> "Model unloaded to save RAM"
            else -> null
        }
        if (unloadText != null && !vm.isLoaded) {
            val canReload = vm.lastModelName != null
            StatusPill(
                text = unloadText,
                action = if (canReload) "Reload" else "Model Hub",
                onAction = {
                    vm.dismissUnloadBanner()
                    vm.dismissIdleUnloaded()
                    if (canReload) vm.reloadLastModel() else onOpenModelHub()
                },
                onDismiss = {
                    vm.dismissUnloadBanner()
                    vm.dismissIdleUnloaded()
                },
            )
        }
        if (vm.isLoaded && !vm.cloudMode) {
            ThermalNotice()
        }
        if (vm.settings.showContextBar && vm.isLoaded && vm.capacity > 0 && !vm.cloudMode) {
            ContextUsageBar(vm.used, vm.capacity)
        }
        if (BuildConfig.WEB_SEARCH && !vm.cloudMode && vm.searchOnce) {
            Row(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Search on · ${vm.settings.searchProvider}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                )
                androidx.compose.material3.TextButton(onClick = onOpenSearchSettings) {
                    Text("Search settings")
                }
            }
        }
        val composerBorder = if (vm.input.isNotEmpty() || vm.isGenerating) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.outline
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.95f),
            border = BorderStroke(1.dp, composerBorder),
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                TextField(
                    value = vm.input,
                    onValueChange = vm::onInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            when {
                                vm.dictating && partialTranscript.isNotBlank() -> partialTranscript
                                vm.dictating -> "Listening…"
                                vm.isLoaded || (vm.cloudSupported && vm.cloudMode) -> "Message"
                                else -> "Load a model to chat…"
                            },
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
                    trailingIcon = {
                        // FEAT-01: dictation lives in the field's trailing slot, so
                        // the dense 390 dp action row never has to give up width.
                        val listening = vm.dictating
                        val pulse = if (listening && !reduceMotion) {
                            val transition = rememberInfiniteTransition(label = "dictation-pulse")
                            val value by transition.animateFloat(
                                initialValue = 0.45f,
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(durationMillis = 700, easing = LinearEasing),
                                    repeatMode = RepeatMode.Reverse,
                                ),
                                label = "dictation-alpha",
                            )
                            value
                        } else {
                            1f
                        }
                        IconButton(
                            onClick = {
                                buzz()
                                if (listening) {
                                    vm.stopDictation()
                                } else if (
                                    context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                    android.content.pm.PackageManager.PERMISSION_GRANTED
                                ) {
                                    vm.startDictation()
                                } else {
                                    micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = listening || !vm.busy,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = if (listening) "Stop dictation" else "Dictate a message",
                                tint = if (listening) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = pulse)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { showSheet = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Attachments and prompt tools")
                    }
                    IconButton(
                        enabled = !vm.busy,
                        onClick = {
                            buzz()
                            imagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    ) {
                        Icon(
                            Icons.Default.Image,
                            contentDescription = "Attach a photo for the vision model",
                            tint = if (vm.imageAttachment != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Surface(
                        onClick = { buzz(); vm.updateFastMode(!vm.fastMode) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = if (vm.fastMode) "Fast" else "Think",
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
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
                                text = if (vm.cloudMode) "Cloud" else "Local",
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (vm.cloudMode) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (BuildConfig.WEB_SEARCH && !vm.cloudMode) {
                        IconToggleButton(
                            checked = vm.searchOnce,
                            enabled = !vm.busy,
                            onCheckedChange = { vm.searchOnce = it; vm.invalidateDraft() },
                        ) {
                            Icon(
                                Icons.Default.Language,
                                contentDescription = "Search the web for this message",
                                tint = if (vm.searchOnce) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    var estimatedTokens by remember { mutableIntStateOf(0) }
                    LaunchedEffect(vm.input) {
                        if (vm.input.isBlank()) {
                            estimatedTokens = 0
                        } else {
                            delay(120.milliseconds)
                            estimatedTokens = TokenEstimator.estimate(vm.input)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (estimatedTokens > 0) {
                        Text(
                            text = "~$estimatedTokens tok",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    // STAB-00-B: one authoritative Send decision. Every
                    // nonempty draft reaches the ViewModel, so SendGuard's
                    // refusal is visible; a stale Compose snapshot can no
                    // longer swallow the tap before SendGuard ever runs.
                    val hasDispatchableDraft =
                        vm.input.isNotBlank() || vm.attachment != null || vm.imageAttachment != null
                    val buttonState = when {
                        vm.isStopping -> "stopping"
                        vm.isGenerating -> "generating"
                        else -> "idle"
                    }
                    Surface(
                        enabled = (vm.isGenerating && !vm.isStopping) || hasDispatchableDraft,
                        onClick = {
                            buzz()
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (vm.isGenerating) {
                                if (!vm.isStopping) vm.stopGeneration()
                            } else {
                                vm.send()
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(if (vm.isGenerating || hasDispatchableDraft) 1f else 0.4f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AnimatedContent(
                                targetState = buttonState,
                                transitionSpec = {
                                    if (reduceMotion) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        fadeIn(tween(150)) togetherWith fadeOut(tween(130))
                                    }
                                },
                                label = "Send or stop",
                            ) { state ->
                                when (state) {
                                    "stopping" -> CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    "generating" -> Icon(
                                        Icons.Default.Stop,
                                        contentDescription = "Stop generation",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    else -> Icon(
                                        Icons.AutoMirrored.Filled.Send,
                                        contentDescription = "Send",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAuthorNoteDialog) {
        AuthorNoteDialog(
            initialText = vm.authorNote.text,
            initialDepth = vm.authorNote.depth,
            onSave = { text, depth ->
                vm.setAuthorNote(text, depth)
                showAuthorNoteDialog = false
            },
            onDismiss = { showAuthorNoteDialog = false },
        )
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Attachments & Prompt Tools",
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
                    icon = Icons.Default.Edit,
                    title = "Author’s Note",
                    subtitle = if (vm.authorNote.isBlank) {
                        "Inject steering note at depth ${vm.authorNote.depth}"
                    } else {
                        "Active at depth ${vm.authorNote.depth} · ${vm.authorNote.text.take(36)}"
                    },
                ) {
                    showSheet = false
                    showAuthorNoteDialog = true
                }
                SheetActionRow(
                    icon = Icons.Default.Notes,
                    title = "Summarize conversation now",
                    subtitle = if (vm.isLoaded) {
                        "Fold older turns into memory · context ${vm.contextUsagePercent()}% full"
                    } else {
                        "Load a model first to summarize this chat"
                    },
                    // CTX-03: never a silent no-op — the tap runs, and explains
                    // itself inline when no model is loaded.
                    enabled = vm.currentMessages.size >= 4,
                ) {
                    showSheet = false
                    vm.summarizeChat(force = true)
                }
                SheetActionRow(
                    icon = Icons.Default.Lightbulb,
                    title = "Explain Simply",
                    subtitle = "Plain-language explanation template",
                ) { vm.onInputChange("Explain this in simple language:\n" + vm.input); showSheet = false }
                SheetActionRow(
                    icon = Icons.Default.BugReport,
                    title = "Debug Code",
                    subtitle = "Find and explain the bug template",
                ) { vm.onInputChange("Find and explain the bug in this code:\n" + vm.input); showSheet = false }
                SheetActionRow(
                    icon = Icons.Default.FormatListBulleted,
                    title = "Bullet Points",
                    subtitle = "Turn draft into a clean list",
                ) { vm.onInputChange("Turn this into bullet points:\n" + vm.input); showSheet = false }
            }
        }
    }
}

@Composable
private fun AuthorNoteDialog(
    initialText: String,
    initialDepth: Int,
    onSave: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var noteText by remember(initialText) { mutableStateOf(initialText) }
    var depth by remember(initialDepth) { mutableIntStateOf(initialDepth) }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text("Author’s Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Injected near the bottom of recent history (${depth} turns from the latest message) to steer tone or scene details.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Steering note (supports {{char}} / {{user}})") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Injection depth: $depth", style = MaterialTheme.typography.labelLarge)
                LittleBitSlider(
                    value = depth.toFloat(),
                    onValueChange = { depth = PromptAssembler.normalizeDepth(it.toInt()) },
                    valueRange = PromptAssembler.MIN_AUTHOR_NOTE_DEPTH.toFloat()..PromptAssembler.MAX_AUTHOR_NOTE_DEPTH.toFloat(),
                    steps = PromptAssembler.MAX_AUTHOR_NOTE_DEPTH - PromptAssembler.MIN_AUTHOR_NOTE_DEPTH - 1,
                    display = "$depth",
                    contentDescription = "Author's Note injection depth",
                )
            }
        },
        confirmButton = {
            TonalPillButton(text = "Save", primary = true, onClick = { onSave(noteText, depth) })
        },
        dismissButton = {
            TonalPillButton(text = "Cancel", onClick = onDismiss)
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Telemetry(vm: ChatViewModel, timing: ReplyTiming, backend: String) {
    if (vm.settings.captionMode == "Off") return
    var details by remember { mutableStateOf(false) }
    val ratio = timing.used.toFloat() / timing.capacity.coerceAtLeast(1)
    QuietOutlinePill(
        text = timing.caption(vm.settings.captionMode),
        onClick = { details = true },
    )
    // REG-03: the caption above already carries TTFT and t/s. This row only
    // adds resident memory, so speed and TTFT are never printed twice.
    val hud = timing.residentText()
    if (hud.isNotEmpty()) {
        Text(
            text = hud,
            style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (details) ModalBottomSheet(
        onDismissRequest = { details = false },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(backend, style = MaterialTheme.typography.titleLarge)
            Text("First token   %.0f ms".format(timing.firstMs))
            Text("Prompt   ${timing.promptTokens} tokens · %.1f p/s".format(timing.promptRate))
            Text("Generation   ${timing.tokens} tokens · %.1f t/s".format(timing.genRate))
            Text("Context   ${timing.used} / ${timing.capacity} tokens")
            if (vm.kvResumeMillis >= 0) Text(
                "Resumed in %.1f s (cache hit)".format(vm.kvResumeMillis / 1000.0),
                color = MaterialTheme.colorScheme.primary,
            )
            LinearProgressIndicator(progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (ratio >= .8f) {
                TonalPillButton(
                    text = "New chat",
                    primary = true,
                    onClick = { details = false; vm.newChatFromMeter() },
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * STAB-00-C: persistent, non-scrollable error surface immediately above the
 * composer. It survives keyboard transitions, the empty state and every
 * recomposition, and always names its stage with Retry / Diagnostics actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatErrorBanner(vm: ChatViewModel, onDiagnostics: () -> Unit) {
    val message = vm.chatError ?: return
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    (vm.chatErrorStage ?: "Send").uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.75f),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = vm::dismissChatError, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Dismiss error",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                vm.chatErrorRetry?.let { retry ->
                    TonalPillButton(text = "Retry", primary = true, onClick = retry)
                }
                TonalPillButton(text = "Diagnostics", onClick = onDiagnostics)
                TonalPillButton(text = "Dismiss", onClick = vm::dismissChatError)
            }
        }
    }
}

/** Phase 03: readable recent trace with a manual, fully offline export. */
@Composable
private fun DiagnosticsDialog(report: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TonalPillButton(text = "Close", onClick = onDismiss) },
        title = { Text("Offline diagnostics") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Stage names, counters and error labels only. No prompts, replies, photos or keys. Stored on this device.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer {
                    Text(
                        report.ifBlank { "No events recorded yet." },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                TonalPillButton(
                    text = "Export",
                    onClick = {
                        val share = android.content.Intent(android.content.Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, "LittleBit Chat diagnostics")
                            .putExtra(android.content.Intent.EXTRA_TEXT, report)
                        context.startActivity(
                            android.content.Intent.createChooser(share, "Export diagnostics"),
                        )
                    },
                )
            }
        },
    )
}

/** Compact, non-blocking status strip above the composer. */
@Composable
private fun StatusPill(text: String, action: String, onAction: () -> Unit, onDismiss: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TonalPillButton(text = action, primary = true, onClick = onAction)
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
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
            delay(15_000.milliseconds)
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
