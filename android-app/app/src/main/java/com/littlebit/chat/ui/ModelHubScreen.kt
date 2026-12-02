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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.littlebit.chat.data.ChatQuantization
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelHubCatalog
import com.littlebit.chat.data.catalogueFileSize
import com.littlebit.chat.data.catalogueParameters
import com.littlebit.chat.data.ModelsCatalog
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.ui.theme.CrispShapes
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.MonoTelemetry
import com.littlebit.chat.ui.theme.ObsidianAmber
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class CatalogSection(val label: String) {
    CHAT("Chat Models"), VISION("Vision Models"), IMAGE("Image Generation"),
}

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
    var models by remember { mutableStateOf<ModelHubCatalog?>(null) }
    var confirmHeavy by remember { mutableStateOf<ModelEntry?>(null) }
    var section by rememberSaveable { mutableStateOf(CatalogSection.CHAT) }
    var quantFilter by rememberSaveable { mutableStateOf<ChatQuantization?>(null) }
    var parameterFilter by rememberSaveable { mutableStateOf<Double?>(null) }
    var showVisionSetup by rememberSaveable { mutableStateOf(false) }
    var showImageSetup by rememberSaveable { mutableStateOf(false) }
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
                item(key = "catalogue-sections", contentType = "catalogue-navigation") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (choice in CatalogSection.entries) {
                            FilterChip(
                                selected = section == choice,
                                onClick = { section = choice },
                                label = { Text(choice.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                when (section) {
                    CatalogSection.CHAT -> {
                        item(key = "arm-disclosure") {
                            TechnicalDisclosureCard(
                                title = "Q4_0 · ARM online repacking",
                                expanded = showArmInfo,
                                onToggle = { showArmInfo = !showArmInfo },
                                body = "On supported ARM phones, llama.cpp can repack Q4_0 weights for faster prefill. Different quantization formats use their compatible kernels.",
                            )
                        }
                        item(key = "catalogue-filters", contentType = "catalogue-navigation") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                CatalogFilter(
                                    title = "Quantization",
                                    entries = ChatQuantization.entries,
                                    selected = quantFilter,
                                    label = { it.label },
                                    onSelect = { quantFilter = it },
                                )
                                CatalogFilter(
                                    title = "Parameter count",
                                    entries = catalog.chat.map { it.parametersB }.distinct().sorted(),
                                    selected = parameterFilter,
                                    label = ::catalogueParameters,
                                    onSelect = { parameterFilter = it },
                                )
                            }
                        }
                        val matches = catalog.chat.filter { ModelsCatalog.matches(it, quantFilter, parameterFilter) }
                        if (matches.isEmpty()) {
                            item(key = "catalogue-empty") {
                                Text("No chat models match both filters.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        for (category in ChatQuantization.entries) {
                            val group = matches.filter { it.category == category }
                            if (group.isEmpty()) continue
                            item(key = "quantization-${category.name}", contentType = "catalogue-heading") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${category.label} · ${category.description}", style = MaterialTheme.typography.titleSmall)
                                    if (category == ChatQuantization.LITTLEBIT) {
                                        TechnicalDisclosureCard(
                                            title = "LittleBit conversion",
                                            expanded = showQ1Info,
                                            onToggle = { showQ1Info = !showQ1Info },
                                            body = "LittleBit’s factorized Q1_0 conversion is experimental. The guide explains how to build a checkpoint. Low-bit weights can reduce answer quality.",
                                        )
                                    } else if (category == ChatQuantization.TWO) {
                                        Text(
                                            "Smaller files and lower memory use. Expect some quality loss compared with 4-bit.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            items(group, key = { "catalog-${it.id}" }, contentType = { "chat-model" }) { entry ->
                                ModelCard(
                                    entry = entry,
                                    fit = fit(entry),
                                    download = vm.modelDownload?.takeIf { it.modelId == entry.id },
                                    onDownload = {
                                        when {
                                            !entry.downloadable -> openInChrome(entry.url)
                                            fit(entry) == "May OOM" -> confirmHeavy = entry
                                            BuildConfig.WEB_SEARCH -> vm.startModelDownload(entry)
                                            else -> openInChrome(entry.url)
                                        }
                                    },
                                    onOpenLink = ::openInChrome,
                                    onPause = vm::pauseModelDownload,
                                    onResume = vm::resumeModelDownload,
                                    onCancel = vm::cancelModelDownload,
                                )
                            }
                        }
                    }
                    CatalogSection.VISION -> {
                        item(key = "vision-setup", contentType = "catalogue-guide") {
                            TechnicalDisclosureCard(
                                title = "Quick Setup · Vision",
                                expanded = showVisionSetup,
                                onToggle = { showVisionSetup = !showVisionSetup },
                                body = "1. Download the Vision GGUF.\n" +
                                    "2. Download the matching mmproj from the same card.\n" +
                                    "3. Select Import in Model Hub and pick the language model.\n" +
                                    "4. Open its model actions and choose Import vision projector.\n" +
                                    "5. Load or reload the model, attach a photo in Chat, and ask a question.\n\n" +
                                    "A text-only GGUF cannot understand images. A projector must match the corresponding model and size.",
                            )
                        }
                        items(catalog.vision, key = { "vision-${it.id}" }, contentType = { "vision-model" }) { entry ->
                            VisionCatalogCard(entry, ::openInChrome)
                        }
                    }
                    CatalogSection.IMAGE -> {
                        item(key = "image-setup", contentType = "catalogue-guide") {
                            TechnicalDisclosureCard(
                                title = "Quick Setup · Image Generation",
                                expanded = showImageSetup,
                                onToggle = { showImageSetup = !showImageSetup },
                                body = "1. Open Bundle files and download them into one folder, keeping their names.\n" +
                                    "2. Open Image Studio and tap Import folder. If you already have a ZIP of that bundle, use Import ZIP and confirm staging.\n" +
                                    "3. Enter a prompt and tap Generate.\n" +
                                    "4. Tap Save or Share on the result.",
                            )
                        }
                        item(key = "catalogue-open-studio") {
                            TonalPillButton(text = "Open Image Studio", onClick = onOpenStudio)
                        }
                        items(catalog.images, key = { "image-${it.id}" }, contentType = { "image-bundle" }) { entry ->
                            ImageCatalogCard(entry, ::openInChrome)
                        }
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
                    "${entry.name} (${catalogueFileSize(entry.fileBytes)} file) may exceed usable device RAM. Context and backend overhead are additional. Continue downloading?",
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
    onOpenLink: (String) -> Unit,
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
            Text(entry.name, style = MaterialTheme.typography.titleSmall)
            val fileInfo = if (entry.downloadable) "${catalogueFileSize(entry.fileBytes)} download" else "Conversion only"
            Text(
                "${entry.quant} · $fileInfo · ${entry.publisher}",
                style = MonoTelemetry.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Text("${catalogueParameters(entry.parametersB)} · ${entry.intendedUse}", style = MaterialTheme.typography.bodySmall)
            Text(entry.compatibility, style = MaterialTheme.typography.bodySmall)
            if (entry.downloadable) {
                val estimate = if (entry.experimental) "" else " · $fit"
                Text(
                    "Estimated device RAM: ${entry.recommendedRamGb} GB+$estimate",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (fit == "May OOM") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TonalPillButton(
                    text = if (entry.downloadable) "Download" else "Conversion guide",
                    icon = if (entry.downloadable) Icons.Default.Download else null,
                    onClick = onDownload,
                )
                if (BuildConfig.WEB_SEARCH && entry.downloadable) {
                    TonalPillButton(text = "Open download link", onClick = { onOpenLink(entry.url) })
                }
                val licenseUrl = entry.licenseUrl
                if (entry.license != null && licenseUrl != null) {
                    TonalPillButton(text = entry.license, onClick = { onOpenLink(licenseUrl) })
                }
            }
            download?.let { state -> DownloadRow(state, onPause, onResume, onCancel) }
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
