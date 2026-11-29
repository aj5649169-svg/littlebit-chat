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
 * covered by the JVM tests in [com.littlebit.chat.PromptBudgetTest].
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
}
