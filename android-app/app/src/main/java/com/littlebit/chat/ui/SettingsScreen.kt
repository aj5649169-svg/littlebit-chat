package com.littlebit.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged
import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.engine.SamplerConfig
import com.littlebit.chat.engine.speech.SpeechModelStore
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.LbIcons
import com.littlebit.chat.ui.v4.SlabShape
import com.littlebit.chat.ui.v4.V4Badge
import com.littlebit.chat.ui.v4.V4Button
import com.littlebit.chat.ui.v4.V4ButtonVariant
import com.littlebit.chat.ui.v4.V4Chip
import com.littlebit.chat.ui.v4.V4Divider
import com.littlebit.chat.ui.v4.V4Field
import com.littlebit.chat.ui.v4.V4ScreenHeader
import com.littlebit.chat.ui.v4.V4SettingGroup
import com.littlebit.chat.ui.v4.V4SettingRow
import com.littlebit.chat.ui.v4.V4SliderRow
import com.littlebit.chat.ui.v4.V4Tone
import com.littlebit.chat.ui.v4.V4Toggle
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RamInfo(val total: Long, val avail: Long)

private fun queryRam(context: Context): RamInfo {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    return RamInfo(info.totalMem, info.availMem)
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenWorkspace: () -> Unit = {},
    onOpenTools: () -> Unit = {},
    onOpenModelHub: () -> Unit = {},
    onOpenChatControls: () -> Unit = {},
    onOpenChat: () -> Unit = onBack,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val settings = vm.settings
    var advanced by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // Settings is a hub of focused sub-pages, never one endless scroll wall.
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val pageTitle = SettingsSearch.byId(page)?.title ?: "Settings"
    val crashFile = remember { File(context.filesDir, "last_crash.txt") }
    var crashLog by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        crashLog = runCatching { crashFile.takeIf { it.isFile }?.readText() }
            .getOrNull()?.let(com.littlebit.chat.data.CrashLog::normalize)
    }

    var lastStage by remember { mutableStateOf("") }
    LaunchedEffect(advanced, vm.busy) {
        if (advanced) lastStage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { vm.diagnosticFile.readText() }.getOrDefault("")
        }
    }
    LaunchedEffect(settings.saveKvCache) { vm.refreshKvCacheSize() }
    var totalRam by remember { mutableLongStateOf(0L) }
    var availRam by remember { mutableLongStateOf(0L) }
    LaunchedEffect(page) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        if (page == null || page == "model") {
            while (true) {
                val ram = withContext(kotlinx.coroutines.Dispatchers.IO) { queryRam(context) }
                totalRam = ram.total
                availRam = ram.avail
                delay(2000.milliseconds)
            }
        }
    }

    var threads by remember { mutableFloatStateOf(settings.threads.toFloat()) }
    var ctxSize by remember { mutableFloatStateOf(settings.contextSize.toFloat()) }
    var systemPrompt by remember { mutableStateOf(settings.systemPrompt) }
    var vulkanEnabled by remember { mutableStateOf(settings.vulkanOffload) }
    var gpuLayers by remember { mutableFloatStateOf(settings.vulkanGpuLayers.toFloat()) }
    LaunchedEffect(page) {
        if (page == "model") {
            threads = settings.threads.toFloat()
            ctxSize = settings.contextSize.toFloat()
            vulkanEnabled = settings.vulkanOffload
            gpuLayers = settings.vulkanGpuLayers.toFloat()
        } else if (page == "prompt") {
            systemPrompt = settings.systemPrompt
        }
    }

    val contexts = listOf(1024, 2048, 3072, 4096, 6144, 8192, 16384)
    var reloadNeeded by remember(vm.modelLoadSuccessVersion) { mutableStateOf(false) }
    val reduceMotion = LocalReduceMotion.current
    BackHandler(enabled = page != null) { page = null }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        V4ScreenHeader(
            title = pageTitle,
            subtitle = "engine · appearance · data",
            onBack = { if (page != null) page = null else onBack() },
            actions = {
                if (page != null) {
                    V4Button("ALL", { page = null }, variant = V4ButtonVariant.GHOST, compact = true)
                }
            },
        )
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else if (targetState != null) {
                    (slideInHorizontally(tween(220, easing = V4Ease.Arch)) { it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(180, easing = V4Ease.Struct)) { -it / 8 } + fadeOut(tween(120)))
                } else {
                    (slideInHorizontally(tween(220, easing = V4Ease.Arch)) { -it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(180, easing = V4Ease.Struct)) { it / 8 } + fadeOut(tween(120)))
                }
            },
            label = "settings-subpage",
        ) { activePage ->
            val onSubPage: (String) -> Boolean = { id -> activePage == id }
            val listState = key(activePage) { rememberLazyListState() }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (activePage == null) {
                item(key = "settings-hub") {
                    SettingsHub(
                        showPocket = vm.pocketSupported,
                        onOpen = { target ->
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            page = target
                        },
                        onOpenWorkspace = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onOpenWorkspace()
                        },
                        onOpenTools = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onOpenTools()
                        },
                        onOpenModelHub = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onOpenModelHub()
                        },
                        onOpenChatControls = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onOpenChatControls()
                        },
                        onOpenChat = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onOpenChat()
                        },
                    )
                }
            }
            if (onSubPage("model")) item(key = "ram") { RamBanner(totalRam, availRam) }
            if (onSubPage("privacy") && crashLog != null) {
                item(key = "last-crash-log") {
                    SettingPanel("Last crash log") {
                        Column(Modifier.fillMaxWidth()) {
                            Text("Last crash log", style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(crashLog.orEmpty(), modifier = Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 14, overflow = TextOverflow.Ellipsis)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SettingsAction(
                                    text = "Copy",
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                            as android.content.ClipboardManager
                                        clipboard.setPrimaryClip(
                                            android.content.ClipData.newPlainText("LittleBit crash log", crashLog.orEmpty()),
                                        )
                                    },
                                )
                                SettingsAction(
                                    text = "Report",
                                    onClick = {
                                        val report = android.content.Intent(android.content.Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(android.content.Intent.EXTRA_SUBJECT, "LittleBit Chat crash log")
                                            .putExtra(android.content.Intent.EXTRA_TEXT, crashLog.orEmpty())
                                        context.startActivity(
                                            android.content.Intent.createChooser(report, "Report crash"),
                                        )
                                    },
                                )
                                SettingsAction(
                                    text = "Delete",
                                    destructive = true,
                                    onClick = { crashFile.delete(); crashLog = null },
                                )
                            }
                        }
                    }
                }
            }
            if (onSubPage("diagnostics")) item(key = "diagnostics") {
                DiagnosticsSettings(vm)
            }
            if (onSubPage("pocket") && vm.pocketSupported) {
                item(key = "pocket-station") { PocketStationSettings(vm) }
            }
            if (onSubPage("privacy")) item(key = "privacy") {
                SettingPanel("Privacy & permissions") {
                    val requested = remember {
                        runCatching {
                            context.packageManager
                                .getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
                                .requestedPermissions?.toList().orEmpty()
                        }.getOrDefault(emptyList())
                    }
                    val network = requested.filter {
                        it == android.Manifest.permission.INTERNET ||
                            it == android.Manifest.permission.ACCESS_NETWORK_STATE
                    }
                    val labels = remember(requested) { PermissionLabels.labelsFor(requested) }
                    Text(
                        if (network.isEmpty()) "Zero network permissions — verified on this install"
                        else "Network permissions enabled (Standard edition)",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (network.isEmpty()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (labels.isEmpty()) {
                        Text(
                            "This build declares no runtime permissions at all.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            labels.forEach { label ->
                                SettingsBadge(text = label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (onSubPage("storage")) item(key = "history-import") {
                var importStatus by remember { mutableStateOf<String?>(null) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val picker = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val text = runCatching {
                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                                val limit = com.littlebit.chat.data.ChatImport.MAX_TEXT_CHARS + 1
                                val buf = CharArray(8192)
                                val out = StringBuilder()
                                while (out.length < limit) {
                                    val n = reader.read(buf, 0, minOf(buf.size, limit - out.length))
                                    if (n < 0) break
                                    out.appendRange(buf, 0, n)
                                }
                                out.toString()
                            }
                        }.getOrNull()
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            importStatus = if (text.isNullOrBlank()) {
                                "Could not read that file."
                            } else {
                                vm.importChat(text) ?: "Chat imported."
                            }
                        }
                    }
                }
                SettingPanel("Chat history & backups") {
                    Text(
                        "Stored conversations: ${vm.sessions.size}. Import a LittleBit Chat JSON export, SillyTavern .jsonl log, or OpenAI conversations.json file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsAction(
                        text = "Import chat export",
                        primary = true,
                        onClick = { picker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    )
                    importStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (onSubPage("storage")) item(key = "speech-models") {
                SpeechModelsPanel(context)
            }
            if (onSubPage("storage")) item(key = "storage-kv") {
                SettingPanel("Prompt KV cache") {
                    Text(
                        "Disk footprint: ${com.littlebit.chat.engine.KvCacheStore.formatBytes(vm.kvCacheBytes)}. Only the two most recent chats are cached.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingsAction(
                        text = "Clear KV cache",
                        enabled = !vm.busy && vm.kvCacheBytes > 0L,
                        onClick = vm::clearKvCache,
                    )
                }
            }
            if (onSubPage("model")) item(key = "backend-model") { SettingPanel("Backend & Model") {
                    SliderRow(
                        label = "CPU Threads",
                        value = threads,
                        range = 2f..8f,
                        steps = 5,
                        display = threads.roundToInt().toString(),
                        onChange = { threads = it },
                        onChangeFinished = { vm.onThreadsChanged(threads.roundToInt()) },
                    )
                run {
                    SliderRow(
                        label = "Context Size",
                        value = contexts.indices.minBy { kotlin.math.abs(contexts[it] - ctxSize) }.toFloat(),
                        range = 0f..6f, steps = 5, display = ctxSize.roundToInt().toString(),
                        onChange = { ctxSize = contexts[it.roundToInt()].toFloat() },
                        onChangeFinished = { settings.contextSize = ctxSize.toInt(); reloadNeeded = true },
                    )
                    Choices("Quick context", listOf("2K","4K","8K","16K"), "${ctxSize.toInt()/1024}K") {
                        ctxSize = it.dropLast(1).toInt() * 1024f
                        settings.contextSize = ctxSize.toInt()
                        reloadNeeded = true
                    }
                }
                    SwitchRow(
                        title = "Vulkan GPU Offload",
                        subtitle = "Enabled by default. Reload after changing backend.",
                        checked = vulkanEnabled,
                        onCheckedChange = {
                            vulkanEnabled = it
                            settings.vulkanOffload = it
                            reloadNeeded = true
                        },
                    )
                if (vulkanEnabled) {
                    run {
                        Column {
                            SliderRow(
                                label = "GPU Layers (n_gpu_layers)",
                                value = gpuLayers,
                                range = 0f..99f,
                                steps = 98,
                                display = gpuLayers.roundToInt().toString(),
                                onChange = { gpuLayers = it },
                                onChangeFinished = {
                                    reloadNeeded = true
                                    settings.vulkanGpuLayers = gpuLayers.roundToInt()
                                    gpuLayers = settings.vulkanGpuLayers.toFloat()
                                },
                            )
                            Choices("Quick offload", listOf("CPU 0","Half","All 99"), when (gpuLayers.toInt()) {
                                0 -> "CPU 0"; 50 -> "Half"; 99 -> "All 99"; else -> ""
                            }) { gpuLayers = when(it) { "CPU 0" -> 0f; "Half" -> 50f; else -> 99f }
                                settings.vulkanGpuLayers = gpuLayers.toInt(); reloadNeeded = true }
                            Text(
                                "Reload model after changing GPU offload. On Mali GPUs, compare t/s against CPU KleidiAI.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                SwitchRow(
                    title = "Vulkan Flash Attention",
                    subtitle = "Quantize KV cache to Q8_0 on Vulkan for lower VRAM and faster prefill. CPU uses F16.",
                    checked = settings.flash,
                ) { settings.flash = it; reloadNeeded = true }
                Choices(
                    title = "Prefill batch · reload model",
                    choices = listOf("256", "512"),
                    selected = settings.batch.coerceAtMost(512).toString(),
                ) { settings.batch = it.toInt(); reloadNeeded = true }
                SwitchRow(
                    title = "Keep KV cache on disk",
                    subtitle = "Off by default. A saved cache is restored when this chat reopens; no reply writes one automatically.",
                    checked = settings.saveKvCache,
                ) { enabled ->
                    settings.saveKvCache = enabled
                    vm.invalidateDraft()
                    vm.refreshKvCacheSize()
                }
                if (settings.saveKvCache) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsAction(
                            text = if (vm.kvSaving) "Saving…" else "Save cache now",
                            primary = true,
                            enabled = !vm.busy,
                            onClick = vm::saveKvCacheNow,
                        )
                        SettingsAction(
                            text = "Clear (${com.littlebit.chat.engine.KvCacheStore.formatBytes(vm.kvCacheBytes)})",
                            enabled = !vm.busy,
                            onClick = vm::clearKvCache,
                        )
                    }
                    Text(
                        "Saving pauses chat until the native write returns. Chats shorter than 1K tokens are skipped.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    vm.kvSaveStatus?.let { status ->
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            } }
            if (onSubPage("model") && vm.isLoaded && reloadNeeded) item(key = "reload-needed") { SettingPanel("Engine settings changed") {
                SettingsAction(text = "Reload now", primary = true, enabled = !vm.busy, onClick = vm::reloadLastModel)
            } }
            if (onSubPage("model")) item(key = "background-behavior") { SettingPanel("Background behavior") {
                Choices("Thinking budget", listOf("Off","256","512","1024","Unlimited"), settings.thinkingBudget) { settings.thinkingBudget = it; vm.invalidateDraft() }
                SwitchRow("Generation notification", "Show speed and Stop during replies", settings.notifyGeneration) { settings.notifyGeneration = it }
                SwitchRow(
                    "Auto-summarize long chats",
                    "Fold old turns into notes near 80% of context",
                    settings.autoSummarize,
                ) { settings.autoSummarize = it }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsAction(
                        text = "Summarize this chat",
                        enabled = !vm.busy,
                        onClick = { vm.summarizeChat(force = true) },
                    )
                    val covered = vm.currentSession?.summarizedUntilOrdinal ?: -1
                    if (covered >= 0) {
                        Text(
                            "Summarized $covered turns",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Choices("Auto-unload in background", listOf("Off","After 1 min","Immediately"), settings.unloadPolicy) { settings.unloadPolicy = it }
                Choices("Unload idle model", listOf("Off","2 min","5 min","10 min"), settings.idleUnload) {
                    settings.idleUnload = it
                    vm.scheduleIdleUnload()
                }
                SwitchRow("Keep screen awake", "During generation", settings.keepAwake) { settings.keepAwake = it }
                SwitchRow(
                    title = "RAM safety warnings",
                    subtitle = "Warn before a load that may swap. Off bypasses the pre-load modal entirely.",
                    checked = settings.ramSafetyWarnings,
                ) { settings.ramSafetyWarnings = it }
            } }
            if (onSubPage("appearance")) item(key = "chat-display") { SettingPanel("Chat display") {
                SwitchRow(
                    title = "Show context usage bar",
                    subtitle = "Context used / max under the composer",
                    checked = settings.showContextBar,
                ) { settings.showContextBar = it }
            } }
            if (onSubPage("model") && vm.cloudSupported) item(key = "cloud-api") { SettingPanel("Cloud API · Standard edition") { CloudSettings(vm) } }
            if (onSubPage("appearance")) item(key = "appearance-motion") { SettingPanel("Appearance & Motion") {
                    Choices("Theme", listOf("System","Dark","Light","AMOLED Pure Black"), settings.theme) { settings.theme = it }
                    Choices("Accent", listOf("Amber","Emerald","Ocean Blue","Violet","Rose"), settings.accent) { settings.accent = it }
                    Choices("Chat text", listOf("Compact 13sp","Normal 15sp","Large 17sp"),
                when(settings.font) { 13 -> "Compact 13sp"; 17 -> "Large 17sp"; else -> "Normal 15sp" }) {
                settings.font = it.substringAfter(' ').removeSuffix("sp").toInt()
            }
                    SwitchRow("Haptics", "Feedback on chat actions", settings.haptics) { settings.haptics = it }
                    SwitchRow(
                        title = "Reduce motion",
                        subtitle = "Skip cinematics, splash sweep and optional microinteractions",
                        checked = settings.reduceMotion || settings.v4MotionQuality == "Reduced",
                    ) { enabled ->
                        settings.reduceMotion = enabled
                        settings.v4MotionQuality = if (enabled) "Reduced" else "Balanced"
                    }
                    Choices("Performance caption", listOf("Off", "Minimal", "Detailed"), settings.captionMode) { settings.captionMode = it }
            } }
            if (onSubPage("prompt")) item(key = "prompt-presets", contentType = "prompt-settings") { SettingPanel("Persona & Prompt") {
                val presets = mapOf("Concise" to SettingsStore.DEFAULT_SYSTEM_PROMPT,
                    "Coder" to "Write correct code. Explain choices briefly.",
                    "Study Tutor" to "Teach step by step, with examples and checks for understanding.",
                    "Creative" to "Tell vivid stories with original details and distinctive voices.")
                Choices("System persona", presets.keys.toList() + "Custom", settings.persona) {
                    settings.persona = it
                    systemPrompt = presets[it] ?: settings.customPrompt
                    settings.systemPrompt = systemPrompt
                    vm.invalidateDraft()
                }
                val templateLabels = com.littlebit.chat.engine.ChatTemplate.entries.associateBy { it.id }
                var templateId by remember { mutableStateOf(settings.chatTemplate) }
                var customTemplate by remember { mutableStateOf(settings.customTemplate) }
                LaunchedEffect(settings.chatTemplate, settings.customTemplate) {
                    templateId = settings.chatTemplate
                    customTemplate = settings.customTemplate
                }
                Choices("Chat template", templateLabels.keys.sorted().map { id ->
                    val t = templateLabels[id]!!
                    if (t.id == com.littlebit.chat.engine.ChatTemplate.MODEL_DEFAULT.id) "Model default" else t.label
                }, templateLabels.entries.firstOrNull { it.key == templateId }?.value?.let {
                    if (it.id == com.littlebit.chat.engine.ChatTemplate.MODEL_DEFAULT.id) "Model default" else it.label
                } ?: "Model default") { label ->
                    val id = templateLabels.entries.firstOrNull { it.value.label == label && it.value.id != com.littlebit.chat.engine.ChatTemplate.MODEL_DEFAULT.id }?.key
                        ?: com.littlebit.chat.engine.ChatTemplate.MODEL_DEFAULT.id
                    templateId = id
                    settings.chatTemplate = id
                    vm.invalidateDraft()
                }
                if (templateId == com.littlebit.chat.engine.ChatTemplate.CUSTOM.id) {
                    Column {
                        Text("Custom template", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        SettingsField(
                            value = customTemplate,
                            onValueChange = {
                                customTemplate = it
                                settings.customTemplate = it
                                settings.chatTemplate = com.littlebit.chat.engine.ChatTemplate.CUSTOM.id
                                vm.invalidateDraft()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            label = { Text("{{system}}, {{history}}, {{prompt}} placeholders") },
                            fieldName = "Custom template",
                        )
                    }
                }
            } }
            if (onSubPage("prompt")) item(key = "system-prompt-editor", contentType = "prompt-editor") {
                val editor = remember { BringIntoViewRequester() }
                var focused by remember { mutableStateOf(false) }
                val keyboardVisible = WindowInsets.isImeVisible
                LaunchedEffect(focused, keyboardVisible) {
                    if (focused && keyboardVisible) editor.bringIntoView()
                }
                SettingPanel("System Prompt") {
                    SettingsField(
                        value = systemPrompt,
                        onValueChange = {
                            systemPrompt = it
                            settings.persona = "Custom"
                            settings.customPrompt = it
                            settings.systemPrompt = it
                            vm.invalidateDraft()
                        },
                        modifier = Modifier.fillMaxWidth()
                            .bringIntoViewRequester(editor)
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = "System prompt" },
                        minLines = 3,
                        maxLines = 8,
                    )
                }
            }
            if (onSubPage("model") && (vm.isLoaded || settings.benchmarkHistory != "[]")) item(key = "quick-benchmark") {
                SettingPanel("Quick benchmark") {
                    Text("Runs a fixed Fast prompt on the loaded backend. Reload with the other backend to compare.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    var benchmarkSetup by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsAction(
                            text = if (vm.benchmarking) "Running…" else "Benchmark…",
                            primary = true,
                            enabled = vm.isLoaded && !vm.busy,
                            onClick = { benchmarkSetup = true },
                        )
                        if (vm.benchmarking) {
                            SettingsAction(text = "Cancel", destructive = true, onClick = vm::cancelBenchmark)
                        } else {
                            SettingsAction(
                                text = "Auto-pick backend",
                                enabled = vm.isLoaded && !vm.busy,
                                onClick = vm::compareBackends,
                            )
                        }
                    }
                    if (benchmarkSetup) BenchmarkSetupDialog(vm, totalRam, availRam) { benchmarkSetup = false }
                    vm.comparison?.let { (cpu,gpu) ->
                        Text("CPU %.1f t/s · ".format(cpu) + if (gpu > 0) "Vulkan %.1f t/s".format(gpu) else "Vulkan unavailable")
                        SettingsAction(text = "Apply faster backend", primary = true, enabled = !vm.busy, onClick = vm::applyWinner)
                    }
                    val rows = org.json.JSONArray(settings.benchmarkHistory)
                    for (i in 0 until rows.length()) Text(rows.getString(i), modifier = Modifier.padding(vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (onSubPage("model")) item(key = "features") {
                SettingPanel("Chat modes & features") {
                    SwitchRow(
                        title = "Instant Reply (Background Pre-Warm)",
                        subtitle = "Drafts your reply while you type — shows a “Pre-warming…” dot in the chat bar.",
                        checked = vm.instantReply,
                        onCheckedChange = vm::updateInstantReply,
                    )
                    SwitchRow(
                        title = "Fast Mode by default",
                        subtitle = "Skip the reasoning chain (/no_think) — faster answers, less heat.",
                        checked = vm.fastMode,
                        onCheckedChange = vm::updateFastMode,
                    )
                }
            }
            if (onSubPage("prompt")) item(key = "prompt-advanced-toggle") {
                SettingsAction(
                    text = if (advanced) "Hide Sampler Suite  ▴" else "Sampler Suite & Advanced  ▾",
                    onClick = { advanced = !advanced },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (onSubPage("prompt") && advanced) {
                item(key = "prompt-reset") {
                    SettingsAction(
                        text = "Reset engine defaults",
                        onClick = {
                            settings.batch = 512; settings.flash = true
                            settings.maxTokens = 1024; reloadNeeded = true
                        },
                    )
                }
                item(key = "sampler-suite") { SamplerSuite(settings) }
                if (lastStage.isNotBlank()) item(key = "last-stage") {
                    SettingPanel("Last inference stage") {
                        androidx.compose.foundation.text.selection.SelectionContainer { Text(lastStage) }
                    }
                }
                item(key = "prompt-output-limit") {
                    SettingPanel("Output token limit") {
                        Choices("Output token limit", com.littlebit.chat.engine.outputLimits.map { it.toString() }, settings.maxTokens.toString()) { settings.maxTokens = it.toInt() }
                    }
                }
                item(key = "stop-strings") { SettingPanel("Stop strings") {
                    var stopText by remember { mutableStateOf(settings.stopStrings) }
                    SettingsField(
                        value = stopText,
                        onValueChange = { stopText = it; settings.stopStrings = it },
                        label = { Text("One hard stop per line (max 8 · 64 chars each; enforced in the generation loop)") },
                        fieldName = "Stop strings",
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                    )
                } }
            }
            item(key = "footer") { Spacer(Modifier.height(16.dp)) }
        }
        }
    }
}

/**
 * The settings landing view: five category cards and a working search, so a
 * setting is one tap away instead of buried at the bottom of a long scroll.
 */
private data class HubLink(
    val title: String,
    val detail: String,
    val keywords: String,
    val onClick: () -> Unit,
)

@Composable
private fun SettingsHub(
    /** Offline has no Pocket Station client, so the category is not offered. */
    showPocket: Boolean = false,
    onOpen: (String) -> Unit,
    onOpenWorkspace: () -> Unit = {},
    onOpenTools: () -> Unit = {},
    onOpenModelHub: () -> Unit = {},
    onOpenChatControls: () -> Unit = {},
    onOpenChat: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val needle = query.trim()
    val shown = SettingsSearch.matching(needle)
        .filter { showPocket || it.id != "pocket" }
    val palette = LocalV4Palette.current
    val focusManager = LocalFocusManager.current
    val hubLinks = listOf(
        HubLink(
            "Workspace",
            "Conversation archive, search, pin, rename & delete",
            "workspace archive conversations history chats",
            onOpenWorkspace,
        ),
        HubLink(
            "Models",
            "Model Hub: load, link & download GGUF / vision weights",
            "models hub gguf vision download local switch",
            onOpenModelHub,
        ),
        HubLink(
            "Tools",
            "Image Studio, Characters, Lorebooks, Inspector, Plugins & Cloud",
            "tools studio image characters lorebooks inspector plugins cloud",
            onOpenTools,
        ),
        HubLink(
            "Chat & Advanced Settings",
            "Fast mode, Reasoning budget, Author's note, Voice & Samplers",
            "chat advanced settings author note voice tts sampler",
            onOpenChatControls,
        ),
        HubLink(
            "Chat",
            "Return to full-screen conversation",
            "chat conversation",
            onOpenChat,
        ),
    )
    val queryWords = needle.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val shownLinks = if (queryWords.isEmpty()) {
        hubLinks
    } else {
        hubLinks.filter { link ->
            val haystack = "${link.title} ${link.detail} ${link.keywords}"
            queryWords.all { word -> haystack.contains(word, ignoreCase = true) }
        }
    }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        V4Field(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = "Search settings",
            placeholder = "Search theme, model, workspace, tools, prompt…",
            singleLine = true,
            minHeight = 48.dp,
            imeAction = ImeAction.Search,
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            boxed = true,
            leadingIcon = LbIcons.Search,
            onClear = { query = "" },
            semanticsLabel = "Search settings",
        )
        Spacer(Modifier.height(2.dp))
        if (shown.isEmpty() && shownLinks.isEmpty()) {
            V4SettingGroup(title = "No matches") {
                Text(
                    "No settings match \"$needle\".",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        shown.forEachIndexed { index, category ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .v4StaggerEnter(index, staggerMs = 26)
                    .background(palette.surfaceLow, SlabShape)
                    .border(1.dp, palette.outlineVariant.copy(alpha = 0.75f), SlabShape)
                    .clickable {
                        focusManager.clearFocus(force = true)
                        onOpen(category.id)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(28.dp)
                        .background(palette.primary),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(category.title, style = V4Type.titleSm, color = palette.onSurface)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        category.summary,
                        style = V4Type.bodySm,
                        color = palette.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    LbIcons.ChevronRight,
                    contentDescription = null,
                    tint = palette.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (shownLinks.isNotEmpty()) {
            V4SettingGroup("Workspace, Tools & Models") {
                shownLinks.forEachIndexed { idx, link ->
                    if (idx > 0) V4Divider()
                    V4SettingRow(
                        title = link.title,
                        detail = link.detail,
                        onClick = link.onClick,
                        control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun RamBanner(total: Long, avail: Long) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Device & memory") {
        if (total > 0) {
            Text(
                "%.1f GB free of %.1f GB".format(avail / 1e9, total / 1e9),
                style = V4Type.titleSm,
                color = palette.onSurface,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .height(4.dp)
                    .background(palette.surfaceHigh),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth((avail.toFloat() / total).coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(palette.primary),
                )
            }
            Text(
                when {
                    total >= 12L * 1024 * 1024 * 1024 ->
                        "Compact, 8B spotlight and Large 2-bit tiers are all safe on this device."
                    total >= 8L * 1024 * 1024 * 1024 ->
                        "Compact and 8B spotlight tiers fit. Large 2-bit models fit with a 2K context."
                    else ->
                        "Stick to Compact models (0.6B–3B) — and close background apps before loading."
                },
                style = V4Type.bodySm,
                color = palette.onSurfaceVariant,
            )
        } else {
            Text("Reading memory info…", style = V4Type.bodySm, color = palette.onSurfaceVariant)
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    display: String,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
) {
    V4SliderRow(
        label = label,
        value = value,
        display = display,
        onValueChange = onChange,
        valueRange = range,
        steps = steps,
        enabled = enabled,
        onValueChangeFinished = onChangeFinished,
    )
}

@Composable
private fun SamplerSuite(settings: SettingsStore) {
    var sampler by remember { mutableStateOf(settings.samplerConfig) }
    var seedText by remember { mutableStateOf(settings.samplerConfig.seed.toString()) }
    var showAdvanced by remember { mutableStateOf(false) }

    val parsedSeed = seedText.trim().toLongOrNull()
    val seedValid = parsedSeed == SamplerConfig.DEFAULT_SEED ||
        (parsedSeed != null && parsedSeed in 0L..SamplerConfig.MAX_SEED)

    fun persist(value: SamplerConfig) {
        val safe = value.clamped()
        sampler = safe
        settings.samplerConfig = safe
    }

    SettingPanel("Sampler suite") {
        Text(
            "These controls apply to local generation.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SliderRow(
            label = "Temperature",
            value = sampler.temperature.toFloat(),
            range = 0f..2f,
            steps = 39,
            display = "%.2f".format(sampler.temperature),
            onChange = { sampler = sampler.copy(temperature = it.toDouble()) },
            onChangeFinished = { persist(sampler) },
        )
        SliderRow(
            label = "Repeat Penalty",
            value = sampler.repeatPenalty.toFloat(),
            range = 1f..2f,
            steps = 49,
            display = "%.2f".format(sampler.repeatPenalty),
            onChange = { sampler = sampler.copy(repeatPenalty = it.toDouble()) },
            onChangeFinished = { persist(sampler) },
        )
        SliderRow(
            label = "DRY Multiplier",
            value = sampler.dryMultiplier.toFloat(),
            range = 0f..2f,
            steps = 39,
            display = "%.2f".format(sampler.dryMultiplier),
            onChange = { sampler = sampler.copy(dryMultiplier = it.toDouble()) },
            onChangeFinished = { persist(sampler) },
        )
        val topKChoices = listOf("0", "20", "40", "80", "160", "320", "640", "1000")
        Choices(
            title = "Top K",
            choices = topKChoices,
            selected = sampler.topK.toString(),
        ) { value -> persist(sampler.copy(topK = value.toInt())) }
        Choices(
            title = "Top P (%)",
            choices = listOf("80", "90", "95", "100"),
            selected = (sampler.topP * 100.0).roundToInt().toString(),
            enabled = !sampler.mirostatEnabled,
        ) { value -> persist(sampler.copy(topP = value.toInt() / 100.0)) }
        Choices(
            title = "Min P (%)",
            choices = listOf("0", "5", "10"),
            selected = (sampler.minP * 100.0).roundToInt().toString(),
            enabled = !sampler.mirostatEnabled,
        ) { value -> persist(sampler.copy(minP = value.toInt() / 100.0)) }

        SettingsField(
            value = seedText,
            onValueChange = { text ->
                seedText = text
                val seed = text.trim().toLongOrNull()
                if (seed != null &&
                    (seed == SamplerConfig.DEFAULT_SEED || seed in 0L..SamplerConfig.MAX_SEED)
                ) {
                    persist(sampler.copy(seed = seed))
                }
            },
            label = { Text("Seed lock (−1 = random)") },
            fieldName = "Seed lock",
            supportingText = {
                if (!seedValid) Text("Enter −1 or an integer from 0 to ${SamplerConfig.MAX_SEED}.")
            },
            isError = !seedValid,
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        SettingsAction(
            text = if (showAdvanced) "Hide optional samplers" else "Show optional samplers",
            onClick = { showAdvanced = !showAdvanced },
        )

        if (showAdvanced) {
            SliderRow(
                label = "Penalty Window",
                value = sampler.penaltyLastN.toFloat(),
                range = 0f..512f,
                steps = 127,
                display = sampler.penaltyLastN.toString(),
                onChange = { sampler = sampler.copy(penaltyLastN = it.toInt()) },
                onChangeFinished = { persist(sampler) },
            )
            SliderRow(
                label = "Frequency Penalty",
                value = sampler.frequencyPenalty.toFloat(),
                range = -2f..2f,
                steps = 79,
                display = "%.2f".format(sampler.frequencyPenalty),
                onChange = { sampler = sampler.copy(frequencyPenalty = it.toDouble()) },
                onChangeFinished = { persist(sampler) },
            )
            SliderRow(
                label = "Presence Penalty",
                value = sampler.presencePenalty.toFloat(),
                range = -2f..2f,
                steps = 79,
                display = "%.2f".format(sampler.presencePenalty),
                onChange = { sampler = sampler.copy(presencePenalty = it.toDouble()) },
                onChangeFinished = { persist(sampler) },
            )
            SliderRow(
                label = "DRY Base",
                value = sampler.dryBase.toFloat(),
                range = 1f..4f,
                steps = 59,
                display = "%.2f".format(sampler.dryBase),
                onChange = { sampler = sampler.copy(dryBase = it.toDouble()) },
                onChangeFinished = { persist(sampler) },
            )
            SliderRow(
                label = "DRY Allowed Length",
                value = sampler.dryAllowedLength.toFloat(),
                range = 0f..128f,
                steps = 31,
                display = sampler.dryAllowedLength.toString(),
                onChange = { sampler = sampler.copy(dryAllowedLength = it.toInt()) },
                onChangeFinished = { persist(sampler) },
            )
            SliderRow(
                label = "DRY Window",
                value = sampler.dryPenaltyLastN.toFloat(),
                range = 0f..512f,
                steps = 127,
                display = sampler.dryPenaltyLastN.toString(),
                onChange = { sampler = sampler.copy(dryPenaltyLastN = it.toInt()) },
                onChangeFinished = { persist(sampler) },
            )

            val typicalEnabled = sampler.typicalP < 1.0
            SwitchRow(
                title = "Typical-p",
                subtitle = "Keep locally typical tokens before nucleus filtering.",
                checked = typicalEnabled,
                enabled = !sampler.mirostatEnabled,
            ) { enabled ->
                persist(sampler.copy(typicalP = if (enabled) 0.90 else 1.0))
            }
            if (typicalEnabled) {
                SliderRow(
                    label = "Typical-p",
                    value = sampler.typicalP.toFloat(),
                    range = 0f..1f,
                    steps = 19,
                    enabled = !sampler.mirostatEnabled,
                    display = "%.2f".format(sampler.typicalP),
                    onChange = { sampler = sampler.copy(typicalP = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
            }

            val topNSigmaEnabled = sampler.topNSigma > 0.0
            SwitchRow(
                title = "Top-N-Sigma",
                subtitle = "Discard logits far below the leading distribution.",
                checked = topNSigmaEnabled,
                enabled = !sampler.mirostatEnabled,
            ) { enabled ->
                persist(sampler.copy(topNSigma = if (enabled) 1.0 else 0.0))
            }
            if (topNSigmaEnabled) {
                SliderRow(
                    label = "Top-N-Sigma",
                    value = sampler.topNSigma.toFloat(),
                    range = 0f..100f,
                    steps = 99,
                    enabled = !sampler.mirostatEnabled,
                    display = "%.2f".format(sampler.topNSigma),
                    onChange = { sampler = sampler.copy(topNSigma = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
            }

            val xtcEnabled = sampler.xtcProbability > 0.0
            SwitchRow(
                title = "XTC",
                subtitle = "Remove likely tokens to counter repetition.",
                checked = xtcEnabled,
                enabled = !sampler.mirostatEnabled,
            ) { enabled ->
                persist(sampler.copy(xtcProbability = if (enabled) 0.20 else 0.0))
            }
            if (xtcEnabled) {
                SliderRow(
                    label = "XTC Probability",
                    value = sampler.xtcProbability.toFloat(),
                    range = 0f..1f,
                    steps = 19,
                    enabled = !sampler.mirostatEnabled,
                    display = "%.2f".format(sampler.xtcProbability),
                    onChange = { sampler = sampler.copy(xtcProbability = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
                SliderRow(
                    label = "XTC Threshold",
                    value = sampler.xtcThreshold.toFloat(),
                    range = 0f..0.5f,
                    steps = 9,
                    enabled = !sampler.mirostatEnabled,
                    display = "%.2f".format(sampler.xtcThreshold),
                    onChange = { sampler = sampler.copy(xtcThreshold = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
            }

            val dynatempEnabled = sampler.dynatempRange > 0.0
            SwitchRow(
                title = "Dynamic Temperature",
                subtitle = "Replaces fixed temperature scaling with entropy-aware scaling.",
                checked = dynatempEnabled,
            ) { enabled ->
                persist(sampler.copy(dynatempRange = if (enabled) 0.50 else 0.0))
            }
            if (dynatempEnabled) {
                SliderRow(
                    label = "Dynamic Temperature Range",
                    value = sampler.dynatempRange.toFloat(),
                    range = 0f..4f,
                    steps = 39,
                    display = "%.2f".format(sampler.dynatempRange),
                    onChange = { sampler = sampler.copy(dynatempRange = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
                SliderRow(
                    label = "Dynamic Temperature Exponent",
                    value = sampler.dynatempExponent.toFloat(),
                    range = 0.01f..4f,
                    steps = 398,
                    display = "%.2f".format(sampler.dynatempExponent),
                    onChange = { sampler = sampler.copy(dynatempExponent = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
            }

            SwitchRow(
                title = "Mirostat v2",
                subtitle = "Adaptive surprise targeting. Bypasses Typical, Top-N-Sigma, Top P, Min P, and XTC.",
                checked = sampler.mirostatEnabled,
            ) { enabled -> persist(sampler.copy(mirostatEnabled = enabled)) }
            if (sampler.mirostatEnabled) {
                SliderRow(
                    label = "Mirostat Tau",
                    value = sampler.mirostatTau.toFloat(),
                    range = 0.01f..10f,
                    steps = 998,
                    display = "%.2f".format(sampler.mirostatTau),
                    onChange = { sampler = sampler.copy(mirostatTau = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
                SliderRow(
                    label = "Mirostat Eta",
                    value = sampler.mirostatEta.toFloat(),
                    range = 0.001f..1f,
                    steps = 998,
                    display = "%.3f".format(sampler.mirostatEta),
                    onChange = { sampler = sampler.copy(mirostatEta = it.toDouble()) },
                    onChangeFinished = { persist(sampler) },
                )
            }
        }

        SettingsAction(
            text = "Reset samplers to defaults",
            onClick = {
                persist(SamplerConfig.DEFAULT)
                seedText = SamplerConfig.DEFAULT_SEED.toString()
            },
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CloudSettings(vm: ChatViewModel) {
    val settings = vm.settings
    var preset by remember { mutableStateOf(com.littlebit.chat.net.CloudPreset.byLabel(settings.cloudPreset)) }
    var endpoint by remember { mutableStateOf(settings.cloudEndpoint) }
    var model by remember { mutableStateOf(settings.cloudModel) }
    var key by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var keyVersion by remember { mutableIntStateOf(0) }
    val hasKey = remember(keyVersion) { vm.cloudHasKey() }
    val valid = remember(endpoint) { com.littlebit.chat.net.CloudEndpointValidator.isAllowed(endpoint) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // UI-01: a scrolling row hid presets off-screen instead of wrapping.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (option in com.littlebit.chat.net.CloudPreset.entries) {
                V4Chip(
                    option.label,
                    preset == option,
                    {
                        vm.applyCloudPreset(option)
                        preset = option
                        endpoint = settings.cloudEndpoint
                        model = settings.cloudModel
                        status = null
                    },
                )
            }
        }
        SettingsField(
            value = endpoint,
            onValueChange = { endpoint = it; settings.cloudEndpoint = it },
            label = { Text("Base URL") },
            fieldName = "Base URL",
            singleLine = true,
            isError = !valid,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!valid) {
            Text(
                "Public hosts need https://. http:// is allowed only for localhost and private LAN addresses.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        SettingsField(
            value = model,
            onValueChange = { model = it; settings.cloudModel = it },
            label = { Text("Model ID") },
            fieldName = "Model ID",
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsAction(
                text = if (vm.cloudBusy) "Fetching…" else "Fetch models",
                enabled = !vm.cloudBusy && valid,
                onClick = vm::fetchCloudModels,
            )
            if (hasKey) SettingsBadge(
                text = "Key saved",
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (vm.cloudModels.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (id in vm.cloudModels) {
                    V4Chip(id, model == id, { model = id; settings.cloudModel = id })
                }
            }
        }
        SettingsField(
            value = key,
            onValueChange = { key = it },
            label = { Text(if (hasKey) "Replace API key" else "API key") },
            fieldName = "API key",
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsAction(
                text = "Save key",
                primary = true,
                enabled = key.isNotBlank(),
                onClick = {
                    status = vm.saveCloudKey(key)
                    key = ""
                    keyVersion++
                },
            )
            SettingsAction(
                text = "Remove key",
                destructive = true,
                enabled = hasKey,
                onClick = {
                    vm.clearCloudKey()
                    status = "Key removed"
                    keyVersion++
                },
            )
        }
        SwitchRow(
            title = "Use Cloud for new messages",
            subtitle = "Streams to the provider instead of the local engine. Off by default.",
            checked = vm.cloudMode,
        ) { vm.updateCloudMode(it) }
        Text(
            "Cloud mode sends the visible chat turns to this endpoint. Keys are encrypted with AndroidKeyStore and never logged.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        status?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it.contains("fail", true) || it.contains("error", true)) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    V4SettingRow(
        title = title,
        detail = subtitle,
        control = {
            V4Toggle(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
        },
    )
    V4Divider()
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Choices(
    title: String,
    choices: List<String>,
    selected: String,
    enabled: Boolean = true,
    choose: (String) -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            title.uppercase(),
            style = V4Type.control.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            choices.forEach { item ->
                if (title == "Accent") {
                    AccentSwatch(item, selected == item, enabled) { choose(item) }
                } else {
                    V4Chip(item, selected == item, { choose(item) }, enabled = enabled)
                }
            }
        }
    }
}

/** A123: the swatch stamps in with a spring when it becomes the palette. */
@Composable
private fun AccentSwatch(item: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalV4Palette.current
    val swatches = mapOf(
        "Amber" to Color(0xFFF59E0B),
        "Emerald" to Color(0xFF34D399),
        "Ocean Blue" to Color(0xFF6366F1),
        "Violet" to Color(0xFFA78BFA),
        "Rose" to Color(0xFFFB7185),
    )
    val fill = swatches[item] ?: palette.primary
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.82f,
        animationSpec = if (LocalReduceMotion.current) tween(0) else spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "accent-stamp",
    )
    Box(
        Modifier
            .size(48.dp)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = if (selected) "$item, selected" else item },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .background(fill, RoundedCornerShape(2.dp))
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) palette.onSurface else palette.outlineVariant,
                    RoundedCornerShape(2.dp),
                ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticsSettings(vm: ChatViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var report by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        report = withContext(kotlinx.coroutines.Dispatchers.IO) { vm.diagnosticsReport() }
    }
    SettingPanel("Offline operation trace") {
        Text(
            "A bounded, app-private trace of Send and Image Studio stages. Only stage names, " +
                "counters, sizes and error labels are recorded — never prompts, replies, private " +
                "photos, keys or credentials. Nothing leaves the device unless you export it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            report.ifBlank { "No events recorded yet." },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsAction(text = "Refresh", onClick = { refresh++ })
            SettingsAction(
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
            SettingsAction(
                text = "Clear",
                destructive = true,
                onClick = {
                    vm.clearDiagnostics()
                    report = ""
                },
            )
        }
    }
}

/**
 * Installs the LiteRT-LM bundles the Offline edition runs on-device.
 *
 * The picker streams the file the owner copied onto the phone into app storage:
 * the app itself never downloads a model, and [SpeechModelStore] verifies the
 * copy is complete before it becomes visible to the speech backends.
 */
@Composable
private fun SpeechModelsPanel(context: Context) {
    val appContext = remember(context) { context.applicationContext }
    var installed by remember {
        mutableStateOf(SpeechModelStore.catalog.associate { it.id to speechBundleInstalled(context, it.id) })
    }
    var importing by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun install(kind: String, uri: android.net.Uri) {
        if (importing != null) return
        importing = kind
        status = null
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            val result = SpeechModelStore.import(appContext, kind, uri) { fraction ->
                main.post { status = "Importing… ${(fraction * 100).toInt()}%" }
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                importing = null
                status = result.fold(
                    onSuccess = { file -> "Installed ${file.name} (${file.length() / (1 shl 20)} MB)." },
                    onFailure = { error -> error.message ?: "The model could not be imported." },
                )
                installed = SpeechModelStore.catalog.associate { it.id to speechBundleInstalled(appContext, it.id) }
            }
        }
    }

    fun remove(kind: String) {
        if (importing != null) return
        val removed = SpeechModelStore.remove(appContext, kind)
        status = if (removed) "Model removed; that feature falls back to the platform engine."
        else "The model file could not be removed."
        installed = SpeechModelStore.catalog.associate { it.id to speechBundleInstalled(appContext, it.id) }
    }

    val pickTts = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) install(SpeechModelStore.TTS_ID, uri) }
    val pickAsr = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) install(SpeechModelStore.ASR_ID, uri) }

    SettingPanel("Speech models") {
        Text(
            "Read aloud and dictation run entirely on this phone once a bundle is imported. " +
                "Copy the .litertlm file onto the phone yourself, then install it here — " +
                "the Offline edition never downloads it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SpeechModelStore.catalog.forEach { entry ->
            val isInstalled = installed[entry.id] == true
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsBadge(
                        text = if (isInstalled) "Installed" else "Not installed",
                        color = if (isInstalled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsAction(
                        text = if (importing == entry.id) "Importing…" else if (isInstalled) "Replace" else "Import",
                        primary = !isInstalled,
                        enabled = importing == null,
                        onClick = {
                            val picker = if (entry.id == SpeechModelStore.ASR_ID) pickAsr else pickTts
                            picker.launch(arrayOf("*/*"))
                        },
                    )
                    if (isInstalled) {
                        SettingsAction(
                            text = "Remove",
                            destructive = true,
                            enabled = importing == null,
                            onClick = { remove(entry.id) },
                        )
                    }
                }
            }
        }
        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Whether one catalog bundle is present and complete on this install. */
private fun speechBundleInstalled(context: Context, kind: String): Boolean = SpeechModelStore.usable(
    if (kind == SpeechModelStore.ASR_ID) SpeechModelStore.asrFile(context)
    else SpeechModelStore.ttsFile(context),
)

/** Architectural bordered section container preserving the brutalist panel framing in Settings. */
@Composable
internal fun SettingPanel(title: String, content: @Composable () -> Unit) {
    V4SettingGroup(title = title) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
}

/** v4 action for the settings pages; same text/roles as the old pill. */
@Composable
private fun SettingsAction(
    text: String,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    V4Button(
        text = text,
        onClick = onClick,
        modifier = modifier,
        variant = when {
            destructive -> V4ButtonVariant.ERROR
            primary -> V4ButtonVariant.PRIMARY
            else -> V4ButtonVariant.OUTLINE
        },
        enabled = enabled,
        compact = true,
    )
}

@Composable
private fun SettingsBadge(text: String, color: Color) {
    val palette = LocalV4Palette.current
    V4Badge(text, tone = if (color == palette.primary) V4Tone.PRIMARY else V4Tone.NEUTRAL)
}

/**
 * v4 field adapter for the settings forms: a label above, a single underline and
 * the real error rule below. It replaces the boxed M3 field without changing any
 * of the values or callbacks the pages already own.
 */
@Composable
private fun SettingsField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    isError: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    /** Name exposed by the editable control; the label above is only visual. */
    fieldName: String? = null,
) {
    Column(modifier.fillMaxWidth()) {
        label?.invoke()
        V4Field(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            minHeight = if (singleLine) 48.dp else 72.dp,
            masked = visualTransformation is PasswordVisualTransformation,
            keyboardType = keyboardOptions.keyboardType,
            imeAction = keyboardOptions.imeAction,
            boxed = true,
            semanticsLabel = fieldName,
        )
        supportingText?.invoke()
        if (isError) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.error))
        }
    }
}
