package com.littlebit.chat.ui.v4

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import java.io.File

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
    var query by rememberSaveable { mutableStateOf("") }
    var contentMatches by remember { mutableStateOf(emptySet<String>()) }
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
            item(key = "grid") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DestinationTile("CHAT", "ACTIVE STREAM", LbIcons.Chat, active = true, Modifier.weight(1f), onOpenChat)
                        DestinationTile("MODEL HUB", "GGUF & MMPROJ", LbIcons.ModelHub, false, Modifier.weight(1f), onOpenModelHub)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DestinationTile("IMAGE STUDIO", "SD DIFFUSION", LbIcons.ImageStudio, false, Modifier.weight(1f), onOpenStudio)
                        DestinationTile("CLOUD API", "PROVIDERS", LbIcons.Cloud, false, Modifier.weight(1f), onOpenCloud)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DestinationTile("SETTINGS", "ENGINE & MOTION", LbIcons.Settings, false, Modifier.weight(1f), onOpenSettings)
                        DestinationTile("DIAGNOSTICS", "TRACES", LbIcons.Diagnostics, false, Modifier.weight(1f), onOpenDiagnostics)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DestinationTile("ADV TOOLS", "INSPECTOR & LORE", LbIcons.Inspector, false, Modifier.weight(1f), onOpenTools)
                        DestinationTile("ICON LIBRARY", "26 VECTORS", LbIcons.Bolt, false, Modifier.weight(1f), onOpenIcons)
                    }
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
                items(items = filtered, key = { it.id }) { session ->
                    ArchiveRow(
                        session = session,
                        selected = session.id == vm.currentSession?.id,
                        onOpen = { vm.switchChat(session.id); onOpenChat() },
                    )
                }
            }
            item(key = "footer") {
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                        .padding(10.dp),
                ) {
                    V4Telemetry("DEVICE RAM", if (ram > 0) "%.1f GB".format(ram) else "—", Modifier.weight(1f))
                    V4Telemetry("BACKEND", if (vm.isLoaded) vm.activeBackendLabel else "—", Modifier.weight(1f))
                    V4Telemetry("EDITION", com.littlebit.chat.BuildConfig.FLAVOR.uppercase(), Modifier.weight(1f))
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

@Composable
private fun DestinationTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(
        modifier
            .background(if (active) palette.primary else palette.surfaceLowest, RoundedCornerShape(4.dp))
            .border(2.dp, if (active) palette.outline else palette.outlineVariant, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) palette.onPrimary else palette.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            style = V4Type.titleSm,
            color = if (active) palette.onPrimary else palette.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle,
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = if (active) palette.onPrimary.copy(alpha = 0.8f) else palette.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArchiveRow(session: ChatSession, selected: Boolean, onOpen: () -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) palette.surfaceLow else palette.surfaceLowest, RoundedCornerShape(4.dp))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) palette.primary else palette.outlineVariant,
                RoundedCornerShape(4.dp),
            )
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(30.dp)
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
        Icon(LbIcons.ChevronRight, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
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
@Composable
fun V4DiagnosticsScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    var report by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var exported by remember { mutableStateOf(false) }

    fun refresh() {
        report = redactSecrets(vm.diagnosticsReport())
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Diagnostics",
            subtitle = "redacted · local only",
            onBack = onBack,
            actions = {
                V4Chip("RELOAD", selected = false, onClick = { refresh(); status = null })
            },
        )
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "REDACT & EXPORT",
                    onClick = {
                        val file = File(context.cacheDir, "littlebit-diagnostics.txt")
                        val wrote = runCatching {
                            file.writeText(redactSecrets(vm.diagnosticsReport()))
                            true
                        }.getOrDefault(false)
                        exported = wrote
                        if (!wrote) {
                            status = "EXPORT FAILED · nothing written"
                        } else {
                            val shared = runCatching {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    context.packageName + ".exports",
                                    file,
                                )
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
                            status = if (shared) "EXPORTED · CREDENTIALS REDACTED" else "WRITTEN · SHARE UNAVAILABLE"
                        }
                    },
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                V4Button(
                    "CLEAR TRACE",
                    onClick = {
                        vm.clearDiagnostics()
                        report = ""
                        exported = false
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
                    color = if (exported) palette.success else palette.warning,
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(palette.surfaceLowest)
                    .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                    .padding(10.dp),
            ) {
                if (report.isBlank()) {
                    V4EmptyState(
                        title = "Trace is empty",
                        body = "Operation traces appear here as the engine and providers report them. Nothing is uploaded.",
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(report.lines().filter { it.isNotBlank() }) { line ->
                            Text(line, style = V4Type.monoSm, color = palette.onSurface)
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

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(title = "Cloud API", subtitle = "standard edition", onBack = onBack)
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!vm.cloudSupported) {
                V4Slab(frame = V4Frame.WARNING) {
                    Text("OFFLINE EDITION", style = V4Type.control, color = palette.warning)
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
            V4Field(
                value = endpoint,
                onValueChange = { endpoint = it; settings.cloudEndpoint = it },
                label = "Base endpoint",
                placeholder = "https://…/v1",
                mono = true,
                singleLine = true,
            )
            V4Field(
                value = model,
                onValueChange = { model = it; settings.cloudModel = it },
                label = "Model id",
                placeholder = "provider/model",
                mono = true,
                singleLine = true,
            )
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "SAVE KEY",
                    onClick = {
                        val error = vm.saveCloudKey(keyDraft)
                        keyDraft = ""
                        status = error ?: "CREDENTIAL STORED · MASKED"
                    },
                    compact = true,
                    enabled = keyDraft.isNotBlank(),
                )
                V4Button(
                    "VERIFY",
                    onClick = {
                        vm.fetchCloudModels()
                        status = "TESTING…"
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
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
            if (status == "TESTING…") {
                V4ProgressTrack(fraction = null, active = !busy)
                Text(
                    if (busy) "HANDSHAKE IN FLIGHT…" else "${models.size} MODELS RETURNED",
                    style = V4Type.monoSm,
                    color = if (models.isEmpty() && !busy) palette.warning else palette.onSurfaceVariant,
                )
            }
            status?.takeIf { it != "TESTING…" }?.let {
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
            V4Slab(frame = V4Frame.FLAT) {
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
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceLowest, RoundedCornerShape(4.dp))
                        .border(1.dp, palette.outlineVariant, RoundedCornerShape(4.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(vector, contentDescription = name, tint = palette.primary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(name, style = V4Type.monoMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                    Text("24 × 24", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                }
            }
        }
    }
}
