package com.littlebit.chat.plugins

/**
 * Bounded, deterministic tool invocation for one turn (T46).
 *
 * A tool call used to be a free-form string handed straight to the plugin, with
 * no step limit and no cap on what came back. That let one turn spend an
 * unbounded number of calls, and a large result was injected into the prompt
 * unchecked — which is how a `/calc` paste could blow the context window after
 * the prompt had already been measured.
 *
 * This planner is the single gate: it decides whether a tool may run at all,
 * caps the number of calls per turn, and clamps every result before it can reach
 * the prompt. Pure Kotlin, no Android types, so the limits are unit-tested.
 */
object ToolCallBudget {

    /** Largest number of tool calls one user turn may make. */
    const val MAX_CALLS_PER_TURN = 4

    /** Largest argument string accepted; longer input is rejected, not truncated. */
    const val MAX_INPUT_CHARS = 256

    /** Largest result injected back into the conversation, in characters. */
    const val MAX_RESULT_CHARS = 4_000

    /** Appended when a result had to be shortened. */
    const val CLAMP_MARKER = "\n[…result truncated]"

    /** Why a call was refused; the text is shown to the user verbatim. */
    enum class Refusal(val message: String) {
        EMPTY("Tool call: enter a value after the command."),
        TOO_LONG("Tool call: the input is too long (limit $MAX_INPUT_CHARS characters)."),
        BUDGET("Tool call: this turn already used $MAX_CALLS_PER_TURN tool calls."),
    }

    /** One permitted call. */
    data class Call(val plugin: String, val input: String)

    /** Outcome of asking to run a tool. */
    sealed interface Decision {
        data class Run(val call: Call) : Decision
        data class Reject(val refusal: Refusal) : Decision
    }

    /**
     * Decides whether [plugin] may run with [input].
     *
     * @param usedCalls tool calls already made in this turn, including this one's
     *   predecessor count; a value at or above [MAX_CALLS_PER_TURN] refuses.
     */
    fun decide(plugin: String, input: String, usedCalls: Int): Decision {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Decision.Reject(Refusal.EMPTY)
        if (trimmed.length > MAX_INPUT_CHARS) return Decision.Reject(Refusal.TOO_LONG)
        if (usedCalls >= MAX_CALLS_PER_TURN) return Decision.Reject(Refusal.BUDGET)
        return Decision.Run(Call(plugin, trimmed))
    }

    /**
     * Clamps a tool result to [MAX_RESULT_CHARS], appending [CLAMP_MARKER] so the
     * model never receives a silently shortened answer.
     */
    fun clampResult(result: String): String {
        if (result.length <= MAX_RESULT_CHARS) return result
        val room = (MAX_RESULT_CHARS - CLAMP_MARKER.length).coerceAtLeast(0)
        return result.take(room) + CLAMP_MARKER
    }
}
