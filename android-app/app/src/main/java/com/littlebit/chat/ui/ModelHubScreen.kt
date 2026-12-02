package com.littlebit.chat.ui

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.data.ResumableModelDownloader
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Add
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelsCatalog
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.ui.theme.CrispShapes
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.MonoTelemetry
import com.littlebit.chat.ui.theme.ObsidianAmber
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val RecommendedColor = ObsidianAmber.success
private val ExperimentalColor = ObsidianAmber.experimental

/**
 * Model Hub: RAM-fit overview, staged/linked local GGUFs, and grouped catalog
 * with collapsible technical disclosures and tonal pill actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelHubScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenStudio: () -> Unit,
    onMenu: () -> Unit = onBack,
) {
    val context = LocalContext.current
    var models by remember { mutableStateOf<List<ModelEntry>?>(null) }
    var confirmHeavy by remember { mutableStateOf<ModelEntry?>(null) }
    var crispFilter by remember { mutableStateOf("All") }
    var showArmInfo by remember { mutableStateOf(false) }
    var showQ1Info by remember { mutableStateOf(false) }

    val total = remember(context) {
        ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }.totalMem
    }
    val free = freeMemory()

    fun fit(entry: ModelEntry) = catalogFit(entry.sizeGB, total, entry.minRamGb, entry.recommendedRamGb)

    LaunchedEffect(Unit) {
        models = withContext(Dispatchers.IO) { ModelsCatalog.load(context) }
        vm.refreshLocalModels()
    }

    val pickModel = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::pickModel) }

    val pickDraft = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.selectDraft(uri)
    }

    RamGuardDialog(vm)

    fun openInChrome(url: String) {
        val target = Uri.parse(url)
        if (target.scheme != "https" || target.host.isNullOrBlank()) return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, target))
        }.onFailure {
            if (it is ActivityNotFoundException) {
                runCatching {
                    context.startActivity(
                        Intent.createChooser(Intent(Intent.ACTION_VIEW, target), "Open with"),
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        onClick = onMenu,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Menu,
                                contentDescription = "Open navigation drawer",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        "Model Hub",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TonalPillButton(
                        text = "Import",
                        icon = Icons.Default.FolderOpen,
                        enabled = vm.loadProgress < 0f,
                        onClick = { pickModel.launch(arrayOf("*/*")) },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            item(key = "ram-fit-header") {
                val budget = if (total > 0L) {
                    RamBudgetEstimator.deviceFit((total - free).coerceAtLeast(0L), total)
                } else {
                    null
                }
                val statusColor = when (budget?.tier) {
                    RamBudgetEstimator.FitTier.SMOOTH -> ObsidianAmber.success
                    RamBudgetEstimator.FitTier.NEAR_SWAP -> ObsidianAmber.warning
                    RamBudgetEstimator.FitTier.HIGH_STUTTER -> MaterialTheme.colorScheme.error
                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Card(
                    shape = CrispShapes.card,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Device RAM Budget",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                budget?.tier?.label ?: "Checking…",
                                style = MonoTelemetry.copy(color = statusColor),
                                maxLines = 1,
                            )
                        }
                        if (budget != null) {
                            Box(
                                Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(budget.fractionOfHeadroom)
                                        .height(8.dp).clip(CircleShape).background(statusColor),
                                )
                            }
                            Text(
                                budget.readout,
                                style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurface),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            vm.diffusionModel?.let { name ->
                item(key = "diffusion-guard") {
                    Card(
                        shape = CrispShapes.card,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "This looks like an Image Studio model, not a chat LLM.",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                TonalPillButton(text = "Dismiss", onClick = vm::dismissDiffusionModel)
                                TonalPillButton(
                                    text = "Open Studio",
                                    primary = true,
                                    onClick = {
                                        vm.dismissDiffusionModel()
                                        onOpenStudio()
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (vm.modelName != null) {
                item(key = "loaded") { LoadedModelCard(vm) }
            }

            item(key = "local") {
                Card(
                    shape = CrispShapes.card,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TonalPillButton(
                            text = "Load Local .gguf",
                            primary = true,
                            icon = Icons.Default.FolderOpen,
                            enabled = vm.loadProgress < 0f,
                            onClick = { pickModel.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Direct SAF loading maps files with 0 B copied. Only non-seekable providers offer a one-time private copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (vm.isLoaded) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TonalPillButton(
                                    text = vm.draftName?.let { "Draft · ${modelTitle(it)}" } ?: "Pair draft model",
                                    enabled = !vm.busy,
                                    onClick = { pickDraft.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f),
                                )
                                if (vm.draftName != null) {
                                    TonalPillButton(
                                        text = "Disable draft",
                                        enabled = !vm.busy,
                                        onClick = { vm.selectDraft(null) },
                                    )
                                }
                            }
                        }
                        vm.loadStatus?.let { status ->
                            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (vm.canCancelLoad) {
                            TonalPillButton(text = "Cancel load", destructive = true, onClick = vm::cancelModelLoad)
                        }
                        if (vm.loadProgress >= 0f) {
                            if (vm.isCopyingModel && vm.copyTotalBytes <= 0L) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(
                                    progress = { vm.loadProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            vm.loadError?.let { error ->
                item(key = "load-error") {
                    Card(
                        shape = CrispShapes.card,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Model error", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                if (vm.copyFallbackAvailable) {
                                    TonalPillButton(
                                        text = "Import private copy",
                                        primary = true,
                                        enabled = !vm.busy,
                                        onClick = vm::importPrivateCopy,
                                    )
                                }
                                TonalPillButton(text = "Dismiss", onClick = vm::dismissLoadError)
                            }
                        }
                    }
                }
            }

            item(key = "my-local-header") {
                Column {
                    Text("My Local Models", style = MaterialTheme.typography.titleMedium)
                    if (vm.localModels.isEmpty() && vm.linkedModels.isEmpty() && vm.localProjectors.isEmpty()) {
                        Text(
                            "Linked or imported .gguf models appear here for 1-tap loading.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            items(vm.localModels, key = { it.absolutePath }) { file ->
                LocalModelCard(
                    vm = vm,
                    file = file,
                    enabled = vm.loadProgress < 0f && !vm.busy,
                    onLoad = { vm.loadLocalModel(file) },
                    onDelete = { vm.deleteLocalModel(file) },
                )
            }
            items(vm.linkedModels, key = { it.first }) { (uri, name) ->
                LinkedModelCard(
                    vm = vm,
                    uri = uri,
                    name = name,
                    enabled = !vm.busy,
                    onLoad = { vm.loadModelFromUri(Uri.parse(uri)) },
                    onUnlink = { vm.forgetDocument(uri) },
                )
            }
            if (vm.localProjectors.isNotEmpty()) {
                item(key = "my-projector-header") {
                    Text("Vision projectors", style = MaterialTheme.typography.titleMedium)
                }
                items(vm.localProjectors, key = { "projector-${it.absolutePath}" }) { file ->
                    ProjectorFileCard(
                        file = file,
                        enabled = !vm.busy,
                        onDelete = { vm.deleteLocalModel(file) },
                    )
                }
            }

            val catalog = models
            if (catalog == null) {
                item(key = "loading") {
                    Text(
                        "Loading catalog…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                item(key = "arm-disclosure") {
                    TechnicalDisclosureCard(
                        title = "Q4_0 · ARM online repacking",
                        expanded = showArmInfo,
                        onToggle = { showArmInfo = !showArmInfo },
                        body = "On modern ARM phones, llama.cpp repacks Q4_0 weights for NEON SIMD at load time, giving roughly 2–3× faster prompt prefill than un-repacked quants.",
                    )
                }
                item(key = "filters") {
                    // UI-01: the last chip was clipped to "Visior" on 390 dp.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (name in listOf("All", "3B–4B Fast", "8B Heavy")) {
                            FilterChip(
                                selected = crispFilter == name,
                                onClick = { crispFilter = name },
                                shape = CrispShapes.pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (crispFilter == name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                ),
                                label = { Text(name, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                for (tier in ModelsCatalog.TIER_ORDER) {
                    val group = catalog.filter {
                        val matchesCrisp = when (crispFilter) {
                            "3B–4B Fast" -> it.tier == "Compact" || it.tier == "0.55-Bit (LittleBit)"
                            "8B Heavy" -> it.tier == "8B spotlight" || it.tier == "Large 2-bit"
                            else -> true
                        }
                        it.tier == tier && matchesCrisp
                    }
                    if (group.isEmpty()) continue
                    item(key = "tier-$tier") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                group.first().tierLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (tier == "0.55-Bit (LittleBit)") {
                                TechnicalDisclosureCard(
                                    title = "0.55-Bit (Q1_0) · Advanced conversion",
                                    expanded = showQ1Info,
                                    onToggle = { showQ1Info = !showQ1Info },
                                    body = "Q1_0 is an experimental conversion-only quantization with no prebuilt checkpoint. It fits 8B in ~1.2 GiB RAM; keep a 2-bit or Q4_0 model for daily tasks.",
                                )
                            }
                        }
                    }
                    items(group, key = { it.id }) { entry ->
                        ModelCard(
                            entry = entry,
                            fit = fit(entry),
                            download = vm.modelDownload?.takeIf { it.modelId == entry.id },
                            onDownload = {
                                when {
                                    fit(entry) == "May OOM" -> confirmHeavy = entry
                                    // FEAT-04: standard downloads in-app and resumes;
                                    // offline keeps the zero-network browser hand-off.
                                    BuildConfig.WEB_SEARCH -> vm.startModelDownload(entry)
                                    else -> openInChrome(entry.url)
                                }
                            },
                            onPause = vm::pauseModelDownload,
                            onResume = vm::resumeModelDownload,
                            onCancel = vm::cancelModelDownload,
                        )
                    }
                }
                item(key = "footer") { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
    }

    confirmHeavy?.let { entry ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            onDismissRequest = { confirmHeavy = null },
            title = { Text("Model may exceed available RAM") },
            text = {
                Text(
                    "${entry.name} (${"%.1f".format(entry.sizeGB)} GB) is a heavyweight model. On phones with less RAM it may fail to load or close other apps. Continue?",
                )
            },
            confirmButton = {
                TonalPillButton(
                    text = "Download anyway",
                    primary = true,
                    onClick = {
                        if (BuildConfig.WEB_SEARCH) vm.startModelDownload(entry) else openInChrome(entry.url)
                        confirmHeavy = null
                    },
                )
            },
            dismissButton = {
                TonalPillButton(text = "Cancel", onClick = { confirmHeavy = null })
            },
        )
    }
}

@Composable
private fun TechnicalDisclosureCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    body: String,
) {
    val reduceMotion = LocalReduceMotion.current
    Card(
        shape = CrispShapes.card,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CrispShapes.card)
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse details" else "Expand details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = if (reduceMotion) EnterTransition.None else androidx.compose.animation.expandVertically(),
                exit = if (reduceMotion) ExitTransition.None else androidx.compose.animation.shrinkVertically(),
            ) {
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LocalModelCard(
    vm: ChatViewModel,
    file: File,
    enabled: Boolean,
    onLoad: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember(file.absolutePath) { mutableStateOf(false) }
    val context = LocalContext.current
    // mmproj projector pairs 1:1 with this model file; importing copies it into
    // app-private storage and loads it as soon as this model is active.
    var projector by remember(file.absolutePath) {
        mutableStateOf(vm.projectorForModel(file.absolutePath))
    }
    val scope = rememberCoroutineScope()
    var importingProjector by remember(file.absolutePath) { mutableStateOf(false) }
    val pickProjector = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importingProjector = true
        scope.launch {
            val imported = runCatching {
                withContext(Dispatchers.IO) {
                    val path = com.littlebit.chat.data.ModelFiles.copyModelToAppStorage(context, uri).absolutePath
                    // A projector is a CLIP mmproj GGUF. Check the architecture
                    // before it is registered, so a full language model or a
                    // mismatched projector is refused with a readable reason
                    // instead of failing at the first image.
                    val arch = java.io.File(path).inputStream().use {
                        com.littlebit.chat.data.GgufHeader.read(it.channel).arch
                    }
                    require(arch == "clip") {
                        "this GGUF is '$arch', not a CLIP mmproj vision projector"
                    }
                    path
                }
            }
            importingProjector = false
            imported.onSuccess { path ->
                vm.registerProjector(file.absolutePath, path)
                projector = path
            }.onFailure { vm.reportError("Projector import failed: ${it.message}") }
        }
    }
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = CrispShapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(modelTitle(file.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Private copy · %.2f GB".format(file.length() / 1e9),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        when {
                            importingProjector -> "Importing vision projector…"
                            projector != null -> "Vision · mmproj imported"
                            else -> "Text only · no projector"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TonalPillButton(text = "Load", primary = true, enabled = enabled, onClick = onLoad)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Model actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (projector == null) "Import vision projector" else "Replace vision projector") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            enabled = !importingProjector,
                            onClick = { menuOpen = false; pickProjector.launch(arrayOf("*/*")) },
                        )
                        if (projector != null) {
                            DropdownMenuItem(
                                text = { Text("Remove vision projector") },
                                enabled = !importingProjector,
                                onClick = {
                                    menuOpen = false
                                    vm.registerProjectorRemoval(file.absolutePath)
                                    projector = null
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Delete copy") },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                            enabled = enabled,
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }
            HeaderSummary(vm, file.absolutePath)
        }
    }
}

@Composable
private fun LinkedModelCard(
    vm: ChatViewModel,
    uri: String,
    name: String,
    enabled: Boolean,
    onLoad: () -> Unit,
    onUnlink: () -> Unit,
) {
    var menuOpen by remember(uri) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A directly linked SAF model is keyed by its document URI, the same key
    // ChatViewModel loads the projector under after this card registers it.
    var projector by remember(uri) { mutableStateOf(vm.projectorForModel(uri)) }
    var importingProjector by remember(uri) { mutableStateOf(false) }
    val pickProjector = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        importingProjector = true
        scope.launch {
            val imported = runCatching {
                withContext(Dispatchers.IO) {
                    val path = com.littlebit.chat.data.ModelFiles
                        .copyModelToAppStorage(context, picked).absolutePath
                    val arch = java.io.File(path).inputStream().use {
                        com.littlebit.chat.data.GgufHeader.read(it.channel).arch
                    }
                    require(arch == "clip") {
                        "this GGUF is '$arch', not a CLIP mmproj vision projector"
                    }
                    path
                }
            }
            importingProjector = false
            imported.onSuccess { path ->
                vm.registerProjector(uri, path)
                projector = path
            }.onFailure { vm.reportError("Projector import failed: ${it.message}") }
        }
    }
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = CrispShapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(modelTitle(name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Direct SAF · 0 B copied", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        when {
                            importingProjector -> "Importing vision projector…"
                            projector != null -> "Vision · mmproj imported"
                            else -> "Text only · no projector"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TonalPillButton(text = "Load", primary = true, enabled = enabled, onClick = onLoad)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Linked model actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (projector == null) "Import vision projector" else "Replace vision projector") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            enabled = !importingProjector,
                            onClick = { menuOpen = false; pickProjector.launch(arrayOf("*/*")) },
                        )
                        if (projector != null) {
                            DropdownMenuItem(
                                text = { Text("Remove vision projector") },
                                enabled = !importingProjector,
                                onClick = {
                                    menuOpen = false
                                    vm.registerProjectorRemoval(uri)
                                    projector = null
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Unlink") },
                            enabled = enabled,
                            onClick = { menuOpen = false; onUnlink() },
                        )
                    }
                }
            }
            HeaderSummary(vm, uri)
        }
    }
}

@Composable
private fun ProjectorFileCard(
    file: File,
    enabled: Boolean,
    onDelete: () -> Unit,
) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = CrispShapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(modelTitle(file.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "CLIP mmproj · %.2f GB".format(file.length() / 1e9),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TonalPillButton(text = "Delete", enabled = enabled, onClick = onDelete)
        }
    }
}

@Composable
private fun LoadedModelCard(vm: ChatViewModel) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        shape = CrispShapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            vm.modelName?.let(::modelTitle).orEmpty(),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(8.dp).clip(CircleShape).background(ObsidianAmber.success))
                    }
                    vm.modelInfo?.let { info ->
                        Text(
                            "${"%.1f".format(info.sizeBytes / 1e9)} GB · ${info.fileType} · ${vm.activeBackendLabel}",
                            style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                            maxLines = 1,
                        )
                    }
                }
                vm.modelInfo?.let { BadgeChip(it.fileType, MaterialTheme.colorScheme.primary) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Active in memory",
                    style = MaterialTheme.typography.labelMedium,
                    color = ObsidianAmber.successBright,
                    modifier = Modifier.weight(1f),
                )
                TonalPillButton(text = "Unload", enabled = !vm.busy, onClick = vm::unloadModel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    entry: ModelEntry,
    fit: String,
    download: ResumableModelDownloader.Progress?,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = CrispShapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${String.format(Locale.US, "%.1f", entry.sizeGB)} GB · ${entry.quant} · Download",
                        style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BadgeChip(entry.quant, MaterialTheme.colorScheme.primary)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    fit,
                    style = MaterialTheme.typography.labelMedium,
                    color = when (fit) {
                        "Great fit" -> ObsidianAmber.successBright
                        "May OOM" -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TonalPillButton(
                    text = "Download",
                    icon = Icons.Default.Download,
                    onClick = onDownload,
                )
            }
            download?.let { state -> DownloadRow(state, onPause, onResume, onCancel) }
            if (entry.recommended || entry.experimental || entry.tier == "0.55-Bit (LittleBit)") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entry.recommended) BadgeChip("Recommended", RecommendedColor)
                    if (entry.tier == "0.55-Bit (LittleBit)") BadgeChip("Advanced · conversion", ExperimentalColor)
                    if (entry.experimental) BadgeChip("Experimental", ExperimentalColor)
                }
            }
            entry.ramWarning?.let { warning ->
                Text(
                    warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * FEAT-04: live progress for one in-app download, with Pause / Resume / Cancel.
 *
 * Pause leaves the `.part` file in place, so Resume continues with an HTTP
 * Range request instead of restarting a multi-gigabyte transfer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadRow(
    state: ResumableModelDownloader.Progress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val fraction = state.fraction
        if (fraction == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            buildString {
                append(state.fileName)
                append(" · ")
                append(downloadBytes(state.bytes))
                if (state.totalBytes > 0L) append(" / ${downloadBytes(state.totalBytes)}")
                if (state.bytesPerSecond > 0L) append(" · ${downloadBytes(state.bytesPerSecond)}/s")
            },
            style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        state.message?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.state == ResumableModelDownloader.State.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state.state) {
                ResumableModelDownloader.State.RUNNING -> {
                    TonalPillButton(text = "Pause", onClick = onPause)
                    TonalPillButton(text = "Cancel", destructive = true, onClick = onCancel)
                }
                ResumableModelDownloader.State.PAUSED -> {
                    TonalPillButton(text = "Resume", primary = true, onClick = onResume)
                    TonalPillButton(text = "Cancel", destructive = true, onClick = onCancel)
                }
                ResumableModelDownloader.State.FAILED -> {
                    TonalPillButton(text = "Retry", primary = true, onClick = onResume)
                    TonalPillButton(text = "Dismiss", onClick = onCancel)
                }
                else -> Unit
            }
        }
    }
}

private fun downloadBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.0f KB".format(bytes / 1024.0)
}
