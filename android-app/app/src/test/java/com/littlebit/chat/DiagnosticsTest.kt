package com.littlebit.chat

import com.littlebit.chat.data.DiagnosticTrace
import com.littlebit.chat.data.Diagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 03: the offline trace is bounded, ordered and content-free. */
class DiagnosticsTest {

    @Test
    fun `events keep insertion order and a monotonic sequence`() {
        val trace = DiagnosticTrace(capacity = 8)
        trace.add(1_000, 10, "chat-1", "send_tap", "gate=READY")
        trace.add(2_000, 20, "chat-1", "completed", "tokens=4")
        val records = trace.snapshot()
        assertEquals(2, records.size)
        assertEquals("SEND_TAP", records[0].event)
        assertEquals("COMPLETED", records[1].event)
        assertTrue(records[1].sequence > records[0].sequence)
        assertTrue(records[0].wallClockMs < records[1].wallClockMs)
    }

    @Test
    fun `capacity keeps the newest events only`() {
        val trace = DiagnosticTrace(capacity = 3)
        repeat(6) { index -> trace.add(index.toLong(), index.toLong(), "image-1", "step", "n=$index") }
        val records = trace.snapshot()
        assertEquals(3, records.size)
        assertEquals("n=5", records.last().detail)
        assertFalse(records.any { it.detail == "n=0" })
    }

    @Test
    fun `newlines and overlong details are flattened`() {
        val trace = DiagnosticTrace()
        trace.add(0, 0, "chat-1", "failure", "line one\nline two\t" + "x".repeat(400))
        val detail = trace.snapshot().single().detail
        assertFalse(detail.contains('\n'))
        assertFalse(detail.contains('\t'))
        assertTrue(detail.length <= 240)
        assertTrue(detail.startsWith("line one line two"))
    }

    @Test
    fun `format is one readable line per event`() {
        val trace = DiagnosticTrace()
        trace.add(0, 1_500, "chat-1", "send_accepted", "session=abc")
        trace.add(0, 2_000, "chat-1", "completed", "tokens=4")
        val text = trace.format()
        assertEquals(2, text.lines().filter { it.isNotBlank() }.size)
        assertTrue(text.contains("chat-1 SEND_ACCEPTED"))
        assertTrue(text.contains("  1.500s"))
        assertTrue(text.contains("COMPLETED · tokens=4"))
    }

    @Test
    fun `clearing resets both the events and the sequence`() {
        val trace = DiagnosticTrace()
        trace.add(0, 0, "chat-1", "tap")
        trace.clear()
        assertEquals(0, trace.size())
        val next = trace.add(0, 0, "chat-2", "tap")
        assertEquals(1L, next.sequence)
    }

    @Test
    fun `failure labels carry the type and an app line but never the message`() {
        val failure = IllegalStateException("prompt=secret /data/user/0/private")
        val label = Diagnostics.describeFailure(failure)
        assertTrue(label.startsWith("IllegalStateException"))
        assertTrue(label.contains("DiagnosticsTest.kt"))
        assertFalse(label.contains("secret"))
        assertFalse(label.contains("/data/user"))
    }

    @Test
    fun `sanitize strips whitespace runs and keeps a bounded label`() {
        assertEquals("a b c", DiagnosticTrace.sanitize("  a \n b\t c  "))
        assertEquals(240, DiagnosticTrace.sanitize("y".repeat(500)).length)
    }
}
