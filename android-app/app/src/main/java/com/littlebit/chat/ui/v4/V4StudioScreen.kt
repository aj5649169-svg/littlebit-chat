package com.littlebit.chat.ui.v4

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.studio.Dab
import com.littlebit.chat.studio.ImageBundleModel
import com.littlebit.chat.studio.ImageModelStaging
import com.littlebit.chat.studio.ImageStepHint
import com.littlebit.chat.studio.SdNative
import com.littlebit.chat.studio.Weight
import com.littlebit.chat.studio.align64
import com.littlebit.chat.studio.generateBundle
import com.littlebit.chat.studio.inspectBundleArchive
import com.littlebit.chat.studio.photo
import com.littlebit.chat.studio.saveStudioImage
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.util.catchingCancellation
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Image Studio on the v4 system.
 *
 * The engine contract is untouched: staging/validation, the native render call,
 * measured progress, cancellation, save and share all use the same studio
 * helpers and [ChatViewModel] entry points as the v3 screen. Presentation is a
 * scrolling document: bundle row, engine row, input, result, one rule between
 * sections, no stacked cards. Progress is only ever the measured fraction the
 * engine reports; elapsed time never becomes a percentage.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun V4StudioScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val motion = LocalV4Motion.current
    val palette = LocalV4Palette.current
    val tilt = rememberV4SensorTilt(motion.allowSensorMotion)
    val st = vm.studioState
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Weight?>(null) }
    var staging by remember { mutableStateOf(false) }
    var folderStaging by remember { mutableStateOf(false) }
    var stageProgress by remember { mutableFloatStateOf(0f) }

    fun publish(weight: Weight) {
        st.bundle = weight
        SdNative.setBackend(st.backendChoice)
        error = ""
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            catchingCancellation { withContext(Dispatchers.IO) { inspectBundleArchive(resolver, uri) } }
                .onSuccess { weight ->
                    error = ""
                    val existing = withContext(Dispatchers.IO) { ImageModelStaging.findBundle(context, weight.name) }
                    if (existing != null) publish(weight.copy(file = existing)) else pending = weight
                }
                .onFailure { error = it.message.orEmpty() }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            folderStaging = true
            stageProgress = 0f
            catchingCancellation {
                withContext(Dispatchers.IO) {
                    ImageModelStaging.stageTree(
                        context = context,
                        treeUri = uri,
                        cancelled = { !folderStaging },
                        onProgress = { copied, total ->
                            stageProgress = if (total > 0) copied.toFloat() / total else 0f
                        },
                    )
                }
            }.onSuccess { dir ->
                publish(Weight(uri, dir.name.removeSuffix(".bundle"), ImageBundleModel.totalBytes(dir), dir))
            }.onFailure {
                if (it !is CancellationException) error = it.message.orEmpty()
            }
            folderStaging = false
            stageProgress = 0f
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
        Dialog(onDismissRequest = { if (!staging) pending = null }) {
            V4SheetSurface {
                Text("STAGE THIS MNN BUNDLE?", style = V4Type.titleMd, color = palette.onSurface)
                Spacer(Modifier.height(8.dp))
                Text(
                    "${weight.name} · ${ImageModelStaging.formatBytes(weight.bytes)}",
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                )
                Text(
                    "The ZIP is extracted into app-private storage and validated (text encoder, UNet, VAE decoder, CLIP vocab). " +
                        "Model files are never loaded from /proc/self/fd.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
                if (staging) {
                    Spacer(Modifier.height(8.dp))
                    V4ProgressTrack(stageProgress.coerceIn(0f, 1f), height = 3.dp)
                    Text(
                        "%.0f%% · %s / %s".format(
                            stageProgress * 100f,
                            ImageModelStaging.formatBytes((weight.bytes * stageProgress).toLong()),
                            ImageModelStaging.formatBytes(weight.bytes),
                        ),
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button(
                        if (staging) "CANCEL EXTRACT" else "CANCEL",
                        onClick = { if (staging) staging = false else pending = null },
                        variant = V4ButtonVariant.GHOST,
                        compact = true,
                    )
                    V4Button(
                        if (staging) "EXTRACTING…" else "STAGE",
                        onClick = {
                            staging = true
                            stageProgress = 0f
                            scope.launch {
                                catchingCancellation {
                                    withContext(Dispatchers.IO) {
                                        ImageModelStaging.stageZip(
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
                                }.onSuccess { dir ->
                                    publish(Weight(weight.uri, dir.name.removeSuffix(".bundle"), ImageBundleModel.totalBytes(dir), dir))
                                    pending = null
                                }.onFailure {
                                    if (it !is CancellationException) error = it.message.orEmpty()
                                }
                                staging = false
                                stageProgress = 0f
                            }
                        },
                        variant = V4ButtonVariant.PRIMARY,
                        compact = true,
                        enabled = !staging,
                    )
                }
            }
        }
    }

    val bundle = st.bundle
    val stagedDir = bundle?.file

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Image Studio",
            subtitle = if (vm.studioBusy) "render active" else "MNN diffusion",
            onBack = onBack,
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = !st.painting)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            V4SectionRule("Bundle")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        bundle?.name ?: "Not selected",
                        style = V4Type.titleSm,
                        color = palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (bundle == null) {
                            "Stable Diffusion 1.5 exported for MNN"
                        } else {
                            val names = stagedDir?.let { ImageBundleModel.fileNames(it) }.orEmpty()
                            (if (bundle.staged) "Staged · " else "Needs staging · ") +
                                ImageModelStaging.formatBytes(bundle.bytes) +
                                if (names.isEmpty()) "" else " · ${names.size} files"
                        },
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = if (bundle?.staged == true) palette.primary else palette.onSurfaceVariant,
                    )
                    if (stagedDir != null) {
                        val names = ImageBundleModel.fileNames(stagedDir)
                        Text(
                            if (ImageBundleModel.hasEncoder(names)) {
                                "Photo edits enabled · vae_encoder.mnn present"
                            } else {
                                "Text-to-image only · no vae_encoder.mnn"
                            },
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
                if (bundle?.staged == true) V4Badge("READY", tone = V4Tone.SUCCESS)
            }
            Text(
                "Import an MNN bundle as a ZIP or a SAF folder. Text encoder, UNet, VAE decoder and CLIP vocab are validated before use.",
                style = V4Type.bodySm,
                color = palette.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                V4Button(
                    if (bundle == null) "IMPORT ZIP" else "REPLACE ZIP",
                    { zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                    enabled = !vm.busy && !staging && !folderStaging,
                )
                V4Button(
                    "IMPORT FOLDER",
                    { folderPicker.launch(null) },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                    enabled = !vm.busy && !staging && !folderStaging,
                )
                if (stagedDir != null) {
                    V4Button(
                        "DELETE BUNDLE",
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { ImageModelStaging.deleteRecursively(stagedDir) }
                                st.bundle = bundle?.copy(file = null)
                                error = "Staged bundle deleted."
                            }
                        },
                        variant = V4ButtonVariant.GHOST,
                        compact = true,
                        enabled = !vm.busy && !staging && !folderStaging,
                    )
                }
            }
            if (folderStaging) {
                Spacer(Modifier.height(6.dp))
                V4ProgressTrack(stageProgress.coerceIn(0f, 1f), height = 3.dp)
                Text(
                    "Copying folder… %.0f%%".format(stageProgress * 100f),
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
            }

            V4SectionRule("Engine")
            V4Segmented(
                options = listOf("AUTO", "CPU", "OPENCL GPU"),
                selectedIndex = when (st.backendChoice) {
                    "cpu" -> 1
                    "gpu" -> 2
                    else -> 0
                },
                onSelect = { index ->
                    st.backendChoice = when (index) {
                        1 -> "cpu"
                        2 -> "gpu"
                        else -> "auto"
                    }
                    SdNative.setBackend(st.backendChoice)
                },
            )
            Text(
                "Auto tries the OpenCL backend and retries on CPU if it fails. Weights are staged sequentially so only one module is resident.",
                style = V4Type.bodySm,
                color = palette.onSurfaceVariant,
            )

            V4SectionRule("Input")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                V4Button(
                    if (st.source == null) "CHOOSE PHOTO" else "REPLACE PHOTO",
                    { photoPick.launch(arrayOf("image/*")) },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                    enabled = !vm.busy,
                )
                if (st.source != null) {
                    V4Button(
                        "REMOVE PHOTO",
                        { st.source = null; st.strokes.clear() },
                        variant = V4ButtonVariant.GHOST,
                        compact = true,
                        enabled = !vm.busy,
                    )
                }
            }
            st.source?.let { image ->
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(image.width.toFloat() / image.height)
                        .clip(RoundedCornerShape(2.dp)),
                ) {
                    Image(image.asImageBitmap(), "Input photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(st.brush, vm.busy) {
                            if (vm.busy) return@pointerInput
                            // IMG-02: claim pointer events in the Initial pass so
                            // the page scroll can never steal a vertical stroke.
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                down.consume()
                                st.painting = true
                                st.strokes.add(
                                    listOf(Dab(down.position.x / size.width, down.position.y / size.height, st.brush)),
                                )
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        for (change in event.changes) {
                                            if (!change.pressed) continue
                                            change.consume()
                                            val stroke = st.strokes.lastOrNull() ?: continue
                                            st.strokes[st.strokes.lastIndex] = stroke +
                                                Dab(change.position.x / size.width, change.position.y / size.height, st.brush)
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
                V4SliderRow(
                    label = "Mask brush",
                    value = st.brush,
                    display = "%.3f".format(st.brush),
                    onValueChange = { st.brush = it },
                    valueRange = .005f..0.14f,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Button(
                        "UNDO",
                        { if (st.strokes.isNotEmpty()) st.strokes.removeAt(st.strokes.lastIndex) },
                        variant = V4ButtonVariant.OUTLINE,
                        compact = true,
                        enabled = st.strokes.isNotEmpty(),
                    )
                    V4Button("CLEAR", st.strokes::clear, variant = V4ButtonVariant.GHOST, compact = true, enabled = st.strokes.isNotEmpty())
                }
            }

            V4Field(
                value = st.prompt,
                onValueChange = { st.prompt = it },
                label = "Describe the image or edit",
                placeholder = "A concrete subject, composition and light…",
                minHeight = 72.dp,
            )
            Spacer(Modifier.height(6.dp))
            V4Field(
                value = st.negative,
                onValueChange = { st.negative = it },
                label = "Negative prompt",
                placeholder = "Optional",
                singleLine = true,
            )

            if (st.source == null) {
                Spacer(Modifier.height(8.dp))
                Text("CANVAS", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (shape in listOf(512 to 512, 512 to 768, 768 to 512, 1024 to 1024)) {
                        V4Chip("${shape.first}×${shape.second}", st.shape == shape, { st.shape = shape })
                    }
                }
            }

            V4SectionRule("Generation")
            // A92: Creative and Advanced are two faces of one control. The chip row
            // flips on its vertical axis and Advanced reveals the secondary sampler
            // fields; the values stay the ones the renderer receives.
            var studioAdvanced by remember { mutableStateOf(false) }
            val studioFlip = remember { Animatable(0f) }
            val studioScope = rememberCoroutineScope()
            fun flipStudio(advancedFace: Boolean) {
                if (advancedFace == studioAdvanced) return
                studioAdvanced = advancedFace
                studioScope.launch {
                    if (motion.reduced) return@launch
                    studioFlip.snapTo(1f)
                    studioFlip.animateTo(0f, tween(240, easing = V4Ease.Arch))
                }
            }
            Box(
                Modifier.graphicsLayer {
                    rotationY = 90f * studioFlip.value
                    cameraDistance = 12f * density
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    V4Chip("CREATIVE", !studioAdvanced, { flipStudio(false) })
                    V4Chip("ADVANCED", studioAdvanced, { flipStudio(true) })
                }
            }
            V4Segmented(
                options = listOf("STANDARD SD 1.5", "SD-TURBO / LCM"),
                selectedIndex = if (st.fastPreset) 1 else 0,
                onSelect = { index ->
                    st.fastPreset = index == 1
                    st.steps = if (index == 1) 4 else 15
                },
            )
            Text(
                if (st.fastPreset) "Fast preset · 4 steps · CFG 1.5 · LCM scheduler" else "Standard · ${st.steps} steps · CFG 7.0 · PNDM",
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = palette.onSurfaceVariant,
            )
            V4SliderRow(
                label = "Steps",
                value = st.steps.toFloat(),
                display = st.steps.toString(),
                onValueChange = { st.steps = it.roundToInt() },
                valueRange = 1f..40f,
                steps = 38,
                enabled = !st.fastPreset,
            )
            ImageStepHint.forModel(bundle?.name.orEmpty(), st.steps)?.let { hint ->
                Text(hint, style = V4Type.bodySm, color = palette.onSurfaceVariant)
            }
            if (studioAdvanced) {
                V4SliderRow(
                    label = "Denoise",
                    value = st.strength,
                    display = "%.2f".format(st.strength),
                    onValueChange = { st.strength = it },
                    valueRange = 0f..1f,
                )
                V4Field(
                    value = st.seed,
                    onValueChange = { st.seed = it },
                    label = "Seed",
                    placeholder = "−1 for random",
                    mono = true,
                    singleLine = true,
                )
            }
            vm.studioNote?.let { note ->
                Text(note, style = V4Type.bodySm, color = palette.primary, modifier = Modifier.padding(top = 4.dp))
            }

            if (vm.studioBusy) {
                StudioProgress(vm, st.shape)
            } else {
                val names = stagedDir?.let { ImageBundleModel.fileNames(it) }.orEmpty()
                val hasEncoder = ImageBundleModel.hasEncoder(names)
                val needsInpaint = st.hasPhoto && hasEncoder && !st.hasMask
                val ready = stagedDir != null && (!st.hasPhoto || (hasEncoder && st.hasMask))
                if (needsInpaint) {
                    V4ErrorModule(
                        title = "Mask required",
                        message = "Photo edits need a painted mask and a bundle that includes vae_encoder.mnn.",
                        actions = {},
                    )
                }
                Spacer(Modifier.height(8.dp))
                V4Button(
                    if (vm.isLoaded) "UNLOAD CHAT MODEL & GENERATE" else "GENERATE",
                    onClick = {
                        val dir = stagedDir ?: return@V4Button
                        // Snapshot every parameter before the render is dispatched:
                        // the lambda runs later, and a read of `st` inside it would
                        // observe whatever the sliders say by then, not what the
                        // button promised when it was tapped.
                        val prompt = st.prompt
                        val negative = st.negative
                        val width = st.shape.first
                        val height = st.shape.second
                        val steps = st.steps
                        val strength = st.strength
                        val seed = st.seed.toLongOrNull() ?: -1L
                        val fast = st.fastPreset
                        val source = st.source
                        val strokes = st.strokes.toList()
                        vm.renderImage(null) {
                            generateBundle(
                                dir,
                                source,
                                strokes,
                                prompt,
                                negative,
                                width,
                                height,
                                steps,
                                strength,
                                seed,
                                fast,
                            )
                        }
                    },
                    variant = V4ButtonVariant.PRIMARY,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !vm.busy && ready && st.prompt.isNotBlank() && st.seed.toLongOrNull() != null,
                )
            }

            val combinedError = vm.studioError ?: error.takeIf { it.isNotEmpty() }
            combinedError?.let { message ->
                Spacer(Modifier.height(10.dp))
                V4ErrorModule(
                    title = "Image engine",
                    message = message,
                    actions = {
                        V4Button(
                            "DISMISS",
                            {
                                error = ""
                                // The engine error is view-model state; clearing only
                                // the local copy leaves the module on screen forever.
                                vm.clearStudioError()
                            },
                            variant = V4ButtonVariant.GHOST,
                            compact = true,
                        )
                    },
                )
            }

            vm.studioResult?.let { image ->
                Spacer(Modifier.height(12.dp))
                V4SectionRule("Result")
                // Start at 0 and animate to 1 for each new image. An
                // animateFloatAsState whose first target is 1f never reveals at all.
                val reveal = remember(image) { Animatable(if (motion.reduced) 1f else 0f) }
                LaunchedEffect(image) {
                    if (motion.reduced) {
                        reveal.snapTo(1f)
                    } else {
                        reveal.snapTo(0f)
                        reveal.animateTo(1f, tween(motion.duration(900)))
                    }
                }
                Image(
                    image.asImageBitmap(),
                    "Generated image",
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(image.width.toFloat() / image.height)
                        .graphicsLayer {
                            clip = true
                            scaleX = reveal.value.coerceIn(0.001f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            // A104: bounded tilt parallax on the finished artwork.
                            translationX = tilt.value.x * 3.5.dp.toPx()
                            translationY = tilt.value.y * 3.5.dp.toPx()
                        },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Button(
                        "SAVE",
                        onClick = {
                            if (Build.VERSION.SDK_INT < 29) {
                                saveAs.launch("LittleBit.png")
                            } else {
                                scope.launch {
                                    catchingCancellation { withContext(Dispatchers.IO) { saveStudioImage(resolver, image) } }
                                        .onSuccess { error = "Saved to Photos" }
                                        .onFailure { error = it.message.orEmpty() }
                                }
                            }
                        },
                        variant = V4ButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1f),
                    )
                    V4Button(
                        "SHARE",
                        onClick = {
                            scope.launch {
                                catchingCancellation {
                                    var stagedFile: File? = null
                                    var shared = false
                                    try {
                                        val uri = withContext(Dispatchers.IO) {
                                            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                            pruneStagedExports(dir, keep = 4)
                                            val file = stageExport(dir, "littlebit-image", "png") { staged ->
                                                staged.outputStream().use {
                                                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                                                }
                                            }
                                            stagedFile = file
                                            androidx.core.content.FileProvider.getUriForFile(
                                                context, context.packageName + ".exports", file,
                                            )
                                        }
                                        context.startActivity(
                                            Intent.createChooser(
                                                Intent(Intent.ACTION_SEND).setType("image/png")
                                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                                "Share image",
                                            ),
                                        )
                                        shared = true
                                    } finally {
                                        if (!shared) withContext(NonCancellable + Dispatchers.IO) { stagedFile?.delete() }
                                    }
                                }.onFailure { error = it.message.orEmpty() }
                            }
                        },
                        variant = V4ButtonVariant.OUTLINE,
                        modifier = Modifier.weight(1f),
                        icon = LbIcons.Save,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * A93/A100: the progress surface uses the real fraction reported by the native
 * tracker. Elapsed time, stall time, fallback attempt and resolved backend are
 * telemetry, never a substitute for progress. Cancelling stays visible until
 * the native call actually returns.
 */
@Composable
private fun StudioProgress(vm: ChatViewModel, shape: Pair<Int, Int>) {
    val palette = LocalV4Palette.current
    val st = vm.studioState
    val ratio = (shape.first.toFloat() / shape.second.coerceAtLeast(1)).coerceIn(0.6f, 1.6f)
    Spacer(Modifier.height(10.dp))
    V4Slab(frame = V4Frame.FLAT, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .background(palette.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CantileverSliceBadge(size = 40.dp, tint = palette.onSurfaceVariant, boltColor = palette.primary)
                Spacer(Modifier.height(10.dp))
                Text(
                    if (st.cancelling) "STOPPING…" else st.progress.ifBlank { "PREPARING…" },
                    style = V4Type.control.copy(fontSize = 11.sp),
                    color = palette.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        V4ProgressTrack(st.progressFraction.coerceIn(0f, 1f), height = 4.dp)
        Text(
            buildString {
                append(st.elapsedSeconds).append("s elapsed")
                if (st.stalledSeconds >= 10) append(" · no progress ").append(st.stalledSeconds).append('s')
                if (st.attempt > 0) append(" · CPU fallback ").append(st.attempt + 1)
                if (st.backend.isNotBlank()) append(" · ").append(st.backend)
                if (st.profile.isNotBlank()) append(" · ").append(st.profile)
            },
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        V4Button(
            if (st.cancelling) "STOPPING…" else "CANCEL RENDER",
            vm::cancelImage,
            variant = V4ButtonVariant.ERROR,
            modifier = Modifier.fillMaxWidth(),
            compact = true,
            enabled = !st.cancelling,
        )
    }
}
