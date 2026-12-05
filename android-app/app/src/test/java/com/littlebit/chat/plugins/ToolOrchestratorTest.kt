package com.littlebit.chat.plugins

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T46: model-requested tools are validated, approved and bounded before they run. */
class ToolOrchestratorTest {

    private val calc = ToolOrchestrator.ToolSpec(
        id = "calc",
        params = listOf(ToolOrchestrator.Param("expression", ToolOrchestrator.Kind.STRING)),
    )
    private val note = ToolOrchestrator.ToolSpec(
        id = "note",
        params = listOf(
            ToolOrchestrator.Param("text", ToolOrchestrator.Kind.STRING),
            ToolOrchestrator.Param("urgent", ToolOrchestrator.Kind.BOOLEAN, required = false),
        ),
        sensitive = true,
    )
    private val tools = mapOf(
        "calc" to ToolOrchestrator.Tool(calc) { args -> "=${args.string("expression")}" },
        "note" to ToolOrchestrator.Tool(note) { "saved" },
    )
    private val deny = ToolOrchestrator.ToolApprover { _, _ -> false }
    private val allow = ToolOrchestrator.ToolApprover { _, _ -> true }

    private fun refusal(step: ToolOrchestrator.Step) =
        (step as ToolOrchestrator.Step.Refused).refusal

    @Test
    fun `a well-formed request for a registered tool runs`() = runBlocking {
        val trace = ToolOrchestrator.runTurn(
            listOf("""{"tool":"calc","args":{"expression":"2+2"}}"""), tools, deny,
        )
        assertEquals(
            listOf(ToolOrchestrator.Step.Ran("calc", "=2+2")),
            trace.steps,
        )
        assertFalse(trace.cancelled)
    }

    @Test
    fun `truncated or trailing-garbage JSON is malformed and never runs`() = runBlocking {
        val truncated = ToolOrchestrator.runTurn(listOf("""{"tool":"calc","args":{"expression":"2+"""), tools, deny)
        val trailing = ToolOrchestrator.runTurn(listOf("""{"tool":"calc","args":{"expression":"1"}} extra"""), tools, deny)
        assertEquals(ToolOrchestrator.Refusal.MALFORMED, refusal(truncated.steps.single()))
        assertEquals(ToolOrchestrator.Refusal.MALFORMED, refusal(trailing.steps.single()))
    }

    @Test
    fun `unknown tools and unknown argument keys are rejected`() = runBlocking {
        val unknownTool = ToolOrchestrator.runTurn(listOf("""{"tool":"shell","args":{}}"""), tools, deny)
        val extraKey = ToolOrchestrator.runTurn(
            listOf("""{"tool":"calc","args":{"expression":"1","cmd":"rm"}}"""), tools, deny,
        )
        assertEquals(ToolOrchestrator.Refusal.UNKNOWN_TOOL, refusal(unknownTool.steps.single()))
        assertEquals(ToolOrchestrator.Refusal.BAD_ARGUMENTS, refusal(extraKey.steps.single()))
    }

    @Test
    fun `wrong types and missing required values are rejected, not coerced`() = runBlocking {
        val numberForString = ToolOrchestrator.runTurn(listOf("""{"tool":"calc","args":{"expression":5}}"""), tools, deny)
        val missing = ToolOrchestrator.runTurn(listOf("""{"tool":"calc","args":{}}"""), tools, deny)
        assertEquals(ToolOrchestrator.Refusal.BAD_ARGUMENTS, refusal(numberForString.steps.single()))
        assertEquals(ToolOrchestrator.Refusal.BAD_ARGUMENTS, refusal(missing.steps.single()))
    }

    @Test
    fun `an overlong string argument is refused`() {
        val long = "x".repeat(ToolCallBudget.MAX_INPUT_CHARS + 1)
        val parsed = ToolOrchestrator.parseRequest("""{"tool":"calc","args":{"expression":"$long"}}""", tools)
        assertEquals(ToolOrchestrator.Refusal.BAD_ARGUMENTS, (parsed as ToolOrchestrator.Parsed.Bad).refusal)
    }

    @Test
    fun `a model-written approval flag does not authorise a sensitive tool`() = runBlocking {
        val trace = ToolOrchestrator.runTurn(
            listOf("""{"tool":"note","args":{"text":"hi"},"approved":true}"""), tools, deny,
        )
        assertEquals(ToolOrchestrator.Refusal.MALFORMED, refusal(trace.steps.single()))
        val unapproved = ToolOrchestrator.runTurn(
            listOf("""{"tool":"note","args":{"text":"hi"}}"""), tools, deny,
        )
        assertEquals(ToolOrchestrator.Refusal.NOT_APPROVED, refusal(unapproved.steps.single()))
    }

    @Test
    fun `a sensitive tool runs only after the user approves`() = runBlocking {
        val trace = ToolOrchestrator.runTurn(
            listOf("""{"tool":"note","args":{"text":"hi","urgent":true}}"""), tools, allow,
        )
        assertEquals(listOf(ToolOrchestrator.Step.Ran("note", "saved")), trace.steps)
    }

    @Test
    fun `the step cap refuses requests past the limit`() = runBlocking {
        val request = """{"tool":"calc","args":{"expression":"1"}}"""
        val trace = ToolOrchestrator.runTurn(List(ToolOrchestrator.MAX_STEPS + 2) { request }, tools, deny)
        assertEquals(ToolOrchestrator.MAX_STEPS, trace.steps.count { it is ToolOrchestrator.Step.Ran })
        assertEquals(ToolOrchestrator.Refusal.STEP_LIMIT, refusal(trace.steps.last()))
    }

    @Test
    fun `cancellation stops the turn at a step boundary`() = runBlocking {
        val request = """{"tool":"calc","args":{"expression":"1"}}"""
        var checks = 0
        val trace = ToolOrchestrator.runTurn(List(3) { request }, tools, deny, isCancelled = { ++checks > 1 })
        assertTrue(trace.cancelled)
        assertEquals(1, trace.steps.size)
    }

    @Test
    fun `a slow tool is stopped by the turn timeout`() = runBlocking {
        val slow = mapOf(
            "calc" to ToolOrchestrator.Tool(calc) {
                kotlinx.coroutines.delay(ToolOrchestrator.TURN_TIMEOUT_MS * 2)
                "late"
            },
        )
        val trace = ToolOrchestrator.runTurn(
            listOf("""{"tool":"calc","args":{"expression":"1"}}"""), slow, deny,
        )
        assertEquals(ToolOrchestrator.Refusal.TIMEOUT, refusal(trace.steps.last()))
    }

    @Test
    fun `a failing tool becomes a refusal and a huge result is clamped`() = runBlocking {
        val failing = mapOf(
            "calc" to ToolOrchestrator.Tool(calc) { error("boom") },
        )
        val failed = ToolOrchestrator.runTurn(
            listOf("""{"tool":"calc","args":{"expression":"1"}}"""), failing, deny,
        )
        assertEquals(ToolOrchestrator.Refusal.FAILED, refusal(failed.steps.single()))

        val huge = mapOf("calc" to ToolOrchestrator.Tool(calc) { "y".repeat(ToolCallBudget.MAX_RESULT_CHARS * 3) })
        val ran = ToolOrchestrator.runTurn(
            listOf("""{"tool":"calc","args":{"expression":"1"}}"""), huge, deny,
        ).steps.single() as ToolOrchestrator.Step.Ran
        assertTrue(ran.result.length <= ToolCallBudget.MAX_RESULT_CHARS)
        assertTrue(ran.result.endsWith(ToolCallBudget.CLAMP_MARKER))
    }
}
