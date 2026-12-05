package com.littlebit.chat.ui.rich

/** Inline HTTPS links, with balanced URL parentheses and untouched destinations. */
internal object MarkdownLinks {
    data class Match(val link: RichSpec.Link, val end: Int)

    fun at(text: String, start: Int): Match? {
        val markdown = text[start] == '['
        val autolink = text[start] == '<'
        val labelEnd = if (markdown) text.indexOf(']', start + 1) else -1
        val startOfDestination = when {
            markdown && labelEnd > start + 1 && text.getOrNull(labelEnd + 1) == '(' -> labelEnd + 2
            markdown -> return null
            autolink -> start + 1
            else -> start
        }
        if (!markdown && !autolink && start > 0 && text[start - 1].isLetterOrDigit()) return null
        val angledDestination = markdown && text.getOrNull(startOfDestination) == '<'
        val urlStart = startOfDestination + if (angledDestination) 1 else 0
        if (!text.startsWith("https://", urlStart, ignoreCase = true)) return null
        var end = urlStart
        var parentheses = 0
        while (end < text.length && end - urlStart <= RichSpecParser.MAX_URL_CHARS) {
            val ch = text[end]
            if (ch.isWhitespace() || ch in "<>\"`" || ch == ']' && parentheses == 0) break
            if (ch == '(') parentheses++
            if (ch == ')') {
                if (parentheses == 0) break
                parentheses--
            }
            end++
        }
        if (parentheses != 0) return null
        if (!markdown && !autolink) {
            while (end > urlStart && text[end - 1] in ".,;:!?") end--
        }
        var after = end
        if (autolink || angledDestination) {
            if (text.getOrNull(after) != '>') return null
            after++
        }
        if (markdown) {
            while (text.getOrNull(after) == ' ') after++
            if (text.getOrNull(after) == '"') {
                val titleEnd = text.indexOf('"', after + 1)
                if (titleEnd < 0 || '\n' in text.substring(after, titleEnd)) return null
                after = titleEnd + 1
                while (text.getOrNull(after) == ' ') after++
            }
            if (text.getOrNull(after) != ')') return null
            after++
        }
        val raw = text.substring(urlStart, end)
        val safe = RichSpecParser.safeHttpsUrl(raw) ?: return null
        val title = if (markdown) text.substring(start + 1, labelEnd) else raw
        return Match(RichSpec.Link(safe, title, ""), after)
    }
}
