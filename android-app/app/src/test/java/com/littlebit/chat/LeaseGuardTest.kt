package com.littlebit.chat

import com.littlebit.chat.engine.withOwnedLease
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CHAT-02: a pre-warm claims the engine lease and only then reaches fallible
 * work. A cancellation that lands at that moment used to escape the cleanup
 * boundary (the lease was acquired before the `try`), leaving the engine owned
 * by a dead coroutine and the thread count at 2.
 */
class LeaseGuardTest {

    @Test
    fun `no lease means no body and no cleanup`() = runBlocking {
        var entered = false
        var cleaned = false
        val result = withOwnedLease(
            lease = null,
            before = { entered = true },
            cleanup = { cleaned = true },
        ) {
            "unreachable"
        }
        assertNull(result)
        assertFalse(entered)
        assertFalse(cleaned)
    }

    @Test
    fun `a released lease always restores settings even when the body fails`() = runBlocking {
        var cleaned = 0
        val failure = runCatching {
            withOwnedLease(lease = "engine", before = {}, cleanup = { cleaned++ }) {
                throw IllegalStateException("native failure")
            }
        }
        assertEquals("native failure", failure.exceptionOrNull()?.message)
        assertEquals(1, cleaned)
    }

    @Test
    fun `cancellation landing at acquisition still releases the lease`() = runBlocking {
        var cleaned = 0
        var reachedBody = false
        val job = launch {
            val self = currentCoroutineContext().job
            withOwnedLease(
                lease = "engine",
                // The job is cancelled while the lease is held but before the
                // body reaches native code - the exact CHAT-02 window.
                before = { self.cancel() },
                cleanup = { cleaned++ },
            ) {
                reachedBody = true
                ensureActive()
            }
        }
        job.join()
        assertTrue(reachedBody)
        assertEquals(1, cleaned)
        assertTrue(job.isCancelled)
    }

    @Test
    fun `cleanup runs exactly once on the success path`() = runBlocking {
        var cleaned = 0
        val value = withOwnedLease(lease = "engine", before = {}, cleanup = { cleaned++ }) {
            "tokens"
        }
        assertEquals("tokens", value)
        assertEquals(1, cleaned)
    }
}
