package com.littlebit.chat.engine

/**
 * Coalesces native token callbacks into at most one UI snapshot per [intervalMs].
 *
 * A fast token loop can deliver hundreds of pieces per second. Publishing each
 * one into Compose state re-renders the same growing message and starves the
 * main thread; this buffer keeps append order intact and lets the caller flush
 * the final text immediately on completion, error or cancel.
 *
 * Pure Kotlin, synchronized, and clock-injected so it is unit-testable on the JVM.
 */
class TokenCoalescer(val intervalMs: Long = 32L) {

    private val builder = StringBuilder()
    private var lastFlushAt = Long.MIN_VALUE
    private var dirty = false

    @Synchronized
    fun reset(seed: String = "") {
        builder.setLength(0)
        builder.append(seed)
        lastFlushAt = Long.MIN_VALUE
        dirty = false
    }

    /**
     * Appends [piece] and returns the complete text when a flush is due, or
     * `null` when the piece was buffered for the next 32 ms window.
     */
    @Synchronized
    fun append(piece: String, nowMs: Long): String? {
        builder.append(piece)
        dirty = true
        if (lastFlushAt == Long.MIN_VALUE || nowMs - lastFlushAt >= intervalMs) {
            lastFlushAt = nowMs
            dirty = false
            return builder.toString()
        }
        return null
    }

    /** Forces the pending text out (completion / error / cancel). */
    @Synchronized
    fun flush(): String? {
        if (!dirty) return null
        dirty = false
        lastFlushAt = Long.MIN_VALUE
        return builder.toString()
    }

    /** Current text including pieces not yet flushed. */
    @Synchronized
    fun text(): String = builder.toString()

    @get:Synchronized
    val hasPending: Boolean
        get() = dirty
}
