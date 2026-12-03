package com.littlebit.chat.ui.v4

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.ModelApproval
import com.littlebit.chat.ui.RamGuardDialog
import com.littlebit.chat.ui.SettingsScreen
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter

/**
 * The v4 application shell.
 *
 * One place owns routes, the drawer, the bottom navigation, the launch assembly,
 * the theme cinematic and the event cinematics. The screen composables are
 * presentation only; [ChatViewModel] remains the single application-state owner,
 * created by the activity and passed in, so a navigation or theme change can
 * never recreate engine sessions, downloads, drafts or the active conversation.
 *
 * Navigation is organised by intent, not by feature list: the chat workspace is
 * only conversation, `Chat controls` owns generation/context/voice/session,
 * `Tools` owns lore, characters, plugins and inspection, and `Settings` owns
 * appearance, motion, reading and data. Advanced features are reachable in one
 * tap from the tab that owns them instead of being packed into the chat screen.
 */
enum class V4Route {
    CHAT,
    CHAT_CONTROLS,
    WORKSPACE,
    TOOLS,
    MODEL_HUB,
    STUDIO,
    CLOUD,
    SETTINGS,
    ENGINE_SETTINGS,
    DIAGNOSTICS,
    LOREBOOKS,
    ASSISTANTS,
    INSPECTOR,
    PLUGINS,
    ICONS,
}

private data class NavTab(val route: V4Route, val label: String, val icon: ImageVector)

private val tabs = listOf(
    NavTab(V4Route.CHAT, "CHAT", LbIcons.Chat),
    NavTab(V4Route.WORKSPACE, "WORKSPACE", LbIcons.Menu),
    NavTab(V4Route.TOOLS, "TOOLS", LbIcons.Bolt),
    NavTab(V4Route.MODEL_HUB, "MODELS", LbIcons.ModelHub),
    NavTab(V4Route.SETTINGS, "SETTINGS", LbIcons.Settings),
)

@Composable
fun V4App(vm: ChatViewModel, freshLaunch: Boolean = true) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val settings = vm.settings
    var routeName by rememberSaveable { mutableStateOf(V4Route.CHAT.name) }
    // The route that opened the current one. Back pops this, it does not teleport
    // to Chat from a screen that was reached from Workspace or Tools.
    var routeBack by rememberSaveable { mutableStateOf(V4Route.CHAT.name) }
    val requestedRoute = V4Route.entries.firstOrNull { it.name == routeName } ?: V4Route.CHAT
    val route =
        if (requestedRoute == V4Route.CLOUD && !vm.cloudSupported) V4Route.CHAT else requestedRoute
    var drawerOpen by remember { mutableStateOf(false) }
    // A25: tablet widths move the five destinations into a vertical rail beside
    // the content, and the rail can collapse to its icon column. Both are real
    // layout states, not scale tricks: collapsed labels are never drawn.
    val windowConfig = androidx.compose.ui.platform.LocalConfiguration.current
    val wideLayout = windowConfig.screenWidthDp >= 720
    var railCollapsed by remember { mutableStateOf(windowConfig.screenWidthDp < 900) }
    var drawerMounted by remember { mutableStateOf(false) }
    // A cold start may show the launch mark once. Recreating the activity (a
    // rotation) must not replay it, even though the saved flag is still false.
    var launchVisible by remember { mutableStateOf(freshLaunch && !settings.v4Launched) }
    var cinematicEvent by remember { mutableStateOf<V4CineEvent?>(null) }
    var workspaceSeen by remember { mutableStateOf(false) }
    var inspectorSeen by remember { mutableStateOf(false) }
    var loreSeen by remember { mutableStateOf(false) }
    var visionSeen by remember { mutableStateOf(false) }
    var lastBackend by remember { mutableStateOf("") }
    var lastTheme by remember { mutableStateOf(settings.theme) }
    var lastAccent by remember { mutableStateOf(settings.accent) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    val cinematic = rememberCinematicThemeController()
    val drawerOffset = remember { Animatable(1f) }
    // A recreation during a theme cinematic loses the controller's callbacks but
    // not the user's choice: apply the pending target once, without animating.
    LaunchedEffect(Unit) {
        ThemeCinematicPending.targetDark?.let { dark ->
            applyThemeTarget(settings, dark)
            ThemeCinematicPending.targetDark = null
        }
    }

    fun go(target: V4Route) {
        if (target == V4Route.CLOUD && !vm.cloudSupported) {
            routeName = V4Route.CHAT.name
            drawerOpen = false
            return
        }
        if (target.name != route.name) routeBack = route.name
        routeName = target.name
        drawerOpen = false
    }

    fun goBack() {
        val previous = V4Route.entries.firstOrNull { it.name == routeBack } ?: V4Route.CHAT
        routeName = previous.name
        routeBack = V4Route.CHAT.name
    }

    // A12: velocity-free but cancellable drawer slide; instant under reduced motion.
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

    // ------------------------------------------------------------- C05–C20
    // Every trigger below observes a transition that has already happened in the
    // view model. No cinematic is awaited by engine, download or inference work.
    LaunchedEffect(vm.vulkanCrashNotice) {
        if (vm.vulkanCrashNotice != null) cinematicEvent = V4CineEvent.SAFE_MODE
    }
    LaunchedEffect(vm.modelLoadSuccessVersion, vm.isLoaded) {
        if (vm.isLoaded && vm.modelLoadSuccessVersion > 0 && !settings.v4FirstModelSeen) {
            settings.v4FirstModelSeen = true
            cinematicEvent = V4CineEvent.MODEL_ACTIVATION
        }
    }
    // Only a generation that actually streamed and then stopped counts; loading
    // history never fires it.
    var wasStreaming by remember { mutableStateOf(false) }
    LaunchedEffect(vm.streamActive) {
        if (wasStreaming && !vm.streamActive && !settings.v4FirstResponseSeen) {
            settings.v4FirstResponseSeen = true
            cinematicEvent = V4CineEvent.FIRST_RESPONSE
        }
        wasStreaming = vm.streamActive
    }
    // C08: the downloader reported COMPLETE. The control shows the confirmed
    // transfer state; no hash verification is implied because none is performed.
    LaunchedEffect(vm.modelDownload?.state, vm.modelDownload?.modelId) {
        val transfer = vm.modelDownload
        if (transfer?.state == com.littlebit.chat.data.ResumableModelDownloader.State.COMPLETE &&
            !settings.v4FirstInstallSeen
        ) {
            settings.v4FirstInstallSeen = true
            cinematicEvent = V4CineEvent.MODEL_INSTALL
        }
    }
    LaunchedEffect(vm.dictating) {
        if (vm.dictating && !settings.v4FirstVoiceSeen) {
            settings.v4FirstVoiceSeen = true
            cinematicEvent = V4CineEvent.VOICE_ACTIVATION
        }
    }
    LaunchedEffect(vm.studioResult) {
        if (vm.studioResult != null) cinematicEvent = V4CineEvent.STUDIO_REVEAL
    }
    LaunchedEffect(vm.imageAttachment, vm.linkedModels.size) {
        if (vm.imageAttachment != null && vm.linkedModels.isNotEmpty() && !visionSeen) {
            visionSeen = true
            cinematicEvent = V4CineEvent.VISION_PAIR
        }
    }
    LaunchedEffect(settings.activeLorebookId) {
        if (!settings.activeLorebookId.isNullOrBlank() && !loreSeen) {
            loreSeen = true
            cinematicEvent = V4CineEvent.LORE_LOCK
        }
    }
    LaunchedEffect(vm.cloudModels.size, vm.cloudMode) {
        if (vm.cloudMode && vm.cloudModels.isNotEmpty() && !settings.v4FirstCloudSeen) {
            settings.v4FirstCloudSeen = true
            cinematicEvent = V4CineEvent.CLOUD_CONNECT
        }
    }
    LaunchedEffect(route) {
        if (route == V4Route.WORKSPACE && !workspaceSeen) {
            workspaceSeen = true
            cinematicEvent = V4CineEvent.WORKSPACE_INTRO
        }
        if (route == V4Route.INSPECTOR && !inspectorSeen) {
            inspectorSeen = true
            cinematicEvent = V4CineEvent.INSPECTOR_UNFOLD
        }
    }
    LaunchedEffect(settings.theme) {
        val previous = lastTheme
        lastTheme = settings.theme
        if (previous != settings.theme && settings.theme == "AMOLED Pure Black") {
            cinematicEvent = V4CineEvent.AMOLED_LOCK
        }
    }
    // C12: an accent change is a real palette change, not decoration. The wave
    // overlay is owned by the cinematic layer and never delays the theme write.
    LaunchedEffect(settings.accent) {
        val previous = lastAccent
        lastAccent = settings.accent
        if (previous != settings.accent) cinematicEvent = V4CineEvent.ACCENT_WAVE
    }
    LaunchedEffect(vm.activeBackendLabel, vm.isLoaded) {
        val label = vm.activeBackendLabel
        val wasGpu = lastBackend.contains("VULKAN", true) || lastBackend.contains("GPU", true)
        val isCpu = label.contains("CPU", true)
        if (vm.isLoaded && wasGpu && isCpu) cinematicEvent = V4CineEvent.FALLBACK
        lastBackend = label
    }

    BackHandler(enabled = cinematicEvent != null) { cinematicEvent = null }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    // A13: predictive back drives a bounded page push behind the gesture. The
    // gesture only navigates when the system completes it; a cancelled gesture
    // restores the exact route state.
    PredictiveBackHandler(enabled = cinematicEvent == null && !drawerOpen && route != V4Route.CHAT) { progress ->
        var completed = false
        try {
            progress.collect { backProgress = it.progress }
            completed = true
        } finally {
            backProgress = 0f
            if (completed) goBack()
        }
    }

    ModelApproval(vm)
    RamGuardDialog(vm)

    Box(Modifier.fillMaxSize().background(palette.background)) {
        Column(Modifier.fillMaxSize()) {
            // C20 / A140: a real crash-recovery banner with a real escape hatch.
            vm.vulkanCrashNotice?.let { notice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLow)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .statusBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(3.dp).height(38.dp).background(v4StatusInk(V4Tone.WARNING)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("SAFE-MODE RECOVERY", style = V4Type.control.copy(fontSize = 10.sp), color = v4StatusInk(V4Tone.WARNING))
                        Text(notice, style = V4Type.bodySm, color = palette.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    V4Button("CPU MODE", { vm.loadOnCpu() }, variant = V4ButtonVariant.GHOST, compact = true)
                    V4Chip("DISMISS", selected = false, onClick = vm::dismissVulkanCrashNotice)
                }
            }

            Row(Modifier.weight(1f)) {
            if (wideLayout) {
                TabletRail(
                    current = route,
                    collapsed = railCollapsed,
                    onToggle = { railCollapsed = !railCollapsed },
                    onSelect = { go(it) },
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .graphicsLayer {
                        translationX = backProgress * 56.dp.toPx()
                        alpha = 1f - backProgress * 0.2f
                    },
            ) {
                AnimatedContent(
                    targetState = route,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (motion.reduced) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else if (isRootRoute(targetState)) {
                            (slideInHorizontally(tween(motion.duration(260), easing = V4Ease.Arch)) { -it / 4 } +
                                fadeIn(tween(motion.duration(180)))) togetherWith
                                (slideOutHorizontally(tween(motion.duration(200), easing = V4Ease.Struct)) { it / 8 } +
                                    fadeOut(tween(motion.duration(120))))
                        } else {
                            (slideInHorizontally(tween(motion.duration(260), easing = V4Ease.Arch)) { it / 4 } +
                                fadeIn(tween(motion.duration(180)))) togetherWith
                                (slideOutHorizontally(tween(motion.duration(200), easing = V4Ease.Struct)) { -it / 8 } +
                                    fadeOut(tween(motion.duration(120))))
                        }
                    },
                    label = "v4-route",
                ) { activeRoute ->
                when (activeRoute) {
                    V4Route.CHAT -> V4ChatScreen(
                        vm = vm,
                        onMenu = { drawerOpen = true },
                        onOpenControls = { go(V4Route.CHAT_CONTROLS) },
                        onOpenModelHub = { go(V4Route.MODEL_HUB) },
                        onOpenSettings = { go(V4Route.SETTINGS) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onOpenInspector = { go(V4Route.INSPECTOR) },
                        onToggleTheme = { origin -> requestTheme(settings, motion, cinematic, palette.isDark, origin) },
                    )
                    V4Route.CHAT_CONTROLS -> V4ChatControlsScreen(
                        vm = vm,
                        onBack = { goBack() },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onOpenInspector = { go(V4Route.INSPECTOR) },
                        onOpenModelHub = { go(V4Route.MODEL_HUB) },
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
                    V4Route.CLOUD -> V4CloudScreen(vm, onBack = { goBack() })
                    V4Route.SETTINGS -> V4AppearanceScreen(
                        settings = settings,
                        onRequestTheme = { targetDark, origin ->
                            requestTheme(settings, motion, cinematic, palette.isDark, origin, targetDark)
                        },
                        onBack = { goBack() },
                        onOpenEngineSettings = { go(V4Route.ENGINE_SETTINGS) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onExportChats = vm::exportChatsJson,
                    )
                    V4Route.DIAGNOSTICS -> V4DiagnosticsScreen(
                        vm = vm,
                        onBack = { goBack() },
                        onExported = { cinematicEvent = V4CineEvent.DIAGNOSTICS_SEAL },
                    )
                    V4Route.ICONS -> V4IconsScreen(onBack = { goBack() })
                    V4Route.LOREBOOKS -> V4LorebookScreen(vm, onBack = { goBack() })
                    V4Route.TOOLS -> ToolsHub(
                        vm = vm,
                        onOpenInspector = { go(V4Route.INSPECTOR) },
                        onOpenLorebooks = { go(V4Route.LOREBOOKS) },
                        onOpenCharacters = { go(V4Route.ASSISTANTS) },
                        onOpenPlugins = { go(V4Route.PLUGINS) },
                        onOpenIcons = { go(V4Route.ICONS) },
                        onOpenStudio = { go(V4Route.STUDIO) },
                        onOpenDiagnostics = { go(V4Route.DIAGNOSTICS) },
                        onOpenCloud = { go(V4Route.CLOUD) },
                        onBack = { go(V4Route.CHAT) },
                    )
                    V4Route.MODEL_HUB -> V4ModelHubScreen(
                        vm = vm,
                        onBack = { goBack() },
                        onOpenStudio = { go(V4Route.STUDIO) },
                        onMenu = { drawerOpen = true },
                    )
                    V4Route.STUDIO -> V4StudioScreen(vm) { goBack() }
                    V4Route.ASSISTANTS -> V4AssistantsScreen(
                        vm = vm,
                        onBack = { goBack() },
                        onOpenLorebooks = { go(V4Route.LOREBOOKS) },
                    )
                    V4Route.INSPECTOR -> V4InspectorScreen(vm, onBack = { goBack() })
                    V4Route.PLUGINS -> V4PluginsScreen(vm, onBack = { goBack() })
                    V4Route.ENGINE_SETTINGS -> SettingsScreen(vm = vm, onBack = { goBack() })
                }
                }
            }
            }

            if (!wideLayout) {
                BottomNavigation(
                    current = route,
                    onSelect = { go(it) },
                )
            }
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
                    .width(300.dp)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = -size.width * drawerOffset.value }
                    .background(palette.surfaceHigh),
            ) {
                DrawerContent(
                    vm = vm,
                    route = route,
                    onNavigate = { go(it) },
                    onClose = { drawerOpen = false },
                )
            }
        }

        // A02: the edition perimeter locks once around the whole shell, then
        // stays as a static 2dp frame. It is decoration, never a hit target.
        EditionPerimeter()

        // A150: the edge gesture affordance, shown only where back is available.
        if (route != V4Route.CHAT) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 2.dp)
                    .width(2.dp)
                    .height(40.dp)
                    .background(palette.primary.copy(alpha = 0.65f)),
            )
        }

        if (launchVisible) {
            val firstLaunch = !settings.v4Launched
            LaunchAssemblyOverlay(
                onFinished = {
                    launchVisible = false
                    settings.v4Launched = true
                    if (firstLaunch) cinematicEvent = V4CineEvent.ONBOARDING
                },
                durationMs = motion.cinematicDuration(3200),
            )
        }

        ThemeCinematicOverlay(cinematic)

        V4EventCinematic(cinematicEvent) { cinematicEvent = null }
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
                Spacer(Modifier.height(12.dp))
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
                V4Button("CANCEL", vm::dismissShared, variant = V4ButtonVariant.GHOST, compact = true)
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
        onCommit = { dark -> applyThemeTarget(settings, dark) },
    )
}

/** One place that maps a cinematic target onto the stored edition. */
private fun applyThemeTarget(settings: com.littlebit.chat.data.SettingsStore, dark: Boolean) {
    settings.theme = when {
        dark && settings.theme == "AMOLED Pure Black" -> "AMOLED Pure Black"
        dark -> "Dark"
        else -> "Light"
    }
}

/**
 * A25: the tablet rail. Same five destinations and same active rule as the bar,
 * rotated into a column; collapsing shortens the rail to the icon column so the
 * workspace gains the width instead of covering it.
 */
@Composable
private fun TabletRail(
    current: V4Route,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onSelect: (V4Route) -> Unit,
) {
    val palette = LocalV4Palette.current
    val railMotion = LocalV4Motion.current
    val railWidth by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (collapsed) 56.dp else 148.dp,
        animationSpec = tween(if (railMotion.reduced) 0 else 220, easing = V4Ease.Arch),
        label = "rail-width",
    )
    Column(
        Modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(palette.surfaceLow)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tabs.forEach { tab ->
            val active = routeBelongsTo(current, tab.route)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(tab.route) }
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(2.dp)
                        .height(20.dp)
                        .background(if (active) palette.primary else Color.Transparent),
                )
                Spacer(Modifier.width(10.dp))
                Icon(
                    tab.icon,
                    contentDescription = tab.label,
                    tint = if (active) palette.primary else palette.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                if (!collapsed) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        tab.label,
                        style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.6.sp),
                        color = if (active) palette.primary else palette.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        V4Chip(if (collapsed) "»" else "«", selected = false, onClick = onToggle)
    }
}

/**
 * Five destinations, each a whole area of the product. The active tab is marked
 * by a `2dp` primary rule and primary ink, not by a filled block, so the bar
 * stays a navigation instrument rather than another panel.
 */
@Composable
private fun BottomNavigation(current: V4Route, onSelect: (V4Route) -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().background(palette.background)) {
        V4Divider()
        Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
            tabs.forEachIndexed { index, tab ->
                val active = routeBelongsTo(current, tab.route)
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .v4StaggerEnter(index, staggerMs = 24, travelDp = 6f)
                        .clickable { onSelect(tab.route) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .background(if (active) palette.primary else Color.Transparent),
                    )
                    Spacer(Modifier.height(6.dp))
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = if (active) palette.primary else palette.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        tab.label,
                        style = V4Type.control.copy(fontSize = 8.sp, letterSpacing = 0.4.sp),
                        color = if (active) palette.primary else palette.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun isRootRoute(route: V4Route): Boolean = when (route) {
    V4Route.CHAT, V4Route.WORKSPACE, V4Route.TOOLS, V4Route.SETTINGS -> true
    else -> false
}

/** A02: a one-shot perimeter draw, skipped entirely under reduced motion. */
@Composable
private fun EditionPerimeter() {
    val motion = LocalV4Motion.current
    val palette = LocalV4Palette.current
    val progress = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(motion.reduced) {
        if (motion.reduced) progress.snapTo(1f) else
            progress.animateTo(1f, tween(motion.duration(420), easing = V4Ease.Arch))
    }
    Canvas(Modifier.fillMaxSize()) {
        val stroke = 2.dp.toPx()
        val t = progress.value
        drawLine(palette.primary, Offset(0f, stroke / 2f), Offset(size.width * t, stroke / 2f), stroke)
        drawLine(
            palette.primary,
            Offset(size.width, size.height - stroke / 2f),
            Offset(size.width - size.width * t, size.height - stroke / 2f),
            stroke,
        )
    }
}

private fun routeBelongsTo(current: V4Route, tab: V4Route): Boolean = when (tab) {
    V4Route.CHAT -> current == V4Route.CHAT || current == V4Route.CHAT_CONTROLS
    V4Route.TOOLS -> current == V4Route.TOOLS || current == V4Route.LOREBOOKS ||
        current == V4Route.ASSISTANTS || current == V4Route.PLUGINS ||
        current == V4Route.INSPECTOR || current == V4Route.DIAGNOSTICS || current == V4Route.ICONS
    V4Route.MODEL_HUB -> current == V4Route.MODEL_HUB || current == V4Route.STUDIO || current == V4Route.CLOUD
    V4Route.SETTINGS -> current == V4Route.SETTINGS || current == V4Route.ENGINE_SETTINGS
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
    var query by remember { mutableStateOf("") }
    val allSessions = vm.sortedSessions
    // A query searches the whole archive; only the unfiltered list is capped, so
    // a session older than the six most recent is still reachable by name.
    val sessions = if (query.isBlank()) {
        allSessions.take(6)
    } else {
        allSessions.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CantileverSlice(size = 32.dp)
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
        Spacer(Modifier.height(12.dp))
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
        Spacer(Modifier.height(6.dp))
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
            DrawerRow("CHAT CONTROLS", LbIcons.Settings, route == V4Route.CHAT_CONTROLS) { onNavigate(V4Route.CHAT_CONTROLS) }
            DrawerRow("MODEL HUB", LbIcons.ModelHub, route == V4Route.MODEL_HUB) { onNavigate(V4Route.MODEL_HUB) }
            if (vm.cloudSupported) {
                DrawerRow("CLOUD API", LbIcons.Cloud, route == V4Route.CLOUD) { onNavigate(V4Route.CLOUD) }
            }
            DrawerRow("TOOLS", LbIcons.Bolt, route == V4Route.TOOLS) { onNavigate(V4Route.TOOLS) }
            DrawerRow("LOREBOOKS", LbIcons.Lorebook, route == V4Route.LOREBOOKS) { onNavigate(V4Route.LOREBOOKS) }
            DrawerRow("SETTINGS", LbIcons.Settings, route == V4Route.SETTINGS) { onNavigate(V4Route.SETTINGS) }
            DrawerRow("DIAGNOSTICS", LbIcons.Diagnostics, route == V4Route.DIAGNOSTICS) { onNavigate(V4Route.DIAGNOSTICS) }
            Spacer(Modifier.height(12.dp))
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
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height(16.dp)
                .background(if (active) palette.primary else Color.Transparent),
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) palette.primary else palette.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = V4Type.control.copy(fontSize = 10.sp),
            color = if (active) palette.primary else palette.onSurface,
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
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height(22.dp)
                .background(if (selected) palette.primary else Color.Transparent),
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

/**
 * Tools is the home of everything that is not the conversation: creation,
 * knowledge and system inspection are separate sections rather than one long
 * list of undifferentiated rows.
 */
@Composable
private fun ToolsHub(
    vm: ChatViewModel,
    onOpenInspector: () -> Unit,
    onOpenLorebooks: () -> Unit,
    onOpenCharacters: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenIcons: () -> Unit,
    onOpenStudio: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenCloud: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(title = "Tools", subtitle = "create · knowledge · system", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            V4SectionRule("Create")
            ToolsRow("IMAGE STUDIO", "Diffusion, vision projector and image attachments", LbIcons.ImageStudio, onOpenStudio)
            ToolsRow("CHARACTERS", "Character cards, notes and world links", LbIcons.Characters, onOpenCharacters)

            V4SectionRule("Knowledge")
            ToolsRow("LOREBOOKS", "Codex with book and list editing", LbIcons.Lorebook, onOpenLorebooks)
            ToolsRow("PROMPT INSPECTOR", "System, lore and token budget strata", LbIcons.Inspector, onOpenInspector)

            V4SectionRule("System")
            ToolsRow("PLUGINS", "Calculator, clock and import utilities", LbIcons.Bolt, onOpenPlugins)
            if (vm.cloudSupported) {
                ToolsRow("CLOUD API", "Provider, endpoint and masked credential", LbIcons.Cloud, onOpenCloud)
            }
            ToolsRow("DIAGNOSTICS", "Redacted trace, export and clear", LbIcons.Diagnostics, onOpenDiagnostics)
            ToolsRow("ICON LIBRARY", "All ${LbIcons.catalogue.size} architectural vectors", LbIcons.Chat, onOpenIcons)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ToolsRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = V4Type.titleSm, color = palette.onSurface)
            Text(subtitle, style = V4Type.bodySm, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
    V4Divider()
}
