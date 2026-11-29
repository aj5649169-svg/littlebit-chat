package com.littlebit.chat

import com.littlebit.chat.engine.TokenEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Script-aware token estimation. */
class TokenEstimatorTest {

    @Test
    fun `empty and whitespace text is free`() {
        assertEquals(0, TokenEstimator.estimate(""))
        assertEquals(0, TokenEstimator.estimate("   \n\t "))
    }

    @Test
    fun `any real text costs at least one token`() {
        assertEquals(1, TokenEstimator.estimate("a"))
        assertEquals(1, TokenEstimator.estimate("x"))
    }

    @Test
    fun `latin text follows the four character rule`() {
        // 400 Latin characters are about 100 tokens.
        val text = "a".repeat(400)
        assertEquals(100, TokenEstimator.estimate(text))
        assertEquals(25, TokenEstimator.estimate("a".repeat(100)))
    }

    @Test
    fun `cjk costs more than latin for the same character count`() {
        val latin = "a".repeat(40)
        val cjk = "東".repeat(40)
        assertTrue(TokenEstimator.estimate(cjk) > TokenEstimator.estimate(latin))
        // Roughly one token per glyph: 40 glyphs are not free.
        assertTrue(TokenEstimator.estimate(cjk) >= 28)
    }

    @Test
    fun `devanagari sits between latin and cjk`() {
        val latin = "a".repeat(40)
        val indic = "क".repeat(40)
        val cjk = "東".repeat(40)
        val indicTokens = TokenEstimator.estimate(indic)
        assertTrue(indicTokens > TokenEstimator.estimate(latin))
        assertTrue(indicTokens < TokenEstimator.estimate(cjk))
    }

    @Test
    fun `code is denser than prose`() {
        val prose = "the quick brown fox jumps over the lazy dog again and keeps running"
        val code = "const f = (a, b) => { if (a > b) { return [a, b]; } return [b, a]; }"
        // Compared per character: syntax splits into more tokens than words do.
        val proseDensity = TokenEstimator.estimate(prose).toDouble() / prose.length
        val codeDensity = TokenEstimator.estimate(code).toDouble() / code.length
        assertTrue("$codeDensity > $proseDensity", codeDensity > proseDensity)
        // And a fenced block never reads as nearly free.
        assertTrue(TokenEstimator.estimate(code) >= TokenEstimator.estimate(prose))
    }

    @Test
    fun `mixed scripts are not dominated by the densest one`() {
        val mixed = "Hello कामना 東 morning"
        assertTrue(TokenEstimator.estimate(mixed) > 3)
        assertTrue(TokenEstimator.estimate(mixed) < 64)
    }

    @Test
    fun `a predominantly cjk string is reported as such`() {
        assertTrue(TokenEstimator.isPredominantlyCjk("東京都に住んでいます"))
        assertFalse(TokenEstimator.isPredominantlyCjk("plain english text here"))
        assertFalse(TokenEstimator.isPredominantlyCjk(""))
    }

    @Test
    fun `an estimate never regresses for the same input`() {
        val text = "A design token, a paddable row, and an amber glow."
        assertEquals(TokenEstimator.estimate(text), TokenEstimator.estimate(text))
    }

    @Test
    fun `script ranges classify their endpoints`() {
        assertTrue(TokenEstimator.isLatin('a'))
        assertTrue(TokenEstimator.isLatin('A'))
        assertTrue(TokenEstimator.isIndic('क'))
        assertFalse(TokenEstimator.isIndic('a'))
        assertTrue(TokenEstimator.isCjk('東'))
        assertTrue(TokenEstimator.isCjk('あ'))
        assertTrue(TokenEstimator.isCjk('한'))
        assertFalse(TokenEstimator.isCjk('a'))
    }

    @Test
    fun `supplementary cjk glyphs count as cjk`() {
        // U+20000 is a surrogate pair, so it must be read as one code point.
        val glyph = "\uD840\uDC00"
        assertTrue(TokenEstimator.isCjk(0x20000))
        assertEquals(1, TokenEstimator.estimate(glyph))
        assertTrue(TokenEstimator.isPredominantlyCjk(glyph))
    }
}