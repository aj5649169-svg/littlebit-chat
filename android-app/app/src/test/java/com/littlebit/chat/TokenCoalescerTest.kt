package com.littlebit.chat

import com.littlebit.chat.engine.TokenCoalescer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenCoalescerTest {

    @Test
    fun `first token publishes immediately`() {
        val coalescer = TokenCoalescer()
        coalescer.reset("Hello")
        assertEquals("Hello world", coalescer.append(" world", nowMs = 1_000L))
        assertFalse(coalescer.hasPending)
    }

    @Test
    fun `tokens inside the 32 ms window are batched in order`() {
        val coalescer = TokenCoalescer()
        coalescer.reset()
        assertEquals("a", coalescer.append("a", nowMs = 0L))
        assertNull(coalescer.append("b", nowMs = 10L))
        assertNull(coalescer.append("c", nowMs = 31L))
        assertTrue(coalescer.hasPending)
        assertEquals("abcd", coalescer.append("d", nowMs = 32L))
        assertFalse(coalescer.hasPending)
    }

    @Test
    fun `completion flushes the pending tail immediately`() {
        val coalescer = TokenCoalescer()
        coalescer.reset("seed")
        coalescer.append(" one", nowMs = 100L)
        assertNull(coalescer.append(" two", nowMs = 110L))
        assertEquals("seed one two", coalescer.flush())
        assertNull(coalescer.flush())
    }

    @Test
    fun `a cancel flush returns the latest partial reply`() {
        val coalescer = TokenCoalescer()
        coalescer.reset()
        coalescer.append("partial", nowMs = 0L)
        coalescer.append(" reply", nowMs = 5L)
        assertEquals("partial reply", coalescer.text())
        assertEquals("partial reply", coalescer.flush())
    }

    @Test
    fun `reset drops the previous run`() {
        val coalescer = TokenCoalescer()
        coalescer.reset("old")
        coalescer.append(" text", nowMs = 0L)
        coalescer.reset("new")
        assertEquals("new", coalescer.text())
        assertFalse(coalescer.hasPending)
        assertEquals("new token", coalescer.append(" token", nowMs = 1L))
    }

    @Test
    fun `appendAndDrainDelta returns only new text per flush window and drains tail`() {
        val coalescer = TokenCoalescer()
        coalescer.reset()
        assertEquals("a", coalescer.appendAndDrainDelta("a", nowMs = 0L))
        assertNull(coalescer.appendAndDrainDelta("b", nowMs = 10L))
        assertNull(coalescer.appendAndDrainDelta("c", nowMs = 20L))
        assertEquals("bc", coalescer.drainPendingDelta())
        assertEquals("", coalescer.drainPendingDelta())
        assertEquals("d", coalescer.appendAndDrainDelta("d", nowMs = 30L))
        assertNull(coalescer.appendAndDrainDelta("e", nowMs = 40L))
        assertEquals("ef", coalescer.appendAndDrainDelta("f", nowMs = 70L))
        assertEquals("abcdef", coalescer.text())
    }
}
