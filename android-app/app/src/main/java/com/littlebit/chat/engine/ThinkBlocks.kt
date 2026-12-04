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
    private val THOUGHT_OPEN = Char(60) + "thought" + Char(62)
    private val THOUGHT_CLOSE = Char(60) + "/thought" + Char(62)
    private val BOT_OPEN = Char(60) + "|begin_of_thought|" + Char(62)
    private val BOT_CLOSE = Char(60) + "|end_of_thought|" + Char(62)
    private val CONTROL_TOKENS = listOf(
        Char(60) + "end_of_turn" + Char(62),
        Char(60) + "start_of_turn" + Char(62),
        Char(60) + "|im_end|" + Char(62),
        Char(60) + "|im_start|" + Char(62),
        Char(60) + "|eot_id|" + Char(62),
    )
    private val UNUSED_TOKEN_RE = Regex("<unused\\d{1,4}>")
    val OPEN_TAGS = listOf("<thinking>", SHORT_OPEN, THOUGHT_OPEN, "[THINK]", BOT_OPEN)
    val CLOSE_TAGS = listOf("</thinking>", SHORT_CLOSE, THOUGHT_CLOSE, "[/THINK]", BOT_CLOSE)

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
                text.startsWith("<|channel>thought\r\n", i) -> {
                    i += "<|channel>thought\r\n".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>thought\n", i) -> {
                    i += "<|channel>thought\n".length
                    SHORT_OPEN
                }
                text.startsWith("<|channel>analysis\r\n", i) -> {
                    i += "<|channel>analysis\r\n".length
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
        val norm = stripControlTokensOutsideCode(normalizeChannels(raw))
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
            val close = findNextTagOutsideCode(norm, CLOSE_TAGS, contentStart, code)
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
        val candidates = ArrayList<String>(12).apply {
            addAll(OPEN_TAGS)
            add("<|channel>")
            addAll(CONTROL_TOKENS)
            if (leadingBlankContext && tail.substring(0, lastLt).isBlank()) {
                addAll(CLOSE_TAGS)
                add("<channel|>")
            }
        }
        return if (candidates.any { it.startsWith(suffix) && suffix.length < it.length } || isPartialUnusedPrefix(suffix)) {
            tail.substring(0, lastLt)
        } else {
            tail
        }
    }

    private fun trimPartialClosePrefix(inside: String, closeTag: String): String {
        val lastLt = maxOf(inside.lastIndexOf('<'), inside.lastIndexOf('['))
        if (lastLt < 0) return inside
        val suffix = inside.substring(lastLt)
        val candidates = CLOSE_TAGS + "<channel|>" + CONTROL_TOKENS
        return if (candidates.any { it.startsWith(suffix) && suffix.length < it.length } ||
            closeTag.startsWith(suffix) && suffix.length < closeTag.length ||
            isPartialUnusedPrefix(suffix)
        ) {
            inside.substring(0, lastLt)
        } else {
            inside
        }
    }

    private fun isPartialUnusedPrefix(slice: String): Boolean {
        if (slice.isEmpty()) return false
        val prefix = "<unused"
        if (slice.length <= prefix.length) return prefix.startsWith(slice)
        if (!slice.startsWith(prefix)) return false
        val rest = slice.substring(prefix.length)
        return rest.length <= 4 && rest.all { it in '0'..'9' }
    }

    internal fun stripControlTokensOutsideCode(text: String): String {
        if (text.isEmpty() || !text.contains('<')) return text
        val hasCandidate = CONTROL_TOKENS.any { text.contains(it) } || text.contains("<unused")
        if (!hasCandidate) return text
        val code = codeRanges(text)
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (isInside(i, code)) {
                out.append(text[i])
                i++
                continue
            }
            val matchedCtrl = CONTROL_TOKENS.firstOrNull { text.startsWith(it, i) }
            if (matchedCtrl != null) {
                i += matchedCtrl.length
                continue
            }
            val unusedMatch = if (text.startsWith("<unused", i)) UNUSED_TOKEN_RE.matchAt(text, i) else null
            if (unusedMatch != null) {
                i = unusedMatch.range.last + 1
                continue
            }
            out.append(text[i])
            i++
        }
        return out.toString()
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

    private val QUOTED_LITERALS = listOf(
        SHORT_OPEN, SHORT_CLOSE,
        "<thinking>", "</thinking>",
        THOUGHT_OPEN, THOUGHT_CLOSE,
        "[THINK]", "[/THINK]",
        BOT_OPEN, BOT_CLOSE,
        "<|channel>", "<channel|>",
    )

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

    /** True when the formatted prompt suffix already opened a reasoning block. */
    fun promptStartsInReasoning(prompt: String): Boolean {
        if (prompt.isEmpty()) return false
        val tail = prompt.trimEnd()
        return OPEN_TAGS.any { tail.endsWith(it) } ||
            tail.endsWith("<|channel>thought") ||
            tail.endsWith("<|channel>analysis")
    }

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

    /**
     * Pure Kotlin streaming splitter mirroring `rust/littlebit-core/src/stream.rs`.
     * Used when the native Rust core is unavailable or when recovering seamlessly
     * from a mid-stream native parser error.
     */
    class StreamSplitter(initialInReasoning: Boolean = false) {
        private val buffer = StringBuilder()
        var inReasoning: Boolean = initialInReasoning
            private set

        private var fenceMarker: Char = '\u0000'
        private var fenceLen: Int = 0
        private var inlineTicks: Int = 0
        private var atLineStart: Boolean = true
        private var prevWasNl: Boolean = false

        val heldLength: Int get() = buffer.length

        data class Delta(
            val answer: String,
            val reasoning: String,
            val opened: Boolean,
            val closed: Boolean,
        )

        fun feed(chunk: String, streaming: Boolean = true): Delta {
            if (chunk.isNotEmpty()) buffer.append(chunk)
            val answer = StringBuilder()
            val reasoning = StringBuilder()
            var opened = false
            var closed = false

            while (true) {
                if (inReasoning) {
                    val hit = findEarliestReasoningDelimiter()
                    if (hit != null) {
                        val (idx, len, isClose) = hit
                        reasoning.append(buffer, 0, idx)
                        buffer.delete(0, idx + len)
                        if (isClose) {
                            inReasoning = false
                            resetCodeState()
                            closed = true
                        }
                        continue
                    } else {
                        val keep = if (streaming) partialReasoningSuffix() else buffer.length
                        reasoning.append(buffer, 0, keep)
                        buffer.delete(0, keep)
                        break
                    }
                }

                var i = 0
                val len = buffer.length
                var restarted = false
                var shouldBreak = false
                while (i < len) {
                    if (streaming && atLineStart && isIncompleteFenceLine(i)) {
                        answer.append(buffer, 0, i)
                        buffer.delete(0, i)
                        shouldBreak = true
                        break
                    }
                    if (atLineStart) {
                        val fence = parseFenceLine(i)
                        if (fence != null) {
                            val (consumed, nextMarker, nextLen) = fence
                            fenceMarker = nextMarker
                            fenceLen = nextLen
                            atLineStart = true
                            prevWasNl = consumed > i && buffer[consumed - 1] == '\n'
                            i = consumed
                            continue
                        }
                    }
                    if (!inCode()) {
                        if (streaming && hasLongerOpenTag(i)) {
                            answer.append(buffer, 0, i)
                            buffer.delete(0, i)
                            shouldBreak = true
                            break
                        }
                        val openLen = matchLongestAt(i, STREAM_OPEN_TAGS)
                        if (openLen > 0) {
                            answer.append(buffer, 0, i)
                            buffer.delete(0, i + openLen)
                            inReasoning = true
                            resetCodeState()
                            opened = true
                            restarted = true
                            break
                        }
                        val ctrlLen = matchControlAt(i)
                        if (ctrlLen > 0) {
                            answer.append(buffer, 0, i)
                            buffer.delete(0, i + ctrlLen)
                            restarted = true
                            break
                        }
                        if (streaming && isPartialAnswerPrefix(i)) {
                            answer.append(buffer, 0, i)
                            buffer.delete(0, i)
                            shouldBreak = true
                            break
                        }
                    }

                    val ch = buffer[i]
                    if (fenceLen == 0 && ch == '`') {
                        var ticks = 0
                        while (i + ticks < len && buffer[i + ticks] == '`') ticks++
                        if (streaming && i + ticks == len) {
                            answer.append(buffer, 0, i)
                            buffer.delete(0, i)
                            shouldBreak = true
                            break
                        }
                        inlineTicks = when {
                            inlineTicks == 0 -> ticks
                            inlineTicks == ticks -> 0
                            else -> inlineTicks
                        }
                        atLineStart = false
                        prevWasNl = false
                        i += ticks
                        continue
                    }

                    if (ch == '\n') {
                        if (prevWasNl) inlineTicks = 0
                        atLineStart = true
                        prevWasNl = true
                        i++
                        continue
                    }

                    if (ch != '\r') {
                        prevWasNl = false
                        if (atLineStart && ch != ' ') atLineStart = false
                    }
                    i++
                }

                if (shouldBreak) break
                if (!restarted) {
                    answer.append(buffer)
                    buffer.setLength(0)
                    break
                }
            }

            return Delta(
                answer = answer.toString(),
                reasoning = reasoning.toString(),
                opened = opened,
                closed = closed,
            )
        }

        private fun inCode(): Boolean = fenceLen > 0 || inlineTicks > 0

        private fun resetCodeState() {
            fenceMarker = '\u0000'
            fenceLen = 0
            inlineTicks = 0
            atLineStart = true
            prevWasNl = false
        }

        private fun isIncompleteFenceLine(start: Int): Boolean {
            val len = buffer.length
            var p = start
            var spaces = 0
            while (p < len && spaces < 3 && buffer[p] == ' ') {
                spaces++
                p++
            }
            if (p == len) return p > start
            val ch = buffer[p]
            if (ch != '`' && ch != '~') return false
            var run = 0
            while (p + run < len && buffer[p + run] == ch) run++
            if (fenceLen == 0) {
                if (run < 3) return p + run == len
                for (k in (p + run) until len) if (buffer[k] == '\n') return false
                return true
            }
            if (ch == fenceMarker) {
                for (k in (p + run) until len) {
                    val c = buffer[k]
                    if (c == '\n') return false
                    if (c != ' ' && c != '\t' && c != '\r') return false
                }
                return true
            }
            return false
        }

        private fun parseFenceLine(start: Int): Triple<Int, Char, Int>? {
            val len = buffer.length
            var p = start
            var spaces = 0
            while (p < len && spaces < 3 && buffer[p] == ' ') {
                spaces++
                p++
            }
            if (p >= len) return null
            val ch = buffer[p]
            if (ch != '`' && ch != '~') return null
            var run = 0
            while (p + run < len && buffer[p + run] == ch) run++
            if (run < 3) return null
            val after = p + run
            var lineEnd = after
            while (lineEnd < len && buffer[lineEnd] != '\n') lineEnd++
            val consumed = if (lineEnd < len) lineEnd + 1 else len
            if (fenceLen == 0) {
                if (ch == '`') {
                    for (k in after until lineEnd) if (buffer[k] == '`') return null
                }
                return Triple(consumed, ch, run)
            }
            if (ch == fenceMarker && run >= fenceLen) {
                for (k in after until lineEnd) {
                    val c = buffer[k]
                    if (c != ' ' && c != '\t' && c != '\r') return null
                }
                return Triple(consumed, '\u0000', 0)
            }
            return null
        }

        private fun hasLongerOpenTag(index: Int): Boolean {
            val rem = buffer.length - index
            if (rem <= 0) return false
            return STREAM_OPEN_TAGS.any { tag ->
                tag.length > rem && tag.regionMatches(0, buffer, index, rem)
            }
        }

        private fun matchLongestAt(index: Int, tags: List<String>): Int {
            var best = 0
            for (tag in tags) {
                if (buffer.startsWith(tag, index) && tag.length > best) best = tag.length
            }
            return best
        }

        private fun matchControlAt(index: Int): Int {
            val fixed = matchLongestAt(index, CONTROL_TOKENS)
            if (fixed > 0) return fixed
            if (buffer.startsWith("<unused", index)) {
                val m = UNUSED_TOKEN_RE.matchAt(buffer, index)
                if (m != null) return m.range.last - index + 1
            }
            return 0
        }

        private fun isPartialAnswerPrefix(index: Int): Boolean {
            val suffix = buffer.substring(index)
            if (suffix.isEmpty()) return false
            if (STREAM_OPEN_TAGS.any { it.length > suffix.length && it.startsWith(suffix) }) return true
            if (CONTROL_TOKENS.any { it.length > suffix.length && it.startsWith(suffix) }) return true
            return isPartialUnusedPrefix(suffix)
        }

        private fun partialReasoningSuffix(): Int {
            val n = buffer.length
            for (i in 0 until n) {
                val suffix = buffer.substring(i)
                if (STREAM_CLOSE_TAGS.any { it.length > suffix.length && it.startsWith(suffix) } ||
                    CONTROL_TOKENS.any { it.length > suffix.length && it.startsWith(suffix) } ||
                    isPartialUnusedPrefix(suffix)
                ) {
                    return i
                }
            }
            return n
        }

        private fun findEarliestReasoningDelimiter(): Triple<Int, Int, Boolean>? {
            var bestIdx = -1
            var bestLen = 0
            var bestClose = false
            for (tag in STREAM_CLOSE_TAGS) {
                val idx = buffer.indexOf(tag)
                if (idx >= 0 && (bestIdx < 0 || idx < bestIdx || (idx == bestIdx && tag.length > bestLen))) {
                    bestIdx = idx
                    bestLen = tag.length
                    bestClose = true
                }
            }
            for (ctrl in CONTROL_TOKENS) {
                val idx = buffer.indexOf(ctrl)
                if (idx >= 0 && (bestIdx < 0 || idx < bestIdx || (idx == bestIdx && ctrl.length > bestLen))) {
                    bestIdx = idx
                    bestLen = ctrl.length
                    bestClose = false
                }
            }
            val uIdx = buffer.indexOf("<unused")
            if (uIdx >= 0) {
                val m = UNUSED_TOKEN_RE.matchAt(buffer, uIdx)
                if (m != null) {
                    val uLen = m.range.last - uIdx + 1
                    if (bestIdx < 0 || uIdx < bestIdx || (uIdx == bestIdx && uLen > bestLen)) {
                        bestIdx = uIdx
                        bestLen = uLen
                        bestClose = false
                    }
                }
            }
            return if (bestIdx >= 0) Triple(bestIdx, bestLen, bestClose) else null
        }

        companion object {
            private val STREAM_OPEN_TAGS = listOf(
                "<|channel>thought\r\n",
                "<|channel>thought\n",
                "<|channel>thought",
                "<|channel>analysis\r\n",
                "<|channel>analysis\n",
                "<|channel>analysis",
                "<|begin_of_thought|>",
                "<thinking>",
                "<|channel>",
                "<thought>",
                SHORT_OPEN,
                "[THINK]",
            )
            private val STREAM_CLOSE_TAGS = CLOSE_TAGS + "<channel|>"
        }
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
    private var accumulatedThinkingMs: Long = 0L

    fun seed(initialText: String, nowMs: Long) {
        thinkingStartedMs = 0L
        completedSeconds = null
        openTagEndIndex = -1
        hasNonWhitespaceInside = false
        accumulatedThinkingMs = 0L
        if (initialText.isEmpty()) return
        onAccumulated(initialText, 0, nowMs)
    }

    /**
     * Inspect [accumulated] starting around [scanFrom] and return updated
     * cumulative elapsed seconds when a reasoning block finishes.
     */
    fun onAccumulated(accumulated: CharSequence, scanFrom: Int, nowMs: Long): Double? {
        val text = accumulated.toString()
        var cursor = scanFrom.coerceIn(0, text.length)
        var latestCompleted: Double? = null

        while (cursor <= text.length) {
            if (openTagEndIndex < 0) {
                var earliestIdx = -1
                var earliestLen = 0
                for (tag in ThinkBlocks.OPEN_TAGS) {
                    val idx = text.indexOf(tag, cursor)
                    if (idx >= 0 && (earliestIdx < 0 || idx < earliestIdx)) {
                        earliestIdx = idx
                        earliestLen = tag.length
                    }
                }
                val chIdx = text.indexOf("<|channel>", cursor)
                if (chIdx >= 0 && (earliestIdx < 0 || chIdx < earliestIdx)) {
                    openTagEndIndex = chIdx + "<|channel>".length
                    openTagCloseToken = "<channel|>"
                } else if (earliestIdx >= 0) {
                    openTagEndIndex = earliestIdx + earliestLen
                    openTagCloseToken = ThinkBlocks.SHORT_CLOSE
                } else {
                    return latestCompleted
                }
                thinkingStartedMs = 0L
                hasNonWhitespaceInside = false
                cursor = openTagEndIndex
            }

            var closeIdx = -1
            var closeLen = 0
            val searchStart = maxOf(openTagEndIndex, cursor).coerceAtMost(text.length)
            for (closeCandidate in ThinkBlocks.CLOSE_TAGS + openTagCloseToken) {
                val idx = text.indexOf(closeCandidate, searchStart)
                if (idx >= 0 && (closeIdx < 0 || idx < closeIdx)) {
                    closeIdx = idx
                    closeLen = closeCandidate.length
                }
            }
            val checkEnd = if (closeIdx >= 0) closeIdx else text.length
            if (!hasNonWhitespaceInside) {
                for (i in searchStart until checkEnd) {
                    if (!text[i].isWhitespace()) {
                        hasNonWhitespaceInside = true
                        if (thinkingStartedMs == 0L) thinkingStartedMs = nowMs
                        break
                    }
                }
            }
            if (closeIdx < 0) return latestCompleted

            if (hasNonWhitespaceInside && thinkingStartedMs > 0L) {
                accumulatedThinkingMs += (nowMs - thinkingStartedMs).coerceAtLeast(100L)
                latestCompleted = accumulatedThinkingMs / 1000.0
                completedSeconds = latestCompleted
            }

            // Advance cursor so subsequent repeated reasoning blocks accumulate accurately.
            thinkingStartedMs = 0L
            openTagEndIndex = -1
            hasNonWhitespaceInside = false
            cursor = closeIdx + closeLen
        }
        return latestCompleted
    }

    /**
     * Finalize elapsed time if generation stopped while non-whitespace reasoning
     * was still open, or return total completed seconds across all blocks.
     */
    fun finalizeAt(rawOutput: String, nowMs: Long): Double? {
        if (thinkingStartedMs > 0L && hasNonWhitespaceInside) {
            accumulatedThinkingMs += (nowMs - thinkingStartedMs).coerceAtLeast(100L)
            completedSeconds = accumulatedThinkingMs / 1000.0
            thinkingStartedMs = 0L
            return completedSeconds
        }
        thinkingStartedMs = 0L
        return if (accumulatedThinkingMs > 0L && ThinkBlocks.hasMeaningfulReasoning(rawOutput)) {
            accumulatedThinkingMs / 1000.0
        } else {
            completedSeconds?.takeIf { ThinkBlocks.hasMeaningfulReasoning(rawOutput) }
        }
    }
}
