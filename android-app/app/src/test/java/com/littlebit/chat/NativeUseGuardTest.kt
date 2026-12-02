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
    fun `no work starts while an immediate free is running`() {
        val guard = NativeUseGuard()
        assertTrue(guard.requestFree())
        assertFalse("the guard stays closed until the free completes", guard.enter())
        guard.freeFinished()
        assertTrue(guard.enter())
        guard.exit()
    }

    @Test
    fun `no work starts between the last exit and the deferred free`() {
        val guard = NativeUseGuard()
        guard.enter()
        guard.requestFree()
        assertTrue(guard.exit())
        assertFalse("freeing native state must not race a new call", guard.enter())
        guard.freeFinished()
        assertTrue(guard.enter())
    }

    @Test
    fun `an unbalanced exit never drives the count negative`() {
        val guard = NativeUseGuard()
        assertFalse(guard.exit())
        assertTrue(guard.requestFree())
        assertFalse(guard.inUse())
    }
}
