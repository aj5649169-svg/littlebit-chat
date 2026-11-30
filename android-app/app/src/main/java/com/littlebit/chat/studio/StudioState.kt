package com.littlebit.chat.studio

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * Every Image Studio input that must outlive the composable.
 *
 * These values used to be `remember`ed inside [ImageStudio], so navigating back
 * to Chat during an active run discarded the prompt (and the staged slots, the
 * photo and the mask). Holding them on the ViewModel means the back gesture is
 * a pure navigation event: the render keeps running and returning to the screen
 * shows the same inputs plus whatever progress the engine has reached.
 *
 * Compose snapshot state, not a data class, so every field stays individually
 * observable exactly like the previous `remember`-ed values.
 */
class StudioState {
    var prompt by mutableStateOf("")
    var negative by mutableStateOf("")
    var seed by mutableStateOf("-1")
    var steps by mutableIntStateOf(15)
    var strength by mutableFloatStateOf(.75f)
    var brush by mutableFloatStateOf(.04f)
    var shape by mutableStateOf(512 to 512)
    var qwen by mutableStateOf(false)

    /** SD-Turbo/LCM (4 steps, CFG 1.5) versus Standard SD 1.5 (15 steps, CFG 7). */
    var fastPreset by mutableStateOf(false)

    /** Which slot the next document pick targets. */
    var slot by mutableIntStateOf(0)

    /** The four model slots (base, LLM, VAE, vision) exactly as staged. */
    val slots = mutableStateListOf<Weight?>(null, null, null, null)

    var source by mutableStateOf<Bitmap?>(null)
    val strokes = mutableStateListOf<List<Dab>>()

    /** Staged TAESD decoder, if any. */
    var taesd by mutableStateOf<File?>(null)
    var taesdResolved by mutableStateOf(false)

    /** Phase-aware progress text from [ImageProgress]; empty when idle. */
    var progress by mutableStateOf("")

    /** Monotonic 0..1 progress fraction from [ImageProgress.Tracker]. */
    var progressFraction by mutableFloatStateOf(0f)

    /** Seconds since this render started (IMG-00-B: elapsed time is visible). */
    var elapsedSeconds by mutableIntStateOf(0)

    /** Seconds since the native snapshot last changed, from [ImageStallWatchdog]. */
    var stalledSeconds by mutableIntStateOf(0)

    /** 0 for the first native attempt, 1 for the CPU fallback. */
    var attempt by mutableIntStateOf(0)

    /** Backend the native engine actually resolved for this attempt. */
    var backend by mutableStateOf("")

    /** RAM-validated parameter profile: "resident" or "disk-lowram". */
    var profile by mutableStateOf("")

    /** True between pressing Cancel and the native call returning. */
    var cancelling by mutableStateOf(false)

    /** True while a mask stroke is being drawn, which pauses page scrolling (IMG-02). */
    var painting by mutableStateOf(false)

    /**
     * Staged slots that belong to the pipeline currently hidden (IMG-01).
     *
     * Switching SD 1.5 <-> Qwen used to null all four slots, so an accidental
     * tab switch threw away a 1.88-3 GB stage and forced a re-stage. Each
     * pipeline keeps its own list; the files stay on disk either way.
     */
    private var sdSlots: List<Weight?> = listOf(null)
    private var qwenSlots: List<Weight?> = listOf(null, null, null, null)

    /**
     * Shows [mode]'s own staged slots, saving the outgoing pipeline's list.
     *
     * A pipeline never inherits the other's weights: an SD checkpoint is not a
     * Qwen transformer, so the lists stay strictly separate.
     */
    fun usePipeline(mode: Boolean) {
        if (mode == qwen) return
        if (qwen) qwenSlots = slots.toList() else sdSlots = slots.toList()
        qwen = mode
        val restored = if (mode) qwenSlots else sdSlots
        val count = if (mode) 4 else 1
        // Always four entries: a staging job that finishes after a pipeline
        // switch writes its own slot index, which must stay in range.
        slots.clear()
        for (index in 0 until 4) slots.add(if (index < count) restored.getOrNull(index) else null)
    }

    /**
     * Every staged Image Studio weight on disk.
     *
     * Chat model loads use this only to prove the files are left alone: staged
     * weights do not count as active RAM once `sd_ctx` is unloaded.
     */
    fun stagedFiles(): List<File> =
        slots.filterNotNull().mapNotNull { it.file } + listOfNotNull(taesd)

    /** True once a photo or mask exists, for the inpainting requirement. */
    val hasPhoto: Boolean get() = source != null

    /** True once at least one brush stroke has been painted. */
    val hasMask: Boolean get() = strokes.isNotEmpty()
}
