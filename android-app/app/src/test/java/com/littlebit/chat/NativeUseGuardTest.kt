package com.littlebit.chat

import com.littlebit.chat.engine.NativeUseGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CHAT-04: native memory is only freed when no worker is inside a call, and a
 * free requested during a call is never forgotten.
 */
class NativeUseGuardTest {

    @Test
    fun `free runs immediately when nothing is in use`() {
        val guard = NativeUseGuard()
        assertFalse(guard.inUse())
        assertTrue(guard.requestFree())
        assertFalse(guard.freePending())
    }

    @Test
    fun `free is deferred to the last use`() {
        val guard = NativeUseGuard()
        assertTrue(guard.enter())
        assertTrue(guard.enter())
        assertFalse("a busy engine must not report itself free", guard.requestFree())
        assertTrue(guard.freePending())

        assertFalse("one use still open", guard.exit())
        assertTrue("the last use must run the deferred free", guard.exit())
        assertFalse(guard.freePending())
    }

    @Test
    fun `no native work starts once a free is pending`() {
        val guard = NativeUseGuard()
        guard.enter()
        guard.requestFree()
        assertFalse(guard.enter())
        guard.exit()
    }

    @Test
    fun `a cancelled free lets work start again`() {
        val guard = NativeUseGuard()
        guard.enter()
        guard.requestFree()
        guard.cancelFree()
        assertFalse(guard.freePending())
        guard.exit()
        assertTrue(guard.enter())
        guard.exit()
    }

    @Test
    fun `an unbalanced exit never drives the count negative`() {
        val guard = NativeUseGuard()
        assertFalse(guard.exit())
        assertTrue(guard.requestFree())
        assertFalse(guard.inUse())
    }
}
