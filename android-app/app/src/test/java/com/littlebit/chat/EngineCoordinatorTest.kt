package com.littlebit.chat

import com.littlebit.chat.engine.EngineCoordinator
import com.littlebit.chat.engine.EngineCoordinator.Engine
import com.littlebit.chat.engine.EngineCoordinator.Result
import com.littlebit.chat.engine.RustCore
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

    // ------------------------------------------------------------- regressions

    @Test
    fun `only an exact success code counts as success`() {
        // CORE-01: the native bridge answers 1 for success, 0 for a refusal and
        // -1 when it cannot be reached at all. Code that tested `!= 0` read that
        // -1 as success, so a caller whose lease was never granted believed it
        // was allowed to release the engine.
        assertTrue(RustCore.ownerFlag(1))
        assertFalse(RustCore.ownerFlag(0))
        assertFalse(RustCore.ownerFlag(-1))
        assertFalse(RustCore.ownerFlag(2))
    }

    @Test
    fun `unreadable authority is busy rather than idle`() {
        // CORE-02: this handle has no native core behind it in a JVM test, so
        // every ownership read fails. A failed read is *unknown*, and unknown must
        // never be reported as "free" — that is how a second engine starts on top
        // of a lease that is still in use.
        val coordinator = EngineCoordinator(EngineCoordinator.Native(4_242L))
        assertTrue(coordinator.isBusyFor(Engine.LLM, "chat-1"))
        assertTrue(coordinator.inUse())
        assertFalse(coordinator.release(EngineCoordinator.Lease(Engine.LLM, "chat-1")))
        assertFalse(coordinator.beginUse(EngineCoordinator.Lease(Engine.LLM, "chat-1")))
        assertNull(coordinator.current())
    }

    @Test
    fun `a failing acquire never hands out an engine`() {
        // CORE-02 continued: the same unreadable authority must refuse to grant.
        val coordinator = EngineCoordinator(EngineCoordinator.Native(4_242L))
        val result = coordinator.acquire(Engine.IMAGE, "image-1")
        assertTrue(result is Result.Denied)
        assertEquals(EngineCoordinator.Denial.BUSY, (result as Result.Denied).reason)
    }

    @Test
    fun `a refused image use never begins on a lease the image does not own`() {
        // CTRL-01: ChatViewModel ignored the Boolean from beginUse and rendered
        // anyway. When the chat engine still owns the device, the image lease is
        // not granted, so the render must not touch native memory: beginUse must
        // refuse, and the chat lease must stay intact and releasable afterwards.
        val coordinator = EngineCoordinator()
        val chat = granted(coordinator.acquire(Engine.LLM, "chat-1"))
        val denied = coordinator.acquire(Engine.IMAGE, "image-1")
        assertTrue(denied is Result.Denied)
        assertFalse(coordinator.beginUse(EngineCoordinator.Lease(Engine.IMAGE, "image-1")))
        assertFalse(coordinator.inUse())
        assertTrue(coordinator.owns(chat))
        assertTrue(coordinator.release(chat))
        assertNull(coordinator.current())
    }

    @Test
    fun `a refused image release stays releasable once its open use ends`() {
        // Deferred recovery: an image lease whose release was refused (open use)
        // must still be releasable later, which ChatViewModel retries on every
        // release path, not only on the next chat claim.
        val coordinator = EngineCoordinator()
        val image = granted(coordinator.acquire(Engine.IMAGE, "image-1"))
        assertTrue(coordinator.beginUse(image))
        assertFalse(coordinator.release(image))
        assertEquals(Engine.IMAGE, coordinator.current())
        assertTrue(coordinator.endUse(image))
        assertTrue(coordinator.release(image))
        assertNull(coordinator.current())
    }
}
