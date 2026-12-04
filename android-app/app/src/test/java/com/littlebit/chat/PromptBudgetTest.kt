package com.littlebit.chat

import com.littlebit.chat.data.PromptBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CTX-01/CTX-05: the pre-flight budget, including the 512-token tight-RAM cap
 * the Realme P3 Ultra reported (`Context 0 / 512`).
 */
class PromptBudgetTest {

    @Test
    fun `reply headroom is a quarter of the window up to 256`() {
        assertEquals(128, PromptBudget.replyHeadroom(512))
        assertEquals(256, PromptBudget.replyHeadroom(1024))
        assertEquals(256, PromptBudget.replyHeadroom(4096))
        assertEquals(0, PromptBudget.replyHeadroom(0))
    }

    @Test
    fun `the 512 token cap keeps enough room for a real answer`() {
        val budget = PromptBudget.promptBudget(512)
        assertEquals(384, budget)
        // The old floor reserved only 64 tokens at this size.
        assertTrue(PromptBudget.replyHeadroom(512) > 64)
    }

    @Test
    fun `a normal window is the window minus 256`() {
        assertEquals(2048 - 256, PromptBudget.promptBudget(2048))
        assertEquals(8192 - 256, PromptBudget.promptBudget(8192))
    }

    @Test
    fun `an unknown capacity never truncates`() {
        assertEquals(Int.MAX_VALUE, PromptBudget.promptBudget(0))
        assertEquals(Int.MAX_VALUE, PromptBudget.promptBudget(-8))
    }

    @Test
    fun `a tiny window still gets a positive budget`() {
        assertTrue(PromptBudget.promptBudget(2) >= 1)
        assertTrue(PromptBudget.promptBudget(5) >= 1)
    }

    @Test
    fun `allocation reports history that does not fit as overflow`() {
        // 512 window, 128 reply reserve, prompt 300 -> 84 free tokens for notes+history.
        val plan = PromptBudget.allocation(512, promptTokens = 300, noteTokens = 0, historyTokens = 400)
        assertEquals(128, plan.output)
        assertEquals(84, plan.history)
        assertEquals(400 - 84, plan.overflow)
        assertTrue(plan.used <= 512)
    }

    @Test
    fun `pinned notes take at most a quarter of the free window`() {
        val plan = PromptBudget.allocation(1024, promptTokens = 200, noteTokens = 900, historyTokens = 0)
        val free = 1024 - 200 - plan.output
        assertTrue(plan.notes <= free / PromptBudget.NOTES_SHARE_DIVISOR)
        assertEquals(0, plan.overflow)
    }

    @Test
    fun `an oversized prompt is never dropped and leaves no history room`() {
        val plan = PromptBudget.allocation(512, promptTokens = 600, noteTokens = 50, historyTokens = 50)
        assertEquals(600, plan.prompt)
        assertEquals(0, plan.history)
        assertEquals(0, plan.notes)
        assertEquals(50, plan.overflow)
        assertTrue(plan.used > 512)
    }

    @Test
    fun `the truncation marker is the documented sentence`() {
        assertEquals("\n[...truncated to fit context window]", PromptBudget.TRUNCATION_MARKER)
    }

    @Test
    fun `matches shared T43 context allocation vectors`() {
        val fixture = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) { it.parentFile }
            .take(6)
            .map { java.io.File(it, "rust/littlebit-core/tests/fixtures/t43_context_vectors.csv") }
            .firstOrNull { it.isFile }
        requireNotNull(fixture) { "t43_context_vectors.csv not found" }

        var checked = 0
        for (rawLine in fixture.readLines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split(",")
            assertEquals(11, cols.size)
            val name = cols[0]
            val got = PromptBudget.allocation(
                contextCapacity = cols[1].toInt(),
                promptTokens = cols[2].toInt(),
                noteTokens = cols[3].toInt(),
                historyTokens = cols[4].toInt(),
            )
            assertEquals("$name prompt", cols[5].toInt(), got.prompt)
            assertEquals("$name notes", cols[6].toInt(), got.notes)
            assertEquals("$name history", cols[7].toInt(), got.history)
            assertEquals("$name output", cols[8].toInt(), got.output)
            assertEquals("$name overflow", cols[9].toInt(), got.overflow)
            assertEquals("$name used", cols[10].toInt(), got.used)
            checked++
        }
        assertTrue(checked >= 5)
    }
}
