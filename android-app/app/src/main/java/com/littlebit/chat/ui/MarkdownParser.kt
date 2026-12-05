package com.littlebit.chat.ui

/**
 * Single-pass Markdown reader for streamed replies.
 *
 * Replaces the previous per-character re-parse: an accumulating reply used to be
 * re-rendered from scratch on every token, which is quadratic in reply length
 * and shows up as a stutter on long generations.
 *
 * The parser is pure Kotlin and pure value data, so it is unit-testable and
 * free to construct on the composable thread.
 */
object MarkdownParser {

    /** One rendered block. */
    sealed interface Block {
        data class Paragraph(val text: String) : Block
        data class Heading(val level: Int, val text: String) : Block
        data class Bullet(val items: List<ListItem>) : Block
        data class Numbered(val items: List<ListItem>) : Block
        data class TaskList(val items: List<ListItem>) : Block
        data class CodeBlock(val language: String, val code: String) : Block
        data class Quote(val text: String) : Block
        data class Rule(val text: String) : Block
    }

    /** One list row: `- item`, `1. item`, `- [x] item`. */
    data class ListItem(val text: String, val checked: Boolean? = null)

    /** Inline spans for one block, already split into runs. */
    sealed interface Span {
        data class Plain(val text: String) : Span
        data class Bold(val text: String) : Span
        data class Italic(val text: String) : Span
        data class Strike(val text: String) : Span
        data class InlineCode(val text: String) : Span
        data class Link(val url: String, val label: String) : Span
    }

    /** Splits [markdown] into blocks. One pass, no regex backtracking. */
    fun parse(markdown: String): List<Block> {
        val blocks = ArrayList<Block>()
        val lines = markdown.split('\n')
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trimEnd()
            if (trimmed.isBlank()) {
                index++
                continue
            }
            if (trimmed.trimStart().startsWith("```")) {
                val fence = trimmed.trimStart().takeWhile { it == '`' }.length
                val language = trimmed.trimStart().drop(fence).trim()
                val code = ArrayList<String>()
                index++
                while (index < lines.size) {
                    val body = lines[index].trimEnd()
                    // A closing fence may be longer than the opener but must
                    // carry nothing else: "```not-a-close" is still code.
                    val marker = body.trimStart().takeWhile { it == '`' }
                    if (marker.length >= fence && body.trimStart().drop(marker.length).isBlank()) {
                        index++
                        break
                    }
                    code.add(body)
                    index++
                }
                blocks.add(Block.CodeBlock(language, code.joinToString("\n")))
                continue
            }
            if (isRule(trimmed)) {
                blocks.add(Block.Rule(""))
                index++
                continue
            }
            val heading = headingLevel(trimmed)
            if (heading > 0) {
                blocks.add(Block.Heading(heading, trimmed.drop(heading).trimStart()))
                index++
                continue
            }
            if (trimmed.trimStart().startsWith("> ")) {
                val quote = ArrayList<String>()
                while (index < lines.size && lines[index].trimEnd().trimStart().startsWith("> ")) {
                    quote.add(lines[index].trimEnd().trimStart().removePrefix("> "))
                    index++
                }
                blocks.add(Block.Quote(quote.joinToString("\n")))
                continue
            }
            if (isBullet(trimmed) || isNumbered(trimmed)) {
                val items = ArrayList<ListItem>()
                val numbered = isNumbered(trimmed)
                val tasks = ArrayList<Boolean?>()
                while (index < lines.size) {
                    val body = lines[index].trimEnd()
                    if (isBullet(body) || isNumbered(body)) {
                        val marker = if (isBullet(body)) body.trimStart().drop(1)
                        else body.trimStart().dropWhile { !it.isWhitespace() }
                        val raw = marker.trimStart()
                        val task = taskState(raw)
                        if (task != null) tasks.add(task) else tasks.add(null)
                        items.add(
                            ListItem(
                                text = raw.removePrefix("[ ] ").removePrefix("[x] ").removePrefix("[X] ").trim(),
                                checked = task,
                            ),
                        )
                        index++
                    } else {
                        break
                    }
                }
                val block = when {
                    tasks.all { it != null } && tasks.isNotEmpty() -> Block.TaskList(items)
                    numbered -> Block.Numbered(items)
                    else -> Block.Bullet(items)
                }
                blocks.add(block)
                continue
            }
            // Paragraph: everything up to the next blank line or block start.
            val paragraph = ArrayList<String>()
            while (index < lines.size) {
                val body = lines[index].trimEnd()
                if (body.isBlank() || body.trimStart().startsWith("```") || isRule(body) ||
                    headingLevel(body) > 0 || isBullet(body) || isNumbered(body) ||
                    body.trimStart().startsWith("> ")
                ) {
                    break
                }
                paragraph.add(body)
                index++
            }
            if (paragraph.isNotEmpty()) blocks.add(Block.Paragraph(paragraph.joinToString("\n")))
        }
        return blocks
    }

    /**
     * Splits [markdown] into `stable` text and `tail` text.
     *
     * The split is the last blank line outside an open code fence, so the
     * already-finished blocks can be memoized and only the tail re-parses.
     */
    fun splitStablePrefix(markdown: String): Pair<String, String> {
        if (markdown.isEmpty()) return "" to ""
        val lines = markdown.split('\n')
        var fenceChar: Char? = null
        var fenceLen = 0
        var inMathBlock = false
        var lastBlankOutside = -1
        for (index in lines.indices) {
            val trimmed = lines[index].trimStart()
            val marker = trimmed.firstOrNull()
            val run = if (marker == '`' || marker == '~') trimmed.takeWhile { it == marker }.length else 0
            if (fenceChar == null && !inMathBlock && run >= 3 &&
                (marker != '`' || trimmed.indexOf('`', run) < 0)
            ) {
                fenceChar = marker
                fenceLen = run
                continue
            }
            if (fenceChar != null && marker == fenceChar && run >= fenceLen &&
                trimmed.drop(run).isBlank()
            ) {
                fenceChar = null
                fenceLen = 0
                continue
            }
            if (fenceChar == null) {
                if (!inMathBlock && (trimmed == "$$" || trimmed == "\\[" ||
                        (trimmed.startsWith("$$") && !trimmed.drop(2).trimEnd().endsWith("$$")))
                ) {
                    inMathBlock = true
                    continue
                }
                if (inMathBlock && (trimmed == "$$" || trimmed == "\\]" || trimmed.endsWith("$$"))) {
                    inMathBlock = false
                    continue
                }
            }
            if (fenceChar == null && !inMathBlock && lines[index].isBlank()) {
                lastBlankOutside = index
            }
        }
        if (lastBlankOutside < 0) return "" to markdown
        val stable = lines.subList(0, lastBlankOutside).joinToString("\n")
        // The tail starts on the content line after the blank, so it never
        // begins with a stray newline.
        val tail = lines.subList((lastBlankOutside + 1).coerceAtMost(lines.size), lines.size)
            .joinToString("\n")
        return stable to tail
    }

    /**
     * Blocks for [markdown] with stable-prefix memoization.
     *
     * The finished blocks are keyed by their source text, so a growing stream
     * only re-parses the tail that [splitStablePrefix] hands back.
     */
    fun parseStream(markdown: String, memo: MutableMap<String, List<Block>>): List<Block> =
        parseStream(markdown, memo) { parse(it) }

    /**
     * [parseStream] for a caller that renders its own block type.
     *
     * Only the growing tail is re-parsed: the stable prefix is parsed once per
     * distinct value and then reused from [memo]. Streaming UI code uses this so
     * the renderer keeps its richer block set (tables, math) while finished
     * blocks are never handed to [parse] again.
     */
    fun <T> parseStream(
        markdown: String,
        memo: MutableMap<String, List<T>>,
        parse: (String) -> List<T>,
    ): List<T> {
        val (stable, tail) = splitStablePrefix(markdown)
        if (stable.isEmpty()) return if (tail.isEmpty()) emptyList() else parse(tail)
        val parsed = memo[stable] ?: parse(stable).also {
            if (memo.size > MAX_MEMO) memo.clear()
            memo[stable] = it
        }
        return if (tail.isEmpty()) parsed else parsed + parse(tail)
    }

    /** Bounded cache size keeps the memo from growing without limit. */
    const val MAX_MEMO = 32

    /** True when [markdown] ends inside an unterminated code fence. */
    fun isInsideFence(markdown: String): Boolean {
        // Tracks the backtick run, not the opening line: a fence closes on the
        // same marker count, so ` ```kotlin ` closes with ` ``` `.
        var fenceLength = 0
        for (raw in markdown.split('\n')) {
            val trimmed = raw.trimStart()
            val backticks = trimmed.takeWhile { it == '`' }.length
            if (fenceLength == 0 && backticks >= 3) {
                fenceLength = backticks
                continue
            }
            if (fenceLength > 0 && backticks >= fenceLength) fenceLength = 0
        }
        return fenceLength > 0
    }

    private fun isRule(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3) return false
        val char = trimmed[0]
        return (char == '-' || char == '*' || char == '_') && trimmed.all { it == char }
    }

    private fun headingLevel(line: String): Int {
        val trimmed = line.trimStart()
        var count = 0
        while (count < trimmed.length && trimmed[count] == '#') count++
        return if (count in 1..6 && count < trimmed.length && trimmed[count] == ' ') count else 0
    }

    private fun isBullet(line: String): Boolean {
        val trimmed = line.trimStart()
        if (trimmed.length < 2) return false
        if (trimmed[0] != '-' && trimmed[0] != '*' && trimmed[0] != '+') return false
        return trimmed[1] == ' '
    }

    private fun isNumbered(line: String): Boolean {
        val trimmed = line.trimStart()
        var index = 0
        while (index < trimmed.length && trimmed[index].isDigit()) index++
        return index > 0 && index + 1 < trimmed.length && trimmed[index] == '.' && trimmed[index + 1] == ' '
    }

    private fun taskState(text: String): Boolean? = when {
        text.startsWith("[ ] ") -> false
        text.startsWith("[x] ") || text.startsWith("[X] ") -> true
        else -> null
    }

    /**
     * Splits [text] into inline spans: `**bold**`, `*italic*`, `~~strike~~`,
     * `` `code` `` and bare autolinks. Unclosed markers stay literal.
     */
    fun spans(text: String): List<Span> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Span>()
        val plain = StringBuilder()
        var index = 0
        fun flush() {
            if (plain.isNotEmpty()) {
                out.add(Span.Plain(plain.toString()))
                plain.clear()
            }
        }
        while (index < text.length) {
            val rest = text.length - index
            val c = text[index]
            if (c == '`') {
                val close = text.indexOf('`', index + 1)
                if (close > index + 1) {
                    flush()
                    out.add(Span.InlineCode(text.substring(index + 1, close)))
                    index = close + 1
                    continue
                }
            }
            if (rest >= 4 && text.startsWith("**", index)) {
                val close = text.indexOf("**", index + 2)
                if (close > index + 2) {
                    flush()
                    out.add(Span.Bold(text.substring(index + 2, close)))
                    index = close + 2
                    continue
                }
            }
            if (rest >= 2 && text.startsWith("~~", index)) {
                val close = text.indexOf("~~", index + 2)
                if (close > index + 2) {
                    flush()
                    out.add(Span.Strike(text.substring(index + 2, close)))
                    index = close + 2
                    continue
                }
            }
            if (c == '*' && rest >= 2 && text[index + 1] != ' ') {
                val close = text.indexOf('*', index + 1)
                if (close > index + 1) {
                    flush()
                    out.add(Span.Italic(text.substring(index + 1, close)))
                    index = close + 1
                    continue
                }
            }
            if (c == 'h' || c == 'H') {
                val link = matchUrl(text, index)
                if (link != null) {
                    flush()
                    out.add(link)
                    // The label and the url are the same string; count it once
                    // so text after the link survives and excluded trailing
                    // punctuation is picked up by the next iteration.
                    index += link.url.length
                    continue
                }
            }
            plain.append(c)
            index++
        }
        flush()
        return out
    }

    /** Matches a bare `https://…` or `http://…` autolink at [index]. */
    private fun matchUrl(text: String, index: Int): Span.Link? {
        val prefix = if (text.startsWith("https://", index)) "https://" else
            if (text.startsWith("http://", index)) "http://" else return null
        var end = index + prefix.length
        while (end < text.length && !text[end].isWhitespace() && text[end] !in "<>\"'") end++
        if (end <= index + prefix.length) return null
        val url = text.substring(index, end)
        // Trailing sentence punctuation is not part of the link.
        val cleaned = url.trimEnd('.', ',', '!', '?', ')', ']', ';')
        if (cleaned.length <= prefix.length) return null
        return Span.Link(url = cleaned, label = cleaned)
    }
}