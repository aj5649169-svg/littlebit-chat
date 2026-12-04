package com.littlebit.chat.engine

/**
 * Incremental reasoning/answer splitter for a streamed reply (T42).
 *
 * Uses the Rust `TagSplitter` + `Utf8Decoder` over a compact JNI boundary so
 * arbitrary UTF-8 multi-byte sequences and control delimiters split across
 * callbacks are decoded once without full-buffer rescans. When the Rust core
 * is absent or encounters a runtime failure, [openResilient] switches seamlessly
 * to [ThinkBlocks.StreamSplitter] without losing or duplicating text.
 *
 * Owns a native handle; always [close] it in a terminal block.
 */
class StreamSegmenter private constructor(
    private var handle: Long,
    initialInReasoning: Boolean = false,
) : AutoCloseable {

    /** True while the model is inside a reasoning block. */
    var inReasoning: Boolean = initialInReasoning
        private set

    /** True once the native parser became unavailable or errored and recovered to Kotlin. */
    var recoveredToFallback: Boolean = false
        private set

    private var closedHandle: Boolean = false
    private var kotlinFallback: ThinkBlocks.StreamSplitter? =
        if (handle == 0L) ThinkBlocks.StreamSplitter(initialInReasoning) else null

    /**
     * Consumes one delta. Returns null when everything in [delta] was held back
     * for tag/UTF-8 completion and nothing was emitted or transitioned yet.
     */
    fun feed(delta: String, streaming: Boolean = true): Segment? {
        if (closedHandle) {
            return switchToFallback(delta, streaming)
        }
        kotlinFallback?.let { splitter ->
            val d = splitter.feed(delta, streaming)
            inReasoning = splitter.inReasoning
            if (d.answer.isEmpty() && d.reasoning.isEmpty() && !d.opened && !d.closed) return null
            return Segment(
                answer = d.answer,
                reasoning = d.reasoning,
                reasoningOpened = d.opened,
                reasoningClosed = d.closed,
            )
        }

        if (handle == 0L) {
            return switchToFallback(delta, streaming)
        }
        if (delta.isEmpty() && streaming) return null

        val chunk = RustCore.streamFeed(handle, delta, streaming)
            ?: return switchToFallback(delta, streaming)
        inReasoning = chunk.inReasoning
        if (chunk.answer.isEmpty() && chunk.reasoning.isEmpty() &&
            !chunk.reasoningOpened && !chunk.reasoningClosed
        ) {
            return null
        }
        return Segment(
            answer = chunk.answer,
            reasoning = chunk.reasoning,
            reasoningOpened = chunk.reasoningOpened,
            reasoningClosed = chunk.reasoningClosed,
        )
    }

    /** Flushes held-back partial delimiters or incomplete UTF-8 sequences at stream end. */
    fun finish(): Segment? = feed("", streaming = false)

    private fun switchToFallback(delta: String, streaming: Boolean): Segment? {
        val h = handle
        handle = 0L
        if (h != 0L) RustCore.streamClose(h)
        recoveredToFallback = true
        val splitter = kotlinFallback ?: ThinkBlocks.StreamSplitter(inReasoning).also {
            kotlinFallback = it
        }
        val d = splitter.feed(delta, streaming)
        inReasoning = splitter.inReasoning
        if (d.answer.isEmpty() && d.reasoning.isEmpty() && !d.opened && !d.closed) return null
        return Segment(
            answer = d.answer,
            reasoning = d.reasoning,
            reasoningOpened = d.opened,
            reasoningClosed = d.closed,
        )
    }

    override fun close() {
        if (!closedHandle) {
            closedHandle = true
            val h = handle
            handle = 0L
            if (h != 0L) RustCore.streamClose(h)
        }
    }

    /** One split delta. Either side may be empty. */
    data class Segment(
        val answer: String,
        val reasoning: String,
        val reasoningOpened: Boolean,
        val reasoningClosed: Boolean,
    )

    companion object {
        /**
         * Opens a native splitter, or null when the Rust core is not part of this
         * build. Callers must keep their existing parser for that case.
         */
        fun open(): StreamSegmenter? {
            val handle = RustCore.streamOpen()
            return if (handle == 0L) null else StreamSegmenter(handle)
        }

        /**
         * Opens a streaming segmenter backed by the native Rust core when available,
         * or [ThinkBlocks.StreamSplitter] seamlessly on fallback / mid-stream error.
         */
        fun openResilient(initialInReasoning: Boolean = false): StreamSegmenter {
            val handle = if (!initialInReasoning) RustCore.streamOpen() else 0L
            return StreamSegmenter(handle, initialInReasoning)
        }

        /** True when the incremental native path is usable on this build. */
        val isAvailable: Boolean get() = RustCore.isAvailable
    }
}
