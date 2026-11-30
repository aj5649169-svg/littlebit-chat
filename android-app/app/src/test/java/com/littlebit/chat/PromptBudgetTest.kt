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
    fun `the truncation marker is the documented sentence`() {
        assertEquals("\n[...truncated to fit context window]", PromptBudget.TRUNCATION_MARKER)
    }
}
