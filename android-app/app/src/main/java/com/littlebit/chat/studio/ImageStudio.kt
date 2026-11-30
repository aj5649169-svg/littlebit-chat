package com.littlebit.chat.studio

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.ui.BadgeChip
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.LittleBitEmblem
import com.littlebit.chat.ui.LittleBitSlider
import com.littlebit.chat.ui.TonalPillButton
import com.littlebit.chat.ui.theme.CrispShapes
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.ObsidianAmber
import java.io.File
import com.littlebit.chat.util.catchingCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImageStudio(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Weight?>(null) }
    var pendingSlot by remember { mutableIntStateOf(0) }
    var staging by remember { mutableStateOf(false) }
    var stageProgress by remember { mutableFloatStateOf(0f) }
    var taesdError by remember { mutableStateOf("") }

    // Persisted studio state lives on the ViewModel so navigating back never
    // wipes the prompt or kills an active run.
    val st = vm.studioState
    var qwen by remember { mutableStateOf(st.qwen) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val index = st.slot
            catchingCancellation { withContext(Dispatchers.IO) { inspectWeight(resolver, uri) } }
                .onSuccess { weight ->
                    error = ""
                    val existing = withContext(Dispatchers.IO) {
                        ImageModelStaging.findStaged(ImageModelStaging.directory(context), weight.name, weight.bytes)
                    }
                    if (existing != null) {
                        st.slots[index] = weight.copy(file = existing)
                        if (index == 0 && weight.name.contains("turbo", true) && !qwen) {
                            st.fastPreset = true
                            st.steps = 4
                        }
                    } else {
                        pendingSlot = index
                        pending = weight
                    }
                }
                .onFailure { error = it.message.orEmpty() }
        }
    }
    val photoPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            catchingCancellation { withContext(Dispatchers.IO) { photo(resolver, uri) } }
                .onSuccess {
                    st.source = it
                    st.strokes.clear()
                    val scale = 512.0 / maxOf(it.width, it.height)
                    st.shape = align64((it.width * scale).toInt()) to align64((it.height * scale).toInt())
                }
                .onFailure { error = it.message.orEmpty() }
        }
    }
    val taesdPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            catchingCancellation {
                withContext(Dispatchers.IO) {
                    val name = resolver.query(
                        uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null, null,
                    )?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
                    val bytes = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
                    // Validate the SafeTensors header, not the filename: a browser
                    // download lands as `diffusion_pytorch_model (1).safetensors`.
                    // Probe even when the provider cannot report a size: readHeader
                    // tolerates fileSize <= 0 and keeps its own allocation cap.
                    val header = runCatching {
                        resolver.openInputStream(uri)?.use { TaesdModel.readHeader(it, bytes) }
                    }.getOrNull()
                    TaesdModel.validate(name, bytes, header, headerRead = true)
                        ?.let { throw IllegalArgumentException(it) }
                    ImageModelStaging.stage(context, uri, TaesdModel.FILE_NAME, bytes)
                }
            }.onSuccess { file ->
                st.taesd = file
                vm.settings.taesdEnabled = true
                taesdError = ""
            }.onFailure { taesdError = it.message.orEmpty() }
        }
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val image = vm.studioResult
        if (uri != null && image != null) scope.launch {
            catchingCancellation {
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri)).use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                }
            }.onFailure { error = it.message.orEmpty() }
        }
    }

    pending?.let { weight ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onDismissRequest = { if (!staging) pending = null },
            title = { Text("Stage this model?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${weight.name} · ${ImageModelStaging.formatBytes(weight.bytes)}")
                    Text(
                        "stable-diffusion.cpp needs a real app-private path. The file is copied once into Image Studio storage and reused while the name and size still match.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (staging) {
                        LinearProgressIndicator(
                            progress = { stageProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "${ImageModelStaging.formatBytes((weight.bytes * stageProgress).toLong())} / ${ImageModelStaging.formatBytes(weight.bytes)}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            },
            confirmButton = {
                TonalPillButton(
                    text = if (staging) "Copying…" else "Stage ${ImageModelStaging.formatBytes(weight.bytes)}",
                    primary = true,
                    enabled = !staging,
                    onClick = {
                        staging = true
                        stageProgress = 0f
                        scope.launch {
                            catchingCancellation {
                                withContext(Dispatchers.IO) {
                                    ImageModelStaging.stage(
                                        context = context,
                                        uri = weight.uri,
                                        displayName = weight.name,
                                        bytes = weight.bytes,
                                        cancelled = { !staging },
                                        onProgress = { copied, total ->
                                            stageProgress = if (total > 0) copied.toFloat() / total else 0f
                                        },
                                    )
                                }
                            }.onSuccess { file ->
                                st.slots[pendingSlot] = weight.copy(file = file)
                                if (pendingSlot == 0 && weight.name.contains("turbo", true) && !qwen) {
                                    st.fastPreset = true
                                    st.steps = 4
                                }
                                pending = null
                                error = ""
                            }.onFailure {
                                if (it !is CancellationException) error = it.message.orEmpty()
                            }
                            staging = false
                            stageProgress = 0f
                        }
                    },
                )
            },
            dismissButton = {
                TonalPillButton(
                    text = if (staging) "Cancel copy" else "Cancel",
                    onClick = { if (staging) staging = false else pending = null },
                )
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Image Studio", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                // IMG-02: while a brush stroke is in progress the page must not
                // scroll underneath the finger; it resumes on pointer up.
                .verticalScroll(rememberScrollState(), enabled = !st.painting)
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SegmentedSelector(
                options = listOf(false to "SD 1.5 / Turbo", true to "Qwen Image"),
                selected = qwen,
                enabled = !vm.busy,
                onSelect = { mode ->
                    // IMG-01: keep each pipeline's staged slots instead of
                    // discarding gigabytes on an accidental toggle.
                    st.usePipeline(mode)
                    qwen = mode
                    st.fastPreset = false
                    st.steps = if (mode) 8 else 15
                },
            )

            for (i in 0 until if (qwen) 4 else 1) {
                val label = listOf("Image model", "Text encoder", "VAE", "Vision projector (photo edits)")[i]
                val weight = st.slots[i]
                Card(
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = CrispShapes.card,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (weight?.staged == true) {
                                        BadgeChip("Ready", ObsidianAmber.success)
                                    }
                                }
                                Text(
                                    weight?.name ?: "Not selected",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (weight != null) {
                                    Text(
                                        (if (weight.staged) "Staged · " else "Needs staging · ") +
                                            ImageModelStaging.formatBytes(weight.bytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (weight.staged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TonalPillButton(
                                text = if (weight == null) "Select" else "Replace",
                                enabled = !vm.busy && !staging,
                                onClick = {
                                    st.slot = i
                                    picker.launch(arrayOf("*/*"))
                                },
                            )
                        }
                        if (weight != null && weight.file != null) {
                            TonalPillButton(
                                text = "Delete staged copy",
                                icon = Icons.Default.Delete,
                                destructive = true,
                                enabled = !vm.busy,
                                onClick = {
                                    ImageModelStaging.delete(requireNotNull(weight.file))
                                    st.slots[i] = weight.copy(file = null)
                                    error = "Staged copy deleted."
                                },
                            )
                        }
                    }
                }
            }

            Card(
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = CrispShapes.card,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Fast VAE (TAESD)", style = MaterialTheme.typography.titleSmall)
                                BadgeChip(
                                    text = if (st.taesd != null) "Ready" else "Optional",
                                    color = if (st.taesd != null) ObsidianAmber.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                st.taesd?.let { "${ImageModelStaging.formatBytes(it.length())} · 1–3 s decode" }
                                    ?: "Not staged · ${TaesdModel.DISPLAY_SIZE}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = vm.settings.taesdEnabled,
                            onCheckedChange = { vm.settings.taesdEnabled = it; taesdError = "" },
                        )
                    }
                    Text(
                        "Full madebyollin/taesd encoder+decoder (~9.8 MB) accelerates VAE decoding. Photo edits fall back to tiled full VAE when decoder-only is staged.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (vm.settings.taesdEnabled && st.taesd == null) {
                        Text(
                            "No ${TaesdModel.FILE_NAME} staged — falling back to tiled full VAE.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TonalPillButton(
                            text = if (st.taesd == null) "Select TAESD" else "Replace TAESD",
                            enabled = !vm.busy,
                            onClick = { taesdPick.launch(arrayOf("*/*")) },
                        )
                        TonalPillButton(
                            text = "Download TAESD",
                            icon = Icons.Default.Download,
                            enabled = !vm.busy,
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TaesdModel.URL)))
                                }.onFailure {
                                    taesdError = "No browser app available. Download TAESD elsewhere and select it here."
                                }
                            },
                        )
                        if (st.taesd != null) {
                            TonalPillButton(
                                text = "Delete",
                                destructive = true,
                                enabled = !vm.busy,
                                onClick = {
                                    ImageModelStaging.delete(requireNotNull(st.taesd))
                                    st.taesd = null
                                    vm.settings.taesdEnabled = false
                                },
                            )
                        }
                    }
                    if (taesdError.isNotEmpty()) {
                        Text(taesdError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TonalPillButton(
                    text = if (st.source == null) "Choose photo" else "Replace photo",
                    enabled = !vm.busy,
                    onClick = { photoPick.launch(arrayOf("image/*")) },
                )
                if (st.source != null) {
                    TonalPillButton(
                        text = "Remove photo",
                        destructive = true,
                        enabled = !vm.busy,
                        onClick = { st.source = null; st.strokes.clear() },
                    )
                }
            }

            st.source?.let { image ->
                Card(
                    shape = CrispShapes.card,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(image.width.toFloat() / image.height)
                                .clip(RoundedCornerShape(14.dp)),
                        ) {
                            Image(image.asImageBitmap(), "Input photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            if (!qwen) {
                                // Pure Canvas mask painting — zero animation overlays for zero drag lag.
                                Canvas(
                                    Modifier.fillMaxSize().pointerInput(st.brush, vm.busy) {
                                        if (vm.busy) return@pointerInput
                                        // IMG-02: claim every pointer event in the
                                        // Initial pass, so the parent verticalScroll
                                        // can never steal a vertical stroke.
                                        awaitEachGesture {
                                            val down = awaitFirstDown(
                                                requireUnconsumed = false,
                                                pass = PointerEventPass.Initial,
                                            )
                                            down.consume()
                                            st.painting = true
                                            st.strokes.add(
                                                listOf(
                                                    Dab(
                                                        down.position.x / size.width,
                                                        down.position.y / size.height,
                                                        st.brush,
                                                    ),
                                                ),
                                            )
                                            try {
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                                    for (change in event.changes) {
                                                        if (!change.pressed) continue
                                                        change.consume()
                                                        val stroke = st.strokes.lastOrNull() ?: continue
                                                        st.strokes[st.strokes.lastIndex] = stroke +
                                                            Dab(
                                                                change.position.x / size.width,
                                                                change.position.y / size.height,
                                                                st.brush,
                                                            )
                                                    }
                                                    if (event.changes.none { it.pressed }) break
                                                }
                                            } finally {
                                                st.painting = false
                                            }
                                        }
                                    },
                                ) {
                                    for (stroke in st.strokes) {
                                        for ((i, p) in stroke.withIndex()) {
                                            val center = Offset(p.x * size.width, p.y * size.height)
                                            val red = Color.Red.copy(alpha = .5f)
                                            drawCircle(red, p.radius * size.width, center)
                                            if (i > 0) {
                                                drawLine(
                                                    red,
                                                    Offset(stroke[i - 1].x * size.width, stroke[i - 1].y * size.height),
                                                    center,
                                                    2 * p.radius * size.width,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (!qwen) {
                            Text("Brush size", style = MaterialTheme.typography.labelLarge)
                            LittleBitSlider(
                                value = st.brush,
                                onValueChange = { st.brush = it },
                                valueRange = .005f..0.14f,
                                display = "%.3f".format(st.brush),
                                contentDescription = "Brush size",
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TonalPillButton(
                                    text = "Undo",
                                    enabled = st.strokes.isNotEmpty(),
                                    onClick = { if (st.strokes.isNotEmpty()) st.strokes.removeAt(st.strokes.lastIndex) },
                                    modifier = Modifier.weight(1f),
                                )
                                TonalPillButton(
                                    text = "Clear",
                                    enabled = st.strokes.isNotEmpty(),
                                    onClick = st.strokes::clear,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = st.prompt,
                onValueChange = { st.prompt = it },
                label = { Text("Describe the image or edit") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            OutlinedTextField(
                value = st.negative,
                onValueChange = { st.negative = it },
                label = { Text("Negative prompt (optional)") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (st.source == null) {
                // UI-01: a scrolling row cut 1024×1024 to "102" on a 390 dp
                // screen. FlowRow wraps instead of clipping.
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (s in listOf(512 to 512, 512 to 768, 768 to 512, 1024 to 1024)) {
                        FilterChip(
                            selected = st.shape == s,
                            onClick = { st.shape = s },
                            label = { Text("${s.first}×${s.second}", maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }
            if (!qwen) {
                SegmentedSelector(
                    options = listOf(false to "Standard SD 1.5 · 15", true to "SD-Turbo / LCM · 4"),
                    selected = st.fastPreset,
                    enabled = !vm.busy,
                    onSelect = { turbo ->
                        st.fastPreset = turbo
                        st.steps = if (turbo) 4 else 15
                    },
                )
                Text(
                    if (st.fastPreset) "Fast preset · 4 steps · CFG 1.5" else "Standard preset · ${st.steps} steps · CFG 7.0",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("Steps · ${st.steps}", style = MaterialTheme.typography.titleSmall)
            LittleBitSlider(
                value = st.steps.toFloat(),
                onValueChange = { st.steps = it.roundToInt() },
                valueRange = 1f..40f,
                steps = 38,
                enabled = !st.fastPreset,
                display = st.steps.toString(),
                contentDescription = "Steps",
            )
            ImageStepHint.forModel(st.slots.getOrNull(0)?.name.orEmpty(), st.steps)?.let { hint ->
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Denoise · %.2f".format(st.strength), style = MaterialTheme.typography.titleSmall)
            LittleBitSlider(
                value = st.strength,
                onValueChange = { st.strength = it },
                valueRange = 0f..1f,
                display = "%.2f".format(st.strength),
                contentDescription = "Denoise strength",
            )
            OutlinedTextField(
                value = st.seed,
                onValueChange = { st.seed = it },
                label = { Text("Seed (−1 for random)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            vm.studioNote?.let { note ->
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            if (vm.studioBusy) {
                StudioProgressPreview(
                    shape = st.shape,
                    progressLabel = st.progress.ifBlank { "Preparing…" },
                    fraction = st.progressFraction,
                    cancelling = st.cancelling,
                    elapsedSeconds = st.elapsedSeconds,
                    stalledSeconds = st.stalledSeconds,
                    attempt = st.attempt,
                    backend = st.backend,
                    profile = st.profile,
                    onCancel = vm::cancelImage,
                )
            } else {
                val baseName = st.slots.getOrNull(0)?.name.orEmpty()
                val needsInpaint = ImageModelGuard.requiresPhotoAndMask(baseName, qwen) && (!st.hasPhoto || !st.hasMask)
                val ready = st.slots.getOrNull(0)?.file != null &&
                    ImageModelGuard.canGenerate(baseName, qwen, st.hasPhoto, st.hasMask) &&
                    (!qwen || (st.slots.getOrNull(1)?.file != null && st.slots.getOrNull(2)?.file != null && (st.source == null || st.slots.getOrNull(3)?.file != null)))
                if (needsInpaint) {
                    Card(
                        shape = CrispShapes.studio,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Text(
                            ImageModelGuard.INPAINTING_MESSAGE,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                TonalPillButton(
                    text = if (vm.isLoaded) "Unload chat model & generate" else "Generate",
                    primary = true,
                    enabled = !vm.busy && ready && st.prompt.isNotBlank() && st.seed.toLongOrNull() != null,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val paths = List(4) { st.slots.getOrNull(it)?.file?.absolutePath }
                        val input = st.source
                        val mask = st.strokes.toList()
                        val p = st.prompt
                        val n = st.negative
                        val (w, h) = st.shape
                        val count = st.steps
                        val denoise = st.strength
                        val number = st.seed.toLongOrNull() ?: -1L
                        val taesdDecision = TaesdGuard.evaluate(
                            sizeBytes = st.taesd?.length(),
                            hasInitImage = st.source != null,
                            enabled = vm.settings.taesdEnabled,
                        )
                        val taesdPath = st.taesd?.absolutePath?.takeIf {
                            vm.settings.taesdEnabled && taesdDecision.useTaesd
                        }
                        val turbo = !qwen && st.fastPreset
                        vm.renderImage(taesdDecision.notice) {
                            generate(
                                paths, input, mask, p, n, w, h, count, denoise, number,
                                turbo = turbo,
                                taesdPath = taesdPath,
                            )
                        }
                    },
                )
            }

            val combinedError = vm.studioError ?: error.takeIf { it.isNotEmpty() }
            combinedError?.let { msg ->
                Card(
                    shape = CrispShapes.studio,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                    )
                }
            }

            vm.studioResult?.let { image ->
                Card(
                    shape = CrispShapes.card,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            image.asImageBitmap(),
                            "Generated image",
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(image.width.toFloat() / image.height)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TonalPillButton(
                                text = "Save",
                                primary = true,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (android.os.Build.VERSION.SDK_INT < 29) {
                                        saveAs.launch("LittleBit.png")
                                    } else {
                                        scope.launch {
                                            catchingCancellation {
                                                withContext(Dispatchers.IO) {
                                                    val values = ContentValues().apply {
                                                        put("display_name", "LittleBit-${System.currentTimeMillis()}.png")
                                                        put("mime_type", "image/png")
                                                        put("is_pending", 1)
                                                    }
                                                    val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                                                    try {
                                                        requireNotNull(resolver.openOutputStream(uri)).use {
                                                            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                                                        }
                                                        resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
                                                    } catch (e: Exception) {
                                                        resolver.delete(uri, null, null)
                                                        throw e
                                                    }
                                                }
                                            }.onSuccess { error = "Saved to Photos" }.onFailure { error = it.message.orEmpty() }
                                        }
                                    }
                                },
                            )
                            TonalPillButton(
                                text = "Share",
                                icon = Icons.Default.Share,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        catchingCancellation {
                                            val uri = withContext(Dispatchers.IO) {
                                                val file = File(context.cacheDir, "exports/LittleBit.png")
                                                file.parentFile?.mkdirs()
                                                file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                                                androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".exports", file)
                                            }
                                            context.startActivity(
                                                Intent.createChooser(
                                                    Intent(Intent.ACTION_SEND).setType("image/png")
                                                        .putExtra(Intent.EXTRA_STREAM, uri)
                                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                                    "Share image",
                                                ),
                                            )
                                        }.onFailure { error = it.message.orEmpty() }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun <T> SegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { (value, label) ->
                val active = value == selected
                Surface(
                    selected = active,
                    onClick = { if (enabled) onSelect(value) },
                    enabled = enabled,
                    shape = RoundedCornerShape(20.dp),
                    color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioProgressPreview(
    shape: Pair<Int, Int>,
    progressLabel: String,
    fraction: Float,
    cancelling: Boolean,
    elapsedSeconds: Int,
    stalledSeconds: Int,
    attempt: Int,
    backend: String,
    profile: String,
    onCancel: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val ratio = (shape.first.toFloat() / shape.second.coerceAtLeast(1)).coerceIn(0.6f, 1.6f)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0.03f, 1f),
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 280),
        label = "studio-capsule",
    )
    val shimmerAlpha = if (!reduceMotion) {
        val transition = rememberInfiniteTransition(label = "studio-frost")
        val value by transition.animateFloat(
            initialValue = 0.08f,
            targetValue = 0.22f,
            animationSpec = infiniteRepeatable(
                animation = tween(1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "shimmer",
        )
        value
    } else {
        0.12f
    }

    Card(
        shape = CrispShapes.card,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .clip(CrispShapes.studio)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceVariant,
                                MaterialTheme.colorScheme.primary.copy(alpha = shimmerAlpha),
                                MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LittleBitEmblem(size = 56.dp, breathing = !reduceMotion)
                    Text(
                        text = if (cancelling) "Stopping…" else progressLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // IMG-00-B: elapsed time and time since genuine progress,
                    // plus a separate label for the CPU fallback attempt.
                    Text(
                        text = buildString {
                            append(elapsedSeconds).append("s elapsed")
                            if (stalledSeconds >= 10) append(" · no progress ").append(stalledSeconds).append('s')
                            if (attempt > 0) append(" · CPU fallback attempt ").append(attempt + 1)
                            // Actual resolved backend and RAM-validated profile,
                            // not the requested one.
                            if (backend.isNotBlank()) append(" · ").append(backend)
                            if (profile.isNotBlank()) append(" · ").append(profile)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Smooth animated capsule progress bar.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            TonalPillButton(
                text = if (cancelling) "Stopping…" else "Cancel",
                destructive = true,
                enabled = !cancelling,
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
