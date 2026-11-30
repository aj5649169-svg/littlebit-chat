package com.littlebit.chat

import com.littlebit.chat.ui.SendGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STAB-00 regression: the composer must never drop a tap silently.
 *
 * On the Realme P3 Ultra a loaded `Qwen3 8B` at `Context 0 / 512` ignored every
 * Send tap — no bubble, no reply, no banner — because each guard was a bare
 * `return`. These cover the decision table the ViewModel now renders.
 */
class SendGuardTest {

    /** The exact reported device state: model loaded, tight 512-token context. */
    private fun loadedDraft() = SendGuard.Snapshot(
        hasDraft = true,
        modelLoaded = true,
    )

    @Test
    fun `a loaded model with a draft always sends`() {
        val decision = SendGuard.decide(loadedDraft())
        assertEquals(SendGuard.Gate.READY, decision.gate)
        assertTrue(decision.proceeds)
        assertNull(decision.message)
    }

    @Test
    fun `a remembered model reloads instead of reading as no model`() {
        val decision = SendGuard.decide(
            SendGuard.Snapshot(hasDraft = true, modelLoaded = false, modelRemembered = true),
        )
        assertEquals(SendGuard.Gate.RELOAD, decision.gate)
        assertTrue("the reload path must still reach generation", decision.proceeds)
        assertNull(decision.message)
    }

    @Test
    fun `with nothing loaded and nothing remembered the refusal is explained`() {
        val decision = SendGuard.decide(SendGuard.Snapshot(hasDraft = true, modelLoaded = false))
        assertEquals(SendGuard.Gate.NO_MODEL, decision.gate)
        assertFalse(decision.proceeds)
        assertTrue(decision.message.orEmpty().contains("Model Hub"))
    }

    @Test
    fun `cloud mode sends without a local model`() {
        val decision = SendGuard.decide(
            SendGuard.Snapshot(hasDraft = true, modelLoaded = false, cloudReady = true),
        )
        assertEquals(SendGuard.Gate.READY, decision.gate)
        assertTrue(decision.proceeds)
    }

    @Test
    fun `calculator works with no model loaded`() {
        val decision = SendGuard.decide(
            SendGuard.Snapshot(hasDraft = true, modelLoaded = false, calculatorOnly = true),
        )
        assertEquals(SendGuard.Gate.READY, decision.gate)
    }

    @Test
    fun `a blank composer is not an error`() {
        val decision = SendGuard.decide(SendGuard.Snapshot(hasDraft = false, modelLoaded = true))
        assertEquals(SendGuard.Gate.EMPTY, decision.gate)
        assertFalse(decision.proceeds)
        assertNull(decision.message)
    }

    @Test
    fun `every busy owner names itself and its exit`() {
        val busy = listOf(
            SendGuard.Gate.GENERATING to loadedDraft().copy(generating = true),
            SendGuard.Gate.SUMMARIZING to loadedDraft().copy(summarizing = true),
            SendGuard.Gate.BENCHMARKING to loadedDraft().copy(benchmarking = true),
            SendGuard.Gate.IMAGE_STUDIO to loadedDraft().copy(studioBusy = true),
            SendGuard.Gate.LOADING to loadedDraft().copy(loading = true),
            SendGuard.Gate.RAM_DIALOG to loadedDraft().copy(ramDialog = true),
            SendGuard.Gate.PROMPT_LAB to loadedDraft().copy(promptLab = true),
        )
        for ((gate, snapshot) in busy) {
            val decision = SendGuard.decide(snapshot)
            assertEquals("$gate must own the refusal", gate, decision.gate)
            assertFalse(decision.proceeds)
            assertNotNull("$gate must explain itself", decision.message)
            assertTrue("$gate message", decision.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun `busy gates win over the draft check so text is never stranded`() {
        val decision = SendGuard.decide(
            SendGuard.Snapshot(hasDraft = false, modelLoaded = true, generating = true),
        )
        assertEquals(SendGuard.Gate.GENERATING, decision.gate)
        assertNotNull(decision.message)
    }

    @Test
    fun `benchmark reports a missing model`() {
        assertEquals(
            "Load a model before running a benchmark.",
            SendGuard.benchmarkBlocker(hasModel = false, hasPath = true),
        )
    }

    @Test
    fun `benchmark reports a model without a reusable path`() {
        val message = SendGuard.benchmarkBlocker(hasModel = true, hasPath = false)
        assertNotNull(message)
        assertTrue(message.orEmpty().contains("path"))
    }

    @Test
    fun `benchmark runs when the engine is idle`() {
        assertNull(SendGuard.benchmarkBlocker(hasModel = true, hasPath = true))
    }

    @Test
    fun `benchmark refuses every busy owner with a message`() {
        val blockers = listOf(
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, generating = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, summarizing = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, benchmarking = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, studioBusy = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, loading = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, ramDialog = true),
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, promptLab = true),
        )
        blockers.forEach { assertTrue(it.orEmpty().isNotBlank()) }
    }

    @Test
    fun `a manual KV save refuses a competing send and benchmark truthfully`() {
        val decision = SendGuard.decide(loadedDraft().copy(kvSaving = true))
        assertEquals(SendGuard.Gate.KV_SAVE, decision.gate)
        assertTrue(decision.message.orEmpty().contains("KV cache"))
        assertTrue(
            SendGuard.benchmarkBlocker(hasModel = true, hasPath = true, kvSaving = true)
                .orEmpty().contains("KV cache"),
        )
    }
}
