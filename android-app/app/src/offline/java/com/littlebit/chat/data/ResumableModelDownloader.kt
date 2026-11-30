package com.littlebit.chat.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * FEAT-04 offline stub: identical public surface, zero networking.
 *
 * The `offline` flavor forbids `java.net.*` entirely (AGENTS.md §3), and the
 * shared Model Hub has to compile against both flavors. This version reports
 * the limitation instead of shipping dead networking code, so the hub keeps one
 * call site and `offline` stays provably network-free.
 */
class ResumableModelDownloader(
    /** Kept for signature parity with the standard implementation. */
    @Suppress("UNUSED_PARAMETER") modelsDir: File,
) {

    enum class State { IDLE, RUNNING, PAUSED, COMPLETE, FAILED, CANCELLED }

    data class Progress(
        val modelId: String,
        val fileName: String,
        val bytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long,
        val state: State,
        val message: String? = null,
    ) {
        val fraction: Float?
            get() = if (totalBytes > 0L) (bytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    }

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    fun download(modelId: String, url: String, fileName: String) {
        _progress.value = refused(modelId, fileName, State.FAILED)
    }

    fun pause() = Unit

    fun resume() {
        _progress.value = _progress.value?.let {
            refused(it.modelId, it.fileName, State.FAILED)
        }
    }

    fun cancel() {
        _progress.value = _progress.value?.copy(state = State.CANCELLED, message = "Download cancelled.")
    }

    fun shutdown() = Unit

    private fun refused(modelId: String, fileName: String, state: State) = Progress(
        modelId = modelId,
        fileName = fileName.substringAfterLast('/'),
        bytes = 0L,
        totalBytes = 0L,
        bytesPerSecond = 0L,
        state = state,
        message = "In-app downloads need the standard build. Download the .gguf in your browser, " +
            "then load it from Model Hub → Load from device.",
    )
}
