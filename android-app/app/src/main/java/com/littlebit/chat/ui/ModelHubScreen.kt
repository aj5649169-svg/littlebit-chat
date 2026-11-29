package com.littlebit.chat.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.border
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import java.io.File
import com.littlebit.chat.data.ModelEntry
import com.littlebit.chat.data.ModelsCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val HeavyRamColor = com.littlebit.chat.ui.theme.ObsidianAmber.warning
private val RecommendedColor = com.littlebit.chat.ui.theme.ObsidianAmber.success
private val ExperimentalColor = com.littlebit.chat.ui.theme.ObsidianAmber.experimental

/**
 * Model Hub: grouped catalog from assets/models.json. Downloads are handed to
 * Chrome via ACTION_VIEW (no in-app downloader, no INTERNET permission); local
 * .gguf files are loaded through the Storage Access Framework.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelHubScreen(vm: ChatViewModel, onBack: () -> Unit, onOpenStudio: () -> Unit) {
    val context = LocalContext.current
    var models by remember { mutableStateOf<List<ModelEntry>?>(null) }
    var confirmHeavy by remember { mutableStateOf<ModelEntry?>(null) }

    var category by remember { mutableStateOf("All") }
    var fitsOnly by remember { mutableStateOf(false) }
    val total = remember(context) {
        android.app.ActivityManager.MemoryInfo().also {
            (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it)
        }.totalMem
    }
    // Classify against total RAM: availMem fluctuates with unrelated apps and
    // used to hide 3.5 GB 2-bit 8B models on 12 GB phones.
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

    // Pre-load RAM guard: TIGHT/DANGER estimates ask before any native allocation.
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
                        Intent.createChooser(
                            Intent(Intent.ACTION_VIEW, target),
                            "Open with",
                        ),
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Model Hub") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "hub-subtitle") {
                Text(
                    "Load a GGUF straight from the document picker — Direct loading uses Android's " +
                        "zero-copy file descriptor, so nothing is duplicated on disk. Only providers " +
                        "that cannot serve a seekable file ask for a one-time Private copy. " +
                        "Image models are verified Hugging Face links for the bundled stable-diffusion.cpp engine.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            vm.diffusionModel?.let { name ->
                item(key = "diffusion-guard") {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text(
                                "This looks like an Image Studio model, not a text chat LLM.",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = vm::dismissDiffusionModel) { Text("Dismiss") }
                                Button(onClick = {
                                    vm.dismissDiffusionModel()
                                    onOpenStudio()
                                }) { Text("Open Image Studio") }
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
                            "Imported .gguf files will stay here until you delete them.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            items(
                items = vm.localModels,
                key = { it.absolutePath },
            ) { file ->
                HeaderSummary(vm, file.absolutePath)
                LocalModelCard(
                    file = file,
                    enabled = vm.loadProgress < 0f,
                    onLoad = { vm.loadLocalModel(file) },
                    onDelete = { vm.deleteLocalModel(file) },
                )
            }

            items(vm.linkedModels, key = { it.first }) { (uri, name) ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(modelTitle(name), style = MaterialTheme.typography.titleMedium)
                        HeaderSummary(vm, uri)
                        Text("Direct · 0 B copied", style = MaterialTheme.typography.labelMedium)
                        Row {
                            TextButton(enabled = !vm.busy, onClick = { vm.loadModelFromUri(Uri.parse(uri)) }) { Text("Load") }
                            TextButton(enabled = !vm.busy, onClick = { vm.forgetDocument(uri) }) { Text("Unlink") }
                        }
                    }
                }
            }
            item(key = "local") {
                Column {
                    Button(
                        onClick = { pickModel.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = vm.loadProgress < 0f,
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Load Local .gguf")
                    }
                    Text(
                        "Downloads open in Chrome — grab the file there, then load it " +
                            "from your Downloads folder with the button above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (vm.isLoaded) {
                        TextButton(enabled = !vm.busy, onClick = { pickDraft.launch(arrayOf("*/*")) }) {
                            Text(vm.draftName?.let { "Draft · ${modelTitle(it)}" } ?: "Pair a draft model")
                        }
                        if (vm.draftName != null) TextButton(enabled = !vm.busy, onClick = { vm.selectDraft(null) }) {
                            Text("Disable draft")
                        }
                    }
                    vm.loadStatus?.let { status ->
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (vm.canCancelLoad) TextButton(onClick = vm::cancelModelLoad) { Text("Cancel load") }
                    if (vm.loadProgress >= 0f) {
                        if (vm.isCopyingModel && vm.copyTotalBytes <= 0L) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { vm.loadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                            )
                        }
                    }
                }
            }

            vm.loadError?.let { error ->
                item(key = "load-error") {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                "Model error",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Row(modifier = Modifier.align(Alignment.End)) {
                                if (vm.copyFallbackAvailable) {
                                    TextButton(enabled = !vm.busy, onClick = vm::importPrivateCopy) {
                                        Text("Import private copy instead")
                                    }
                                }
                                TextButton(onClick = vm::dismissLoadError) { Text("Dismiss") }
                            }
                        }
                    }
                }
            }

            if (vm.modelName != null) {
                item(key = "loaded") { LoadedModelCard(vm) }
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
                item(key = "arm-note") {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        ),
                    ) {
                        Text(
                            "Q4_0 (ARM online repacking · 2–3× faster prefill)",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                item(key = "filters") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = fitsOnly, onClick = { fitsOnly = !fitsOnly }, label = { Text("Fits my phone") })
                        for (name in listOf("All") + ModelsCatalog.TIER_ORDER.filter { t -> catalog.any { it.tier == t } }) {
                            FilterChip(selected = category == name, onClick = { category = name }, label = { Text(name) })
                        }
                    }
                }
                for (tier in ModelsCatalog.TIER_ORDER) {
                    val group = catalog.filter {
                        it.tier == tier && (category == "All" || category == tier) && (!fitsOnly || fitsPhone(fit(it)))
                    }
                    if (group.isEmpty()) continue
                    item(key = "tier-$tier") {
                        Column {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                group.first().tierLabel,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                when (tier) {
                                    "0.55-Bit (LittleBit)" -> "Advanced: Q1_0 is a conversion-only path with no prebuilt checkpoint. Fits 8B in ~1.2 GiB RAM, but quality is still being measured — keep a 2-bit or Q4 model for everyday use."
                                    "8B spotlight" -> "On modern ARM, Q4_0 is the fast choice: llama.cpp repacks it for NEON SIMD at load time, giving roughly 2–3× faster prompt processing than un-repacked quants. 2-bit saves RAM; Q4_0 saves time."
                                    "Image" -> "Image Studio models. SD 1.5 Inpainting and SD-Turbo run through stable-diffusion.cpp; Qwen Image 2.1 Turbo is experimental 2-bit."
                                    else -> group.first().tierLabel + " models"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    for (entry in group) {
                        item(key = entry.id) {
                            ModelCard(
                                entry = entry, fit = fit(entry),
                                onDownload = {
                                    if (fit(entry) == "May OOM") {
                                        confirmHeavy = entry
                                    } else {
                                        openInChrome(entry.url)
                                    }
                                },
                            )
                        }
                    }
                }
                item(key = "footer") { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    confirmHeavy?.let { entry ->
        AlertDialog(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp, modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(28.dp)),
            onDismissRequest = { confirmHeavy = null },
            title = { Text("Model may exceed available RAM") },
            text = {
                Text(
                    "${entry.name} (${"%.1f".format(entry.sizeGB)} GB) is a heavyweight model. " +
                        "On phones with less RAM it may fail to load or force-close other apps. Continue?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    openInChrome(entry.url)
                    confirmHeavy = null
                }) { Text("Download anyway") }
            },
            dismissButton = {
                TextButton(onClick = { confirmHeavy = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun LocalModelCard(
    file: File,
    enabled: Boolean,
    onLoad: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(
                modelTitle(file.name),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Private copy · %.2f GB".format(file.length() / 1e9),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onLoad, enabled = enabled) { Text("Load") }
                TextButton(onClick = onDelete, enabled = enabled) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Spacer(Modifier.padding(2.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun LoadedModelCard(vm: ChatViewModel) {
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Loaded model", style = MaterialTheme.typography.labelMedium)
                    Text(
                        vm.modelName?.let(::modelTitle).orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    vm.modelInfo?.let { info ->
                        Text(
                            "${"%.1f".format(info.sizeBytes / 1e9)} GB · ${info.fileType}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = vm::unloadModel) { Text("Unload") }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(entry: ModelEntry, fit: String, onDownload: () -> Unit) {
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (label in listOf(entry.quant, "%.2f GB".format(entry.sizeGB), entry.ramNote))
                            BadgeChip(label, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = onDownload) { Text("Download") }
            }
            if (entry.tier == "0.55-Bit (LittleBit)") {
                BadgeChip(
                    text = "Advanced · conversion",
                    color = ExperimentalColor,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (entry.recommended) {
                BadgeChip(
                    text = "Recommended",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )

            }
            FitLabel(fit)
            if (entry.experimental) {
                BadgeChip(
                    text = "Experimental",
                    color = ExperimentalColor,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            entry.ramWarning?.let { warning ->
                Text(
                    warning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}
