package com.littlebit.chat.ui

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelsCatalog
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.ui.theme.LocalReduceMotion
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
fun ModelHubScreen(vm: ChatViewModel, onBack: () -> Unit, onOpenStudio: () -> Unit) {
    val context = LocalContext.current
    var models by remember { mutableStateOf<List<ModelEntry>?>(null) }
    var confirmHeavy by remember { mutableStateOf<ModelEntry?>(null) }
    var category by remember { mutableStateOf("All") }
    var fitsOnly by remember { mutableStateOf(false) }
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
            TopAppBar(
                title = { Text("Model Hub", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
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
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Device RAM fit", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            BadgeChip(
                                text = if (total > 0L) "${RamBudgetEstimator.gb(total)} RAM" else "Checking…",
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (total > 0L) {
                            val usedRatio = (1f - free.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            Text(
                                "${RamBudgetEstimator.gb(free)} currently free · zero-copy SAF loading",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LinearProgressIndicator(
                                progress = { usedRatio },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            )
                            Text(
                                when {
                                    total >= 12L * 1024 * 1024 * 1024 -> "Compact, 8B spotlight, and Large 2-bit tiers fit comfortably."
                                    total >= 8L * 1024 * 1024 * 1024 -> "Compact and 8B spotlight tiers fit well; use 2K context for larger models."
                                    else -> "Recommended: Compact 0.6B–3B GGUFs to avoid background app kills."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            vm.diffusionModel?.let { name ->
                item(key = "diffusion-guard") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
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
                    shape = RoundedCornerShape(20.dp),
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
                        shape = RoundedCornerShape(20.dp),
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
                    if (vm.localModels.isEmpty() && vm.linkedModels.isEmpty()) {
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
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = fitsOnly,
                            onClick = { fitsOnly = !fitsOnly },
                            label = { Text("Fits my phone", maxLines = 1, softWrap = false) },
                        )
                        for (name in listOf("All") + ModelsCatalog.TIER_ORDER.filter { t -> catalog.any { it.tier == t } }) {
                            FilterChip(
                                selected = category == name,
                                onClick = { category = name },
                                label = { Text(name, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                for (tier in ModelsCatalog.TIER_ORDER) {
                    val group = catalog.filter {
                        it.tier == tier && (category == "All" || category == tier) && (!fitsOnly || fitsPhone(fit(it)))
                    }
                    if (group.isEmpty()) continue
                    item(key = "tier-$tier") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Spacer(Modifier.height(4.dp))
                            Text(group.first().tierLabel, style = MaterialTheme.typography.titleMedium)
                            if (tier == "0.55-Bit (LittleBit)") {
                                TechnicalDisclosureCard(
                                    title = "0.55-Bit (Q1_0) · Advanced conversion",
                                    expanded = showQ1Info,
                                    onToggle = { showQ1Info = !showQ1Info },
                                    body = "Q1_0 is an experimental conversion-only quantization with no prebuilt checkpoint. It fits 8B in ~1.2 GiB RAM; keep a 2-bit or Q4_0 model for daily tasks.",
                                )
                            } else if (tier == "Image") {
                                Text(
                                    "Verified weights for Image Studio (stable-diffusion.cpp).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    items(group, key = { it.id }) { entry ->
                        ModelCard(
                            entry = entry,
                            fit = fit(entry),
                            onDownload = {
                                if (fit(entry) == "May OOM") confirmHeavy = entry else openInChrome(entry.url)
                            },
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
                    onClick = { openInChrome(entry.url); confirmHeavy = null },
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
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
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
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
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
                }
                TonalPillButton(text = "Load", primary = true, enabled = enabled, onClick = onLoad)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Model actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(modelTitle(name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Direct SAF · 0 B copied", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TonalPillButton(text = "Load", primary = true, enabled = enabled, onClick = onLoad)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Linked model actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
private fun LoadedModelCard(vm: ChatViewModel) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Loaded in RAM", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(vm.modelName?.let(::modelTitle).orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                vm.modelInfo?.let { info ->
                    Text(
                        "${"%.1f".format(info.sizeBytes / 1e9)} GB · ${info.fileType} · ${vm.activeBackendLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TonalPillButton(text = "Unload", enabled = !vm.busy, onClick = vm::unloadModel)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(entry: ModelEntry, fit: String, onDownload: () -> Unit) {
    Card(
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BadgeChip(entry.quant, MaterialTheme.colorScheme.onSurfaceVariant)
                        BadgeChip("%.2f GB".format(entry.sizeGB), MaterialTheme.colorScheme.onSurfaceVariant)
                        BadgeChip(
                            fit,
                            when (fit) {
                                "Great fit" -> RecommendedColor
                                "May OOM" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
                TonalPillButton(
                    text = "Download",
                    icon = Icons.Default.Download,
                    onClick = onDownload,
                )
            }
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
