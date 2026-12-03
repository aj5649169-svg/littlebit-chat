package com.littlebit.chat.ui.v4

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.data.ChatQuantization
import com.littlebit.chat.data.ImageCatalogEntry
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelHubCatalog
import com.littlebit.chat.data.ModelsCatalog
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.data.ResumableModelDownloader
import com.littlebit.chat.data.VisionCatalogEntry
import com.littlebit.chat.data.catalogueFileSize
import com.littlebit.chat.data.catalogueParameters
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.HeaderSummary
import com.littlebit.chat.ui.catalogFit
import com.littlebit.chat.ui.freeMemory
import com.littlebit.chat.ui.modelTitle
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HubSection(val label: String) {
    CHAT("CHAT"), VISION("VISION"), IMAGE("IMAGE"),
}

/**
 * Model Hub, rebuilt on the v4 component system.
 *
 * Behaviour is unchanged from the v3 owner: the same catalog loader, SAF
 * importers, GGUF header validation, projector association, load/unload and
 * resumable download controller. Only the presentation is new: content is a
 * document of hairline-separated rows, section rules and telemetry instead of a
 * stack of bordered cards. Transfers show measured bytes only; a cancel never
 * claims the partial file was deleted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun V4ModelHubScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenStudio: () -> Unit,
    onMenu: () -> Unit = onBack,
) {
    val context = LocalContext.current
    val palette = LocalV4Palette.current
    var catalog by remember { mutableStateOf<ModelHubCatalog?>(null) }
    var confirmHeavy by remember { mutableStateOf<ModelEntry?>(null) }
    var section by rememberSaveable { mutableStateOf(HubSection.CHAT) }
    var quantFilter by rememberSaveable { mutableStateOf<ChatQuantization?>(null) }
    var parameterFilter by rememberSaveable { mutableStateOf<Double?>(null) }
    var showArmInfo by rememberSaveable { mutableStateOf(false) }
    var showQ1Info by rememberSaveable { mutableStateOf(false) }
    var showVisionSetup by rememberSaveable { mutableStateOf(false) }
    var showImageSetup by rememberSaveable { mutableStateOf(false) }

    val total = remember(context) {
        ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }.totalMem
    }
    val free = freeMemory()
    fun fit(entry: ModelEntry) = catalogFit(entry.sizeGB, total, entry.minRamGb, entry.recommendedRamGb)

    LaunchedEffect(Unit) {
        catalog = withContext(Dispatchers.IO) { ModelsCatalog.load(context) }
        vm.refreshLocalModels()
    }

    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::pickModel)
    }
    val pickDraft = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.selectDraft(uri)
    }

    fun openInChrome(url: String) {
        val target = Uri.parse(url)
        if (target.scheme != "https" || target.host.isNullOrBlank()) return
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target)) }
            .onFailure {
                if (it is ActivityNotFoundException) {
                    runCatching {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, target), "Open with"))
                    }
                }
            }
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Model Hub",
            subtitle = if (vm.isLoaded) vm.activeBackendLabel else "no model loaded",
            onMenu = onMenu,
            actions = {
                V4IconButton(
                    LbIcons.Import,
                    "Import local model",
                    onClick = { pickModel.launch(arrayOf("*/*")) },
                    enabled = vm.loadProgress < 0f,
                )
            },
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 760.dp).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 32.dp,
                ),
            ) {
                item(key = "budget") {
                    val budget = if (total > 0L) {
                        RamBudgetEstimator.deviceFit((total - free).coerceAtLeast(0L), total)
                    } else {
                        null
                    }
                    V4SectionRule("Device budget")
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        V4Telemetry(
                            "AVAILABLE / TOTAL",
                            "%.1f / %.1f GB".format(free / 1e9, total / 1e9),
                            modifier = Modifier.weight(1f),
                        )
                        V4Badge(
                            budget?.tier?.label ?: "CHECKING",
                            tone = when (budget?.tier) {
                                RamBudgetEstimator.FitTier.SMOOTH -> V4Tone.SUCCESS
                                RamBudgetEstimator.FitTier.NEAR_SWAP -> V4Tone.WARNING
                                RamBudgetEstimator.FitTier.HIGH_STUTTER -> V4Tone.ERROR
                                null -> V4Tone.NEUTRAL
                            },
                        )
                    }
                    if (budget != null) {
                        V4ProgressTrack(budget.fractionOfHeadroom, active = false, height = 3.dp)
                        Spacer(Modifier.height(6.dp))
                        Text(budget.readout, style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                        // A64: a persistent pressure alert from the measured budget,
                        // not a decoration; it names the tier the estimator returned.
                        if (budget.tier != RamBudgetEstimator.FitTier.SMOOTH) {
                            Spacer(Modifier.height(8.dp))
                            V4ErrorModule(
                                title = "Memory pressure · ${budget.tier.label}",
                                message = "${budget.readout} Close background apps before loading a large model.",
                                actions = {},
                            )
                        }
                    }
                }

                vm.diffusionModel?.let { name ->
                    item(key = "diffusion-guard") {
                        Spacer(Modifier.height(10.dp))
                        V4ErrorModule(
                            title = "Image bundle selected",
                            message = "$name is an Image Studio bundle, not a chat model.",
                            actions = {
                                V4Button("DISMISS", vm::dismissDiffusionModel, variant = V4ButtonVariant.GHOST, compact = true)
                                V4Button(
                                    "OPEN STUDIO",
                                    onClick = { vm.dismissDiffusionModel(); onOpenStudio() },
                                    variant = V4ButtonVariant.OUTLINE,
                                    compact = true,
                                )
                            },
                        )
                    }
                }

                item(key = "load-local") {
                    V4SectionRule("Local model")
                    if (vm.isLoaded || vm.loadProgress >= 0f) {
                        V4SettingRow(
                            title = vm.modelName?.let(::modelTitle) ?: "Loading model",
                            detail = buildString {
                                vm.modelInfo?.let { info ->
                                    append("%.1f GB".format(info.sizeBytes / 1e9))
                                    append(" · ").append(info.fileType)
                                    append(" · ").append(vm.activeBackendLabel)
                                } ?: append(vm.loadStatus ?: "Preparing loader…")
                            },
                            control = {
                                if (vm.isLoaded) {
                                    V4Button("UNLOAD", vm::unloadModel, variant = V4ButtonVariant.OUTLINE, compact = true, enabled = !vm.busy)
                                }
                            },
                        )
                        if (vm.loadProgress >= 0f) {
                            V4ProgressTrack(vm.loadProgress.coerceIn(0f, 1f), height = 3.dp)
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    vm.loadStatus ?: "Loading…",
                                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                                    color = palette.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (vm.canCancelLoad) {
                                    V4Chip("CANCEL LOAD", selected = false, onClick = vm::cancelModelLoad)
                                }
                            }
                        }
                    }
                    V4SettingRow(
                        title = "Direct SAF or private copy",
                        detail = "A seekable .gguf maps with 0 B copied; non-seekable providers get a one-time private copy.",
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        V4Button(
                            "LOAD .GGUF",
                            { pickModel.launch(arrayOf("*/*")) },
                            variant = V4ButtonVariant.PRIMARY,
                            enabled = vm.loadProgress < 0f && !vm.busy,
                        )
                        if (vm.isLoaded) {
                            V4Button(
                                vm.draftName?.let { "PAIR DRAFT · ${modelTitle(it)}" } ?: "PAIR DRAFT MODEL",
                                { pickDraft.launch(arrayOf("*/*")) },
                                variant = V4ButtonVariant.OUTLINE,
                                enabled = !vm.busy,
                            )
                            if (vm.draftName != null) {
                                V4Button("CLEAR DRAFT", { vm.selectDraft(null) }, variant = V4ButtonVariant.GHOST, enabled = !vm.busy)
                            }
                        }
                    }
                    vm.loadError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        V4ErrorModule(
                            title = "Model error",
                            message = error,
                            actions = {
                                if (vm.copyFallbackAvailable) {
                                    V4Button("PRIVATE COPY", vm::importPrivateCopy, variant = V4ButtonVariant.PRIMARY, compact = true, enabled = !vm.busy)
                                }
                                V4Button("DISMISS", vm::dismissLoadError, variant = V4ButtonVariant.GHOST, compact = true)
                            },
                        )
                    }
                }

                item(key = "local-header") {
                    V4SectionRule("My models")
                    if (vm.localModels.isEmpty() && vm.linkedModels.isEmpty()) {
                        Text(
                            "Linked or imported .gguf models appear here for one-tap loading.",
                            style = V4Type.bodySm,
                            color = palette.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
                items(vm.localModels, key = { "local-${it.absolutePath}" }) { file ->
                    LocalModelRow(vm, file, enabled = vm.loadProgress < 0f && !vm.busy, onLoad = { vm.loadLocalModel(file) })
                    V4Divider()
                }
                items(vm.linkedModels, key = { "linked-${it.first}" }) { (uri, name) ->
                    LinkedModelRow(vm, uri, name, enabled = !vm.busy, onLoad = { vm.loadModelFromUri(Uri.parse(uri)) })
                    V4Divider()
                }
                if (vm.localProjectors.isNotEmpty()) {
                    item(key = "projectors") {
                        V4SectionRule("Vision projectors")
                        for (projector in vm.localProjectors) {
                            V4SettingRow(
                                title = modelTitle(projector.name),
                                detail = "CLIP mmproj · %.2f GB".format(projector.length() / 1e9),
                                control = {
                                    V4IconButton(
                                        LbIcons.Delete,
                                        "Delete projector",
                                        onClick = { vm.deleteLocalModel(projector) },
                                        enabled = !vm.busy,
                                        iconSize = 18.dp,
                                    )
                                },
                            )
                        }
                    }
                }

                item(key = "catalog-head") {
                    V4SectionRule("Catalogue")
                    V4Segmented(HubSection.entries.map { it.label }, section.ordinal, onSelect = { section = HubSection.entries[it] })
                }

                when (section) {
                    HubSection.CHAT -> {
                        item(key = "arm") {
                            V4Expander(
                                title = "Q4_0 · ARM online repacking",
                                subtitle = "Why quantisation changes prefill on supported phones",
                                expanded = showArmInfo,
                                onToggle = { showArmInfo = !showArmInfo },
                            ) {
                                Text(
                                    "On supported ARM phones, llama.cpp can repack Q4_0 weights for faster prefill. " +
                                        "Other quantization formats use their compatible kernels.",
                                    style = V4Type.bodySm,
                                    color = palette.onSurfaceVariant,
                                )
                            }
                        }
                        item(key = "filters") {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                val available = catalog?.chat.orEmpty()
                                Text("QUANTIZATION", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    V4Chip("ALL", quantFilter == null, { quantFilter = null })
                                    for (quant in ChatQuantization.entries) {
                                        V4Chip(quant.label, quantFilter == quant, { quantFilter = quant })
                                    }
                                }
                                Text("PARAMETERS", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    V4Chip("ALL", parameterFilter == null, { parameterFilter = null })
                                    for (params in available.map { it.parametersB }.distinct().sorted()) {
                                        V4Chip(catalogueParameters(params), parameterFilter == params, { parameterFilter = params })
                                    }
                                }
                            }
                        }
                        val matches = catalog?.chat.orEmpty().filter { ModelsCatalog.matches(it, quantFilter, parameterFilter) }
                        if (catalog == null) {
                            item(key = "catalog-loading") {
                                Text("Loading catalogue…", style = V4Type.bodySm, color = palette.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
                            }
                        } else if (matches.isEmpty()) {
                            item(key = "catalog-empty") {
                                Text("No chat models match both filters.", style = V4Type.bodySm, color = palette.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
                            }
                        }
                        for (category in ChatQuantization.entries) {
                            val group = matches.filter { it.category == category }
                            if (group.isEmpty()) continue
                            item(key = "heading-${category.name}") {
                                Column(Modifier.padding(top = 10.dp)) {
                                    Text(
                                        "${category.label} · ${category.description}",
                                        style = V4Type.titleSm,
                                        color = palette.onSurface,
                                    )
                                    if (category == ChatQuantization.LITTLEBIT) {
                                        V4Expander(
                                            title = "LittleBit conversion",
                                            expanded = showQ1Info,
                                            onToggle = { showQ1Info = !showQ1Info },
                                        ) {
                                            Text(
                                                "LittleBit's factorized Q1_0 conversion is experimental. Low-bit weights can reduce answer quality.",
                                                style = V4Type.bodySm,
                                                color = palette.onSurfaceVariant,
                                            )
                                        }
                                    } else if (category == ChatQuantization.TWO) {
                                        Text(
                                            "Smaller files and lower memory use. Expect some quality loss compared with 4-bit.",
                                            style = V4Type.bodySm,
                                            color = palette.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            items(group, key = { "catalog-${it.id}" }) { entry ->
                                CatalogModelRow(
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
                                    onRestart = {
                                        if (BuildConfig.WEB_SEARCH) vm.startModelDownload(entry) else openInChrome(entry.url)
                                    },
                                )
                            }
                        }
                    }
                    HubSection.VISION -> {
                        item(key = "vision-setup") {
                            V4Expander(
                                title = "Quick setup · vision",
                                subtitle = "GGUF plus the matching mmproj",
                                expanded = showVisionSetup,
                                onToggle = { showVisionSetup = !showVisionSetup },
                            ) {
                                Text(
                                    "1. Download the Vision GGUF.\n2. Download the matching mmproj from the same card.\n" +
                                        "3. Import the language model here.\n4. Use VISION on its row to import the projector.\n" +
                                        "5. Load the model and attach a photo in Chat.\n\n" +
                                        "A text-only GGUF cannot understand images, and a projector must match its model.",
                                    style = V4Type.bodySm,
                                    color = palette.onSurfaceVariant,
                                )
                            }
                        }
                        items(catalog?.vision.orEmpty(), key = { "vision-${it.id}" }) { entry ->
                            VisionRow(entry, ::openInChrome)
                        }
                    }
                    HubSection.IMAGE -> {
                        item(key = "image-setup") {
                            V4Expander(
                                title = "Quick setup · image generation",
                                subtitle = "MNN bundle, then Image Studio",
                                expanded = showImageSetup,
                                onToggle = { showImageSetup = !showImageSetup },
                            ) {
                                Text(
                                    "1. Download every bundle file into one folder, keeping their names.\n" +
                                        "2. Open Image Studio and import the folder or a ZIP.\n" +
                                        "3. Enter a prompt and generate.\n4. Save or share the result.",
                                    style = V4Type.bodySm,
                                    color = palette.onSurfaceVariant,
                                )
                            }
                        }
                        item(key = "open-studio") {
                            V4Button("OPEN IMAGE STUDIO", onOpenStudio, variant = V4ButtonVariant.OUTLINE, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                        }
                        items(catalog?.images.orEmpty(), key = { "image-${it.id}" }) { entry ->
                            ImageRow(entry, ::openInChrome)
                        }
                    }
                }
            }
        }
    }

    confirmHeavy?.let { entry ->
        Dialog(onDismissRequest = { confirmHeavy = null }) {
            V4SheetSurface {
                Text("MAY EXCEED AVAILABLE RAM", style = V4Type.titleMd, color = palette.onSurface)
                Spacer(Modifier.height(8.dp))
                Text(
                    "${entry.name} (${catalogueFileSize(entry.fileBytes)} file) may exceed usable device RAM. " +
                        "Context and backend overhead are additional. Continue downloading?",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button("CANCEL", { confirmHeavy = null }, variant = V4ButtonVariant.GHOST, compact = true)
                    V4Button(
                        "DOWNLOAD ANYWAY",
                        onClick = {
                            if (BuildConfig.WEB_SEARCH) vm.startModelDownload(entry) else openInChrome(entry.url)
                            confirmHeavy = null
                        },
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalModelRow(
    vm: ChatViewModel,
    file: File,
    enabled: Boolean,
    onLoad: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalV4Palette.current
    val scope = rememberCoroutineScope()
    var projector by remember(file.absolutePath) { mutableStateOf(vm.projectorForModel(file.absolutePath)) }
    var importing by remember(file.absolutePath) { mutableStateOf(false) }
    val pickProjector = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val imported = runCatching {
                withContext(Dispatchers.IO) {
                    val path = com.littlebit.chat.data.ModelFiles.copyModelToAppStorage(context, uri).absolutePath
                    val arch = File(path).inputStream().use { com.littlebit.chat.data.GgufHeader.read(it.channel).arch }
                    require(arch == "clip") { "this GGUF is '$arch', not a CLIP mmproj vision projector" }
                    path
                }
            }
            importing = false
            imported.onSuccess { path ->
                vm.registerProjector(file.absolutePath, path)
                projector = path
            }.onFailure { vm.reportError("Projector import failed: ${it.message}") }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(modelTitle(file.name), style = V4Type.titleSm, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "Private copy · %.2f GB".format(file.length() / 1e9),
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
                Text(
                    when {
                        importing -> "Importing vision projector…"
                        projector != null -> "Vision · mmproj linked"
                        else -> "Text only · no projector"
                    },
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = if (projector != null) palette.primary else palette.onSurfaceVariant,
                )
            }
            V4Button("LOAD", onLoad, variant = V4ButtonVariant.PRIMARY, compact = true, enabled = enabled)
        }
        HeaderSummary(vm, file.absolutePath)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Chip(if (projector == null) "VISION" else "REPLACE VISION", false, { pickProjector.launch(arrayOf("*/*")) }, enabled = !importing)
            if (projector != null) {
                V4Chip("REMOVE VISION", false, {
                    vm.registerProjectorRemoval(file.absolutePath)
                    projector = null
                }, enabled = !importing)
            }
            V4Chip("DELETE COPY", false, { vm.deleteLocalModel(file) }, enabled = enabled)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkedModelRow(
    vm: ChatViewModel,
    uri: String,
    name: String,
    enabled: Boolean,
    onLoad: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalV4Palette.current
    val scope = rememberCoroutineScope()
    var projector by remember(uri) { mutableStateOf(vm.projectorForModel(uri)) }
    var importing by remember(uri) { mutableStateOf(false) }
    val pickProjector = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val imported = runCatching {
                withContext(Dispatchers.IO) {
                    val path = com.littlebit.chat.data.ModelFiles.copyModelToAppStorage(context, picked).absolutePath
                    val arch = File(path).inputStream().use { com.littlebit.chat.data.GgufHeader.read(it.channel).arch }
                    require(arch == "clip") { "this GGUF is '$arch', not a CLIP mmproj vision projector" }
                    path
                }
            }
            importing = false
            imported.onSuccess { path ->
                vm.registerProjector(uri, path)
                projector = path
            }.onFailure { vm.reportError("Projector import failed: ${it.message}") }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(modelTitle(name), style = V4Type.titleSm, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Direct SAF · 0 B copied", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                Text(
                    when {
                        importing -> "Importing vision projector…"
                        projector != null -> "Vision · mmproj linked"
                        else -> "Text only · no projector"
                    },
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = if (projector != null) palette.primary else palette.onSurfaceVariant,
                )
            }
            V4Button("LOAD", onLoad, variant = V4ButtonVariant.PRIMARY, compact = true, enabled = enabled)
        }
        HeaderSummary(vm, uri)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Chip(if (projector == null) "VISION" else "REPLACE VISION", false, { pickProjector.launch(arrayOf("*/*")) }, enabled = !importing)
            if (projector != null) {
                V4Chip("REMOVE VISION", false, {
                    vm.registerProjectorRemoval(uri)
                    projector = null
                }, enabled = !importing)
            }
            V4Chip("UNLINK", false, { vm.forgetDocument(uri) }, enabled = enabled)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogModelRow(
    entry: ModelEntry,
    fit: String,
    download: ResumableModelDownloader.Progress?,
    onDownload: () -> Unit,
    onOpenLink: (String) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(entry.name, style = V4Type.titleSm, color = palette.onSurface)
        Text(
            "${entry.quant} · ${if (entry.downloadable) catalogueFileSize(entry.fileBytes) + " download" else "conversion only"} · ${entry.publisher}",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text("${catalogueParameters(entry.parametersB)} · ${entry.intendedUse}", style = V4Type.bodySm, color = palette.onSurface)
        Text(entry.compatibility, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        if (entry.downloadable) {
            Text(
                "Estimated device RAM: ${entry.recommendedRamGb} GB+${if (entry.experimental) "" else " · $fit"}",
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = if (fit == "May OOM") v4StatusInk(V4Tone.ERROR) else palette.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val transferActive = download?.state == ResumableModelDownloader.State.RUNNING ||
                download?.state == ResumableModelDownloader.State.PAUSED
            V4Button(
                if (entry.downloadable) {
                    if (transferActive) "TRANSFER ACTIVE" else "DOWNLOAD"
                } else "CONVERSION GUIDE",
                onDownload,
                variant = if (entry.downloadable) V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                compact = true,
                icon = if (entry.downloadable) LbIcons.Download else null,
                // A duplicate download is blocked while a transfer is live, but a
                // conversion-only entry keeps its guide action available.
                enabled = if (entry.downloadable) !transferActive else true,
            )
            if (BuildConfig.WEB_SEARCH && entry.downloadable) {
                V4Button("OPEN LINK", { onOpenLink(entry.url) }, variant = V4ButtonVariant.GHOST, compact = true)
            }
            entry.licenseUrl?.let { url ->
                if (entry.license != null) {
                    V4Button(entry.license, { onOpenLink(url) }, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
        download?.let { state -> DownloadBlock(state, onPause, onResume, onCancel, onRestart) }
        entry.ramWarning?.let { warning ->
            Text(warning, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        }
    }
    V4Divider()
}

/**
 * A71: the transfer row follows the downloader's real state. A cancel removes
 * the stale active-transfer UI and never claims the partial file was deleted;
 * restart is offered only after the controller reports a terminal state.
 */
@Composable
private fun DownloadBlock(
    state: ResumableModelDownloader.Progress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        V4ProgressTrack(
            fraction = state.fraction,
            active = state.state == ResumableModelDownloader.State.RUNNING,
            height = 3.dp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                append(state.fileName)
                append(" · ").append(downloadBytes(state.bytes))
                if (state.totalBytes > 0L) append(" / ").append(downloadBytes(state.totalBytes))
                if (state.bytesPerSecond > 0L) append(" · ").append(downloadBytes(state.bytesPerSecond)).append("/s")
            },
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        state.message?.let { message ->
            Text(
                message,
                style = V4Type.bodySm,
                color = if (state.state == ResumableModelDownloader.State.FAILED) v4StatusInk(V4Tone.ERROR) else palette.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when (state.state) {
                ResumableModelDownloader.State.RUNNING -> {
                    V4Chip("PAUSE", false, onPause)
                    V4Chip("CANCEL", false, onCancel)
                }
                ResumableModelDownloader.State.PAUSED -> {
                    V4Chip("RESUME", false, onResume)
                    V4Chip("CANCEL", false, onCancel)
                }
                ResumableModelDownloader.State.FAILED -> {
                    V4Chip("RETRY", false, onResume)
                    V4Chip("DISMISS", false, onCancel)
                }
                ResumableModelDownloader.State.CANCELLED -> V4Chip("DOWNLOAD", false, onRestart)
                ResumableModelDownloader.State.COMPLETE -> Text(
                    "Download complete.",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = v4StatusInk(V4Tone.SUCCESS),
                )
                ResumableModelDownloader.State.IDLE -> Unit
            }
        }
    }
}

@Composable
private fun VisionRow(entry: VisionCatalogEntry, openLink: (String) -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(entry.name, style = V4Type.titleSm, color = palette.onSurface)
        Text(
            "${entry.publisher} · ${entry.quant} GGUF · ${catalogueFileSize(entry.model.fileBytes)}",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
        )
        Text("${entry.projector.name} · ${catalogueFileSize(entry.projector.fileBytes)}", style = V4Type.bodySm, color = palette.onSurface)
        Text(entry.ramNote, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Button("GGUF", { openLink(entry.model.url) }, variant = V4ButtonVariant.PRIMARY, compact = true)
            V4Button("MMPROJ", { openLink(entry.projector.url) }, variant = V4ButtonVariant.OUTLINE, compact = true)
        }
    }
    V4Divider()
}

@Composable
private fun ImageRow(entry: ImageCatalogEntry, openLink: (String) -> Unit) {
    val palette = LocalV4Palette.current
    var showFiles by rememberSaveable(entry.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(entry.name, style = V4Type.titleSm, color = palette.onSurface)
        Text(entry.publisher, style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        Text("${entry.capabilities} · ${catalogueFileSize(entry.fileBytes)} total", style = V4Type.bodySm, color = palette.onSurface)
        Text(entry.ramNote, style = V4Type.bodySm, color = palette.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Chip(if (showFiles) "HIDE FILES" else "BUNDLE FILES (${entry.files.size})", showFiles, { showFiles = !showFiles })
            V4Chip("PUBLISHER", false, { openLink(entry.url) })
        }
        if (showFiles) {
            for (file in entry.files) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clickable(role = Role.Button) { openLink(file.url) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(file.name, style = V4Type.bodySm, color = palette.primary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(catalogueFileSize(file.fileBytes), style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                }
            }
        }
    }
    V4Divider()
}

private fun downloadBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.0f KB".format(bytes / 1024.0)
}
