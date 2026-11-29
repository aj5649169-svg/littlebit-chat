package com.littlebit.chat.engine

/**
 * Script-aware token estimate used when no engine count is available.
 *
 * A flat chars-per-token guess is wrong by a factor of three between English
 * prose, Devanagari and CJK, which made the composer counter meaningless for
 * exactly the users who need it most. This weights per script and adds a code
 * term, and stays stable enough that the number does not jitter as you type.
 */
object TokenEstimator {

    /** Characters per token for Latin text, per OpenAI's own rule of thumb. */
    const val LATIN_CHARS_PER_TOKEN = 4.0

    /** Devanagari and other Indic scripts pack more visually than Latin. */
    const val INDIC_CHARS_PER_TOKEN = 2.5

    /** CJK glyphs are roughly one token each, often more with punctuation. */
    const val CJK_CHARS_PER_TOKEN = 1.4

    /** Code is dense: symbols and identifiers split into more pieces. */
    const val CODE_BUDGET = 0.35

    /** Estimate for [text]; empty text is zero. */
    fun estimate(text: String): Int {
        if (text.isEmpty()) return 0
        var latin = 0
        var indic = 0
        var cjk = 0
        var code = 0
        var other = 0
        for (c in text) {
            // Whitespace is free in every script: spaces between Devanagari
            // words must not look like tokens.
            if (c.isWhitespace()) continue
            when {
                // Syntax characters are counted first: `isLatin` covers every
                // ASCII code point, so a `/` or `=` would otherwise be read as
                // English text and the code term would never fire.
                isCode(c) -> code++
                isLatin(c) -> latin++
                isIndic(c) -> indic++
                isCjk(c) -> cjk++
                else -> other++
            }
        }
        val tokens = latin / LATIN_CHARS_PER_TOKEN +
            indic / INDIC_CHARS_PER_TOKEN +
            cjk / CJK_CHARS_PER_TOKEN +
            code / 2.0 +
            other / LATIN_CHARS_PER_TOKEN
        // Dense code pushes a line of symbols past the visible character count,
        // so a fenced block never reads as nearly free.
        val codeBoost = if (code > 0) 1.0 + code / (latin + indic + cjk + code + 1.0) * CODE_BUDGET else 1.0
        val scaled = (tokens * codeBoost).toInt()
        return scaled.coerceAtLeast(if (text.isNotBlank()) 1 else 0)
    }

    /** True when [text] is mostly CJK, used to pick a display hint. */
    fun isPredominantlyCjk(text: String): Boolean {
        if (text.isEmpty()) return false
        var cjk = 0
        var other = 0
        for (c in text) {
            if (isCjk(c)) cjk++ else if (!c.isWhitespace()) other++
        }
        return cjk > other
    }

    fun isLatin(c: Char): Boolean = c.code < 0x0250

    fun isIndic(c: Char): Boolean = c.code in 0x0900..0x0DFF

    fun isCjk(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF ||
            code in 0xAC00..0xD7AF || code in 0x3400..0x4DBF || code in 0xF900..0xFAFF ||
            code in 0x20000..0x2FA1F
    }

    private val CODE_CHARS = charArrayOf(
    '{', '}', '[', ']', '(', ')', '<', '>', ';', ':', '=', '+', '-', '*', '/', '%',
    '$', '#', '@', '|', '&', '!', '~', '^', '\\', '"', '\'', '_',
)

/** Dense syntax characters that make a line estimate higher than prose. */
    private fun isCode(c: Char): Boolean = c in CODE_CHARS
}