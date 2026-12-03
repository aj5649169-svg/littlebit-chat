package com.littlebit.chat.ui.v4

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.CinematicMode
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.MotionQuality
import com.littlebit.chat.ui.v4.motion.V4Ease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings (screen 8 of the eleven), split into four tabs.
 *
 * Theme, motion, reading and data are separate concerns, so they are separate
 * views instead of one long column. The theme buttons are the real C01/C02
 * triggers: they hand the touch origin to the shell's single cinematic owner.
 * The motion controls are persisted preferences; the effective policy is
 * derived from the OS animator scale, power saver and thermal state.
 *
 * The System Prompt editor is the A120 fix: its own dialog body with
 * `imePadding()` and a scroll container, so the caret and SAVE stay above the
 * keyboard.
 */
private enum class SettingsTab(val label: String) {
    GENERAL("GENERAL"),
    THEME("THEME"),
    MOTION("MOTION"),
    READING("READING"),
    DATA("DATA"),
}

@Composable
fun V4AppearanceScreen(
    settings: SettingsStore,
    onRequestTheme: (targetDark: Boolean, origin: Offset) -> Unit,
    onBack: () -> Unit,
    onOpenEngineSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onExportChats: () -> String,
    onOpenWorkspace: () -> Unit = {},
    onOpenTools: () -> Unit = {},
    onOpenModelHub: () -> Unit = {},
    onOpenChat: () -> Unit = onBack,
    onNewChat: () -> Unit = onBack,
    onOpenChatControls: () -> Unit = {},
    sessionCount: Int = 0,
    activeModelSummary: String = "Load, link & download GGUF / vision weights",
) {
    val palette = LocalV4Palette.current
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var promptOpen by remember { mutableStateOf(false) }
    val tab = SettingsTab.entries[tabIndex.coerceIn(0, SettingsTab.entries.lastIndex)]
    // A125: the backup export belongs to the screen, not to the DATA tab. A tab
    // switch disposes the tab's coroutine scope, which used to strand a running
    // export without its result. The launcher and its status now survive it.
    val context = LocalContext.current
    val exportScope = rememberCoroutineScope()
    var exportStage by remember { mutableStateOf(BackupStage.IDLE) }
    var exportDetail by remember { mutableStateOf("") }
    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exportStage = BackupStage.WRITING
        exportDetail = ""
        exportScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val payload = onExportChats()
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: error("The destination stream could not be opened.")
                    stream.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    payload.length
                }
            }
            outcome
                .onSuccess { chars ->
                    exportStage = BackupStage.DONE
                    exportDetail = "$chars characters written"
                }
                .onFailure {
                    exportStage = BackupStage.FAILED
                    exportDetail = it.message ?: "The backup could not be written."
                }
        }
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Settings",
            subtitle = when (tab) {
                SettingsTab.GENERAL -> "workspace · tools · models · chat"
                SettingsTab.THEME -> "edition · surfaces"
                SettingsTab.MOTION -> "timing · haptics · cinematics"
                SettingsTab.READING -> "type · overlays"
                SettingsTab.DATA -> "prompt · engine · traces"
            },
            onBack = onBack,
            actions = { V4Chip("ENGINE →", selected = false, onClick = onOpenEngineSettings) },
        )
        Column(Modifier.padding(horizontal = 16.dp)) {
            V4Segmented(
                options = SettingsTab.entries.map { it.label },
                selectedIndex = tabIndex,
                onSelect = { tabIndex = it },
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (tab) {
                SettingsTab.GENERAL -> GeneralTab(
                    sessionCount = sessionCount,
                    activeModelSummary = activeModelSummary,
                    onOpenWorkspace = onOpenWorkspace,
                    onOpenTools = onOpenTools,
                    onOpenModelHub = onOpenModelHub,
                    onOpenChat = onOpenChat,
                    onNewChat = onNewChat,
                    onOpenChatControls = onOpenChatControls,
                    onOpenEngineSettings = onOpenEngineSettings,
                )
                SettingsTab.THEME -> ThemeTab(settings, onRequestTheme)
                SettingsTab.MOTION -> MotionTab(settings)
                SettingsTab.READING -> ReadingTab(settings)
                SettingsTab.DATA -> DataTab(
                    settings = settings,
                    onOpenEngineSettings = onOpenEngineSettings,
                    onOpenDiagnostics = onOpenDiagnostics,
                    onEditPrompt = { promptOpen = true },
                    exportStage = exportStage,
                    exportDetail = exportDetail,
                    onExport = { createBackup.launch("littlebit-chat-backup.json") },
                )
            }
            Spacer(Modifier.height(36.dp))
        }
    }

    if (promptOpen) {
        SystemPromptEditor(
            initial = settings.systemPrompt,
            onDismiss = { promptOpen = false },
            onSave = { text ->
                // Same contract as the Engine Settings editor: the edited prompt is
                // the Custom persona. Writing only systemPrompt left the old
                // customPrompt to overwrite this edit on the next persona switch.
                settings.customPrompt = text
                settings.persona = "Custom"
                settings.systemPrompt = text
                promptOpen = false
            },
        )
    }
}

@Composable
private fun GeneralTab(
    sessionCount: Int,
    activeModelSummary: String,
    onOpenWorkspace: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenChat: () -> Unit,
    onNewChat: () -> Unit,
    onOpenChatControls: () -> Unit,
    onOpenEngineSettings: () -> Unit,
) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Workspace, Tools & Models") {
        V4SettingRow(
            "Workspace",
            if (sessionCount == 1) {
                "1 saved conversation · archive, search, pin & rename"
            } else {
                "$sessionCount saved conversations · archive, search, pin & rename"
            },
            onClick = onOpenWorkspace,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Models",
            activeModelSummary,
            onClick = onOpenModelHub,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Tools",
            "Image Studio, Characters, Lorebooks, Inspector, Plugins & Traces",
            onClick = onOpenTools,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Chat",
            "Return to conversation or start a fresh thread",
            onClick = onOpenChat,
            control = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    V4Chip("NEW CHAT", selected = false, onClick = onNewChat)
                    Text("→", style = V4Type.titleMd, color = palette.primary)
                }
            },
        )
    }

    V4SettingGroup("Chat & Engine Settings") {
        V4SettingRow(
            "Chat & Advanced Settings",
            "Fast mode, Reasoning budget, Author's note, Voice & Samplers",
            onClick = onOpenChatControls,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Engine & Global Settings",
            "Searchable settings · Model & Engine, Prompt & Samplers, Storage, Privacy",
            onClick = onOpenEngineSettings,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
    }
}

@Composable
private fun ThemeTab(settings: SettingsStore, onRequestTheme: (Boolean, Offset) -> Unit) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Edition") {
        Text(
            if (palette.isDark) "MONOLITH VOLT" else "CONSTRUCTIVIST GRID",
            style = V4Type.headlineMd,
            color = palette.onSurface,
        )
        Text(
            if (palette.isDark) {
                "Matte obsidian, acid volt instrumentation, hairline structure."
            } else {
                "Drafting steel, technical ink, signal crimson structure."
            },
            style = V4Type.bodySm,
            color = palette.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            V4Button(
                "CONSTRUCTIVIST",
                onClick = { onRequestTheme(false, Offset.Zero) },
                variant = if (!palette.isDark) V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            V4Button(
                "MONOLITH VOLT",
                onClick = { onRequestTheme(true, Offset.Zero) },
                variant = if (palette.isDark) V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "C01 / C02 · 5.0 s touch-origin reconstruction — tap anywhere to dismiss, never delays engine work.",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
        )
        V4Divider()
        V4SettingRow(
            "Follow system",
            "Use the device light/dark setting instead of a fixed edition",
            control = {
                V4Toggle(
                    checked = settings.theme == "System",
                    onCheckedChange = { follow ->
                        settings.theme = when {
                            follow -> "System"
                            palette.isDark -> "Dark"
                            else -> "Light"
                        }
                    },
                )
            },
        )
        V4Divider()
        V4SettingRow(
            "AMOLED pure black",
            "Monolith Volt surfaces step to #000000; hairlines keep the perimeter",
            control = {
                V4Toggle(
                    checked = settings.theme == "AMOLED Pure Black",
                    onCheckedChange = { enabled ->
                        settings.theme = if (enabled) "AMOLED Pure Black" else "Dark"
                    },
                )
            },
        )
    }

    V4SettingGroup("Surface ladder") {
        Row(Modifier.fillMaxWidth().height(48.dp)) {
            for (color in listOf(palette.surfaceLowest, palette.surfaceLow, palette.background, palette.surfaceHigh)) {
                Box(Modifier.weight(1f).height(48.dp).background(color))
            }
        }
        Text(
            "lowest · low · canvas · high",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun MotionTab(settings: SettingsStore) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    var referenceOpen by remember { mutableStateOf(false) }
    val preview = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    V4SettingGroup("Microinteraction quality") {
        V4Segmented(
            options = MotionQuality.entries.map { it.label },
            selectedIndex = if (settings.reduceMotion) MotionQuality.REDUCED.ordinal else MotionQuality.byLabel(settings.v4MotionQuality).ordinal,
            onSelect = { index ->
                val chosen = MotionQuality.entries[index]
                settings.v4MotionQuality = chosen.label
                settings.reduceMotion = chosen == MotionQuality.REDUCED
            },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Effective: ${if (motion.reduced) "REDUCED (instant state changes)" else "scale ${motion.microScale}"} · " +
                "OS animations ${if (motion.systemAnimationsDisabled) "off" else "on"} · " +
                "device pressure ${if (motion.heavyLoad) "high" else "nominal"}",
            style = V4Type.monoSm.copy(fontSize = 10.sp),
            color = palette.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        // A129: the sample block demonstrates the selected timing only. Motion is
        // never used as a progress indicator for work.
        Box(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(palette.surfaceLowest)
                .padding(4.dp),
        ) {
            Box(
                Modifier
                    .width(44.dp)
                    .height(26.dp)
                    .graphicsLayer { translationX = preview.value * (size.width - 44.dp.toPx()) }
                    .background(palette.primary),
            )
        }
        Spacer(Modifier.height(6.dp))
        V4Button(
            "RUN TIMING SAMPLE",
            onClick = {
                scope.launch {
                    val duration = motion.duration(320)
                    if (duration == 0) {
                        preview.snapTo(if (preview.value > 0.5f) 0f else 1f)
                    } else {
                        preview.animateTo(if (preview.value > 0.5f) 0f else 1f, tween(duration, easing = V4Ease.Struct))
                    }
                }
            },
            variant = V4ButtonVariant.OUTLINE,
            compact = true,
        )
    }

    V4SettingGroup("Cinematics") {
        V4Segmented(
            options = CinematicMode.entries.map { it.label },
            selectedIndex = CinematicMode.byLabel(settings.v4Cinematics).ordinal,
            onSelect = { index -> settings.v4Cinematics = CinematicMode.entries[index].label },
        )
        Text(
            "Full, shortened or off. Tap anywhere to dismiss active cinematics; inference and downloads never wait for them.",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    V4SettingGroup("Touch & devices") {
        V4SettingRow(
            "Haptics",
            "Threshold ticks only · follows the system setting",
            control = { V4Toggle(checked = settings.haptics, onCheckedChange = { settings.haptics = it }) },
        )
        V4Divider()
        V4SettingRow(
            "Sensor parallax",
            "Opt-in ±3dp cover tilt; disabled during inference and power saving",
            control = { V4Toggle(checked = settings.v4SensorMotion, onCheckedChange = { settings.v4SensorMotion = it }) },
        )
        V4Divider()
        V4Expander(
            title = "Motion reference",
            subtitle = "What each level changes",
            expanded = referenceOpen,
            onToggle = { referenceOpen = !referenceOpen },
        ) {
            Text(
                "FULL · all geometry and material cues.\nBALANCED · geometry only, no secondary pulses.\nMINIMAL · state changes with short fades.\nRESERVED · R01/R02 remain unimplemented and unreachable.",
                style = V4Type.monoSm,
                color = palette.onSurfaceVariant,
            )
        }
    }
    Text(
        "Visual animation is independent of loading, evaluation and inference. No animation advances a progress value.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
}

@Composable
private fun ReadingTab(settings: SettingsStore) {
    val palette = LocalV4Palette.current
    V4SettingGroup("Message text") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Text("Size", style = V4Type.bodyMd, color = palette.onSurface, modifier = Modifier.weight(1f))
            V4IconButton(
                LbIcons.Back,
                "Smaller text",
                onClick = { settings.font = (settings.font - 1).coerceIn(11, 26) },
                iconSize = 16.dp,
            )
            Text(
                "${settings.font} pt",
                style = V4Type.monoMd,
                color = palette.onSurface,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            V4IconButton(
                LbIcons.ChevronRight,
                "Larger text",
                onClick = { settings.font = (settings.font + 1).coerceIn(11, 26) },
                iconSize = 16.dp,
            )
        }
        Text(
            "Space Grotesk body, Syne headings, JetBrains Mono telemetry. The system font scale still applies on top.",
            style = V4Type.bodySm,
            color = palette.onSurfaceVariant,
        )
        V4Divider()
        V4SettingRow(
            "Context meter",
            "Thin usage rule under the composer",
            control = { V4Toggle(checked = settings.showContextBar, onCheckedChange = { settings.showContextBar = it }) },
        )
    }

    V4SettingGroup("Performance caption") {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (option in listOf("Off", "Minimal", "Detailed")) {
                V4Chip(
                    option,
                    selected = settings.captionMode.equals(option, true),
                    onClick = { settings.captionMode = option },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            "Applies to the telemetry caption after a completed reply. It is derived from measured timing only.",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    V4SettingGroup("Workspace") {
        V4SettingRow(
            "Keep screen awake",
            "Only while a reply is streaming",
            control = { V4Toggle(checked = settings.keepAwake, onCheckedChange = { settings.keepAwake = it }) },
        )
        V4Divider()
        V4SettingRow(
            "Background unload",
            settings.unloadPolicy,
            onClick = {
                val options = com.littlebit.chat.ui.BackgroundUnloadPolicy.APPEARANCE_OPTIONS
                val next = options[(options.indexOf(settings.unloadPolicy) + 1).mod(options.size)]
                settings.unloadPolicy = next
            },
            control = { Text("CYCLE →", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary) },
        )
    }
}

private enum class BackupStage { IDLE, WRITING, DONE, FAILED }

@Composable
private fun DataTab(
    settings: SettingsStore,
    onOpenEngineSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onEditPrompt: () -> Unit,
    exportStage: BackupStage,
    exportDetail: String,
    onExport: () -> Unit,
) {
    val palette = LocalV4Palette.current
    // A126: the backup row reports the owner's real stage and payload size
    // instead of a synthetic percentage.
    V4SettingGroup("Prompt") {
        V4SettingRow(
            "System prompt",
            "${settings.systemPrompt.length} characters · ${settings.persona}",
            onClick = onEditPrompt,
            control = { Text("EDIT →", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Author note",
            if (settings.authorNote.isBlank()) "Empty · depth ${settings.authorNoteDepth}" else "${settings.authorNote.length} characters · depth ${settings.authorNoteDepth}",
            control = { Text("IN CHAT SETTINGS", style = V4Type.control.copy(fontSize = 8.sp), color = palette.onSurfaceVariant) },
        )
    }

    V4SettingGroup("Engine") {
        V4SettingRow(
            "Engine settings",
            "Model & Engine, Prompt & Samplers, Storage, Privacy & Search",
            onClick = onOpenEngineSettings,
            control = { Text("→", style = V4Type.titleMd, color = palette.primary) },
        )
        V4Divider()
        V4SettingRow(
            "Thinking budget",
            settings.thinkingBudget,
            onClick = onOpenEngineSettings,
            control = { Text("ENGINE →", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary) },
        )
    }

    V4SettingGroup("Backup") {
        V4SettingRow(
            "Export chat backup",
            when (exportStage) {
                BackupStage.IDLE -> "Every stored conversation as JSON · streamed to the document you pick"
                BackupStage.WRITING -> "WRITING · the export is being produced off the main thread"
                BackupStage.DONE -> "EXPORTED · $exportDetail"
                BackupStage.FAILED -> "FAILED · $exportDetail"
            },
            onClick = if (exportStage == BackupStage.WRITING) null else onExport,
            control = {
                Text(
                    when (exportStage) {
                        BackupStage.WRITING -> "…"
                        BackupStage.DONE -> "AGAIN →"
                        else -> "EXPORT →"
                    },
                    style = V4Type.control.copy(fontSize = 9.sp),
                    color = if (exportStage == BackupStage.FAILED) palette.error else palette.primary,
                )
            },
        )
    }

    V4SettingGroup("Traces") {
        V4SettingRow(
            "Diagnostics",
            "Redacted in-memory trace · export after a successful write",
            onClick = onOpenDiagnostics,
            control = { Text("OPEN →", style = V4Type.control.copy(fontSize = 9.sp), color = palette.primary) },
        )
    }
    Spacer(Modifier.height(6.dp))
    Text(
        "LITTLEBIT CHAT v${com.littlebit.chat.BuildConfig.VERSION_NAME} · ${com.littlebit.chat.BuildConfig.FLAVOR.uppercase()} EDITION",
        style = V4Type.control.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
    Text(
        "No telemetry, no analytics, no remote fonts. All data stays in app storage unless you export it.",
        style = V4Type.monoSm.copy(fontSize = 9.sp),
        color = palette.onSurfaceVariant,
    )
}

/**
 * A120: the editor is a full-height sheet inside a dialog with `imePadding()`.
 * The field is inside the scroll container, so the caret is never covered and
 * SAVE stays reachable with the keyboard open.
 */
@Composable
private fun SystemPromptEditor(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val palette = LocalV4Palette.current
    var draft by remember(initial) { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(12.dp).imePadding()) {
            V4SheetSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("SYSTEM PROMPT", style = V4Type.titleSm, color = palette.onSurface, modifier = Modifier.weight(1f))
                    V4IconButton(LbIcons.Close, "Close editor", onDismiss, iconSize = 16.dp)
                }
                Spacer(Modifier.height(6.dp))
                Column(Modifier.height(260.dp).verticalScroll(rememberScrollState())) {
                    V4Field(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = 240.dp,
                        singleLine = false,
                        boxed = true,
                        placeholder = "Instructions applied before every conversation…",
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button("SAVE", { onSave(draft) }, compact = true)
                    V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
    }
}
