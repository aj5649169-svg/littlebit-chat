package com.littlebit.chat

import android.os.Bundle
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.ui.ChatScreen
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.ModelHubScreen
import com.littlebit.chat.ui.PluginsScreen
import com.littlebit.chat.ui.SettingsScreen
import com.littlebit.chat.ui.theme.LittleBitTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
                File(appContext.filesDir, "last_crash.txt").writeText(
                    com.littlebit.chat.data.CrashLog.format(thread.name, System.currentTimeMillis(), trace)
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
        super.onCreate(savedInstanceState)
        installCrashLogHandler()
        if (savedInstanceState == null) stageSharedText(intent)
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        val prefs = getSharedPreferences("notifications", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false) &&
            checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(permission), 11)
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
                    val launchSplash = androidx.compose.runtime.saveable.rememberSaveable {
                        androidx.compose.runtime.mutableStateOf(savedInstanceState == null)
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

private enum class AppScreen { CHAT, MODEL_HUB, PLUGINS, SETTINGS, IMAGE_STUDIO, ASSISTANTS }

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
    var screen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(AppScreen.CHAT) }

    // A successful native model load always returns the user to the shared Chat screen.
    LaunchedEffect(vm.modelLoadSuccessVersion) {
        if (vm.modelLoadSuccessVersion > 0) {
            screen = AppScreen.CHAT
        }
    }

    com.littlebit.chat.ui.ModelApproval(vm)
    vm.sharedText?.let { shared ->
        androidx.compose.material3.AlertDialog(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onDismissRequest = { vm.dismissShared() }, title = { Text("Ask LittleBit") },
            text = { Column { Text(shared.take(180), maxLines = 3, overflow = TextOverflow.Ellipsis)
                for (task in listOf("Summarize", "Explain", "Fix grammar", "Send as-is")) {
                    androidx.compose.material3.TextButton(enabled = !vm.busy, onClick = {
                        screen = AppScreen.CHAT
                        // Merged with the active draft, never written over it.
                        vm.acceptSharedText(if (task == "Send as-is") shared else "$task:\n$shared")
                        vm.dismissShared()
                    }) { Text(task) }
                }
            } }, confirmButton = {}, dismissButton = { androidx.compose.material3.TextButton(onClick = vm::dismissShared) { Text("Cancel") } })
    }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }

    BackHandler(enabled = drawerState.isOpen || screen != AppScreen.CHAT) {
        if (drawerState.isOpen) closeDrawer() else { hideIme(); screen = AppScreen.CHAT }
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
                    onStudio = { hideIme(); screen = AppScreen.IMAGE_STUDIO; closeDrawer() },
                    onOpenAssistants = { hideIme(); screen = AppScreen.ASSISTANTS; closeDrawer() },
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
            )
            AppScreen.MODEL_HUB -> ModelHubScreen(
                vm = vm,
                onBack = { hideIme(); screen = AppScreen.CHAT },
                onOpenStudio = { hideIme(); screen = AppScreen.IMAGE_STUDIO },
            )
            AppScreen.ASSISTANTS -> com.littlebit.chat.ui.AssistantsScreen(vm, onBack = { hideIme(); screen = AppScreen.CHAT })
            AppScreen.PLUGINS -> PluginsScreen(vm, onBack = { hideIme(); screen = AppScreen.CHAT })
            AppScreen.IMAGE_STUDIO -> com.littlebit.chat.studio.ImageStudio(vm) { screen = AppScreen.CHAT }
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
    onOpenPlugins: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
        Text("LittleBit Chat", style = MaterialTheme.typography.titleLarge)
        Text(
            vm.modelName?.let { "●   " + com.littlebit.chat.ui.modelTitle(it) } ?: "No model loaded",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))

        Surface(
            onClick = onNewChat,
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "New Chat",
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Chat History",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))

        var query by remember { mutableStateOf("") }
        var contentMatches by remember { mutableStateOf(emptySet<String>()) }
        val sessions = vm.sortedSessions
        val sessionVersion = sessions.joinToString("\u0000") { session ->
            "${session.id}\u0001${session.updatedAt}\u0001${session.title}"
        }
        LaunchedEffect(query, sessionVersion) {
            contentMatches = emptySet()
            if (query.isNotBlank()) contentMatches = vm.searchContentSessionIds(query)
        }
        androidx.compose.material3.OutlinedTextField(query, { query = it }, singleLine = true,
            shape = RoundedCornerShape(24.dp), label = { Text("Search chats") }, modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f, fill = false)) {
            val today = java.time.LocalDate.now()
            val zone = java.time.ZoneId.systemDefault()
            val groups = sessions.filter { session ->
                session.title.contains(query, ignoreCase = true) || session.id in contentMatches
            }.groupBy {
                val date = java.time.Instant.ofEpochMilli(it.updatedAt).atZone(zone).toLocalDate()
                when {
                    it.pinned -> "Pinned"
                    date >= today -> "Today"
                    date >= today.minusDays(7) -> "Previous 7 days"
                    else -> "Older"
                }
            }
            for (label in listOf("Pinned", "Today", "Previous 7 days", "Older")) {
                val chats = groups[label] ?: continue
                item(key = "section-$label") {
                    Text(label, Modifier.padding(start = 14.dp, top = 12.dp), style = MaterialTheme.typography.labelMedium)
                }
                items(items = chats, key = { it.id }) { session ->
                    ChatHistoryRow(
                        session = session,
                        selected = session.id == vm.currentSession?.id,
                        onOpen = { onOpenChat(session.id) },
                        menu = { com.littlebit.chat.ui.HistoryMenu(vm, session) },
                    )
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        // Every tool row uses the same leading-icon column and the same
        // NavigationDrawerItem padding, so the icons line up exactly.
        NavigationDrawerItem(
            label = { Text("Model Hub") },
            selected = selected == AppScreen.MODEL_HUB,
            onClick = onOpenModelHub,
            icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
            modifier = Modifier.padding(androidx.compose.material3.NavigationDrawerItemDefaults.ItemPadding),
        )
        NavigationDrawerItem(
            label = { Text("Image Studio") },
            selected = selected == AppScreen.IMAGE_STUDIO,
            onClick = onStudio,
            icon = { Icon(Icons.Default.Image, contentDescription = null) },
            modifier = Modifier.padding(androidx.compose.material3.NavigationDrawerItemDefaults.ItemPadding),
        )
        NavigationDrawerItem(
            label = { Text("Assistants & Notes") },
            selected = selected == AppScreen.ASSISTANTS,
            onClick = onOpenAssistants,
            icon = { Icon(Icons.Default.Person, contentDescription = null) },
            modifier = Modifier.padding(androidx.compose.material3.NavigationDrawerItemDefaults.ItemPadding),
        )
        NavigationDrawerItem(
            label = { Text("Plugins & Tools") },
            selected = selected == AppScreen.PLUGINS,
            onClick = onOpenPlugins,
            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
            modifier = Modifier.padding(androidx.compose.material3.NavigationDrawerItemDefaults.ItemPadding),
        )
        NavigationDrawerItem(
            label = { Text("Settings") },
            selected = selected == AppScreen.SETTINGS,
            onClick = onOpenSettings,
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            modifier = Modifier.padding(androidx.compose.material3.NavigationDrawerItemDefaults.ItemPadding),
        )
        Spacer(Modifier.height(8.dp))
    }
}

private val timeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

@Composable
private fun ChatHistoryRow(
    session: ChatSession,
    selected: Boolean,
    onOpen: () -> Unit,
    menu: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpen)
            .padding(start = 10.dp, top = 2.dp, bottom = 2.dp, end = 2.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                (if (session.pinned) "★ " else "") + session.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                timeFormat.format(Date(session.updatedAt)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        menu()
    }
}
