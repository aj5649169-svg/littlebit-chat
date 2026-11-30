package com.littlebit.chat

import com.littlebit.chat.engine.KvCachePolicy
import com.littlebit.chat.engine.KvCacheSaveOwnership
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * REG-07-01: a 1.88 GB SD run is irrelevant here — these tests pin the chat
 * rule that made the device stall: no reply may schedule a disk KV write, the
 * old default-on population starts disabled, and a running native write keeps
 * ownership until it actually exits.
 */
class KvCachePolicyTest {

    @Test
    fun `new installs and the legacy default-on population are disabled`() {
        assertFalse(KvCachePolicy.DEFAULT_DISK_PERSISTENCE)
        assertFalse(KvCachePolicy.migrateStored(null))
    }

    @Test
    fun `an explicit user value survives migration`() {
        assertTrue(KvCachePolicy.migrateStored(true))
        assertFalse(KvCachePolicy.migrateStored(false))
    }

    @Test
    fun `a completed reply never schedules a save`() {
        assertFalse(KvCachePolicy.automaticSaveAfterTurn())
    }

    @Test
    fun `manual save requires an enabled cache, a loaded model and an idle engine`() {
        assertTrue(KvCachePolicy.manualSaveAllowed(enabled = true, modelLoaded = true, idle = true))
        assertFalse(KvCachePolicy.manualSaveAllowed(enabled = false, modelLoaded = true, idle = true))
        assertFalse(KvCachePolicy.manualSaveAllowed(enabled = true, modelLoaded = false, idle = true))
        assertFalse(KvCachePolicy.manualSaveAllowed(enabled = true, modelLoaded = true, idle = false))
    }

    @Test
    fun `a running native write keeps ownership until it exits`() {
        val ownership = KvCacheSaveOwnership()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val writer = Thread {
            val ticket = requireNotNull(ownership.begin())
            started.countDown()
            finish.await(5, TimeUnit.SECONDS)
            ownership.release(ticket)
        }
        writer.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertTrue(ownership.owned())
        // The fake blocking writer still owns the engine: no second save.
        assertNull(ownership.begin())
        finish.countDown()
        writer.join(5_000)
        assertFalse(ownership.owned())
        assertNotNull("a save may start after the native call returned", ownership.begin())
    }

    @Test
    fun `a stale ticket cannot release the live owner`() {
        val ownership = KvCacheSaveOwnership()
        val stale = requireNotNull(ownership.begin())
        assertTrue(ownership.release(stale))
        val live = requireNotNull(ownership.begin())
        assertFalse(ownership.release(stale))
        assertFalse(ownership.release(0L))
        assertTrue(ownership.owned())
        assertTrue(ownership.release(live))
        assertFalse(ownership.owned())
    }
}
