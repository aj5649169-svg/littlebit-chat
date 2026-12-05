package com.littlebit.chat.plugins

/**
 * Wire format for *model-driven* tool calls (T46).
 *
 * [ToolOrchestrator] validates and runs a request, but a model has to be able to
 * ask for one first. This object owns that contract:
 *
 *  - [systemHint] is the only text the model is given about tools;
 *  - a request is a single fenced block, so ordinary JSON in a reply is never
 *    executed as a tool call;
 *  - [extract] refuses a truncated block, an empty block and more than one
 *    block, because an ambiguous or partial request must not run;
 *  - [strip] removes the block from the visible reply, so the transcript shows
 *    the answer rather than the request;
 *  - [observation] formats the *real* result that is fed back as the next user
 *    turn. Nothing the model writes is treated as a result.
 *
 * Pure Kotlin, no Android types, unit-tested on the JVM.
 */
object ToolProtocol {

    /** Opening fence. The language tag keeps it distinct from ordinary code blocks. */
    const val FENCE_OPEN = "```littlebit-tool"

    const val FENCE_CLOSE = "```"

    /**
     * Tool rounds allowed per user turn. One round is enough for calculator
     * work and keeps the second prefill bounded; a tool that needs chained
     * calls would otherwise multiply the turn's cost silently.
     */
    const val MAX_ROUNDS = 1

    /** Prefix of the user turn that carries a result back to the model. */
    const val OBSERVATION_PREFIX = "Tool result"

    /** Instruction appended to an observation so a round cannot loop. */
    const val OBSERVATION_INSTRUCTION =
        "Use this observation to answer the user's previous message. Do not request another tool."

    /**
     * System-prompt fragment describing the protocol. Returns an empty string
     * when no tool is registered, so a build with tools removed does not tell
     * the model about a capability it does not have.
     */
    fun systemHint(tools: Collection<ToolOrchestrator.ToolSpec>): String {
        if (tools.isEmpty()) return ""
        return buildString {
            append("Tools: you may request at most one tool per reply. ")
            append("Write the request only as a fenced block on its own lines:\n")
            append(FENCE_OPEN).append('\n')
            append("""{"tool": "<id>", "args": {<arguments>}}""").append('\n')
            append(FENCE_CLOSE).append('\n')
            append("Available tools:\n")
            for (tool in tools) {
                append("- ").append(tool.id)
                if (tool.sensitive) append(" (needs the user's approval)")
                append(": ")
                append(
                    tool.params.joinToString(", ") { param ->
                        val kind = param.kind.name.lowercase()
                        param.name + ": " + kind + if (param.required) "" else " (optional)"
                    }.ifEmpty { "no arguments" },
                )
                append('\n')
            }
            append("Never write a result yourself: the app runs the tool and returns the observation. ")
            append("Request a tool only when it is actually needed to answer.")
        }
    }

    /**
     * Returns the JSON payload of the single tool block in [reply], or null when
     * there is no complete, unambiguous block.
     *
     * A truncated fence (no closing marker), an empty body and a second block
     * all return null: an incomplete request must never be executed, and two
     * blocks would make the follow-up turn depend on execution order.
     */
    fun extract(reply: String): String? {
        val open = reply.indexOf(FENCE_OPEN)
        if (open < 0) return null
        if (reply.indexOf(FENCE_OPEN, open + FENCE_OPEN.length) >= 0) return null
        val bodyStart = reply.indexOf('\n', open)
        if (bodyStart < 0) return null
        val close = reply.indexOf(FENCE_CLOSE, bodyStart + 1)
        if (close < 0) return null
        return reply.substring(bodyStart + 1, close).trim().takeIf { it.isNotEmpty() }
    }

    /**
     * [reply] without any tool block. Text before and after the block is kept,
     * so an explanation the model wrote around the request is not lost. An
     * unterminated fence drops the remainder: there is no reliable way to tell
     * prose from a partial request.
     */
    fun strip(reply: String): String {
        val out = StringBuilder()
        var index = 0
        while (true) {
            val open = reply.indexOf(FENCE_OPEN, index)
            if (open < 0) {
                out.append(reply, index, reply.length)
                break
            }
            out.append(reply, index, open)
            val bodyStart = reply.indexOf('\n', open)
            if (bodyStart < 0) break
            val close = reply.indexOf(FENCE_CLOSE, bodyStart + 1)
            if (close < 0) break
            index = close + FENCE_CLOSE.length
        }
        return out.toString().trim()
    }

    /**
     * The next user turn: one line per step, clamped with
     * [ToolCallBudget.clampResult] so a large result cannot blow the context
     * window after the prompt was measured.
     */
    fun observation(steps: List<ToolOrchestrator.Step>): String {
        val lines = steps.map { step ->
            when (step) {
                is ToolOrchestrator.Step.Ran ->
                    "$OBSERVATION_PREFIX (${step.toolId}): ${step.result}"
                is ToolOrchestrator.Step.Refused ->
                    "$OBSERVATION_PREFIX (${step.toolId ?: "none"}): ${step.refusal.message}"
            }
        }
        val body = lines.joinToString("\n").ifEmpty { "$OBSERVATION_PREFIX: the tool did not run." }
        return ToolCallBudget.clampResult("$body\n$OBSERVATION_INSTRUCTION")
    }

    /** True when [reply] contains at least one complete tool block. */
    fun hasRequest(reply: String): Boolean = extract(reply) != null
}
