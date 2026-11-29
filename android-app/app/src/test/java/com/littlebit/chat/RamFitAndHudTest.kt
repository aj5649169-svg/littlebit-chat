package com.littlebit.chat

import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.data.RamBudgetEstimator.FitTier
import com.littlebit.chat.engine.ReplyTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RamFitAndHudTest {

    private val gb = 1024L * 1024 * 1024
    private val total = 12L * gb

    @Test
    fun `under forty percent is smooth`() {
        assertEquals(FitTier.SMOOTH, RamBudgetEstimator.fitTier(399L, 1_000L))
        assertEquals(FitTier.SMOOTH, RamBudgetEstimator.fitTier(0L, 1_000L))
    }

    @Test
    fun `forty percent and fifty five percent are near swap`() {
        assertEquals(FitTier.NEAR_SWAP, RamBudgetEstimator.fitTier(400L, 1_000L))
        assertEquals(FitTier.NEAR_SWAP, RamBudgetEstimator.fitTier(550L, 1_000L))
    }

    @Test
    fun `above fifty five percent is high stutter risk`() {
        assertEquals(FitTier.HIGH_STUTTER, RamBudgetEstimator.fitTier(551L, 1_000L))
    }

    @Test
    fun `safe headroom is roughly half of physical ram`() {
        val headroom = RamBudgetEstimator.safeHeadroomBytes(total)
        assertTrue(headroom > total * 45 / 100)
        assertTrue(headroom < total * 50 / 100)
        val fit = RamBudgetEstimator.deviceFit(5L * gb, total)
        assertEquals(total, fit.totalBytes)
        assertTrue(fit.fractionOfTotal in 0f..1f)
    }

    @Test
    fun `device fit label and readout are human readable`() {
        val fit = RamBudgetEstimator.deviceFit((4.5 * gb).toLong(), total)
        assertEquals("Near swap limit", fit.tier.label)
        assertTrue(fit.readout.contains("safe headroom"))
    }

    @Test
    fun `hud row shows ttft rate and resident ram`() {
        val timing = ReplyTiming(
            promptTokens = 128,
            promptMs = 500.0,
            tokens = 248,
            genMs = 10_000.0,
            firstMs = 1_200.0,
            used = 128,
            capacity = 4096,
            residentBytes = 3_100_000_000L,
        )
        val hud = timing.hudText()
        assertEquals("1.2s TTFT · 24.8 t/s · 3.1 GB RAM", hud)
    }

    @Test
    fun `hud hides missing telemetry instead of printing zeroes`() {
        val timing = ReplyTiming(0, 0.0, 0, 0.0, 0.0, 0, 0)
        assertEquals("", timing.hudText())
        assertFalse(timing.hudText().contains("0.0"))
    }

    @Test
    fun `short ttft uses milliseconds`() {
        val timing = ReplyTiming(1, 0.0, 1, 1_000.0, 850.0, 1, 10)
        assertEquals("850 ms TTFT · 1.0 t/s", timing.hudText())
    }
}
