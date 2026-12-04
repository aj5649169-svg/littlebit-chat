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
 * These values used to be `remember`ed inside the Image Studio screen, so navigating back
 * to Chat during an active run discarded the prompt (and the staged bundle, the
 * photo and the mask). Holding them on the ViewModel means the back gesture is
 * a pure navigation event: the render keeps running and returning to the screen
 * shows the same inputs plus whatever progress the engine has reached.
 */
class StudioState {
    var prompt by mutableStateOf("")
    var negative by mutableStateOf("")
    var seed by mutableStateOf("-1")
    var steps by mutableIntStateOf(15)
    var strength by mutableFloatStateOf(.75f)
    var brush by mutableFloatStateOf(.04f)
    var shape by mutableStateOf(512 to 512)

    /** MNN bundle staging result: [Weight.file] is the staged directory. */
    var bundle by mutableStateOf<Weight?>(null)

    /** Backend choice passed to the native engine: "auto", "cpu" or "gpu". */
    var backendChoice by mutableStateOf("auto")

    /** SD-Turbo/LCM (4 steps, CFG 1.5) versus Standard SD 1.5 (15 steps, CFG 7). */
    var fastPreset by mutableStateOf(false)

    var source by mutableStateOf<Bitmap?>(null)
    val strokes = mutableStateListOf<List<Dab>>()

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

    /** Native staging profile: "staged". */
    var profile by mutableStateOf("")

    /** True between pressing Cancel and the native call returning. */
    var cancelling by mutableStateOf(false)

    /** True while a mask stroke is being drawn, which pauses page scrolling (IMG-02). */
    var painting by mutableStateOf(false)

    /**
     * Every staged Image Studio bundle on disk.
     *
     * Chat model loads use this only to prove the files are left alone: staged
     * weights do not count as active RAM once the native engine is unloaded.
     */
    fun stagedFiles(): List<File> = listOfNotNull(bundle?.file)

    /** True once a photo or mask exists, for the inpainting requirement. */
    val hasPhoto: Boolean get() = source != null

    /** True once at least one brush stroke has been painted. */
    val hasMask: Boolean get() = strokes.isNotEmpty()
}
