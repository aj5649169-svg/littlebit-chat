package com.littlebit.chat.ui.v4

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.net.CloudPreset
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import java.io.File
import kotlinx.coroutines.launch

/**
 * Workspace navigation and conversation archive (screens 3 of the eleven).
 *
 * The 2x2 destination grid inverts polarity on the active route (A14), the
 * archive is search-first (A16), and every row expands its 4px accent bar from
 * the centre (A15). History is the real [ChatSession] list from the store.
 */
@Composable
fun V4WorkspaceScreen(
    vm: ChatViewModel,
    onOpenChat: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenStudio: () -> Unit,
    onOpenCloud: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenIcons: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    val motion = LocalV4Motion.current
    var query by rememberSaveable { mutableStateOf("") }
    var contentMatches by remember { mutableStateOf(emptySet<String>()) }
    var renameTarget by remember { mutableStateOf<ChatSession?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ChatSession?>(null) }
    val sessions = vm.sortedSessions
    val sessionVersion = sessions.joinToString("\u0000") { it.id + it.updatedAt + it.title }
    val ram = remember(context) { deviceRamGb(context) }

    LaunchedEffect(query, sessionVersion) {
        contentMatches = if (query.isBlank()) emptySet() else vm.searchContentSessionIds(query)
    }
    val filtered = sessions.filter { session ->
        session.title.contains(query, ignoreCase = true) || session.id in contentMatches
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Workspace",
            subtitle = "${sessions.size} conversations · ${if (vm.isLoaded) vm.activeBackendLabel else "NO MODEL"}",
        )
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "shortcuts") {
                Column {
                    V4SectionRule("Destinations")
                    ShortcutRow("MODEL HUB", "Load and link GGUF weights", LbIcons.ModelHub, onOpenModelHub)
                    ShortcutRow("IMAGE STUDIO", "Diffusion and vision projector", LbIcons.ImageStudio, onOpenStudio)
                    if (vm.cloudSupported) {
                        ShortcutRow("CLOUD API", "Provider, endpoint, masked credential", LbIcons.Cloud, onOpenCloud)
                    }
                    ShortcutRow("TOOLS", "Lore, characters, plugins, traces", LbIcons.Bolt, onOpenTools)
                }
            }
            item(key = "archive-header") {
                Spacer(Modifier.height(4.dp))
                V4SectionRule("Conversation archive")
            }
            item(key = "search") {
                V4Field(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "Filter conversations…",
                    mono = true,
                    singleLine = true,
                )
            }
            if (sessions.isEmpty()) {
                item(key = "archive-empty") {
                    V4EmptyState(
                        title = "No conversations yet",
                        body = "A workspace is created when you send the first prompt. Nothing leaves this device in the offline edition.",
                        actionLabel = "OPEN CHAT",
                        onAction = onOpenChat,
                    )
                }
            } else if (filtered.isEmpty()) {
                item(key = "archive-no-match") {
                    Text(
                        "NO MATCHING CONVERSATIONS",
                        style = V4Type.monoSm,
                        color = palette.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else {
                items(
                    items = filtered,
                    key = { it.id },
                    contentType = { "conversation" },
                ) { session ->
                    ArchiveRow(
                        session = session,
                        // A16: filtering re-places the surviving rows instead of
                        // swapping the list; reduced motion keeps it an instant cut.
                        modifier = if (motion.reduced) Modifier else Modifier.animateItem(),
                        selected = session.id == vm.currentSession?.id,
                        onOpen = { vm.switchChat(session.id); onOpenChat() },
                        onPin = { vm.pin(session.id) },
                        onRename = {
                            renameTarget = session
                            renameDraft = session.title
                        },
                        onDelete = { deleteTarget = session },
                    )
                }
            }
            item(key = "footer") {
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                ) {
                    V4Telemetry("DEVICE RAM", if (ram > 0) "%.1f GB".format(ram) else "—", Modifier.weight(1f))
                    V4Telemetry("BACKEND", if (vm.isLoaded) vm.activeBackendLabel else "—", Modifier.weight(1f))
                    V4Telemetry("EDITION", com.littlebit.chat.BuildConfig.FLAVOR.uppercase(), Modifier.weight(1f))
                }
            }
        }
    }

    renameTarget?.let { target ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { renameTarget = null }) {
            V4SheetSurface {
                Text("RENAME CONVERSATION", style = V4Type.titleSm, color = palette.onSurface)
                Spacer(Modifier.height(8.dp))
                V4Field(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button(
                        "SAVE",
                        onClick = {
                            if (renameDraft.isNotBlank()) vm.rename(target.id, renameDraft.trim())
                            renameTarget = null
                        },
                        compact = true,
                        enabled = renameDraft.isNotBlank(),
                    )
                    V4Button("CANCEL", { renameTarget = null }, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
    }

    deleteTarget?.let { target ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { deleteTarget = null }) {
            V4SheetSurface {
                Text("DELETE CONVERSATION", style = V4Type.titleSm, color = palette.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(
                    "\"${target.title}\" and its ${target.messages.size} messages are removed from this device. This cannot be undone.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button(
                        "DELETE",
                        onClick = {
                            vm.deleteChat(target.id)
                            deleteTarget = null
                        },
                        variant = V4ButtonVariant.ERROR,
                        compact = true,
                    )
                    V4Button("CANCEL", { deleteTarget = null }, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
    }
}

private fun deviceRamGb(context: Context): Double {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0.0
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    return info.totalMem / 1_000_000_000.0
}

/** A destination is a line of type and an arrow, not a box. */
@Composable
private fun ShortcutRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = V4Type.control.copy(fontSize = 10.sp), color = palette.onSurface)
            Text(subtitle, style = V4Type.bodySm, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
    V4Divider()
}

@Composable
private fun ArchiveRow(
    session: ChatSession,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    var menu by remember { mutableStateOf(false) }
    // A15: the accent bar grows from the centre when a conversation becomes the
    // active one. Under reduced motion the bar takes its final height directly.
    val accentProgress = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motion.reduced) {
            snap()
        } else {
            tween(motion.duration(160), easing = V4Ease.Struct)
        },
        label = "archive-highlight",
    )
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(30.dp)
                .graphicsLayer { scaleY = accentProgress.value }
                .background(if (selected) palette.primary else palette.outlineVariant),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                (if (session.pinned) "★ " else "") + session.title,
                style = V4Type.bodyMd,
                color = palette.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${session.messages.size} TURNS · ${java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(session.updatedAt))}",
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = palette.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Box {
            V4IconButton(LbIcons.More, "Conversation actions", onClick = { menu = true }, iconSize = 15.dp)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(if (session.pinned) "Unpin" else "Pin", style = V4Type.bodyMd) },
                    onClick = { menu = false; onPin() },
                )
                DropdownMenuItem(text = { Text("Rename", style = V4Type.bodyMd) }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Delete", style = V4Type.bodyMd) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/**
 * Diagnostics: the real redacted trace, export only after a successful write.
 *
 * [redactSecrets] runs before anything reaches the screen or the export file, so
 * a pasted key cannot leak through a screenshot, a crash report or a shared
 * trace. Export status is only `EXPORTED` when the file write and the share
 * intent both succeeded.
 */
/** Creates a fresh attachment so a previous URI can never see a later export. */
internal fun stageExport(dir: File, prefix: String, extension: String, write: (File) -> Unit): File {
    val file = File.createTempFile("$prefix-", ".$extension", dir)
    try {
        write(file)
        return file
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}

/** Keeps the newest [keep] staged files and deletes the rest; [keep] = 0 clears all. */
internal fun pruneStagedExports(dir: File, keep: Int) {
    runCatching {
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(keep)
            ?.forEach { it.delete() }
    }
}

@Composable
fun V4DiagnosticsScreen(vm: ChatViewModel, onBack: () -> Unit, onExported: () -> Unit = {}) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    var report by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var exported by remember { mutableStateOf(false) }

    fun refresh() {
        val redacted = redactSecrets(vm.diagnosticsReport())
        val residual = hasResidualSecrets(redacted)
        // Display is gated exactly like export: a pattern the redactor missed must
        // not reach a screenshot or a screen recording either.
        report = if (residual) "" else redacted
        if (residual) exported = false
        status = if (residual) "TRACE HIDDEN · RESIDUAL CREDENTIAL" else null
    }

    /**
     * Writes and shares the trace only after redaction and a residual-secret
     * check both pass. A blocked export writes nothing.
     */
    fun export() {
        val redacted = redactSecrets(vm.diagnosticsReport())
        if (hasResidualSecrets(redacted)) {
            exported = false
            status = "EXPORT BLOCKED · RESIDUAL CREDENTIAL"
            return
        }
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        pruneStagedExports(exportDir, keep = 4)
        val file = runCatching {
            stageExport(exportDir, "littlebit-diagnostics", "txt") { it.writeText(redacted) }
        }.getOrElse {
            exported = false
            status = "EXPORT FAILED · COULD NOT WRITE TRACE"
            return
        }
        val shared = runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".exports", file)
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share diagnostics",
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
        if (shared) {
            exported = true
            status = "EXPORTED · CREDENTIALS REDACTED"
            onExported()
        } else {
            // An unshared file is still readable by whoever already holds a grant
            // to the exports directory, so a failed handoff removes it.
            exported = false
            val removed = runCatching { file.delete() }.getOrDefault(false)
            status = if (removed || !file.exists()) {
                "SHARE UNAVAILABLE · staged file removed"
            } else {
                "SHARE UNAVAILABLE · staged file could not be removed"
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    // A30: the trace is long and append-only, so the panel can jump to the newest
    // line instead of making the reader hunt for it.
    val traceList = rememberLazyListState()
    val traceScope = rememberCoroutineScope()
    val traceMotion = LocalV4Motion.current

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Diagnostics",
            subtitle = "redacted · local only",
            onBack = onBack,
            actions = {
                V4Chip("RELOAD", selected = false, onClick = ::refresh)
            },
        )
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "REDACT & EXPORT",
                    onClick = { export() },
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                V4Button(
                    "CLEAR TRACE",
                    onClick = {
                        vm.clearDiagnostics()
                        report = ""
                        exported = false
                        pruneStagedExports(File(context.cacheDir, "exports"), keep = 0)
                        status = "TRACE CLEARED"
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
            status?.let {
                Text(
                    it,
                    style = V4Type.monoSm,
                    color = v4StatusInk(if (exported) V4Tone.SUCCESS else V4Tone.WARNING),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(palette.surfaceLow)
                    .padding(10.dp),
            ) {
                if (report.isBlank()) {
                    V4EmptyState(
                        title = "Trace is empty",
                        body = "Operation traces appear here as the engine and providers report them. Nothing is uploaded.",
                    )
                } else {
                    val traceLines = report.lines().filter { it.isNotBlank() }
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(state = traceList, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            items(traceLines) { line ->
                                Text(line, style = V4Type.monoSm, color = palette.onSurface)
                            }
                        }
                        // A30: offered only while the list can still scroll toward
                        // the newest line; the jump animates, it never teleports.
                        if (traceList.canScrollForward) {
                            Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                                V4Chip(
                                    "LATEST ↓",
                                    selected = false,
                                    onClick = {
                                        traceScope.launch {
                                            // Reduced motion jumps without the travel.
                                            if (traceMotion.reduced) {
                                                traceList.scrollToItem(traceLines.lastIndex)
                                            } else {
                                                traceList.animateScrollToItem(traceLines.lastIndex)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cloud API configuration for the standard edition.
 *
 * The credential field is permanently masked (A09), the connection state shows
 * only what the provider actually returned, and the offline edition explains
 * why the screen is disabled instead of faking a successful handshake.
 */
@Composable
fun V4CloudScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    val settings = vm.settings
    var endpoint by remember { mutableStateOf(settings.cloudEndpoint) }
    var model by remember { mutableStateOf(settings.cloudModel) }
    var keyDraft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    val motion = LocalV4Motion.current

    // A134: an invalid endpoint answers with a short horizontal jolt on the field
    // it belongs to; A68 reuses the same jolt when the provider rejects the key.
    var endpointJolt by remember { mutableStateOf(0) }
    var keyJolt by remember { mutableStateOf(0) }
    val endpointShake = remember { Animatable(0f) }
    val keyShake = remember { Animatable(0f) }
    LaunchedEffect(endpointJolt) {
        if (endpointJolt == 0 || motion.reduced) return@LaunchedEffect
        endpointShake.snapTo(0f)
        endpointShake.animateTo(0f, keyframes {
            durationMillis = 260
            (-6f) at 40
            5f at 90
            (-3f) at 150
            2f at 200
        })
    }
    LaunchedEffect(keyJolt) {
        if (keyJolt == 0 || motion.reduced) return@LaunchedEffect
        keyShake.snapTo(0f)
        keyShake.animateTo(0f, keyframes {
            durationMillis = 260
            (-6f) at 40
            5f at 90
            (-3f) at 150
            2f at 200
        })
    }
    LaunchedEffect(vm.cloudAuthFailed) {
        if (vm.cloudAuthFailed) keyJolt += 1
    }
    // A127: the handshake result replaces the in-flight label once it lands.
    // The handshake outcome is owned by a boolean, not by a status string: a
    // reworded label or an early error must not be able to strand the panel.
    var verifying by remember { mutableStateOf(false) }
    var verifySawBusy by remember { mutableStateOf(false) }
    LaunchedEffect(vm.cloudBusy, verifying) {
        if (!verifying) return@LaunchedEffect
        if (vm.cloudBusy) {
            verifySawBusy = true
            return@LaunchedEffect
        }
        if (!verifySawBusy) return@LaunchedEffect
        verifying = false
        verifySawBusy = false
        // The models and the error both belong to the request that just finished;
        // a failed verification can no longer report a previous provider's list.
        val failure = vm.cloudFetchError
        status = when {
            failure != null -> "HANDSHAKE FAILED · $failure"
            vm.cloudModels.isEmpty() -> "HANDSHAKE FAILED · no models returned"
            else -> "${vm.cloudModels.size} MODELS RETURNED"
        }
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(title = "Cloud API", subtitle = "standard edition", onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!vm.cloudSupported) {
                V4Slab(
                    frame = V4Frame.WARNING,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                ) {
                    Text("OFFLINE EDITION", style = V4Type.control, color = v4StatusInk(V4Tone.WARNING))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This build has no network permission by design. Cloud providers are unavailable; local GGUF inference is the only execution path.",
                        style = V4Type.bodySm,
                        color = palette.onSurface,
                    )
                }
                return@Column
            }
            V4SectionRule("Provider preset")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CloudPreset.entries.take(3).forEach { preset ->
                    V4Chip(
                        preset.label,
                        selected = settings.cloudPreset == preset.label,
                        onClick = {
                            vm.applyCloudPreset(preset)
                            endpoint = preset.baseUrl
                            status = "PRESET APPLIED · ${preset.label.uppercase()}"
                        },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CloudPreset.entries.drop(3).forEach { preset ->
                    V4Chip(
                        preset.label,
                        selected = settings.cloudPreset == preset.label,
                        onClick = {
                            vm.applyCloudPreset(preset)
                            endpoint = preset.baseUrl
                            status = "PRESET APPLIED · ${preset.label.uppercase()}"
                        },
                    )
                }
            }
            Box(Modifier.graphicsLayer { translationX = endpointShake.value.dp.toPx() }) {
                V4Field(
                    value = endpoint,
                    onValueChange = { endpoint = it; settings.cloudEndpoint = it },
                    label = "Base endpoint",
                    placeholder = "https://…/v1",
                    mono = true,
                    singleLine = true,
                )
            }
            V4Field(
                value = model,
                onValueChange = { model = it; settings.cloudModel = it },
                label = "Model id",
                placeholder = "provider/model",
                mono = true,
                singleLine = true,
            )
            Box(Modifier.graphicsLayer { translationX = keyShake.value.dp.toPx() }) {
                V4Field(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = if (vm.cloudHasKey()) "API credential · stored (masked)" else "API credential",
                    placeholder = "••••••••",
                    mono = true,
                    masked = true,
                    singleLine = true,
                    keyboardType = KeyboardType.Password,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "SAVE KEY",
                    onClick = {
                        val error = vm.saveCloudKey(keyDraft)
                        if (error != null) keyJolt += 1
                        keyDraft = ""
                        status = error ?: "CREDENTIAL STORED · MASKED"
                    },
                    compact = true,
                    enabled = keyDraft.isNotBlank(),
                )
                V4Button(
                    "VERIFY",
                    onClick = {
                        val problem = vm.cloudEndpointProblem(endpoint)
                        if (problem != null) {
                            endpointJolt += 1
                            status = "INVALID · $problem"
                        } else {
                            vm.fetchCloudModels()
                            status = null
                            verifying = true
                            verifySawBusy = false
                        }
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                    enabled = !vm.cloudBusy && vm.cloudRetryIn == 0,
                )
                V4Button(
                    "CLEAR KEY",
                    onClick = {
                        vm.clearCloudKey()
                        status = "CREDENTIAL REMOVED"
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                )
            }
            val busy = vm.cloudBusy
            val models = vm.cloudModels
            if (verifying) {
                // A66: the indeterminate rule is the handshake pulse and only runs
                // while the request is actually in flight.
                V4ProgressTrack(fraction = null, active = busy)
                Text(
                    if (busy) "HANDSHAKE IN FLIGHT…" else "AWAITING PROVIDER REPLY…",
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                )
            }
            if (vm.cloudAuthFailed) {
                Text(
                    "AUTH REJECTED · the provider refused this credential (401/403)",
                    style = V4Type.monoSm,
                    color = v4StatusInk(V4Tone.ERROR),
                )
            }
            if (vm.cloudRetryIn > 0) {
                // A67: the seconds come from the provider's Retry-After header.
                Text(
                    "RATE LIMITED · RETRY IN ${vm.cloudRetryIn}s",
                    style = V4Type.monoSm,
                    color = v4StatusInk(V4Tone.WARNING),
                )
            }
            status?.let {
                Text(it, style = V4Type.monoSm, color = palette.onSurfaceVariant)
            }
            if (models.isNotEmpty()) {
                V4SectionRule("Provider models")
                LazyColumn(Modifier.height(220.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(models) { id ->
                        Text(
                            id,
                            style = V4Type.monoSm,
                            color = palette.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.surfaceLowest)
                                .padding(6.dp),
                        )
                    }
                }
            }
            V4Slab(
                frame = V4Frame.FLAT,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Route chat through cloud", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            if (vm.cloudHasKey()) "Credential present · masked" else "No credential stored",
                            style = V4Type.monoSm.copy(fontSize = 10.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    V4Toggle(checked = vm.cloudMode, onCheckedChange = { vm.updateCloudMode(it) })
                }
            }
        }
    }
}

/** IC01: the icon showcase, mapped to the same catalogue the app uses. */
@Composable
fun V4IconsScreen(onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Icon library",
            subtitle = "${LbIcons.catalogue.size} architectural vectors",
            onBack = onBack,
        )
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LbIcons.catalogue) { (name, vector) ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(vector, contentDescription = name, tint = palette.primary, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(name, style = V4Type.monoMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                        Text("24 × 24", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                    }
                    V4Divider()
                }
            }
        }
    }
}
