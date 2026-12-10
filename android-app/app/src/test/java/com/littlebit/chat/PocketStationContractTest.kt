package com.littlebit.chat

import com.littlebit.chat.pocket.PocketPhase
import com.littlebit.chat.pocket.PocketRole
import com.littlebit.chat.pocket.PocketSnapshot
import com.littlebit.chat.pocket.PocketStationClient
import com.littlebit.chat.pocket.PocketWorker
import com.littlebit.chat.pocket.PocketWorkerCodec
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

    // ---------------------------------------------------------------- persistence

    @Test
    fun `a paired worker survives the prefs round trip`() {
        val workers = listOf(
            PocketWorker(id = "w-1", name = "Pixel 8", host = "192.168.1.4", port = 51234, paired = true),
            PocketWorker(id = "w-2", name = "", host = "10.0.0.7", port = 1, paired = true),
        )
        assertEquals(workers, PocketWorkerCodec.decode(PocketWorkerCodec.encode(workers)))
    }

    @Test
    fun `separators and non-ascii in a device name cannot split a record`() {
        val worker = PocketWorker(
            id = "w|1",
            name = "Pixel | Küche 🔥",
            host = "fe80::1",
            port = 65535,
            paired = true,
        )
        assertEquals(listOf(worker), PocketWorkerCodec.decode(PocketWorkerCodec.encode(listOf(worker))))
    }

    @Test
    fun `a corrupt stored line is dropped without losing the paired workers`() {
        val good = PocketWorker(id = "w", name = "Worker", host = "10.0.0.2", port = 9, paired = true)
        val raw = PocketWorkerCodec.encode(listOf(good)) + "\nnot-base64|AAAA\n|||\n"
        assertEquals(listOf(good), PocketWorkerCodec.decode(raw))
    }

    @Test
    fun `a stored worker with an impossible port is rejected`() {
        assertTrue(PocketWorkerCodec.decode(PocketWorkerCodec.encode(listOf(
            PocketWorker(id = "w", name = "n", host = "h", port = 0, paired = true),
        ))).isEmpty())
        assertTrue(PocketWorkerCodec.decode(PocketWorkerCodec.encode(listOf(
            PocketWorker(id = "w", name = "n", host = "h", port = 70_000, paired = true),
        ))).isEmpty())
    }

    @Test
    fun `no stored list decodes to no workers`() {
        assertTrue(PocketWorkerCodec.decode(null).isEmpty())
        assertTrue(PocketWorkerCodec.decode("").isEmpty())
        assertTrue(PocketWorkerCodec.decode("   \n  ").isEmpty())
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
