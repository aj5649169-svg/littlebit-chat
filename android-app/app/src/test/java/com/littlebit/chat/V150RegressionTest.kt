package com.littlebit.chat

import com.littlebit.chat.studio.ImageProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.0 progress regressions that do not need Android or a native engine.
 *
 * Image progress must stay monotonic across the sampling → VAE → done handoff,
 * never rewinding to `Step 1 / 5` or back to weight loading.
 */
class V150RegressionTest {

    @Test
    fun `sampling label keeps the requested denominator`() {
        assertEquals("Step 5 / 5", ImageProgress.samplingLabel(5, 5, 5))
        assertEquals("Step 1 / 5", ImageProgress.samplingLabel(1, 5, 5))
        // A loader callback must never be rendered as a step.
        assertFalse(ImageProgress.isSampling(1, 686, 5))
    }

    @Test
    fun `tracker goes sampling to vae without rewinding`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        val atStep = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 5, 5, 5))
        assertEquals("Step 5 / 5", atStep.first)
        val stepFraction = atStep.second

        val decode = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_VAE, 5, 5, 5))
        assertEquals("Decoding VAE…", decode.first)
        assertTrue(decode.second >= stepFraction)

        // The GPU→CPU fallback replays the loader; the UI must not fall back with it.
        val lazyLoad = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 1, 686, 5))
        assertFalse(lazyLoad.first.startsWith("Loading weights"))
        assertFalse(lazyLoad.first == "Step 1 / 5")
        assertTrue(lazyLoad.second >= decode.second)
    }

    @Test
    fun `vae callback phase never leaves the decode phase`() {
        assertEquals(
            ImageProgress.PHASE_VAE,
            ImageProgress.callbackPhase(ImageProgress.PHASE_VAE, 1, 686, 5),
        )
    }

    @Test
    fun `sampler counters never leak into the decode label`() {
        // Native leaves the final sampler counters in the snapshot when it enters
        // the decode phase; those are steps, not tiles.
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 20, 20, 20))
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 0, 0, 5))
    }
}
