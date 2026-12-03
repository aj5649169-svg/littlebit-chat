package com.littlebit.chat.engine

/**
 * Helpers for Qwen3 ` thinking` reasoning blocks and the Fast/No-Think mode.
 *
 * Real-device findings (Realme P3 Ultra, Qwen3-8B-Q4_K_M):
 *  - ` thinking` chains double wait time and cause thermal throttling.
 *  - llama.cpp's `--jinja` template can crash Turn 2 with std::out_of_range
 *    when prior assistant turns contain ` thinking` blocks.
 *
 * Defence in depth:
 *  1. [withNoThink] appends `/no_think` to the user prompt in Fast mode.
 *  2. [strip] removes reasoning blocks from stored assistant turns before
 *     they are fed back into the chat template (Kotlin side).
 *  3. llama_jni.cpp falls back to plain ChatML if the GGUF template throws.
 *
 * Both `<thinking>` and ` thinking` are accepted: cloud models (and some
 * llama.cpp templates) emit the long form, and the two notations must be
 * parsed identically even when the closing tag arrives in a later chunk. The
 * streaming caller always passes the accumulated text, so a tag split across
 * chunks is just a substring of the whole.
 */
object ThinkBlocks {

    // Built from char codes: a literal angle-bracket tag can be eaten by text tooling.
    val SHORT_OPEN = Char(60) + "think" + Char(62)
    val SHORT_CLOSE = Char(60) + "/think" + Char(62)
    val OPEN_TAGS = listOf("<thinking>", SHORT_OPEN)
    val CLOSE_TAGS = listOf("</thinking>", SHORT_CLOSE)

    /**
     * Remove reasoning blocks from a stored assistant message before it is
     * formatted into the next turn's prompt, leaving literal tag examples inside
     * code blocks or inline code spans intact.
     */
    fun strip(text: String): String = split(text).answer.trim()

    /**
     * Gemma 4 / Qwen3 emit channel control tokens instead of literal tags:
     * `<|channel>thought\n…<channel|>`. Fold them into the exact same
     * [SHORT_OPEN]/[SHORT_CLOSE] strings the parser and `llama_jni.cpp` use, so
     * the tags can never drift into a malformed `"<thinkthought"`, while
     * leaving literal channel tokens inside code blocks/spans untouched.
     */
    fun normalizeChannels(text: String): String {
        if (text.isEmpty() || (!text.contains("<|channel") && !text.contains("<channel|>"))) {
            return text
        }
        val code = codeRanges(text)
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (isInside(i, code)) {
                out.append(text[i])
                i++
                continue
            }
            val replaced = when {
                text.startsWith("<|channel>thought\n", i) -> {
                    i += "<|channel>thought\n".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>analysis\n", i) -> {
                    i += "<|channel>analysis\n".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>thought", i) -> {
                    i += "<|channel>thought".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>analysis", i) -> {
                    i += "<|channel>analysis".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>", i) -> {
                    i += "<|channel>".length
                    SHORT_OPEN
                }
                text.startsWith("<channel|>", i) -> {
                    i += "<channel|>".length
                    SHORT_CLOSE
                }
                else -> null
            }
            if (replaced != null) {
                out.append(replaced)
            } else {
                out.append(text[i])
                i++
            }
        }
        return out.toString()
    }

    class Split(val think: String?, val answer: String)

    /** True when [raw] contains non-whitespace reasoning text outside code examples. */
    fun hasMeaningfulReasoning(raw: String): Boolean = !split(raw).think.isNullOrBlank()

    /**
     * Split a (possibly still-streaming) raw model output into the reasoning
     * part and the visible answer. An unterminated reasoning block (cancelled
     * or still streaming) keeps the rest as reasoning and the text before the
     * opening tag as the answer.
     *
     * Literal tag examples inside Markdown fenced code blocks or inline code
     * spans are preserved verbatim in the answer, empty `<think></think>` blocks
     * produce `think = null`, and when [streaming] is true an incomplete trailing
     * delimiter prefix (such as `<thi` at a token boundary) is held back until
     * the next chunk completes or disambiguates it.
     */
    @JvmOverloads
    fun split(raw: String, streaming: Boolean = false): Split {
        if (raw.isEmpty()) return Split(null, "")
        val norm = normalizeChannels(raw)
        val code = codeRanges(norm)
        val thinkParts = ArrayList<String>(2)
        var answer = ""
        var pos = 0
        var unclosed = false

        while (pos < norm.length) {
            val open = findNextTagOutsideCode(norm, OPEN_TAGS, pos, code)
            val orphanClose = findNextTagOutsideCode(norm, CLOSE_TAGS, pos, code)
            if (orphanClose != null && (open == null || orphanClose.index < open.index)) {
                val beforeClose = norm.substring(pos, orphanClose.index)
                if (answer.isBlank() && beforeClose.isBlank()) {
                    // Chat template pre-opened <think> inside the prompt and the model
                    // emitted only an empty closing delimiter (`</think>`).
                    pos = orphanClose.index + orphanClose.tag.length
                    continue
                }
            }
            if (open == null) {
                val tail = norm.substring(pos)
                val trimmedTail = if (streaming) trimPartialTailPrefix(tail, answer.isBlank(), code, pos) else tail
                answer = joinVisibleSegment(answer, trimmedTail)
                break
            }

            val before = norm.substring(pos, open.index)
            answer = joinVisibleSegment(answer, before)
            val closeTag = CLOSE_TAGS[open.tagIndex]
            val contentStart = open.index + open.tag.length
            val close = findNextTagOutsideCode(norm, listOf(closeTag), contentStart, code)
            if (close != null) {
                val inside = norm.substring(contentStart, close.index).trim()
                if (inside.isNotEmpty()) thinkParts += inside
                pos = close.index + close.tag.length
            } else {
                var inside = norm.substring(contentStart)
                if (streaming) inside = trimPartialClosePrefix(inside, closeTag)
                val trimmed = inside.trim()
                if (trimmed.isNotEmpty()) thinkParts += trimmed
                unclosed = true
                pos = norm.length
                break
            }
        }

        val combinedThink = if (thinkParts.isEmpty()) null else thinkParts.joinToString("\n\n")
        val finalAnswer = if (!unclosed) trimLeadingBlankLinesIfNoLeadingAnswer(norm, answer) else answer
        return Split(combinedThink, finalAnswer)
    }

    private class TagHit(val index: Int, val tagIndex: Int, val tag: String)

    private fun findNextTagOutsideCode(
        text: String,
        tags: List<String>,
        startIndex: Int,
        code: List<IntRange>,
    ): TagHit? {
        var idx = startIndex
        while (idx < text.length) {
            var bestIndex = -1
            var bestTagIndex = -1
            var bestTag = ""
            for (i in tags.indices) {
                val hit = text.indexOf(tags[i], idx)
                if (hit >= 0 && (bestIndex < 0 || hit < bestIndex)) {
                    bestIndex = hit
                    bestTagIndex = i
                    bestTag = tags[i]
                }
            }
            if (bestIndex < 0) return null
            if (!isInside(bestIndex, code)) return TagHit(bestIndex, bestTagIndex, bestTag)
            idx = bestIndex + 1
        }
        return null
    }

    private fun joinVisibleSegment(acc: String, segment: String): String {
        if (acc.isEmpty()) return segment
        return joinAroundTag(acc, segment)
    }

    private fun trimLeadingBlankLinesIfNoLeadingAnswer(raw: String, answer: String): String {
        if (answer.isEmpty()) return answer
        // Preserve exact string if no think/channel blocks were stripped at the start.
        if (answer == raw) return answer
        var i = 0
        var lineStart = 0
        while (i < answer.length) {
            val ch = answer[i]
            if (ch == '\r' || ch == '\n') {
                i++
                lineStart = i
            } else if (ch == ' ' || ch == '\t') {
                i++
            } else {
                break
            }
        }
        return if (lineStart > 0) answer.substring(lineStart) else answer
    }

    private fun trimPartialTailPrefix(
        tail: String,
        leadingBlankContext: Boolean,
        code: List<IntRange>,
        tailBaseOffset: Int,
    ): String {
        val lastLt = tail.lastIndexOf('<')
        if (lastLt < 0 || isInside(tailBaseOffset + lastLt, code)) return tail
        val suffix = tail.substring(lastLt)
        val candidates = ArrayList<String>(6).apply {
            add(SHORT_OPEN)
            add("<thinking>")
            add("<|channel>")
            if (leadingBlankContext && tail.substring(0, lastLt).isBlank()) {
                add(SHORT_CLOSE)
                add("</thinking>")
                add("<channel|>")
            }
        }
        return if (candidates.any { it.startsWith(suffix) && suffix.length < it.length }) {
            tail.substring(0, lastLt)
        } else {
            tail
        }
    }

    private fun trimPartialClosePrefix(inside: String, closeTag: String): String {
        val lastLt = inside.lastIndexOf('<')
        if (lastLt < 0) return inside
        val suffix = inside.substring(lastLt)
        return if (closeTag.startsWith(suffix) && suffix.length < closeTag.length) {
            inside.substring(0, lastLt)
        } else {
            inside
        }
    }

    private fun codeRanges(text: String): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        val length = text.length
        // 1. Fenced code blocks (` ``` ` / ` ~~~ `) and Markdown blockquote lines (`> ...`).
        var offset = 0
        var inFence = false
        var fenceChar = '`'
        var fenceLen = 0
        var fenceStart = 0
        while (offset < length) {
            val nl = text.indexOf('\n', offset)
            val lineEnd = if (nl < 0) length else nl
            val line = text.substring(offset, lineEnd)
            val trimmed = line.trimStart()
            val run = fenceRun(trimmed)
            if (inFence) {
                if (run != null && run.first == fenceChar && run.second >= fenceLen && trimmed.drop(run.second).isBlank()) {
                    val closeEnd = if (nl < 0) length else nl + 1
                    ranges += fenceStart until closeEnd
                    inFence = false
                }
            } else if (run != null) {
                inFence = true
                fenceChar = run.first
                fenceLen = run.second
                fenceStart = offset
            } else if (trimmed.startsWith(">")) {
                ranges += offset until (if (nl < 0) length else nl + 1)
            }
            offset = if (nl < 0) length else nl + 1
        }
        if (inFence) ranges += fenceStart until length

        // 2. Inline code spans outside fenced/quoted lines.
        if (text.contains('`')) {
            var i = 0
            while (i < length) {
                if (isInside(i, ranges)) {
                    i++
                    continue
                }
                if (text[i] == '`') {
                    var ticks = 0
                    while (i + ticks < length && text[i + ticks] == '`') ticks++
                    var search = i + ticks
                    var matchedEnd = -1
                    while (search < length && !isInside(search, ranges)) {
                        if (text[search] == '`') {
                            var closeTicks = 0
                            while (search + closeTicks < length && text[search + closeTicks] == '`') closeTicks++
                            if (closeTicks == ticks) {
                                matchedEnd = search + closeTicks
                                break
                            }
                            search += closeTicks
                        } else {
                            search++
                        }
                    }
                    if (matchedEnd >= 0) {
                        ranges += i until matchedEnd
                        i = matchedEnd
                    } else {
                        i += ticks
                    }
                } else {
                    i++
                }
            }
        }

        // 3. Explicitly quoted single-tag examples like `"<think>"` or `'</think>'`.
        for (tag in QUOTED_LITERALS) {
            for (quote in charArrayOf('"', '\'')) {
                val quoted = "$quote$tag$quote"
                var searchFrom = 0
                while (searchFrom < length) {
                    val hit = text.indexOf(quoted, searchFrom)
                    if (hit < 0) break
                    ranges += hit until (hit + quoted.length)
                    searchFrom = hit + quoted.length
                }
            }
        }
        return ranges
    }

    private val QUOTED_LITERALS = listOf(SHORT_OPEN, SHORT_CLOSE, "<thinking>", "</thinking>", "<|channel>", "<channel|>")

    private fun fenceRun(trimmed: String): Pair<Char, Int>? {
        if (trimmed.isEmpty()) return null
        val ch = trimmed[0]
        if (ch != '`' && ch != '~') return null
        var count = 0
        while (count < trimmed.length && trimmed[count] == ch) count++
        if (count < 3) return null
        if (ch == '`' && trimmed.indexOf('`', count) >= 0) return null
        return ch to count
    }

    private fun isInside(index: Int, ranges: List<IntRange>): Boolean {
        for (range in ranges) {
            if (index in range) return true
        }
        return false
    }

    /**
     * Text before an opening tag and after its closing tag is one answer, so a
     * single space is kept at the seam instead of doubling it up. Everything
     * inside each side is left byte-for-byte as the model produced it.
     */
    private fun joinAroundTag(before: String, after: String): String {
        if (before.isEmpty() || after.isEmpty()) return before + after
        val left = before.trimEnd()
        val right = after.trimStart()
        if (left.isEmpty()) return trimLeadingBlankLinesIfNoLeadingAnswer(before + after, right)
        if (right.isEmpty()) return before
        return "$left $right"
    }

    /** Qwen3 Fast mode: suppress chain-of-thought by appending `/no_think`. */
    fun withNoThink(prompt: String, architecture: String?): String =
        if (architecture in setOf("qwen3", "qwen3moe")) "$prompt /no_think" else prompt

    /**
     * Sentence-completeness guard for the speculative pre-warm: only a draft
     * ending in sentence punctuation (or a short standalone greeting) may
     * trigger background generation — never a mid-clause fragment.
     */
    fun isSentenceComplete(draft: String): Boolean {
        val t = draft.trim()
        if (t.isEmpty()) return false
        if (t.last() in ".?!") return true
        return t.lowercase() in setOf("hi", "hello", "hey", "yo")
    }
}

/**
 * Tracks real elapsed reasoning duration inside a single generation stream.
 *
 * Empty delimiters such as Qwen3 Fast mode's `<think>\n\n</think>` never record
 * a fake `0.1s` reasoning badge: elapsed time is committed only when non-whitespace
 * reasoning text actually appeared inside the block.
 */
internal class ReasoningTracker {
    var thinkingStartedMs: Long = 0L
        private set
    var completedSeconds: Double? = null
        private set

    private var openTagEndIndex: Int = -1
    private var openTagCloseToken: String = ThinkBlocks.SHORT_CLOSE
    private var hasNonWhitespaceInside: Boolean = false

    fun seed(initialText: String, nowMs: Long) {
        thinkingStartedMs = 0L
        completedSeconds = null
        openTagEndIndex = -1
        hasNonWhitespaceInside = false
        if (initialText.isEmpty()) return
        onAccumulated(initialText, 0, nowMs)
    }

    /**
     * Inspect [accumulated] starting around [scanFrom] and return any newly
     * finalized elapsed seconds (or `null` if unchanged / empty block).
     */
    fun onAccumulated(accumulated: CharSequence, scanFrom: Int, nowMs: Long): Double? {
        if (completedSeconds != null) return null
        val text = accumulated.toString()
        var cursor = scanFrom.coerceIn(0, text.length)

        while (cursor <= text.length) {
            if (openTagEndIndex < 0) {
                var earliestIdx = -1
                var earliestTagIdx = -1
                for (i in ThinkBlocks.OPEN_TAGS.indices) {
                    val idx = text.indexOf(ThinkBlocks.OPEN_TAGS[i], cursor)
                    if (idx >= 0 && (earliestIdx < 0 || idx < earliestIdx)) {
                        earliestIdx = idx
                        earliestTagIdx = i
                    }
                }
                val chIdx = text.indexOf("<|channel>", cursor)
                if (chIdx >= 0 && (earliestIdx < 0 || chIdx < earliestIdx)) {
                    openTagEndIndex = chIdx + "<|channel>".length
                    openTagCloseToken = "<channel|>"
                } else if (earliestIdx >= 0) {
                    openTagEndIndex = earliestIdx + ThinkBlocks.OPEN_TAGS[earliestTagIdx].length
                    openTagCloseToken = ThinkBlocks.CLOSE_TAGS[earliestTagIdx]
                } else {
                    return null
                }
                thinkingStartedMs = 0L
                hasNonWhitespaceInside = false
                cursor = openTagEndIndex
            }

            val closeIdx = text.indexOf(openTagCloseToken, maxOf(openTagEndIndex, scanFrom).coerceAtMost(text.length))
            val checkEnd = if (closeIdx >= 0) closeIdx else text.length
            if (!hasNonWhitespaceInside) {
                for (i in maxOf(openTagEndIndex, cursor) until checkEnd) {
                    if (!text[i].isWhitespace()) {
                        hasNonWhitespaceInside = true
                        if (thinkingStartedMs == 0L) thinkingStartedMs = nowMs
                        break
                    }
                }
            }
            if (closeIdx < 0) return null

            if (hasNonWhitespaceInside && thinkingStartedMs > 0L) {
                val elapsed = ((nowMs - thinkingStartedMs).coerceAtLeast(100L)) / 1000.0
                completedSeconds = elapsed
                openTagEndIndex = -1
                return elapsed
            }

            // Empty reasoning block (e.g. "<think>\n\n</think>"): discard timer cleanly.
            thinkingStartedMs = 0L
            openTagEndIndex = -1
            hasNonWhitespaceInside = false
            cursor = closeIdx + openTagCloseToken.length
        }
        return null
    }

    /**
     * Finalize elapsed time if generation stopped while non-whitespace reasoning
     * was still open without a closing tag.
     */
    fun finalizeAt(rawOutput: String, nowMs: Long): Double? {
        if (completedSeconds != null) return completedSeconds
        if (thinkingStartedMs > 0L && hasNonWhitespaceInside && ThinkBlocks.hasMeaningfulReasoning(rawOutput)) {
            val elapsed = ((nowMs - thinkingStartedMs).coerceAtLeast(100L)) / 1000.0
            completedSeconds = elapsed
            return elapsed
        }
        thinkingStartedMs = 0L
        return null
    }
}
