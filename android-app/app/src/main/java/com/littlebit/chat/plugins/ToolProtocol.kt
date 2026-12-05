package com.littlebit.chat.plugins

/** Private protocol for a single, explicitly permitted model tool request. */
object ToolProtocol {
    const val FENCE_OPEN = "```littlebit-tool"
    const val FENCE_CLOSE = "```"
    const val OBSERVATION_PREFIX = "Tool result"
    const val OBSERVATION_INSTRUCTION = "Answer the original user message directly. Do not request another tool."

    private val fence = Regex(" {0,3}(`{3,}|~{3,})(.*)")

    fun systemHint(tools: Collection<ToolOrchestrator.ToolSpec>): String {
        if (tools.none { it.id == "calculator" }) return ""
        return "For this arithmetic question only, optionally return just this calculator request " +
            "with the user's exact numeric expression, then close the fence. Never use it for code or live data.\n" +
            FENCE_OPEN + "\n" +
            """{"tool":"calculator","args":{"expression":"<numeric expression>"}}""" + "\n" + FENCE_CLOSE
    }

    /** Only a standalone, complete control block can request execution. */
    fun extract(reply: String): String? {
        val (visible, requests) = scan(reply.trimEnd())
        return if (visible.isBlank()) requests.singleOrNull()?.takeIf { it.isNotBlank() } else null
    }

    /** Preserve ordinary fences, quoted examples and all text outside control blocks. */
    fun strip(reply: String): String =
        if (FENCE_OPEN in reply) scan(reply).first.trim() else reply

    fun hasRequest(reply: String): Boolean = extract(reply) != null

    private fun scan(reply: String): Pair<String, List<String?>> {
        val visible = mutableListOf<String>()
        val requests = mutableListOf<String?>()
        var marker: String? = null
        var payload: MutableList<String>? = null
        for (line in reply.lineSequence()) {
            val match = fence.matchEntire(line)
            val run = match?.groupValues?.get(1)
            val info = match?.groupValues?.get(2)?.trim()
            val open = marker
            if (open == null) {
                marker = run
                if (line.trim() == FENCE_OPEN && run == FENCE_CLOSE) {
                    payload = mutableListOf()
                } else {
                    visible += line
                }
            } else if (run != null && run.first() == open.first() && run.length >= open.length && info.isNullOrEmpty()) {
                if (payload == null) {
                    visible += line
                } else {
                    requests += payload.joinToString("\n").trim().takeIf { run == FENCE_CLOSE }
                    // A removed control block still separated the surrounding Markdown blocks.
                    visible += ""
                }
                payload = null
                marker = null
            } else if (payload != null) {
                payload += line
            } else {
                visible += line
            }
        }
        if (payload != null) requests += null
        return visible.joinToString("\n") to requests
    }

    fun observation(steps: List<ToolOrchestrator.Step>): String {
        val body = steps.joinToString("\n") { step ->
            when (step) {
                is ToolOrchestrator.Step.Ran -> "$OBSERVATION_PREFIX (${step.toolId}): ${step.result}"
                is ToolOrchestrator.Step.Refused -> "$OBSERVATION_PREFIX (${step.toolId ?: "none"}): ${step.refusal.message}"
            }
        }.ifEmpty { "$OBSERVATION_PREFIX: the tool did not run." }
        val room = ToolCallBudget.MAX_RESULT_CHARS - OBSERVATION_INSTRUCTION.length - 1
        val bounded = if (body.length <= room) body else
            body.take(room - ToolCallBudget.CLAMP_MARKER.length) + ToolCallBudget.CLAMP_MARKER
        return "$bounded\n$OBSERVATION_INSTRUCTION"
    }
}
