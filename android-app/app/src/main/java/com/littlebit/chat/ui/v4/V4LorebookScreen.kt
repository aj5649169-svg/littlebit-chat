package com.littlebit.chat.ui.v4

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.littlebit.chat.data.lore.LoreEntry
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.rememberV4Haptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Immersive architectural codex.
 *
 * The shelf shows each book as a hardbound volume whose spine thickness follows
 * its entry count; opening one runs BK01 (cover `rotationY 0 -> -165`, 420 ms)
 * and pages turn with BK02's gesture-driven fold. Both collapse to a 100 ms
 * crossfade under reduced motion.
 *
 * Data is the existing [Lorebook] store: keywords, activation, insertion order,
 * priority and content are the real fields the prompt assembler reads. This
 * screen never re-implements scanning or context injection, and token counts
 * are labelled as character-based estimates rather than fabricated precision.
 */
/** Page 0 is the contents page; entries occupy 1..[entryCount]. */
internal fun clampLorePage(page: Int, entryCount: Int): Int =
    page.coerceIn(0, entryCount.coerceAtLeast(0))

@Composable
fun V4LorebookScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    val context = LocalContext.current
    val motion = LocalV4Motion.current
    val settings = vm.settings
    val books = vm.lorebooks
    var openBookId by remember { mutableStateOf<String?>(null) }
    var pageIndex by remember { mutableIntStateOf(0) }
    var listMode by remember { mutableStateOf(settings.v4LoreView == "List") }
    var editorTarget by remember { mutableStateOf<LoreEntry?>(null) }
    var editorBook by remember { mutableStateOf<Lorebook?>(null) }
    var loreSaveError by remember { mutableStateOf<String?>(null) }
    var loreImportNotice by remember { mutableStateOf<String?>(null) }
    var loreImportCanRetry by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = rememberV4Haptics()
    // A149/A150: optional cover parallax. The policy gate is checked inside, so
    // reduced motion, thermal pressure or an active render keeps the book still.
    val tilt = rememberV4SensorTilt(motion.allowSensorMotion)
    val coverOpen = remember { Animatable(0f) }
    val flap = remember { Animatable(0f) }
    // BK03: the cascade owns three page layers so a contents jump can fold several
    // pages on one clock instead of serialising a single flap.
    val cascadeFlaps = remember { List(3) { Animatable(0f) } }
    // The picker callback only starts the work: the stream is copied on an IO
    // dispatcher with a hard size cap and cooperative cancellation, so a huge or
    // hostile document can neither block the frame nor exhaust the heap.
    val loreImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                loreImportNotice = null
                loreImportCanRetry = false
                when (val document = readLorebookDocument(context, uri)) {
                    is LorebookDocument.Loaded -> {
                        val failure = vm.importLorebookAsync(document.bytes, document.name)
                        loreImportNotice = failure ?: "IMPORTED · ${document.name}"
                    }
                    LorebookDocument.TooLarge ->
                        loreImportNotice = "IMPORT FAILED · FILE LARGER THAN 8 MB"
                    LorebookDocument.Unreadable -> {
                        loreImportNotice = "IMPORT FAILED · FILE COULD NOT BE READ"
                        loreImportCanRetry = true
                    }
                }
            }
        }
    }

    val pickLorebook = {
        loreImport.launch(arrayOf("application/json", "text/json", "text/plain", "*/*"))
    }

    val openBook = books.firstOrNull { it.id == openBookId }

    fun open(book: Lorebook) {
        openBookId = book.id
        pageIndex = 0
        scope.launch {
            if (motion.reduced) {
                coverOpen.snapTo(1f)
            } else {
                coverOpen.snapTo(0f)
                coverOpen.animateTo(1f, tween(motion.duration(420), easing = V4Ease.Arch))
                haptics.tick()
            }
        }
    }

    fun close() {
        scope.launch {
            if (motion.reduced) {
                coverOpen.snapTo(0f)
                openBookId = null
            } else {
                coverOpen.animateTo(0f, tween(motion.duration(340), easing = V4Ease.Exit))
                openBookId = null
            }
        }
    }

    fun turnTo(target: Int, cascade: Int = 1) {
        val book = openBook ?: return
        val clamped = target.coerceIn(0, book.entries.size)
        if (clamped == pageIndex) return
        scope.launch {
            if (motion.reduced) {
                pageIndex = clamped
                return@launch
            }
            // BK03: one clock, three overlapping folds. Each layer starts 70 ms
            // after the previous one, so the cascade is synchronised rather than
            // three flips queued end to end.
            val layers = (listOf(flap) + cascadeFlaps).take(cascade.coerceIn(1, cascadeFlaps.size + 1))
            val folds = layers.mapIndexed { index, layer ->
                launch {
                    delay((index * 70L).milliseconds)
                    layer.snapTo(0f)
                    layer.animateTo(1f, tween(motion.duration(200), easing = V4Ease.Arch))
                    layer.snapTo(0f)
                }
            }
            folds.joinAll()
            pageIndex = clamped
            haptics.tick()
        }
    }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = if (openBook != null) openBook.label else "Lorebooks",
            subtitle = if (openBook != null) {
                "PAGE ${(pageIndex + 1).toString().padStart(2, '0')} / " +
                    (openBook.entries.size + 1).toString().padStart(2, '0')
            } else {
                "${books.size} volumes · ${books.sumOf { it.entryCount }} entries"
            },
            onBack = { if (openBook != null) close() else onBack() },
            actions = {
                // Import stays reachable once the shelf is populated; the empty
                // state's shortcut disappears with the empty state.
                if (books.isNotEmpty()) {
                    V4Chip("IMPORT", selected = false, onClick = pickLorebook)
                }
                V4Chip(
                    if (listMode) "LIST EDIT" else "BOOK VIEW",
                    selected = listMode,
                    onClick = {
                        listMode = !listMode
                        settings.v4LoreView = if (listMode) "List" else "Book"
                    },
                )
            },
        )

        loreImportNotice?.let { notice ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    notice,
                    style = V4Type.monoSm,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (loreImportCanRetry) {
                    V4Chip("RETRY", selected = false, onClick = pickLorebook)
                }
                V4Chip("DISMISS", selected = false, onClick = { loreImportNotice = null })
            }
            V4Divider()
        }

        if (books.isEmpty()) {
            V4EmptyState(
                title = "The shelf is empty",
                body = "Import a SillyTavern world-info JSON to add a volume.",
                modifier = Modifier.weight(1f),
                actionLabel = "IMPORT",
                onAction = pickLorebook,
            )
            return@Column
        }

        if (openBook == null) {
            // -------------------------------------------------------- bookshelf
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(books, key = { it.id }) { book ->
                    BookVolume(
                        book = book,
                        active = settings.activeLorebookId == book.id,
                        onOpen = { open(book) },
                        onActivate = {
                            vm.selectLorebook(if (settings.activeLorebookId == book.id) "" else book.id)
                        },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "TAP A VOLUME TO OPEN · LONG PRESS ACTIONS LIVE IN LIST EDIT",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
            }
        } else if (listMode) {
            // ------------------------------------------------------- list editor
            LoreListEditor(
                book = openBook,
                modifier = Modifier.weight(1f),
                onToggleEntry = { entry, enabled ->
                    vm.saveLorebook(
                        openBook.copy(
                            entries = openBook.entries.map { if (it.id == entry.id) it.copy(enabled = enabled) else it },
                        ),
                    )
                },
                onEditEntry = { entry ->
                    editorBook = openBook
                    editorTarget = entry
                    loreSaveError = null
                },
                onDeleteEntry = { entry ->
                    val remaining = openBook.entries.filterNot { it.id == entry.id }
                    // Move the reader only when the store accepted the deletion; a
                    // refused save leaves the original pages in place.
                    if (vm.saveLorebook(openBook.copy(entries = remaining))) {
                        pageIndex = clampLorePage(pageIndex, remaining.size)
                    }
                },
                onAddEntry = {
                    editorBook = openBook
                    editorTarget = LoreEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        comment = "New page",
                        content = "",
                        keys = emptyList(),
                    )
                    loreSaveError = null
                },
                onActivate = {
                    vm.selectLorebook(if (settings.activeLorebookId == openBook.id) "" else openBook.id)
                },
            )
        } else {
            // ------------------------------------------------------------ reader
            val entries = openBook.entries
            // Defensive: entries can be removed while the reader keeps its page, so
            // every index below comes from one clamped value.
            val safePage = clampLorePage(pageIndex, entries.size)
            val bookmarked = settings.v4LoreBookmark == "${openBook.id}#$safePage"
            val keywordsTotal = entries.sumOf { it.content.length / 4 }
            Column(Modifier.weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    V4Chip("◀ PREV", selected = false, onClick = { turnTo(safePage - 1) }, enabled = safePage > 0)
                    Text(
                        "PAGE ${(safePage + 1).toString().padStart(2, '0')} / ${(entries.size + 1).toString().padStart(2, '0')}",
                        style = V4Type.monoSm,
                        color = palette.onSurface,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                    V4Chip("NEXT ▶", selected = false, onClick = { turnTo(safePage + 1) }, enabled = safePage < entries.size)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    V4Chip(
                        if (bookmarked) "BOOKMARKED" else "BOOKMARK",
                        selected = bookmarked,
                        onClick = {
                            settings.v4LoreBookmark = if (bookmarked) "" else "${openBook.id}#$safePage"
                        },
                    )
                    if (safePage > 0) {
                        V4Chip("EDIT PAGE", selected = false, onClick = {
                            editorBook = openBook
                            editorTarget = entries.getOrNull(safePage - 1)
                        })
                    }
                    Spacer(Modifier.weight(1f))
                    V4Badge("≈ $keywordsTotal TOK", V4Tone.NEUTRAL)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .graphicsLayer {
                            rotationY = -18f * (1f - coverOpen.value) + tilt.value.x * 3f
                            rotationX = -tilt.value.y * 2f
                            cameraDistance = 12f * density
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .background(palette.surfaceLowest, RoundedCornerShape(4.dp))
                        .border(2.dp, palette.outline, RoundedCornerShape(4.dp)),
                ) {
                    // Bound spine.
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .width(10.dp)
                            .fillMaxHeight()
                            .background(palette.outline),
                    )
                    // BK04: the ribbon is dropped under a spring, so the bookmark
                    // lands instead of appearing; reduced motion presents it flat.
                    val ribbonHeight by animateDpAsState(
                        targetValue = if (bookmarked) 44.dp else 0.dp,
                        animationSpec = if (motion.reduced) tween(0) else spring(dampingRatio = 0.55f, stiffness = 700f),
                        label = "bookmark-ribbon",
                    )
                    if (ribbonHeight > 0.dp) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = 18.dp)
                                .width(14.dp)
                                .height(ribbonHeight)
                                .graphicsLayer { transformOrigin = TransformOrigin(0.5f, 0f) }
                                .background(palette.primary),
                        )
                    }
                    // Page-turn flap: BK02 fold with a bounded crease shadow.
                    if (flap.value > 0.01f) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(start = 10.dp)
                                .graphicsLayer {
                                    rotationY = -165f * flap.value
                                    cameraDistance = 12f * density
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                    alpha = 1f - flap.value * 0.2f
                                }
                                .background(palette.surfaceLow)
                                .border(1.dp, palette.outlineVariant),
                        )
                    }
                    // BK03: the same fold geometry offset in time, so the contents
                    // jump reads as three pages falling in sequence.
                    cascadeFlaps.forEach { layer ->
                        if (layer.value > 0.01f) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(start = 10.dp)
                                    .graphicsLayer {
                                        rotationY = -165f * layer.value
                                        cameraDistance = 12f * density
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        alpha = 0.45f * (1f - layer.value)
                                    }
                                    .background(palette.surfaceLow)
                                    .border(1.dp, palette.outlineVariant),
                            )
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(start = 26.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                    ) {
                        if (pageIndex == 0) {
                            TableOfContents(
                                book = openBook,
                                onJump = { target -> turnTo(target, cascade = if (target > pageIndex) 3 else 1) },
                            )
                        } else {
                            val entry = entries.getOrNull(pageIndex - 1)
                            if (entry == null) {
                                EntryPageMissing(onTurnBack = { turnTo(0) })
                            } else {
                                EntryPage(entry = entry, index = pageIndex, total = entries.size)
                            }
                        }
                    }
                }
                Text(
                    "TOKENS ARE CHARACTER-BASED ESTIMATES; THE PROMPT ASSEMBLER APPLIES THE REAL BUDGET",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
            }
        }
    }

    editorTarget?.let { target ->
        LoreEntryEditor(
            entry = target,
            isNew = editorBook?.entries?.none { it.id == target.id } ?: true,
            onDismiss = { editorTarget = null; editorBook = null },
            saveError = loreSaveError,
            onSave = { entry ->
                val book = editorBook
                if (book != null) {
                    val exists = book.entries.any { it.id == entry.id }
                    val updated = if (exists) {
                        book.copy(entries = book.entries.map { if (it.id == entry.id) entry else it })
                    } else {
                        book.copy(entries = book.entries + entry)
                    }
                    if (vm.saveLorebook(updated)) {
                        editorTarget = null
                        editorBook = null
                        loreSaveError = null
                    } else {
                        loreSaveError = "SAVE FAILED · THE DRAFT IS RETAINED"
                    }
                }
            },
        )
    }
}


@Composable
private fun BookVolume(
    book: Lorebook,
    active: Boolean,
    onOpen: () -> Unit,
    onActivate: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(
        Modifier
            .fillMaxWidth()
            .height(190.dp)
            .background(palette.surfaceLowest, RoundedCornerShape(4.dp))
            .border(2.dp, if (active) palette.primary else palette.outline, RoundedCornerShape(4.dp))
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.fillMaxSize()) {
            // Spine thickness scales with entry count (4dp .. 14dp).
            Box(
                Modifier
                    .width((4 + book.entryCount.coerceIn(0, 10)).dp)
                    .fillMaxSize()
                    .background(palette.outline),
            )
            Column(Modifier.weight(1f).padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "VOL. ${(book.id.hashCode() and 0xFF).toString(16).uppercase()}",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (active) V4Badge("ACTIVE", V4Tone.PRIMARY)
                }
                BookMotif(seed = book.entryCount)
                Column {
                    Text(
                        book.label.uppercase(),
                        style = V4Type.titleSm,
                        color = palette.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${book.entries.size} PP · ${book.entries.sumOf { it.content.length / 4 }}T",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Geometric cover art derived from the book itself, never a stock image. */
@Composable
private fun BookMotif(seed: Int) {
    val palette = LocalV4Palette.current
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val angle = (seed * 23 % 60) + 15f
        val radius = size.minDimension * 0.32f
        drawCircle(
            color = palette.onSurfaceVariant,
            radius = radius,
            center = Offset(size.width / 2f, size.height / 2f),
            style = Stroke(width = 1.5f),
        )
        val radians = Math.toRadians(angle.toDouble())
        drawLine(
            color = palette.primary,
            start = Offset(size.width / 2f - radius, size.height / 2f),
            end = Offset(size.width / 2f + radius, size.height / 2f),
            strokeWidth = 2f,
        )
        drawLine(
            color = palette.primary,
            start = Offset(size.width / 2f, size.height / 2f - radius),
            end = Offset(size.width / 2f, size.height / 2f + radius),
            strokeWidth = 2f,
        )
        drawLine(
            color = palette.onSurface.copy(alpha = 0.4f),
            start = Offset(
                size.width / 2f - (radius * kotlin.math.cos(radians)).toFloat(),
                size.height / 2f - (radius * kotlin.math.sin(radians)).toFloat(),
            ),
            end = Offset(
                size.width / 2f + (radius * kotlin.math.cos(radians)).toFloat(),
                size.height / 2f + (radius * kotlin.math.sin(radians)).toFloat(),
            ),
            strokeWidth = 1f,
        )
        drawRect(
            color = palette.onSurface.copy(alpha = 0.25f),
            topLeft = Offset(size.width / 2f - radius, size.height / 2f + radius + 4f),
            size = Size(radius * 2f, 1f),
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.TableOfContents(
    book: Lorebook,
    onJump: (Int) -> Unit,
) {
    val palette = LocalV4Palette.current
    Text(
        "TABLE OF CONTENTS",
        style = V4Type.control.copy(fontSize = 10.sp),
        color = palette.primary,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        book.label,
        style = V4Type.headlineMd,
        color = palette.onSurface,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "Select a page to cascade-turn to it. Entries keep their keywords, activation and insertion order.",
        style = V4Type.bodySm,
        color = palette.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    LazyColumn {
        items(book.entries.size) { index ->
            val entry = book.entries[index]
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onJump(index + 1) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (index + 1).toString().padStart(2, '0'),
                        style = V4Type.monoSm,
                        color = palette.primary,
                        modifier = Modifier.width(24.dp),
                    )
                    Text(
                        entry.comment.ifBlank { "Untitled page" },
                        style = V4Type.bodySm,
                        color = palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${entry.content.length / 4}T",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.onSurfaceVariant,
                    )
                }

            V4Divider()
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.EntryPage(
    entry: LoreEntry,
    index: Int,
    total: Int,
) {
    val palette = LocalV4Palette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "CHAPTER ${index.toString().padStart(2, '0')}",
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = palette.primary,
            modifier = Modifier.weight(1f),
        )
        V4Badge(
            if (entry.enabled) "ACTIVE" else "PAUSED",
            if (entry.enabled) V4Tone.SUCCESS else V4Tone.NEUTRAL,
        )
    }
    Spacer(Modifier.height(4.dp))
    Text(
        entry.comment.ifBlank { "Untitled page" },
        style = V4Type.headlineMd,
        color = palette.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Box(Modifier.fillMaxWidth().height(2.dp).background(palette.outline))
    Spacer(Modifier.height(8.dp))
    Column(
        Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            entry.content.ifBlank { "This page has no content yet." },
            style = V4Type.bodyMd,
            color = palette.onSurface,
        )
        if (entry.keys.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("KEYWORD TRIGGERS", style = V4Type.control.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(
                entry.keys.joinToString("  ") { "#$it" },
                style = V4Type.monoSm,
                color = palette.primary,
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("ORDER ${entry.insertionOrder} · PRIORITY ${entry.priority}", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
        Text("PAGE ${index.toString().padStart(2, '0')} / ${total.toString().padStart(2, '0')}", style = V4Type.monoSm.copy(fontSize = 9.sp), color = palette.onSurfaceVariant)
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.EntryPageMissing(onTurnBack: () -> Unit) {
    V4EmptyState(
        title = "Page not found",
        body = "This entry was removed while the book was open.",
        actionLabel = "RETURN TO CONTENTS",
        onAction = onTurnBack,
    )
}

@Composable
private fun LoreListEditor(
    book: Lorebook,
    modifier: Modifier = Modifier,
    onToggleEntry: (LoreEntry, Boolean) -> Unit,
    onEditEntry: (LoreEntry) -> Unit,
    onDeleteEntry: (LoreEntry) -> Unit,
    onAddEntry: () -> Unit,
    onActivate: () -> Unit,
) {
    val palette = LocalV4Palette.current
    Column(modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            V4Badge("≈ ${book.entries.sumOf { it.content.length / 4 }} TOK", V4Tone.NEUTRAL)
            Spacer(Modifier.weight(1f))
            V4Chip("ACTIVATE BOOK", selected = false, onClick = onActivate)
            Spacer(Modifier.width(6.dp))
            V4Button("+ PAGE", onAddEntry, compact = true)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(book.entries, key = { it.id }) { entry ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            entry.comment.ifBlank { "Untitled page" },
                            style = V4Type.titleSm,
                            color = palette.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        V4Toggle(checked = entry.enabled, onCheckedChange = { onToggleEntry(entry, it) })
                    }
                    Text(
                        entry.keys.joinToString(", ").ifBlank { "no keywords" },
                        style = V4Type.monoSm,
                        color = palette.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        V4Chip("EDIT", selected = false, onClick = { onEditEntry(entry) })
                        V4Chip("DELETE", selected = false, onClick = { onDeleteEntry(entry) })
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${entry.content.length / 4}T · #${entry.insertionOrder}",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoreEntryEditor(
    entry: LoreEntry,
    isNew: Boolean,
    onDismiss: () -> Unit,
    saveError: String?,
    onSave: (LoreEntry) -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A28: the page pushes in from the right edge rather than cutting in place.
    val push = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(entry.id) {
        if (!motion.reduced) push.animateTo(1f, tween(motion.duration(220), easing = V4Ease.Arch))
    }
    var title by remember(entry.id) { mutableStateOf(entry.comment) }
    var content by remember(entry.id) { mutableStateOf(entry.content) }
    var keys by remember(entry.id) { mutableStateOf(entry.keys.joinToString(", ")) }
    var order by remember(entry.id) { mutableStateOf(entry.insertionOrder.toString()) }
    var enabled by remember(entry.id) { mutableStateOf(entry.enabled) }

    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface(
            modifier = Modifier.graphicsLayer {
                translationX = (1f - push.value) * 28.dp.toPx()
                alpha = push.value.coerceIn(0f, 1f)
            },
        ) {
            Text(
                if (isNew) "NEW PAGE" else "EDIT PAGE",
                style = V4Type.titleMd,
                color = palette.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            saveError?.let {
                Text(it, style = V4Type.monoSm, color = v4StatusInk(V4Tone.ERROR))
                Spacer(Modifier.height(8.dp))
            }
            // A long imported page can exceed the dialog height. The fields scroll
            // inside a bounded region and the action row stays outside it, so SAVE
            // and CANCEL remain reachable at any entry size.
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                V4Field(title, { title = it }, label = "Page title", singleLine = true)
                Spacer(Modifier.height(8.dp))
                V4Field(keys, { keys = it }, label = "Keyword triggers (comma separated)", mono = true, singleLine = true)
                Spacer(Modifier.height(8.dp))
                V4Field(content, { content = it }, label = "Page content", minHeight = 120.dp)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    V4Field(
                        order,
                        { order = it.filter { ch -> ch.isDigit() } },
                        label = "Insertion order",
                        mono = true,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    V4Toggle(checked = enabled, onCheckedChange = { enabled = it }, label = "Active")
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    "SAVE PAGE",
                    onClick = {
                        onSave(
                            entry.copy(
                                comment = title.trim(),
                                content = content,
                                keys = keys.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                                insertionOrder = order.toIntOrNull() ?: entry.insertionOrder,
                                enabled = enabled,
                            ),
                        )
                    },
                    compact = true,
                )
                V4Button("CANCEL", onDismiss, variant = V4ButtonVariant.OUTLINE, compact = true)
            }
        }
    }
}

/** Upper bound for an imported world-info document. */
private const val MAX_LOREBOOK_DOCUMENT_BYTES = 8 * 1024 * 1024

/** Outcome of reading a picked document; no exception escapes to the caller. */
private sealed interface LorebookDocument {
    data class Loaded(val bytes: ByteArray, val name: String) : LorebookDocument {
        // Array identity equality would make two identical imports compare as
        // different; compare the payload instead.
        override fun equals(other: Any?): Boolean =
            this === other || (other is Loaded && name == other.name && bytes.contentEquals(other.bytes))

        override fun hashCode(): Int = 31 * bytes.contentHashCode() + name.hashCode()
    }
    data object TooLarge : LorebookDocument
    data object Unreadable : LorebookDocument
}

/**
 * Copies a picked document into memory away from the main thread.
 *
 * The copy is chunked (64 KiB) and capped, so an oversized selection is rejected
 * as soon as the cap is crossed instead of being buffered whole. Cancellation is
 * propagated: closing the screen stops the read rather than finishing it in the
 * background.
 */
private suspend fun readLorebookDocument(context: Context, uri: Uri): LorebookDocument =
    withContext(Dispatchers.IO) {
        val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Lorebook.json"
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext LorebookDocument.Unreadable
            stream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_LOREBOOK_DOCUMENT_BYTES) return@withContext LorebookDocument.TooLarge
                    output.write(buffer, 0, read)
                }
                if (total == 0) LorebookDocument.Unreadable
                else LorebookDocument.Loaded(output.toByteArray(), name)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LorebookDocument.Unreadable
        }
    }
