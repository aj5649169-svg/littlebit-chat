package com.littlebit.chat

import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.data.DraftChatPolicy
import com.littlebit.chat.ui.AssistantsScreen
import com.littlebit.chat.ui.ChatScreen
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.DrawerModel
import com.littlebit.chat.ui.HistoryMenu
import com.littlebit.chat.ui.LittleBitEmblem
import com.littlebit.chat.ui.LorebooksScreen
import com.littlebit.chat.ui.ModelApproval
import com.littlebit.chat.ui.ModelHubScreen
import com.littlebit.chat.ui.PluginsScreen
import com.littlebit.chat.ui.PromptInspectorScreen
import com.littlebit.chat.ui.RamGuardDialog
import com.littlebit.chat.ui.SettingsScreen
import com.littlebit.chat.ui.TonalPillButton
import com.littlebit.chat.ui.modelTitle
import com.littlebit.chat.ui.theme.CrispShapes
import com.littlebit.chat.ui.theme.LittleBitTheme
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.ObsidianAmber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.system.exitProcess
import kotlinx.coroutines.launch

/**
 * LittleBit Chat — Step 2 shell: modal navigation drawer + chat / model hub /
 * plugins / settings screens, all sharing one [ChatViewModel].
 */
class MainActivity : ComponentActivity() {
    private fun installCrashLogHandler() {
        val appContext = applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
                // Build identity + cause chain (STAB-04): a release crash used to
                // land as "Thread/Time" plus an R8-obfuscated trace, so the
                // missing libllama_jni.so could not be identified from the report.
                File(appContext.filesDir, "last_crash.txt").writeText(
                    com.littlebit.chat.data.CrashLog.format(
                        threadName = thread.name,
                        timestampMillis = System.currentTimeMillis(),
                        trace = trace,
                        metadata = com.littlebit.chat.data.CrashLog.deviceMetadata(
                            versionName = com.littlebit.chat.BuildConfig.VERSION_NAME +
                                " @" + com.littlebit.chat.BuildConfig.SOURCE_COMMIT,
                            versionCode = com.littlebit.chat.BuildConfig.VERSION_CODE,
                            flavor = com.littlebit.chat.BuildConfig.FLAVOR,
                            manufacturer = android.os.Build.MANUFACTURER,
                            model = android.os.Build.MODEL,
                            release = android.os.Build.VERSION.RELEASE,
                            sdk = android.os.Build.VERSION.SDK_INT,
                        ),
                        causeChain = com.littlebit.chat.data.CrashLog.causeChain(throwable),
                    )
                )
            }
            if (previous != null) previous.uncaughtException(thread, throwable)
            else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    private val chat by lazy { androidx.lifecycle.ViewModelProvider(this)[ChatViewModel::class.java] }
    override fun onStart() { super.onStart(); chat.foregrounded() }
    override fun onStop() { if (!isChangingConfigurations) chat.backgrounded(); super.onStop() }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        chat.onSystemMemoryPressure(level)
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // The activity is already running: replacing the stored intent first
        // keeps a later restart from replaying an older selection.
        setIntent(intent)
        stageSharedText(intent)
    }

    /**
     * Hands incoming share / select-text to the ViewModel, then consumes it.
     *
     * The payload is staged for confirmation rather than written into the
     * composer, and removing the extras means a repeated delivery of the same
     * intent cannot overwrite text typed after the first one.
     */
    private fun stageSharedText(intent: android.content.Intent?) {
        if (intent == null) return
        chat.receiveText(intent)
        intent.removeExtra(android.content.Intent.EXTRA_TEXT)
        intent.removeExtra(android.content.Intent.EXTRA_PROCESS_TEXT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        installCrashLogHandler()
        if (savedInstanceState == null) stageSharedText(intent)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val permission = android.Manifest.permission.POST_NOTIFICATIONS
            val prefs = getSharedPreferences("notifications", MODE_PRIVATE)
            if (!prefs.getBoolean("asked", false) &&
                checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                prefs.edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(permission), 11)
            }
        }
        setContent {
            val vm: ChatViewModel = viewModel()
            androidx.compose.runtime.DisposableEffect(vm.settings.keepAwake, vm.isGenerating) {
                val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (vm.settings.keepAwake && vm.isGenerating) window.addFlags(flag)
                onDispose { window.clearFlags(flag) }
            }
            LittleBitTheme(vm.settings) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // The opening mark is a cold-launch moment only: a rotation
                    // restores the flag and goes straight to Chat.
                    val launchSplash = remember {
                        mutableStateOf(savedInstanceState == null)
                    }
                    RootScaffold(vm)
                    if (launchSplash.value) {
                        com.littlebit.chat.ui.LaunchSplashOverlay(
                            onFinished = { launchSplash.value = false },
                        )
                    }
                }
            }
        }
    }
}

private enum class AppScreen {
    CHAT,
    MODEL_HUB,
    IMAGE_STUDIO,
    ASSISTANTS,
    LOREBOOKS,
    PROMPT_INSPECTOR,
    PLUGINS,
    SETTINGS,
}

@Composable
private fun RootScaffold(vm: ChatViewModel = viewModel()) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hideIme: () -> Unit = {
        keyboardController?.hide()
        focusManager.clearFocus()
    }
    var screen by rememberSaveable { mutableStateOf(AppScreen.CHAT) }
    var lorebookParent by rememberSaveable { mutableStateOf(AppScreen.CHAT) }
    var handledModelLoadVersion by rememberSaveable {
        androidx.compose.runtime.mutableIntStateOf(vm.modelLoadSuccessVersion)
    }

    // A successful native model load always returns the user to the shared Chat screen.
    LaunchedEffect(vm.modelLoadSuccessVersion) {
        if (vm.modelLoadSuccessVersion > handledModelLoadVersion) {
            handledModelLoadVersion = vm.modelLoadSuccessVersion
            screen = AppScreen.CHAT
        }
    }

    ModelApproval(vm)
    RamGuardDialog(vm)

    vm.sharedText?.let { shared ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(28.dp),
            ),
            onDismissRequest = { vm.dismissShared() },
            title = { Text("Ask LittleBit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(shared.take(180), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    for (task in listOf("Summarize", "Explain", "Fix grammar", "Send as-is")) {
                        TonalPillButton(
                            text = task,
                            primary = task == "Send as-is",
                            enabled = !vm.busy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                screen = AppScreen.CHAT
                                // Merged with the active draft, never written over it.
                                vm.acceptSharedText(if (task == "Send as-is") shared else "$task:\n$shared")
                                vm.dismissShared()
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TonalPillButton(text = "Cancel", onClick = vm::dismissShared) },
        )
    }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }

    BackHandler(enabled = drawerState.isOpen || screen != AppScreen.CHAT) {
        if (drawerState.isOpen) {
            closeDrawer()
        } else if (screen == AppScreen.LOREBOOKS) {
            hideIme()
            screen = lorebookParent
        } else {
            hideIme()
            screen = AppScreen.CHAT
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                DrawerContent(
                    vm = vm,
                    selected = screen,
                    onNewChat = {
                        vm.createChat()
                        screen = AppScreen.CHAT
                        closeDrawer()
                    },
                    onOpenChat = { id ->
                        vm.switchChat(id)
                        screen = AppScreen.CHAT
                        closeDrawer()
                    },
                    onOpenModelHub = {
                        hideIme()
                        screen = AppScreen.MODEL_HUB
                        closeDrawer()
                    },
                    onStudio = {
                        hideIme()
                        screen = AppScreen.IMAGE_STUDIO
                        closeDrawer()
                    },
                    onOpenAssistants = {
                        hideIme()
                        screen = AppScreen.ASSISTANTS
                        closeDrawer()
                    },
                    onOpenLorebooks = {
                        hideIme()
                        lorebookParent = AppScreen.CHAT
                        screen = AppScreen.LOREBOOKS
                        closeDrawer()
                    },
                    onOpenPromptInspector = {
                        hideIme()
                        screen = AppScreen.PROMPT_INSPECTOR
                        closeDrawer()
                    },
                    onOpenPlugins = {
                        hideIme()
                        screen = AppScreen.PLUGINS
                        closeDrawer()
                    },
                    onOpenSettings = {
                        hideIme()
                        screen = AppScreen.SETTINGS
                        closeDrawer()
                    },
                )
            }
        },
    ) {
        when (screen) {
            AppScreen.CHAT -> ChatScreen(
                vm = vm,
                onMenu = { hideIme(); scope.launch { drawerState.open() } },
                onOpenModelHub = { hideIme(); screen = AppScreen.MODEL_HUB },
                onOpenSettings = { hideIme(); screen = AppScreen.SETTINGS },
                onOpenSearchSettings = { hideIme(); screen = AppScreen.PLUGINS },
                onOpenImageStudio = { hideIme(); screen = AppScreen.IMAGE_STUDIO },
            )
            AppScreen.MODEL_HUB -> ModelHubScreen(
                vm = vm,
                onBack = { hideIme(); screen = AppScreen.CHAT },
                onOpenStudio = { hideIme(); screen = AppScreen.IMAGE_STUDIO },
                onMenu = { hideIme(); scope.launch { drawerState.open() } },
            )
            AppScreen.IMAGE_STUDIO -> com.littlebit.chat.studio.ImageStudio(vm) {
                hideIme()
                screen = AppScreen.CHAT
            }
            AppScreen.ASSISTANTS -> AssistantsScreen(
                vm = vm,
                onBack = { hideIme(); screen = AppScreen.CHAT },
                onOpenLorebooks = {
                    hideIme()
                    lorebookParent = AppScreen.ASSISTANTS
                    screen = AppScreen.LOREBOOKS
                },
            )
            AppScreen.LOREBOOKS -> LorebooksScreen(
                vm = vm,
                onBack = {
                    hideIme()
                    screen = lorebookParent
                },
            )
            AppScreen.PROMPT_INSPECTOR -> PromptInspectorScreen(
                vm = vm,
                onBack = { hideIme(); screen = AppScreen.CHAT },
            )
            AppScreen.PLUGINS -> PluginsScreen(vm, onBack = { hideIme(); screen = AppScreen.CHAT })
            AppScreen.SETTINGS -> SettingsScreen(vm = vm, onBack = { hideIme(); screen = AppScreen.CHAT })
        }
    }
}

@Composable
private fun DrawerContent(
    vm: ChatViewModel,
    selected: AppScreen,
    onNewChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenModelHub: () -> Unit,
    onStudio: () -> Unit,
    onOpenAssistants: () -> Unit,
    onOpenLorebooks: () -> Unit,
    onOpenPromptInspector: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var contentMatches by remember { mutableStateOf(emptySet<String>()) }
    var moreTools by rememberSaveable { mutableStateOf(false) }
    var showAllChats by rememberSaveable { mutableStateOf(false) }
    // The store already keeps an unsaved draft out of this collection, so no
    // ghost "New chat" row can reach the history list.
    val sessions = vm.sortedSessions
    val sessionVersion = sessions.joinToString("\u0000") { session ->
        "${session.id}\u0001${session.updatedAt}\u0001${session.title}"
    }
    LaunchedEffect(query, sessionVersion) {
        contentMatches = emptySet()
        if (query.isNotBlank()) contentMatches = vm.searchContentSessionIds(query)
    }
    val filtered = sessions.filter { session ->
        session.title.contains(query, ignoreCase = true) || session.id in contentMatches
    }
    val visible = DrawerModel.visibleChats(filtered, showAllChats)
    val today = java.time.LocalDate.now()
    val zone = java.time.ZoneId.systemDefault()
    val groups = visible.groupBy {
        val date = java.time.Instant.ofEpochMilli(it.updatedAt).atZone(zone).toLocalDate()
        when {
            it.pinned -> "Pinned"
            date >= today -> "Today"
            date >= today.minusDays(7) -> "Previous 7 days"
            else -> "Older"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            LittleBitEmblem(size = 30.dp, breathing = vm.isLoaded)
            Column(Modifier.weight(1f)) {
                Text("LittleBit", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    text = vm.modelName?.let(::modelTitle)
                        ?: if (vm.cloudSupported && vm.cloudMode) "Cloud API" else "No model loaded",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (vm.isLoaded) ObsidianAmber.successBright else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        Surface(
            onClick = onNewChat,
            shape = CrispShapes.pill,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New chat", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
        }
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            shape = CrispShapes.pill,
            placeholder = { Text("Search chats", style = MaterialTheme.typography.bodySmall) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "workspace-label") { DrawerSectionLabel(DrawerModel.SECTIONS[0]) }
            item(key = "nav-model-hub") {
                DrawerNavRow("Model Hub", Icons.Default.FolderOpen, selected == AppScreen.MODEL_HUB, onOpenModelHub)
            }
            item(key = "nav-image-studio") {
                DrawerNavRow("Image Studio", Icons.Default.Image, selected == AppScreen.IMAGE_STUDIO, onStudio)
            }
            item(key = "nav-assistants") {
                DrawerNavRow("Characters & Notes", Icons.Default.Person, selected == AppScreen.ASSISTANTS, onOpenAssistants)
            }
            item(key = "nav-lorebooks") {
                DrawerNavRow("Lorebooks", Icons.Default.Notes, selected == AppScreen.LOREBOOKS, onOpenLorebooks)
            }
            item(key = "more-tools") {
                Surface(
                    onClick = { moreTools = !moreTools },
                    shape = CrispShapes.card,
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            "More tools",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (moreTools) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (moreTools) "Collapse more tools" else "Expand more tools",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (moreTools) {
                item(key = "nav-prompt-inspector") {
                    DrawerNavRow("Prompt Inspector", Icons.Default.Description, selected == AppScreen.PROMPT_INSPECTOR, onOpenPromptInspector)
                }
                item(key = "nav-plugins") {
                    DrawerNavRow("Plugins & Tools", Icons.Default.Build, selected == AppScreen.PLUGINS, onOpenPlugins)
                }
            }

            item(key = "chats-label") {
                Column {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    DrawerSectionLabel(DrawerModel.SECTIONS[1])
                }
            }
            if (sessions.isEmpty()) {
                item(key = "history-empty") {
                    Text(
                        text = DraftChatPolicy.EMPTY_HISTORY_LABEL,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    )
                }
            } else if (groups.isEmpty()) {
                item(key = "history-search-empty") {
                    Text(
                        text = "No matching conversations",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    )
                }
            } else {
                for (label in listOf("Pinned", "Today", "Previous 7 days", "Older")) {
                    val chats = groups[label] ?: continue
                    item(key = "section-$label") {
                        Text(
                            label,
                            modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(items = chats, key = { it.id }) { session ->
                        ChatHistoryRow(
                            session = session,
                            selected = selected == AppScreen.CHAT && session.id == vm.currentSession?.id,
                            onOpen = { onOpenChat(session.id) },
                            menu = { HistoryMenu(vm, session) },
                        )
                    }
                }
            }
            if (!showAllChats && filtered.size > visible.size) {
                item(key = "show-more") {
                    Surface(
                        onClick = { showAllChats = true },
                        shape = CrispShapes.pill,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Show more ⌄", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item(key = "drawer-bottom-spacer") { Spacer(Modifier.height(8.dp)) }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        DrawerNavRow("Settings", Icons.Default.Settings, selected == AppScreen.SETTINGS, onOpenSettings)
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun DrawerNavRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CrispShapes.card,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatChatTimestamp(epochMs: Long): String =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())
        .format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

@Composable
private fun ChatHistoryRow(
    session: ChatSession,
    selected: Boolean,
    onOpen: () -> Unit,
    menu: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val primary = MaterialTheme.colorScheme.primary
    val container = if (selected) primary.copy(alpha = 0.14f) else Color.Transparent
    val border = if (selected) BorderStroke(1.dp, primary.copy(alpha = 0.55f)) else null

    Surface(
        onClick = onOpen,
        shape = CrispShapes.card,
        color = container,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = if (selected) 8.dp else 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(primary),
                )
                Spacer(Modifier.width(8.dp))
                val dotAlpha = if (reduceMotion) {
                    0.95f
                } else {
                    val pulse by rememberInfiniteTransition(label = "active-chat-dot").animateFloat(
                        initialValue = 0.45f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1200, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "dot",
                    )
                    pulse
                }
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(primary.copy(alpha = dotAlpha)),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    (if (session.pinned) "★ " else "") + session.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatChatTimestamp(session.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            menu()
        }
    }
}
