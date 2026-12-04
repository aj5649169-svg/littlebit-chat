package com.littlebit.chat.engine

/**
 * Incremental reasoning/answer splitter for a streamed reply (T42).
 *
 * The accumulated-text parser (`ThinkBlocks`) is correct but must rescan the
 * whole buffer on every token, and a control tag can arrive split across two
 * callback pieces (`"<thi"` then `"nk>"`). This object feeds one delta at a
 * time to the native splitter, which holds back a trailing fragment that could
 * still become a tag and reports the reasoning clock transitions.
 *
 * ## Why there is no Kotlin re-implementation here
 *
 * The Kotlin fallback is the existing `ReasoningTracker` scan path, not a second
 * copy of this algorithm: two implementations of a stateful parser would drift.
 * When the Rust core is absent ([open] returns null) the caller simply keeps the
 * behaviour it had before, so a build without a Rust toolchain is unchanged.
 *
 * Owns a native handle; always [close] it, ideally with `use {}`.
 */
class StreamSegmenter private constructor(private val handle: Long) : AutoCloseable {

    /** True while the model is inside a reasoning block. */
    var inReasoning: Boolean = false
        private set

    /**
     * Consumes one delta. Returns null when the native splitter produced no
     * output for it (a held-back partial tag), which is normal and must not be
     * treated as a dropped token.
     */
    fun feed(delta: String, streaming: Boolean = true): Segment? {
        // Only a delimiter can open or close a reasoning block, so a piece with
        // no '<' or '>' cannot change the state. Skipping it avoids two array
        // allocations and a JNI round trip per decoded token in the hot path.
        // A tag split across pieces still feeds both halves: the piece holding
        // the tag's '<' and the piece holding its '>'.
        if (delta.indexOf('<') < 0 && delta.indexOf('>') < 0) return null
        val chunk = RustCore.streamFeed(handle, delta, streaming) ?: return null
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

    override fun close() {
        RustCore.streamClose(handle)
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

        /** True when the incremental native path is usable on this build. */
        val isAvailable: Boolean get() = RustCore.isAvailable
    }
}
