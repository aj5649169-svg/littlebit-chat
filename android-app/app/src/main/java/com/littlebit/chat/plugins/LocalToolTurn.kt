package com.littlebit.chat.plugins

import com.littlebit.chat.engine.ThinkBlocks

/** Policy shared by prompt assembly and tool execution for a local text turn. */
internal object LocalToolTurn {
    private val arithmeticQuestion = Regex(
        """^(?:(?:please\s+)?(?:calculate|compute|evaluate|solve)\s+|what(?:\s+is|'s)\s+)?([0-9+*/().\s−×÷-]+)[?=]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val liveTopic = Regex(
        """\b(?:current|live|latest|today(?:'s)?|right now)\b.{0,45}\b(?:weather|forecast|news|price|score|traffic)\b|\b(?:weather|forecast|news|price|score|traffic)\b.{0,45}\b(?:today|right now)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val codeRequest = Regex("""\b(?:code|program|script|function|python|kotlin|c\+\+)\b""", RegexOption.IGNORE_CASE)

    const val OFFLINE_ANSWER = "I can’t check live information in Offline edition."
    private const val ANSWER_DIRECTLY = "Answer the original user message directly. Use ordinary text or code. Do not request any tools."

    fun requiresLiveData(text: String): Boolean = liveTopic.containsMatchIn(text) && !codeRequest.containsMatchIn(text)

    fun calculatorExpression(text: String): String? {
        if (text.length > ToolCallBudget.MAX_INPUT_CHARS || '\n' in text) return null
        val expression = arithmeticQuestion.matchEntire(text.trim().removeSuffix("."))?.groupValues?.get(1) ?: return null
        val normalized = normalize(expression)
        if (normalized.none { it in "+-*/" }) return null
        return normalized.takeIf { runCatching { evaluateArithmetic(it) }.isSuccess }
    }

    private fun normalize(expression: String): String =
        expression.filterNot(Char::isWhitespace).replace('−', '-').replace('×', '*').replace('÷', '/')

    fun cleanReply(raw: String, hideObservation: Boolean): String {
        val cleaned = ToolProtocol.strip(raw)
        if (!hideObservation) return cleaned
        val visible = cleaned.lineSequence().filterNot { line ->
            val text = line.trim()
            text.startsWith("Tool result (calculator):") || text == ToolProtocol.OBSERVATION_INSTRUCTION
        }.joinToString("\n")
        return visible.trim()
    }

    fun visibleReply(cleaned: String, fallback: String, stopped: Boolean): String = when {
        ThinkBlocks.strip(cleaned).isNotBlank() -> cleaned
        stopped -> ""
        else -> fallback
    }

    data class FollowUp(val instruction: String, val fallback: String = "")

    /**
     * The caller supplies only the visible answer portion. A good answer wins
     * immediately, and a failed or disabled request gets one plain reply pass.
     */
    suspend fun followUp(
        answer: String,
        expression: String?,
        isActive: () -> Boolean,
    ): FollowUp? {
        if (!isActive() || ToolProtocol.strip(answer).isNotBlank()) return null
        val request = ToolProtocol.extract(answer)
        if (request == null || expression == null) return FollowUp(ANSWER_DIRECTLY)
        val tools = ToolOrchestrator.builtinTools
        val parsed = ToolOrchestrator.parseRequest(request, tools) as? ToolOrchestrator.Parsed.Ok
        if (parsed?.toolId != "calculator" || normalize(parsed.args.string("expression")) != expression) {
            return FollowUp(ANSWER_DIRECTLY)
        }
        val trace = ToolOrchestrator.runTurn(
            requests = listOf(request),
            tools = tools,
            approver = ToolOrchestrator.ToolApprover { _, _ -> false },
            isCancelled = { !isActive() },
        )
        if (trace.cancelled || !isActive()) return null
        val ran = trace.steps.singleOrNull() as? ToolOrchestrator.Step.Ran ?: return FollowUp(ANSWER_DIRECTLY)
        return FollowUp(ToolProtocol.observation(listOf(ran)), ran.result)
    }
}
