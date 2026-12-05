package com.littlebit.chat.data

/**
 * Token budget for one generated turn (CTX-01).
 *
 * `formatPrompt` used to trim history by *turn count* and then bail out with a
 * raw "exceeds the loaded context" error whenever the assembled prompt did not
 * fit — which is what a large paste, a lorebook injection or the 512-token
 * tight-RAM cap produced. The budget is now measured: the window minus reply
 * headroom, so the model always has room to answer.
 *
 * Pure Kotlin, no engine and no Android types, so the boundary cases are
 * covered by the JVM tests in `PromptBudgetTest`.
 */
object PromptBudget {

    /** Largest reply headroom the prompt budget will reserve. */
    const val MAX_REPLY_HEADROOM = 256

    /** Appended to a single turn cut down to fit the window. */
    const val TRUNCATION_MARKER = "\n[...truncated to fit context window]"

    /**
     * Tokens kept free for the reply: `min(256, contextSize / 4)`.
     *
     * At the 512-token tight-RAM cap that is 128 tokens — four times the old
     * `min(128, contextSize / 8)` floor of 64, which could leave so little room
     * that the first decoded token already hit the context wall.
     */
    fun replyHeadroom(contextCapacity: Int): Int =
        if (contextCapacity <= 0) 0 else minOf(MAX_REPLY_HEADROOM, contextCapacity / 4)

    /**
     * Tokens the assembled prompt may occupy.
     *
     * A non-positive capacity means "unknown", which must never reject a prompt
     * here: without a loaded model there is nothing to generate with anyway, and
     * a bogus 0 would turn every send into a truncation warning.
     */
    fun promptBudget(contextCapacity: Int): Int {
        if (contextCapacity <= 0) return Int.MAX_VALUE
        return (contextCapacity - replyHeadroom(contextCapacity)).coerceAtLeast(1)
    }

    /**
     * How one window is divided once the prompt has been measured (T43).
     *
     * [overflow] is the honest number of history tokens that would not fit. The
     * prompt itself is never dropped: when it alone is too large, [used] exceeds
     * the window and the caller decides what to do.
     */
    data class Allocation(
        val prompt: Int,
        val notes: Int,
        val history: Int,
        val output: Int,
        val overflow: Int,
        val used: Int,
    )

    /**
     * Divides the window with the native planner when this build carries it, and
     * with a byte-for-byte Kotlin fallback otherwise.
     *
     * @param promptTokens measured cost of system prompt + template + this turn.
     * @param noteTokens tokens pinned from the active lorebook.
     * @param historyTokens tokens of history the caller would like to include.
     */
    fun allocation(
        contextCapacity: Int,
        promptTokens: Int,
        noteTokens: Int = 0,
        historyTokens: Int = 0,
    ): Allocation {
        if (contextCapacity <= 0) {
            return Allocation(promptTokens, noteTokens, historyTokens, 0, 0,
                promptTokens + noteTokens + historyTokens)
        }
        com.littlebit.chat.engine.RustCore
            .windowPlan(contextCapacity, promptTokens, noteTokens, replyHeadroom(contextCapacity), historyTokens)
            ?.takeIf { it.size >= 6 }
            ?.let { plan ->
                return Allocation(plan[0], plan[1], plan[2], plan[3], plan[4], plan[5])
            }
        // Kotlin fallback: same clamp and the same notes share as the Rust core.
        val output = replyHeadroom(contextCapacity)
            .coerceIn(MIN_OUTPUT_RESERVE, (contextCapacity / 2).coerceAtLeast(MIN_OUTPUT_RESERVE))
        val protected = promptTokens + output
        if (protected >= contextCapacity) {
            return Allocation(promptTokens, 0, 0, output, historyTokens, protected)
        }
        val free = contextCapacity - protected
        val notesKept = minOf(noteTokens, free / NOTES_SHARE_DIVISOR)
        val historyKept = minOf(historyTokens, free - notesKept)
        return Allocation(
            prompt = promptTokens,
            notes = notesKept,
            history = historyKept,
            output = output,
            overflow = historyTokens - historyKept,
            used = promptTokens + notesKept + historyKept + output,
        )
    }

    /** Smallest answer reserve the planner will grant. */
    const val MIN_OUTPUT_RESERVE = 128

    /** Pinned notes may take at most a quarter of the free window. */
    const val NOTES_SHARE_DIVISOR = 4
}
