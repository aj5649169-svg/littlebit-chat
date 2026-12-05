package com.littlebit.chat.data

import com.littlebit.chat.engine.BenchmarkScore
import com.littlebit.chat.plugins.ToolCallBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T43: the window division a measured prompt receives. */
class PromptAllocationTest {

    @Test
    fun `prompt and reply reserve are always protected`() {
        val plan = PromptBudget.allocation(contextCapacity = 4096, promptTokens = 900, historyTokens = 4000)
        assertEquals(900, plan.prompt)
        assertTrue(plan.output >= PromptBudget.MIN_OUTPUT_RESERVE)
        assertTrue(plan.used <= 4096)
        assertTrue(plan.overflow > 0)
    }

    @Test
    fun `notes are capped at a quarter of the free window`() {
        val plan = PromptBudget.allocation(contextCapacity = 4096, promptTokens = 100, noteTokens = 5000)
        assertEquals((4096 - 100 - plan.output) / PromptBudget.NOTES_SHARE_DIVISOR, plan.notes)
    }

    @Test
    fun `an oversized prompt reports used above the window instead of dropping it`() {
        val plan = PromptBudget.allocation(contextCapacity = 1024, promptTokens = 1200, historyTokens = 50)
        assertEquals(0, plan.history)
        assertEquals(0, plan.notes)
        assertEquals(50, plan.overflow)
        assertTrue(plan.used > 1024)
    }

    @Test
    fun `unknown capacity never rejects the turn`() {
        val plan = PromptBudget.allocation(contextCapacity = 0, promptTokens = 700)
        assertEquals(700, plan.prompt)
        assertEquals(0, plan.output)
    }

    @Test
    fun `empty history has no overflow`() {
        assertEquals(0, PromptBudget.allocation(8192, 300).overflow)
    }
}

/** T46: one turn cannot call tools without bound. */
class ToolCallBudgetTest {

    @Test
    fun `blank input is refused`() {
        val decision = ToolCallBudget.decide("calculator", "   ", 0)
        assertEquals(ToolCallBudget.Decision.Reject(ToolCallBudget.Refusal.EMPTY), decision)
    }

    @Test
    fun `input past the limit is refused instead of truncated`() {
        val decision = ToolCallBudget.decide("calculator", "1+".repeat(200), 0)
        assertEquals(ToolCallBudget.Decision.Reject(ToolCallBudget.Refusal.TOO_LONG), decision)
    }

    @Test
    fun `the per-turn cap refuses the next call`() {
        val decision = ToolCallBudget.decide("calculator", "1+1", ToolCallBudget.MAX_CALLS_PER_TURN)
        assertEquals(ToolCallBudget.Decision.Reject(ToolCallBudget.Refusal.BUDGET), decision)
    }

    @Test
    fun `an allowed call is trimmed and a long result is clamped`() {
        val decision = ToolCallBudget.decide("calculator", "  2+2 ", 0)
        assertTrue(decision is ToolCallBudget.Decision.Run)
        assertEquals("2+2", (decision as ToolCallBudget.Decision.Run).call.input)
        val clamped = ToolCallBudget.clampResult("x".repeat(ToolCallBudget.MAX_RESULT_CHARS * 2))
        assertTrue(clamped.endsWith(ToolCallBudget.CLAMP_MARKER))
        assertTrue(clamped.length <= ToolCallBudget.MAX_RESULT_CHARS)
        assertEquals("4", ToolCallBudget.clampResult("4"))
    }
}

/** T48: benchmark numbers reduce to one comparable score. */
class BenchmarkScoreTest {

    @Test
    fun `no measurement scores zero`() {
        assertEquals(0, BenchmarkScore.of(0.0, 128))
        assertEquals(0, BenchmarkScore.of(Double.NaN, 128))
        assertEquals(0, BenchmarkScore.of(10.0, 0))
    }

    @Test
    fun `score rises with throughput and is bounded`() {
        val slow = BenchmarkScore.of(2.0, 128)
        val fast = BenchmarkScore.of(40.0, 128)
        assertTrue(fast > slow)
        assertTrue(BenchmarkScore.of(1_000.0, 128) <= BenchmarkScore.MAX)
        assertFalse(BenchmarkScore.label(0) == BenchmarkScore.label(fast))
    }

    @Test
    fun `short runs are scaled down because warm-up dominates them`() {
        assertTrue(BenchmarkScore.of(20.0, 4) < BenchmarkScore.of(20.0, 256))
    }
}
