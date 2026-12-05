package com.littlebit.chat

import com.littlebit.chat.engine.vision.MultimodalBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T47: the per-turn visual budget and its stage diagnostics are pure Kotlin
 * and run on the JVM. Decode and convert timings are reported separately so
 * the slow stage is identifiable in the log.
 */
class MultimodalBudgetTest {

    @Test
    fun `an image at exactly the pixel ceiling fits and one pixel more does not`() {
        assertTrue(MultimodalBudget.fits(1024, 1024))
        assertFalse(MultimodalBudget.fits(1025, 1024))
    }

    @Test
    fun `images below the minimum edge are refused`() {
        assertFalse(MultimodalBudget.fits(31, 512))
        assertFalse(MultimodalBudget.fits(512, 31))
        assertTrue(MultimodalBudget.fits(32, 32))
    }

    @Test
    fun `pixel product does not overflow for large edges`() {
        // 100_000 x 100_000 overflows Int; the budget must still refuse it.
        assertFalse(MultimodalBudget.fits(100_000, 100_000))
    }

    @Test
    fun `describe reports decode and convert stages separately`() {
        val line = MultimodalBudget.describe(896, 672, decodeMs = 41L, convertMs = 7L)
        assertEquals("decode=41ms convert=7ms px=896x672=602112 ok", line)
    }

    @Test
    fun `describe marks an over-budget image and keeps the single-stage default`() {
        val line = MultimodalBudget.describe(2048, 2048, decodeMs = 90L)
        assertEquals("decode=90ms convert=0ms px=2048x2048=4194304 over-budget", line)
    }

    @Test
    fun `describeStages lists stages in order and clamps negative durations to zero`() {
        val line = MultimodalBudget.describeStages(
            "tts",
            listOf("synth" to 120L, "play" to -5L),
        )
        assertEquals("tts synth=120ms play=0ms", line)
    }
}
