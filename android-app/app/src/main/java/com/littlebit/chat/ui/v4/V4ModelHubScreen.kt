package com.littlebit.chat.ui.v4

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.net.toUri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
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
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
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
    var query by rememberSaveable { mutableStateOf("") }
    var compare by remember { mutableStateOf<List<ModelEntry>>(emptyList()) }
    var compareOpen by remember { mutableStateOf(false) }
    var switcherOpen by remember { mutableStateOf(false) }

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
        val target = url.toUri()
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

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Model Hub",
            subtitle = if (vm.isLoaded) vm.activeBackendLabel else "no model loaded",
            onBack = onBack,
            actions = {
                // A23/A24: the linked models are one tap away, so switching does not
                // require scrolling the catalogue back to the installed list.
                V4Chip("SWITCH", selected = switcherOpen, onClick = { switcherOpen = true })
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
                    bottom = 32.dp + bottomInset,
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
                        ModelReadyStamp(ready = vm.isLoaded && vm.loadProgress < 0f)
                        if (vm.loadProgress >= 0f) {
                            // A57: cells follow the measured load fraction. The loader
                            // reports one fraction, not per-mmap phases, so four coarse
                            // cells are the most this signal can honestly fill.
                            V4StepMatrix((vm.loadProgress.coerceIn(0f, 1f) * 4f).toInt().coerceIn(0, 4))
                            Spacer(Modifier.height(4.dp))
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
                    LinkedModelRow(vm, uri, name, enabled = !vm.busy, onLoad = { vm.loadModelFromUri(uri.toUri()) })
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
                    if (section == HubSection.CHAT) {
                        Spacer(Modifier.height(8.dp))
                        HubSearchField(query = query, onQueryChange = { query = it })
                    }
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
                        val matches = catalog?.chat.orEmpty()
                            .filter { ModelsCatalog.matches(it, quantFilter, parameterFilter) }
                            .filter { query.isBlank() || it.matchesQuery(query) }
                        if (compare.isNotEmpty()) {
                            item(key = "compare-tray") {
                                CompareTray(
                                    selected = compare,
                                    onClear = { compare = emptyList() },
                                    onOpen = { compareOpen = true },
                                )
                            }
                        }
                        if (catalog == null) {
                            item(key = "catalog-loading") {
                                // A06: the catalogue and the local GGUF scan are actually
                                // running, so an indeterminate sweep marks the scan without
                                // claiming a fraction nobody reported.
                                Text("Scanning catalogue and local GGUF folders…", style = V4Type.bodySm, color = palette.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                                CatalogScanSweep()
                                Spacer(Modifier.height(6.dp))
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
                                    dimmed = fit(entry) == "May OOM",
                                    comparing = compare.any { it.id == entry.id },
                                    onCompare = {
                                        compare = when {
                                            compare.any { it.id == entry.id } -> compare.filterNot { it.id == entry.id }
                                            compare.size < 2 -> compare + entry
                                            else -> listOf(compare.last(), entry)
                                        }
                                    },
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

    // A83: the split compares the two selected catalogue entries side by side.
    // Every cell is a field the catalogue really carries; nothing is estimated.
    if (compareOpen && compare.size == 2) {
        val left = compare[0]
        val right = compare[1]
        CompareDialog(
            left = left,
            right = right,
            fitLeft = fit(left),
            fitRight = fit(right),
            onDismiss = { compareOpen = false },
        )
    }

    if (switcherOpen) {
        QuickSwitchSheet(
            models = vm.linkedModels,
            activePath = vm.activeModelPath,
            onPick = { path ->
                switcherOpen = false
                runCatching { vm.loadModelFromUri(path.toUri()) }
            },
            onDismiss = { switcherOpen = false },
        )
    }
}

/**
 * A23/A24 Quick Switch: the linked models rise under a real spring, so the travel
 * carries mass instead of a fixed curve, and dismissal lets the sheet drop before
 * it leaves composition. Reduced motion presents and dismisses it instantly.
 */
@Composable
private fun QuickSwitchSheet(
    models: List<Pair<String, String>>,
    activePath: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val scope = rememberCoroutineScope()
    val lift = remember { Animatable(if (motion.reduced) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (motion.reduced) {
            lift.snapTo(1f)
        } else {
            lift.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 520f))
        }
    }

    fun drop() {
        if (closing) return
        closing = true
        if (motion.reduced) {
            onDismiss()
            return
        }
        scope.launch {
            lift.animateTo(-0.15f, spring(dampingRatio = 1f, stiffness = 620f))
            onDismiss()
        }
    }

    Dialog(onDismissRequest = ::drop) {
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - lift.value) * 64.dp.toPx()
                    alpha = lift.value.coerceIn(0f, 1f)
                }
                .background(palette.surfaceHigh, RoundedCornerShape(14.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("QUICK SWITCH", style = V4Type.control.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = palette.primary)
            Text(
                "${models.size} linked · tap to load",
                style = V4Type.monoSm,
                color = palette.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            if (models.isEmpty()) {
                Text(
                    "No linked models yet. Import a GGUF with the import action.",
                    style = V4Type.bodySm,
                    color = palette.onSurface,
                )
            }
            models.forEach { (path, name) ->
                val active = path == activePath
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !active) { onPick(path) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(6.dp)
                            .height(6.dp)
                            .background(if (active) palette.primary else palette.outline),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        name,
                        style = V4Type.bodySm,
                        color = if (active) palette.primary else palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (active) {
                        Text("LOADED", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.primary)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                V4Button("CLOSE", ::drop, variant = V4ButtonVariant.GHOST, compact = true)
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
    // A90: the row marks the model the engine actually has resident, from the
    // ViewModel's active path — not from whichever row was tapped last.
    val active = vm.isLoaded && vm.activeModelPath == file.absolutePath
    val accentMotion = LocalV4Motion.current
    val activeAccent = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active) {
        activeAccent.animateTo(if (active) 1f else 0f, tween(if (accentMotion.reduced) 0 else 220))
    }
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
        // A90: the accent rule draws itself once the active model is resident.
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .graphicsLayer {
                    scaleX = activeAccent.value
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .background(palette.primary),
        )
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
                        importing -> "Verifying CLIP mmproj…"
                        projector != null -> "Vision · mmproj linked"
                        else -> "Text only · no projector"
                    },
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = if (projector != null) palette.primary else palette.onSurfaceVariant,
                )
                // A79: the import is doing real header validation; an
                // indeterminate rule says so without inventing a percentage.
                if (importing) {
                    Spacer(Modifier.height(4.dp))
                    V4ProgressTrack(fraction = null, active = true, height = 2.dp)
                }
                MmprojLinkRule(linked = projector != null)
            }
            V4Button(
                if (active) "ACTIVE" else "LOAD",
                onLoad,
                variant = V4ButtonVariant.PRIMARY,
                compact = true,
                enabled = enabled && !active,
            )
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
                        importing -> "Verifying CLIP mmproj…"
                        projector != null -> "Vision · mmproj linked"
                        else -> "Text only · no projector"
                    },
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = if (projector != null) palette.primary else palette.onSurfaceVariant,
                )
                if (importing) {
                    Spacer(Modifier.height(4.dp))
                    V4ProgressTrack(fraction = null, active = true, height = 2.dp)
                }
                MmprojLinkRule(linked = projector != null)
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
    dimmed: Boolean,
    comparing: Boolean,
    onCompare: () -> Unit,
    download: ResumableModelDownloader.Progress?,
    onDownload: () -> Unit,
    onOpenLink: (String) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A74: the card keeps one short paragraph until its spec sheet is unfolded.
    var specsOpen by rememberSaveable { mutableStateOf(false) }
    // A85: an entry the estimator rules out is dimmed, never hidden.
    val ink by animateFloatAsState(
        targetValue = if (dimmed) 0.55f else 1f,
        animationSpec = if (motion.reduced) snap() else tween(motion.duration(180), easing = V4Ease.Struct),
        label = "v4-hub-dim",
    )
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).graphicsLayer { alpha = ink }.animateContentSize()) {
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
            // A84: the meter is the estimator's own verdict, not a score.
            Spacer(Modifier.height(4.dp))
            V4ProgressTrack(fitnessFraction(fit), active = false, height = 2.dp)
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
            V4Chip(if (comparing) "COMPARING" else "COMPARE", comparing, onCompare)
            V4Chip(if (specsOpen) "HIDE SPECS" else "SPECS", specsOpen, { specsOpen = !specsOpen })
            entry.licenseUrl?.let { url ->
                if (entry.license != null) {
                    V4Button(entry.license, { onOpenLink(url) }, variant = V4ButtonVariant.GHOST, compact = true)
                }
            }
        }
        if (specsOpen) {
            Spacer(Modifier.height(6.dp))
            HubSpecRow("Compatibility", entry.compatibility)
            HubSpecRow("Intended use", entry.intendedUse)
            HubSpecRow("Publisher", entry.publisher)
            HubSpecRow("Parameters", catalogueParameters(entry.parametersB))
            HubSpecRow("File", catalogueFileSize(entry.fileBytes))
            HubSpecRow("Minimum RAM", "${entry.minRamGb} GB")
            HubSpecRow("Recommended RAM", "${entry.recommendedRamGb} GB")
            HubSpecRow("License", entry.license ?: "not published")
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
                ResumableModelDownloader.State.CANCELLED -> {
                    // A71: the downloader may delete the .part before reporting, so
                    // the message must not promise what remains on disk.
                    Text(
                        "Download cancelled · restarting begins a new transfer",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.onSurfaceVariant,
                    )
                    V4Chip("DOWNLOAD", false, onRestart)
                }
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

/** A74: one labelled spec line; both halves come from the catalogue entry. */
@Composable
private fun HubSpecRow(label: String, value: String) {
    val palette = LocalV4Palette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = V4Type.control.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier.weight(0.42f),
        )
        Text(value, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
    }
}

/** A80: the stamp appears only once the engine reports a loaded model. */
@Composable
private fun CatalogScanSweep() {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    if (motion.reduced) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))
        return
    }
    val transition = rememberInfiniteTransition(label = "catalog-scan")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(motion.duration(1100), easing = LinearEasing)),
        label = "catalog-scan-x",
    )
    Canvas(Modifier.fillMaxWidth().height(2.dp)) {
        val segment = size.width * 0.22f
        drawRect(
            color = palette.primary.copy(alpha = 0.75f),
            topLeft = Offset((size.width + segment) * progress - segment, 0f),
            size = Size(segment, size.height),
        )
    }
}

@Composable
private fun ModelReadyStamp(ready: Boolean) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val enter by animateFloatAsState(
        targetValue = if (ready) 1f else 0f,
        animationSpec = if (motion.reduced) snap() else tween(motion.duration(200), easing = V4Ease.Arch),
        label = "v4-ready-stamp",
    )
    if (enter > 0.01f) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .graphicsLayer {
                    alpha = enter
                    scaleX = 0.92f + 0.08f * enter
                    scaleY = 0.92f + 0.08f * enter
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 2.dp, height = 16.dp).background(palette.primary))
            Spacer(Modifier.size(6.dp))
            Text("MODEL READY", style = V4Type.control.copy(fontSize = 10.sp), color = palette.primary)
        }
    }
}

/** A88: a real query field over the catalogue, with a clear stamp. */
@Composable
private fun HubSearchField(query: String, onQueryChange: (String) -> Unit) {
    val palette = LocalV4Palette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.surfaceHigh)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = TextStyle(color = palette.onSurface, fontSize = 13.sp),
            cursorBrush = SolidColor(palette.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {}),
            decorationBox = { inner ->
                // The placeholder has to share one layout with the field, not sit
                // beside it, so it is drawn behind the caret in a Box.
                Box {
                    if (query.isEmpty()) {
                        Text("Search the catalogue", style = V4Type.bodySm, color = palette.onSurfaceVariant)
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            V4Chip("CLEAR", false, { onQueryChange("") })
        }
    }
}

/** A86: the link rule snaps in only while a projector is registered. */
@Composable
private fun MmprojLinkRule(linked: Boolean) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val link by animateFloatAsState(
        targetValue = if (linked) 1f else 0f,
        animationSpec = if (motion.reduced) snap() else tween(motion.duration(160), easing = V4Ease.Arch),
        label = "v4-mmproj-link",
    )
    if (link > 0.01f) {
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth(link).height(2.dp).background(palette.primary))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompareTray(selected: List<ModelEntry>, onClear: () -> Unit, onOpen: () -> Unit) {
    val palette = LocalV4Palette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            selected.joinToString("  vs  ") { it.name },
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            V4Chip("CLEAR", false, onClear)
            V4Chip("COMPARE 2", selected.size == 2, { if (selected.size == 2) onOpen() }, enabled = selected.size == 2)
        }
    }
}

@Composable
private fun CompareDialog(
    left: ModelEntry,
    right: ModelEntry,
    fitLeft: String,
    fitRight: String,
    onDismiss: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val specs = listOf(
        "QUANT" to Pair(left.quant, right.quant),
        "FILE" to Pair(catalogueFileSize(left.fileBytes), catalogueFileSize(right.fileBytes)),
        "PARAMS" to Pair(catalogueParameters(left.parametersB), catalogueParameters(right.parametersB)),
        "MIN RAM" to Pair("${left.minRamGb} GB", "${right.minRamGb} GB"),
        "REC RAM" to Pair("${left.recommendedRamGb} GB", "${right.recommendedRamGb} GB"),
        "FIT" to Pair(fitLeft, fitRight),
        "LICENSE" to Pair(left.license ?: "—", right.license ?: "—"),
    )
    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Text("MODEL COMPARE", style = V4Type.titleMd, color = palette.onSurface)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                Text(left.name, style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.primary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(right.name, style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.primary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            for ((label, values) in specs) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(label, style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant, modifier = Modifier.weight(0.7f))
                    Text(values.first, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
                    Text(values.second, style = V4Type.bodySm, color = palette.onSurface, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            V4Button("CLOSE", onDismiss, variant = V4ButtonVariant.GHOST, compact = true)
        }
    }
}

/** Catalogue rows match the query on the fields the card already shows. */
private fun ModelEntry.matchesQuery(raw: String): Boolean {
    val needle = raw.trim()
    if (needle.isEmpty()) return true
    return name.contains(needle, ignoreCase = true) ||
        publisher.contains(needle, ignoreCase = true) ||
        quant.contains(needle, ignoreCase = true) ||
        intendedUse.contains(needle, ignoreCase = true)
}

/** A84: the estimator's three verdicts, exposed as a 0..1 track. */
private fun fitnessFraction(fit: String): Float = when {
    fit == "Great fit" -> 1f
    fit.startsWith("Tight") -> 0.6f
    fit == "May OOM" -> 0.25f
    else -> 0.5f
}

private fun downloadBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.0f KB".format(bytes / 1024.0)
}
