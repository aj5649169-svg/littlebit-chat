package com.littlebit.chat.studio

import java.io.File

/**
 * The hand-off from Image Studio to a GGUF chat load.
 *
 * the MNN image engine and llama.cpp cannot both keep their weights resident on
 * a phone, so every chat load runs this first: cancel a running (or stalled)
 * render, then free the cached native `native image session`. The staged image weights are
 * files on disk and are never touched — deleting them was never the fix for a
 * refused model load, and it destroyed the user's staged downloads.
 *
 * Pure Kotlin (the native calls arrive as lambdas) so the order and the
 * disk-safety are unit-testable on a plain JVM.
 */
object StudioHandoff {

    /**
     * Releases the image engine for an LLM load.
     *
     * [cancelRender] is signalled first so a blocking native call can return,
     * then [unloadImageEngine] frees the cached context. Returns [stagedFiles]
     * unchanged: this path never deletes or unlinks anything.
     */
    fun releaseImageEngine(
        stagedFiles: List<File>,
        cancelRender: () -> Unit,
        unloadImageEngine: () -> Unit,
    ): List<File> {
        cancelRender()
        unloadImageEngine()
        return stagedFiles
    }
}
