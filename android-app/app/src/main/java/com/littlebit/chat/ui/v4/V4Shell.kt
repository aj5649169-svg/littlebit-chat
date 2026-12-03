package com.littlebit.chat.ui.v4

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.studio.ImageStudio
import com.littlebit.chat.ui.AssistantsScreen
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.ModelApproval
import com.littlebit.chat.ui.ModelHubScreen
import com.littlebit.chat.ui.PluginsScreen
import com.littlebit.chat.ui.PromptInspectorScreen
import com.littlebit.chat.ui.RamGuardDialog
import com.littlebit.chat.ui.SettingsScreen
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import kotlinx.coroutines.launch

/**
 * The v4 application shell.
 *
 * One place owns routes, the drawer, the bottom navigation, the theme
 * cinematic and the first-launch assembly. The screen composables are
 * presentation only; [ChatViewModel] remains the single application-state owner,
 * created by the activity and passed in, so a navigation or theme change can
 * never recreate engine sessions, downloads, drafts or the active conversation.
 */
enum class V4Route {
    CHAT,
    WORKSPACE,
    MODEL_HUB,
    STUDIO,
    CLOUD,
    SETTINGS,
    ENGINE_SETTINGS,
    DIAGNOSTICS,
    TOOLS,
    LOREBOOKS,
    ASSISTANTS,
    INSPECTOR,
    PLUGINS,
    ICONS,
}

private data class NavTab(val route: V4Route, val label: String, val icon: ImageVector)

private val tabs = listOf(
    NavTab(V4Route.CHAT, "CHAT", LbIcons.Chat),
    NavTab(V4Route.MODEL_HUB, "MODELS", LbIcons.ModelHub),
    NavTab(V4Route.STUDIO, "STUDIO", LbIcons.ImageStudio),
    NavTab(V4Route.CLOUD, "CLOUD", LbIcons.Cloud),
    NavTab(V4Route.SETTINGS, "SETTINGS", LbIcons.Settings),
)

@Composable
fun V4App(vm: ChatViewModel) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val settings = vm.settings
    var routeName by remember { mutableStateOf(V4Route.CHAT.name) }
    val route = V4Route.entries.firstOrNull { it.name == routeName } ?: V4Route.CHAT
    var drawerOpen by remember { mutableStateOf(false) }
    var drawerMounted by remember { mutableStateOf(false) }
    var launchVisible by remember { mutableStateOf(!settings.v4Launched) }
    val cinematic = rememberCinematicThemeController()
    val drawerOffset = remember { Animatable(1f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun go(target: V4Route) {
        routeName = target.name
        drawerOpen = false
    }

    // A12: velocity-free but cancellable drawer slide; instant under reduced motion.
    // The open flag is read in composition; the offset is only read in draw, so
    // the frame-by-frame slide never recomposes the whole shell.
    LaunchedEffect(drawerOpen) {
        if (drawerOpen) drawerMounted = true
        val target = if (drawerOpen) 0f else 1f
        if (motion.reduced) {
            drawerOffset.snapTo(target)
        } else {
            drawerOffset.animateTo(
                targetValue = target,
                animationSpec = tween(
                    if (drawerOpen) motion.duration(240) else motion.duration(160),
                    easing = V4Ease.Arch,
                ),
            )
        }
        if (!drawerOpen) drawerMounted = false
    }

    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    BackHandler(enabled = !drawerOpen && route != V4Route.CHAT) { go(V4Route.CHAT) }

    ModelApproval(vm)
    RamGuardDialog(vm)

    Box(Modifier.fillMaxSize().background(palette.background)) {
        Column(Modifier.fillMaxSize()) {
            // C20 / A140: a real crash-recovery banner with a real escape hatch.
            vm.vulkanCrashNotice?.let { notice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLowest)
                        .border(2.dp, palette.warning, RoundedCornerShape(0.dp))
                        .padding(10.dp)
                        .statusBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("SAFE-MODE RECOVERY", style = V4Type.control.copy(fontSize = 10.sp), color = palette.warning)
                        Text(notice, style = V4Type.bodySm, color = palette.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    V4Button("CPU MODE", { vm.loadOnCpu() }, variant = V4ButtonVariant.OUTLINE, compact = true)
                    Spacer(Modifier.width(6.dp))
                    V4Chip("DISMISS", selected = false, onClick = vm::dismissVulkanCrashNotice)
                }
            }

            Box(Modifier.weight(1f)) {
                when (route) {
                    V4Route.CHAT -> V4ChatScreen(
                        vm = vm,
                        onMenu = { drawerOpen = true },
                        onOpenModelHub = { go(V4Route.MODEL_HUB) },
                        onOpenSettings = { go(V4Route.SETTINGS) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onOpenInspector = { go(V4Route.INSPECTOR) },
                        onToggleTheme = { origin -> requestTheme(settings, motion, cinematic, palette.isDark, origin) },
                    )
                    V4Route.WORKSPACE -> V4WorkspaceScreen(
                        vm = vm,
                        onOpenChat = { go(V4Route.CHAT) },
                        onOpenModelHub = { go(V4Route.MODEL_HUB) },
                        onOpenStudio = { go(V4Route.STUDIO) },
                        onOpenCloud = { go(V4Route.CLOUD) },
                        onOpenSettings = { go(V4Route.SETTINGS) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onOpenTools = { go(V4Route.TOOLS) },
                        onOpenIcons = { go(V4Route.ICONS) },
                    )
                    V4Route.CLOUD -> V4CloudScreen(vm, onBack = { go(V4Route.CHAT) })
                    V4Route.SETTINGS -> V4AppearanceScreen(
                        settings = settings,
                        onRequestTheme = { targetDark, origin ->
                            requestTheme(settings, motion, cinematic, palette.isDark, origin, targetDark)
                        },
                        onBack = { go(V4Route.CHAT) },
                        onOpenEngineSettings = { go(V4Route.ENGINE_SETTINGS) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                    )
                    V4Route.DIAGNOSTICS -> V4DiagnosticsScreen(vm, onBack = { go(V4Route.SETTINGS) })
                    V4Route.ICONS -> V4IconsScreen(onBack = { go(V4Route.WORKSPACE) })
                    V4Route.LOREBOOKS -> V4LorebookScreen(vm, onBack = { go(V4Route.TOOLS) })
                    V4Route.TOOLS -> ToolsHub(
                        onOpenInspector = { go(V4Route.INSPECTOR) },
                        onOpenLorebooks = { go(V4Route.LOREBOOKS) },
                        onOpenCharacters = { go(V4Route.ASSISTANTS) },
                        onOpenPlugins = { go(V4Route.PLUGINS) },
                        onOpenIcons = { go(V4Route.ICONS) },
                        onBack = { go(V4Route.CHAT) },
                    )
                    V4Route.MODEL_HUB -> ModelHubScreen(
                        vm = vm,
                        onBack = { go(V4Route.CHAT) },
                        onOpenStudio = { go(V4Route.STUDIO) },
                        onMenu = { drawerOpen = true },
                    )
                    V4Route.STUDIO -> ImageStudio(vm) { go(V4Route.CHAT) }
                    V4Route.ASSISTANTS -> AssistantsScreen(
                        vm = vm,
                        onBack = { go(V4Route.CHAT) },
                        onOpenLorebooks = { go(V4Route.LOREBOOKS) },
                    )
                    V4Route.INSPECTOR -> PromptInspectorScreen(vm, onBack = { go(V4Route.CHAT) })
                    V4Route.PLUGINS -> PluginsScreen(vm, onBack = { go(V4Route.TOOLS) })
                    V4Route.ENGINE_SETTINGS -> SettingsScreen(vm = vm, onBack = { go(V4Route.SETTINGS) })
                }
            }

            BottomNavigation(
                current = route,
                onSelect = { go(it) },
                onWorkspace = { drawerOpen = true },
            )
        }

        // ------------------------------------------------------------- drawer
        if (drawerMounted) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.55f * (1f - drawerOffset.value) }
                    .background(Color.Black)
                    .clickable(enabled = drawerOpen) { drawerOpen = false },
            )
            Column(
                Modifier
                    .width(304.dp)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = -size.width * drawerOffset.value }
                    .background(palette.surfaceHigh)
                    .border(2.dp, palette.outline, RoundedCornerShape(0.dp)),
            ) {
                DrawerContent(
                    vm = vm,
                    route = route,
                    onNavigate = { go(it) },
                    onClose = { drawerOpen = false },
                )
            }
        }

        if (launchVisible) {
            LaunchAssemblyOverlay(
                onFinished = {
                    launchVisible = false
                    settings.v4Launched = true
                },
                durationMs = motion.cinematicDuration(3200),
            )
        }

        ThemeCinematicOverlay(cinematic)
    }

    // A13/A17: the shared-text sheet keeps its real merge semantics.
    vm.sharedText?.let { shared ->
        Dialog(onDismissRequest = { vm.dismissShared() }) {
            V4SheetSurface {
                Text("ASK LITTLEBIT", style = V4Type.titleMd, color = palette.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(
                    shared.take(180),
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                for (task in listOf("Summarize", "Explain", "Fix grammar", "Send as-is")) {
                    V4Button(
                        task,
                        onClick = {
                            go(V4Route.CHAT)
                            vm.acceptSharedText(if (task == "Send as-is") shared else "$task:\n$shared")
                            vm.dismissShared()
                        },
                        variant = if (task == "Send as-is") V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !vm.busy,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                V4Button("CANCEL", vm::dismissShared, variant = V4ButtonVariant.OUTLINE, compact = true)
            }
        }
    }
}

/**
 * Starts the one theme transition. Full mode is 5 s, shortened ~35 %, disabled
 * immediate; the theme commits at the choreography keyframe or on skip.
 */
private fun requestTheme(
    settings: com.littlebit.chat.data.SettingsStore,
    motion: com.littlebit.chat.ui.v4.motion.V4MotionPolicy,
    controller: CinematicThemeController,
    fromDark: Boolean,
    origin: Offset,
    targetDark: Boolean = !fromDark,
) {
    val duration = motion.cinematicDuration(5000)
    controller.start(
        targetDark = targetDark,
        fromDark = fromDark,
        origin = origin,
        durationMs = duration,
        onCommit = { dark ->
            settings.theme = when {
                dark && settings.theme == "AMOLED Pure Black" -> "AMOLED Pure Black"
                dark -> "Dark"
                else -> "Light"
            }
        },
    )
}

@Composable
private fun BottomNavigation(current: V4Route, onSelect: (V4Route) -> Unit, onWorkspace: () -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().background(palette.surfaceHigh)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))
        Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
            for (tab in tabs) {
                val active = routeBelongsTo(current, tab.route)
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 54.dp)
                        .background(if (active) palette.primary else Color.Transparent)
                        .clickable { onSelect(tab.route) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = if (active) palette.onPrimary else palette.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        tab.label,
                        style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.4.sp),
                        color = if (active) palette.onPrimary else palette.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun routeBelongsTo(current: V4Route, tab: V4Route): Boolean = when (tab) {
    V4Route.CHAT -> current == V4Route.CHAT || current == V4Route.WORKSPACE
    V4Route.SETTINGS -> current == V4Route.SETTINGS || current == V4Route.ENGINE_SETTINGS ||
        current == V4Route.DIAGNOSTICS || current == V4Route.TOOLS ||
        current == V4Route.LOREBOOKS || current == V4Route.ICONS
    else -> current == tab
}

@Composable
private fun DrawerContent(
    vm: ChatViewModel,
    route: V4Route,
    onNavigate: (V4Route) -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val sessions = vm.sortedSessions.take(6)
    var query by remember { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CantileverSlice(size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("LITTLEBIT", style = V4Type.titleMd, color = palette.onSurface)
                Text(
                    if (vm.isLoaded) vm.activeBackendLabel else "NO MODEL LOADED",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            V4IconButton(LbIcons.Close, "Close navigation", onClose, iconSize = 16.dp)
        }
        Spacer(Modifier.height(10.dp))
        V4Button(
            "NEW CHAT",
            onClick = {
                vm.createChat()
                onNavigate(V4Route.CHAT)
            },
            icon = LbIcons.Chat,
            modifier = Modifier.fillMaxWidth(),
            compact = true,
        )
        Spacer(Modifier.height(8.dp))
        V4Field(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search chats…",
            mono = true,
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            DrawerRow("WORKSPACE", LbIcons.Menu, route == V4Route.WORKSPACE) { onNavigate(V4Route.WORKSPACE) }
            DrawerRow("MODEL HUB", LbIcons.ModelHub, route == V4Route.MODEL_HUB) { onNavigate(V4Route.MODEL_HUB) }
            DrawerRow("IMAGE STUDIO", LbIcons.ImageStudio, route == V4Route.STUDIO) { onNavigate(V4Route.STUDIO) }
            DrawerRow("CLOUD API", LbIcons.Cloud, route == V4Route.CLOUD) { onNavigate(V4Route.CLOUD) }
            DrawerRow("ADVANCED TOOLS", LbIcons.Inspector, route == V4Route.TOOLS) { onNavigate(V4Route.TOOLS) }
            DrawerRow("LOREBOOKS", LbIcons.Lorebook, route == V4Route.LOREBOOKS) { onNavigate(V4Route.LOREBOOKS) }
            DrawerRow("CHARACTERS", LbIcons.Characters, route == V4Route.ASSISTANTS) { onNavigate(V4Route.ASSISTANTS) }
            DrawerRow("SETTINGS", LbIcons.Settings, route == V4Route.SETTINGS) { onNavigate(V4Route.SETTINGS) }
            DrawerRow("DIAGNOSTICS", LbIcons.Diagnostics, route == V4Route.DIAGNOSTICS) { onNavigate(V4Route.DIAGNOSTICS) }
            Spacer(Modifier.height(10.dp))
            V4SectionRule("Conversations")
            val visible = if (query.isBlank()) {
                sessions
            } else {
                sessions.filter { it.title.contains(query, ignoreCase = true) }
            }
            if (visible.isEmpty()) {
                Text(
                    if (query.isBlank()) "No conversations yet." else "No matching conversations.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
            } else {
                for (session in visible) {
                    DrawerSession(
                        session = session,
                        selected = session.id == vm.currentSession?.id,
                        onOpen = {
                            vm.switchChat(session.id)
                            onNavigate(V4Route.CHAT)
                        },
                    )
                }
            }
        }
        Text(
            "OFFLINE BUILD · NO TELEMETRY",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
        )
    }
}

@Composable
private fun DrawerRow(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(if (active) palette.primary else Color.Transparent, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) palette.onPrimary else palette.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = V4Type.control.copy(fontSize = 11.sp),
            color = if (active) palette.onPrimary else palette.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DrawerSession(session: ChatSession, selected: Boolean, onOpen: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpen)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height(24.dp)
                .background(if (selected) palette.primary else palette.outlineVariant),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            (if (session.pinned) "★ " else "") + session.title,
            style = V4Type.bodySm,
            color = if (selected) palette.onSurface else palette.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Advanced tools hub: routes to existing functionality without hiding it. */
@Composable
private fun ToolsHub(
    onOpenInspector: () -> Unit,
    onOpenLorebooks: () -> Unit,
    onOpenCharacters: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenIcons: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(title = "Advanced tools", subtitle = "inspector · lore · plugins", onBack = onBack)
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolsRow("PROMPT INSPECTOR", "System prompt, lore injection and token budget strata", LbIcons.Inspector, onOpenInspector)
            ToolsRow("LOREBOOKS", "Architectural codex with book and list editing", LbIcons.Lorebook, onOpenLorebooks)
            ToolsRow("CHARACTERS & NOTES", "Character cards, notes and world links", LbIcons.Characters, onOpenCharacters)
            ToolsRow("PLUGINS & TOOLS", "Calculator, clock and import utilities", LbIcons.Bolt, onOpenPlugins)
            ToolsRow("ICON LIBRARY", "All 26 architectural vectors", LbIcons.Chat, onOpenIcons)
        }
    }
}

@Composable
private fun ToolsRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    V4Slab(frame = V4Frame.FLAT, onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = LocalV4Palette.current.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = V4Type.titleSm, color = LocalV4Palette.current.onSurface)
                Text(subtitle, style = V4Type.bodySm, color = LocalV4Palette.current.onSurfaceVariant)
            }
            Icon(LbIcons.ChevronRight, contentDescription = null, tint = LocalV4Palette.current.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }
}
