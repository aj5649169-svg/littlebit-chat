package com.littlebit.chat.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T46: the model-facing tool wire format is strict and never executes ambiguous text. */
class ToolProtocolTest {

    private val calc = ToolOrchestrator.ToolSpec(
        id = "calculator",
        params = listOf(ToolOrchestrator.Param("expression", ToolOrchestrator.Kind.STRING)),
    )

    private val block = "```littlebit-tool\n" +
        """{"tool":"calculator","args":{"expression":"2+2"}}""" + "\n```"

    @Test
    fun `the system hint names every tool and the fence`() {
        val hint = ToolProtocol.systemHint(listOf(calc))
        assertTrue(hint.contains(ToolProtocol.FENCE_OPEN))
        assertTrue(hint.contains("calculator"))
        assertTrue(hint.contains("expression"))
        assertTrue(hint.contains("Never"))
    }

    @Test
    fun `no tools means no hint`() {
        assertEquals("", ToolProtocol.systemHint(emptyList()))
    }

    @Test
    fun `a complete block is extracted unchanged`() {
        assertEquals(
            """{"tool":"calculator","args":{"expression":"2+2"}}""",
            ToolProtocol.extract(block),
        )
    }

    @Test
    fun `a reply without a block is not a request`() {
        assertNull(ToolProtocol.extract("4 is the answer."))
        assertFalse(ToolProtocol.hasRequest("plain text"))
    }

    @Test
    fun `a truncated block is never extracted`() {
        val truncated = "```littlebit-tool\n" + """{"tool":"calculator","args":{"expression":"2+2"}}"""
        assertNull(ToolProtocol.extract(truncated))
        // Stripping an unterminated fence must not leave the raw JSON visible.
        assertEquals("Working", ToolProtocol.strip("Working\n$truncated"))
    }

    @Test
    fun `an empty block is not a request`() {
        assertNull(ToolProtocol.extract("```littlebit-tool\n\n```"))
    }

    @Test
    fun `two blocks are ambiguous and neither runs`() {
        val two = block + "\nand\n" + block
        assertNull(ToolProtocol.extract(two))
        // Both are removed from the visible reply.
        assertEquals("and", ToolProtocol.strip(two))
    }

    @Test
    fun `strip keeps the prose around the block`() {
        val reply = "Working on it.\n$block\nDone."
        assertEquals("Working on it.\n\nDone.", ToolProtocol.strip(reply))
    }

    @Test
    fun `a result observation carries the real tool output and the instruction`() {
        val step = ToolOrchestrator.Step.Ran("calculator", "4")
        val text = ToolProtocol.observation(listOf(step))
        assertTrue(text.startsWith("Tool result (calculator): 4"))
        assertTrue(text.endsWith(ToolProtocol.OBSERVATION_INSTRUCTION))
    }

    @Test
    fun `a refusal observation names the refusal instead of inventing a result`() {
        val step = ToolOrchestrator.Step.Refused(
            "calculator",
            ToolOrchestrator.Refusal.NOT_APPROVED,
        )
        val text = ToolProtocol.observation(listOf(step))
        assertTrue(text.contains(ToolOrchestrator.Refusal.NOT_APPROVED.message))
        assertTrue(text.contains("calculator"))
    }

    @Test
    fun `an oversized observation is clamped like any tool result`() {
        val step = ToolOrchestrator.Step.Ran("calculator", "9".repeat(ToolCallBudget.MAX_RESULT_CHARS * 2))
        val text = ToolProtocol.observation(listOf(step))
        assertTrue(text.length <= ToolCallBudget.MAX_RESULT_CHARS)
        assertTrue(text.contains(ToolCallBudget.CLAMP_MARKER.trim()))
        assertTrue(text.endsWith(ToolProtocol.OBSERVATION_INSTRUCTION))
    }
}
