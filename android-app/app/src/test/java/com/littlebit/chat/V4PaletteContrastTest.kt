package com.littlebit.chat

import com.littlebit.chat.ui.theme.V4Hex
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * WCAG contrast for the approved token pairs.
 *
 * The design system claims specific ratios; this test computes them from the
 * shipped ARGB values so a palette edit cannot silently break readability. It
 * is deliberately independent of Compose: only integer maths runs here.
 */
class V4PaletteContrastTest {

    private fun channel(argb: Int, shift: Int): Double {
        val value = ((argb shr shift) and 0xFF) / 255.0
        return if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(argb: Int): Double =
        0.2126 * channel(argb, 16) + 0.7152 * channel(argb, 8) + 0.0722 * channel(argb, 0)

    private fun contrast(foreground: Int, background: Int): Double {
        val a = luminance(foreground)
        val b = luminance(background)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    @Test
    fun constructivistInkOnCanvasIsAtLeastFourteenToOne() {
        val ratio = contrast(V4Hex.LightOnSurface, V4Hex.LightBackground)
        assertTrue("ink on drafting steel was $ratio", ratio >= 14.0)
    }

    @Test
    fun constructivistPrimaryAndMutedLabelsPassAa() {
        assertTrue(contrast(V4Hex.LightPrimary, V4Hex.LightBackground) >= 4.5)
        assertTrue(contrast(V4Hex.LightOnSurfaceVariant, V4Hex.LightBackground) >= 4.5)
        assertTrue(contrast(V4Hex.LightOnPrimary, V4Hex.LightPrimary) >= 4.5)
    }

    @Test
    fun monolithInkAndVoltPassTheHighestTier() {
        val ink = contrast(V4Hex.DarkOnSurface, V4Hex.DarkBackground)
        val volt = contrast(V4Hex.DarkPrimary, V4Hex.DarkBackground)
        assertTrue("bone white on obsidian was $ink", ink >= 15.0)
        assertTrue("acid volt on obsidian was $volt", volt >= 15.0)
    }

    @Test
    fun monolithMutedLabelsStillPassAa() {
        val muted = contrast(V4Hex.DarkOnSurfaceVariant, V4Hex.DarkBackground)
        assertTrue("muted label contrast was $muted", muted >= 4.5)
    }

    @Test
    fun filledStatusSurfacesCarryWhiteTextAtAa() {
        for (status in listOf(V4Hex.LightSuccess, V4Hex.LightWarning, V4Hex.LightError)) {
            assertTrue(contrast(0xFFFFFFFF.toInt(), status) >= 4.5)
        }
    }

    @Test
    fun telemetryOnLowestSurfaceStaysReadable() {
        assertTrue(contrast(V4Hex.DarkOnSurface, V4Hex.DarkSurfaceLowest) >= 15.0)
        assertTrue(contrast(V4Hex.LightOnSurface, V4Hex.LightSurfaceLowest) >= 14.0)
        // A hairline is structural, not text: it only has to be distinguishable.
        assertTrue(abs(luminance(V4Hex.LightOutlineVariant) - luminance(V4Hex.LightBackground)) > 0.0)
    }
}
