package com.littlebit.chat

import com.littlebit.chat.pocket.PocketPhase
import com.littlebit.chat.pocket.PocketRole
import com.littlebit.chat.pocket.PocketSnapshot
import com.littlebit.chat.pocket.PocketStationClient
import com.littlebit.chat.pocket.PocketWorker
import com.littlebit.chat.pocket.pocketBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat only routes a turn to Pocket Station when the snapshot says a
 * distributed session can serve it. Everything else in the integration depends
 * on this gate, so its truth table is pinned here.
 */
class PocketStationContractTest {

    @Test
    fun `chat is ready only with a loaded distributed model`() {
        assertTrue(snapshot(PocketPhase.READY).chatReady)
        // A streaming reply must not flip the composer back to "no model".
        assertTrue(snapshot(PocketPhase.GENERATING).chatReady)
        assertFalse(snapshot(PocketPhase.IDLE).chatReady)
        assertFalse(snapshot(PocketPhase.DISABLED).chatReady)
        assertFalse(snapshot(PocketPhase.LOADING).chatReady)
        assertFalse(snapshot(PocketPhase.FAILED).chatReady)
    }

    @Test
    fun `a model that is not loaded never routes chat`() {
        assertFalse(snapshot(PocketPhase.READY).copy(modelLoaded = false).chatReady)
    }

    @Test
    fun `a loaded model on a phone that can never run the feature is not ready`() {
        assertFalse(snapshot(PocketPhase.READY).copy(supported = false).chatReady)
        assertFalse(snapshot(PocketPhase.READY).copy(enabled = false).chatReady)
        assertFalse(snapshot(PocketPhase.READY).copy(role = PocketRole.WORKER).chatReady)
    }

    @Test
    fun `the default snapshot is disabled and inactive`() {
        val defaults = PocketSnapshot()
        assertFalse(defaults.supported)
        assertFalse(defaults.enabled)
        assertFalse(defaults.chatReady)
        assertEquals(0L, defaults.modelBytes)
        assertTrue(defaults.paired.isEmpty())
        assertTrue(defaults.discovered.isEmpty())
    }

    @Test
    fun `the offline client reports nothing and never claims a model`() {
        val client = PocketStationClient.Unsupported
        assertFalse(client.supported)
        assertFalse(client.state.value.chatReady)
        assertEquals(PocketPhase.DISABLED, client.state.value.phase)
        assertTrue(client.state.value.paired.isEmpty())
    }

    @Test
    fun `byte sizes stay readable for multi-gigabyte weights`() {
        assertEquals("0 B", pocketBytes(0))
        assertEquals("12 B", pocketBytes(12))
        assertEquals("1.5 GiB", pocketBytes(3L * 1024 * 1024 * 1024 / 2))
        assertEquals("512.0 MiB", pocketBytes(512L * 1024 * 1024))
    }

    @Test
    fun `a paired worker is keyed by its stable device id`() {
        val worker = PocketWorker(
            id = "worker-1",
            name = "Pixel",
            host = "192.168.1.4",
            port = 51234,
            paired = true,
        )
        assertEquals("worker-1", worker.id)
        assertTrue(worker.paired)
    }

    private fun snapshot(phase: PocketPhase) = PocketSnapshot(
        supported = true,
        enabled = true,
        role = PocketRole.MAIN,
        phase = phase,
        paired = listOf(
            PocketWorker(id = "w", name = "Worker", host = "192.168.1.4", port = 51234, paired = true),
        ),
        modelLoaded = true,
        modelName = "qwen.gguf",
        modelBytes = 1024L,
    )
}
