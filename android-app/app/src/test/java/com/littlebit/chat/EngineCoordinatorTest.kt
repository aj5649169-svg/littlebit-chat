package com.littlebit.chat

import com.littlebit.chat.engine.EngineCoordinator
import com.littlebit.chat.engine.EngineCoordinator.Engine
import com.littlebit.chat.engine.EngineCoordinator.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NAT-01: every heavyweight native engine is exclusive. A second engine must
 * be denied rather than loading alongside a running Vulkan/OpenCL workload, and
 * a lease with an open use cannot be released (no free-under-inference).
 */
class EngineCoordinatorTest {

    private fun granted(result: Result): EngineCoordinator.Lease =
        (result as Result.Granted).lease

    @Test
    fun `single owner is granted and visible`() {
        val coordinator = EngineCoordinator()
        val lease = granted(coordinator.acquire(Engine.LLM, "chat-1"))
        assertEquals(Engine.LLM, coordinator.current())
        assertEquals("chat-1", coordinator.currentToken())
        assertTrue(coordinator.owns(lease))
    }

    @Test
    fun `second engine is denied while the first holds the lease`() {
        val coordinator = EngineCoordinator()
        granted(coordinator.acquire(Engine.LLM, "chat-1"))
        val denied = coordinator.acquire(Engine.IMAGE, "image-1")
        assertTrue(denied is Result.Denied)
        denied as Result.Denied
        assertEquals(Engine.LLM, denied.holder)
        assertEquals("chat-1", denied.token)
        assertEquals(EngineCoordinator.Denial.BUSY, denied.reason)
        assertEquals(Engine.IMAGE, coordinator.lastDeniedEngine())
        assertEquals(Engine.LLM, coordinator.current())
    }

    @Test
    fun `same token re-acquires without stealing`() {
        val coordinator = EngineCoordinator()
        val first = granted(coordinator.acquire(Engine.TTS, "tts-1"))
        val again = granted(coordinator.acquire(Engine.TTS, "tts-1"))
        assertEquals(first, again)
        assertTrue(coordinator.owns(first))
    }

    @Test
    fun `lease cannot be released while a native use is open`() {
        val coordinator = EngineCoordinator()
        val lease = granted(coordinator.acquire(Engine.VISION, "vision-1"))
        assertTrue(coordinator.beginUse(lease))
        assertTrue(coordinator.inUse())
        assertFalse(coordinator.release(lease))
        assertEquals(Engine.VISION, coordinator.current())
        assertTrue(coordinator.endUse(lease))
        assertTrue(coordinator.release(lease))
        assertNull(coordinator.current())
    }

    @Test
    fun `stale lease from a previous owner cannot release the new one`() {
        val coordinator = EngineCoordinator()
        val old = granted(coordinator.acquire(Engine.LLM, "chat-1"))
        coordinator.release(old)
        val fresh = granted(coordinator.acquire(Engine.LLM, "chat-2"))
        assertFalse(coordinator.release(old))
        assertTrue(coordinator.owns(fresh))
        assertFalse(coordinator.beginUse(old))
    }

    @Test
    fun `release by a different engine token is rejected`() {
        val coordinator = EngineCoordinator()
        granted(coordinator.acquire(Engine.ASR, "asr-1"))
        assertFalse(coordinator.release(EngineCoordinator.Lease(Engine.ASR, "other")))
        assertFalse(coordinator.release(EngineCoordinator.Lease(Engine.TTS, "asr-1")))
        assertEquals(Engine.ASR, coordinator.current())
    }

    @Test
    fun `reset clears ownership for tests and recovery`() {
        val coordinator = EngineCoordinator()
        granted(coordinator.acquire(Engine.IMAGE, "image-1"))
        coordinator.reset()
        assertNull(coordinator.current())
        assertFalse(coordinator.inUse())
    }
}
