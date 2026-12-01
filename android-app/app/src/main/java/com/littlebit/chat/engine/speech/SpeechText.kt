package com.littlebit.chat.engine.speech

/**
 * Speech-specific text preparation on top of [com.littlebit.chat.engine.TtsTextSanitizer].
 *
 * The sanitiser removes Markdown and reasoning blocks; this object then makes
 * the remaining prose pleasant to listen to (symbols and ellipses spoken as
 * words) and cuts it into short clauses so neural synthesis can start playing
 * before the whole reply is generated.
 */
object SpeechText {

    /** Longest clause handed to the synthesiser in one piece. */
    const val MAX_CLAUSE = 240

    private val TERMINAL = Regex("(?<=[.!?…])\\s+")
    /** Commas, semicolons, colons and dashes are acceptable clause boundaries. */
    private val CLAUSE_BREAK = Regex("(?<=[,;:])\\s+")
    private val ABBREVIATIONS = listOf("e.g.", "i.e.", "etc.", "Mr.", "Mrs.", "Ms.", "Dr.", "vs.", "St.")
    private val WHITESPACE = Regex("[ \\t]+")
    private val NEWLINES = Regex("\\n{2,}")

    private val REPLACEMENTS = listOf(
        " & " to " and ",
        " = " to " equals ",
        " + " to " plus ",
        " -> " to " to ",
        "→" to " to ",
        "≈" to " approximately ",
        "×" to " times ",
        "—" to ", ",
        "–" to ", ",
        "%" to " percent",
        "№" to " number ",
        "\u00A0" to " ",
    )

    /** Normalises prose for any backend: no markup leftovers, no bare symbols. */
    fun normalize(text: String): String {
        var out = text
        for ((from, to) in REPLACEMENTS) out = out.replace(from, to)
        out = out.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        out = WHITESPACE.replace(out, " ")
        out = NEWLINES.replace(out, ". ")
        out = out.replace(Regex("\\s+([,;:.!?])"), "$1")
        return out.trim()
    }

    /**
     * Splits normalised prose into speakable clauses of at most [max]
     * characters. Sentence punctuation wins; a sentence longer than [max] is
     * broken at commas or, failing that, at the last space that fits.
     */
    fun clauses(text: String, max: Int = MAX_CLAUSE): List<String> {
        val limit = max.coerceAtLeast(48)
        val clean = normalize(text)
        if (clean.isEmpty()) return emptyList()

        val out = ArrayList<String>()
        for (sentence in balancedSentences(clean)) {
            for (part in splitLong(sentence, limit)) {
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) out.add(trimmed)
            }
        }
        return out
    }

    private fun balancedSentences(text: String): List<String> {
        val result = ArrayList<String>()
        var start = 0
        for (match in TERMINAL.findAll(text)) {
            val candidate = text.substring(start, match.range.first)
            if (candidate.isEmpty()) continue
            if (endsWithAbbreviation(candidate)) continue
            result.add(candidate)
            start = match.range.last + 1
        }
        if (start < text.length) result.add(text.substring(start))
        return result
    }

    private fun endsWithAbbreviation(text: String): Boolean {
        val tail = text.takeLast(8).trim()
        return ABBREVIATIONS.any { tail.endsWith(it) }
    }

    private fun splitLong(sentence: String, limit: Int): List<String> {
        if (sentence.length <= limit) return listOf(sentence)

        val pieces = ArrayList<String>()
        var rest = sentence
        while (rest.length > limit) {
            var cut = -1
            for (match in CLAUSE_BREAK.findAll(rest)) {
                if (match.range.first >= limit) break
                cut = match.range.first
            }
            if (cut <= 0) {
                cut = rest.lastIndexOf(' ', limit)
            }
            if (cut <= 0) cut = limit
            pieces.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) pieces.add(rest)
        return pieces
    }
}
