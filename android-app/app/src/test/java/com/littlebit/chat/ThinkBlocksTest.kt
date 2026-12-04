package com.littlebit.chat

import com.littlebit.chat.engine.ReasoningTracker
import com.littlebit.chat.engine.ThinkBlocks
import org.junit.Assert.*
import org.junit.Test

class ThinkBlocksTest {

    @Test fun parsesBothTagForms() {
        val long = ThinkBlocks.split("<thinking>plan</thinking>answer")
        assertEquals("plan", long.think)
        assertEquals("answer", long.answer)

        val short = ThinkBlocks.split("before " + ThinkBlocks.SHORT_OPEN + " plan" + ThinkBlocks.SHORT_CLOSE + " after")
        assertEquals("plan", short.think)
        assertEquals("before after", short.answer)
    }

    @Test fun closingTagSplitAcrossStreamingChunksNeverLeaks() {
        val chunks = listOf("Answer", " <think", "ing>reason", "ing</thi", "nking> done")
        var raw = ""
        val splits = ArrayList<ThinkBlocks.Split>()
        for (chunk in chunks) {
            raw += chunk
            splits.add(ThinkBlocks.split(raw))
        }
        val last = splits.last()
        assertEquals("reasoning", last.think)
        assertEquals("Answer done", last.answer)
        for (split in splits) assertFalse(split.answer.contains("reasoning"))
    }

    @Test fun cancelledPartialThoughtStaysInReasoning() {
        val split = ThinkBlocks.split("<thinking>half a thought")
        assertEquals("half a thought", split.think)
        assertEquals("", split.answer)

        val cancelled = ThinkBlocks.split("Visible <thinking>unfinished")
        assertEquals("unfinished", cancelled.think)
        assertEquals("Visible ", cancelled.answer)
    }

    @Test fun stripRemovesBothFormsAndUnclosedTail() {
        assertEquals("A B", ThinkBlocks.strip("A " + ThinkBlocks.SHORT_OPEN + " x" + ThinkBlocks.SHORT_CLOSE + " B").replace(Regex("\\s+"), " "))
        assertEquals("A B", ThinkBlocks.strip("A <thinking>x</thinking> B").replace(Regex("\\s+"), " "))
        assertEquals("A", ThinkBlocks.strip("A <thinking>never closed"))
        assertEquals("plain", ThinkBlocks.strip("plain"))
    }

    @Test fun leadingClosedThoughtKeepsEveryAnswerCharacter() {
        val split = ThinkBlocks.split("<thinking>weigh options</thinking>Hello")
        assertEquals("weigh options", split.think)
        assertEquals("Hello", split.answer)
        assertEquals("Hello", ThinkBlocks.strip("<thinking>weigh options</thinking>Hello"))

        val shortForm = ThinkBlocks.split(ThinkBlocks.SHORT_OPEN + "plan" + ThinkBlocks.SHORT_CLOSE + "Hello")
        assertEquals("plan", shortForm.think)
        assertEquals("Hello", shortForm.answer)
    }

    @Test fun leadingUnclosedThoughtKeepsAnswerEmpty() {
        val split = ThinkBlocks.split("<thinking>step 1")
        assertEquals("step 1", split.think)
        assertEquals("", split.answer)

        val shortForm = ThinkBlocks.split(ThinkBlocks.SHORT_OPEN + "step 1")
        assertEquals("step 1", shortForm.think)
        assertEquals("", shortForm.answer)

        // Streaming a leading block one character at a time never leaks reasoning text.
        val raw = "<thinking>step 1"
        for (end in 1..raw.length) {
            val partial = ThinkBlocks.split(raw.substring(0, end))
            assertFalse(partial.answer.contains("step"))
        }
        assertEquals("step 1", ThinkBlocks.split(raw).think)
    }

    @Test fun noThinkAndSentenceGuardsStillHold() {
        assertEquals("hi /no_think", ThinkBlocks.withNoThink("hi", "qwen3"))
        assertEquals("hi", ThinkBlocks.withNoThink("hi", "llama"))
        assertTrue(ThinkBlocks.isSentenceComplete("How are you?"))
        assertFalse(ThinkBlocks.isSentenceComplete("How are"))
    }

    @Test fun normalizeChannelsFoldsChannelTokensIntoShortTags() {
        val open = ThinkBlocks.SHORT_OPEN
        val close = ThinkBlocks.SHORT_CLOSE
        assertEquals(open + "plan" + close, ThinkBlocks.normalizeChannels("<|channel>thought\nplan<channel|>"))
        assertEquals(open + "reason" + close, ThinkBlocks.normalizeChannels("<|channel>analysis\nreason<channel|>"))
        assertEquals(open + "x" + close, ThinkBlocks.normalizeChannels("<|channel>x<channel|>"))
        assertEquals("", ThinkBlocks.normalizeChannels(""))
    }

    @Test fun stripRemovesNormalizedChannelBlocks() {
        val open = ThinkBlocks.SHORT_OPEN
        val close = ThinkBlocks.SHORT_CLOSE
        assertEquals("A B", ThinkBlocks.strip("A <|channel>thought\nx<channel|> B").replace(Regex("\\s+"), " "))
        assertEquals("plain", ThinkBlocks.strip("plain"))
    }

    /**
     * REG-07-04: Prompt Inspector stores raw engine output. It must render the
     * same split the chat does, so a supported model's `think` tags never appear
     * as answer text in the A/B cards.
     */
    @Test fun promptLabOutputSplitsStructuralTags() {
        val raw = "Prefill " + ThinkBlocks.SHORT_OPEN + "compare presets" +
            ThinkBlocks.SHORT_CLOSE + " The answer."
        val split = ThinkBlocks.split(ThinkBlocks.normalizeChannels(raw))
        assertEquals("compare presets", split.think)
        assertEquals("Prefill The answer.", split.answer)
        assertFalse(split.answer.contains(ThinkBlocks.SHORT_OPEN))
        assertFalse(split.answer.contains(ThinkBlocks.SHORT_CLOSE))
        assertFalse(split.answer.contains("compare presets"))
    }

    @Test fun emptyReasoningBlockProducesNullThinkAndCleanAnswer() {
        val raw = ThinkBlocks.SHORT_OPEN + "\n\n" + ThinkBlocks.SHORT_CLOSE + "\n\nHey! How can I help?"
        val split = ThinkBlocks.split(raw)
        assertNull(split.think)
        assertEquals("Hey! How can I help?", split.answer)
        assertFalse(ThinkBlocks.hasMeaningfulReasoning(raw))
    }

    @Test fun orphanLeadingCloseTagDoesNotLeakIntoAnswer() {
        val raw = "\n\n" + ThinkBlocks.SHORT_CLOSE + "\n\nHello there."
        val split = ThinkBlocks.split(raw)
        assertNull(split.think)
        assertEquals("Hello there.", split.answer)
    }

    @Test fun streamingHoldbackPreventsPartialTagFlicker() {
        val open = ThinkBlocks.SHORT_OPEN
        val splitOpenPartial = ThinkBlocks.split("Hello ${open.substring(0, 4)}", streaming = true)
        assertEquals("Hello ", splitOpenPartial.answer)
        assertNull(splitOpenPartial.think)

        val splitClosePartial = ThinkBlocks.split("${open}step 1</thi", streaming = true)
        assertEquals("step 1", splitClosePartial.think)
        assertEquals("", splitClosePartial.answer)
    }

    @Test fun literalTagsInsideCodeOrQuotedExamplesArePreserved() {
        val open = ThinkBlocks.SHORT_OPEN
        val close = ThinkBlocks.SHORT_CLOSE
        val raw = buildString {
            append(open).append("internal plan").append(close).append("\n\n")
            append("Use `$open` inline or `\"$open\"` when explaining.\n\n")
            append("```xml\n$open\n  demo\n$close\n```\n\n")
            append("> $open\n> quoted line\n> $close")
        }
        val split = ThinkBlocks.split(raw)
        assertEquals("internal plan", split.think)
        assertTrue(split.answer.contains("`$open`"))
        assertTrue(split.answer.contains("\"$open\""))
        assertTrue(split.answer.contains("```xml\n$open\n  demo\n$close\n```"))
        assertTrue(split.answer.contains("> $open"))
        val stripped = ThinkBlocks.strip(raw)
        assertFalse(stripped.contains("internal plan"))
        assertTrue(stripped.contains("```xml\n$open\n  demo\n$close\n```"))
    }

    @Test fun reasoningTrackerIgnoresEmptyDelimitersAndTimesRealReasoning() {
        val open = ThinkBlocks.SHORT_OPEN
        val close = ThinkBlocks.SHORT_CLOSE

        val emptyTracker = ReasoningTracker()
        val bufEmpty = StringBuilder()
        bufEmpty.append(open)
        assertNull(emptyTracker.onAccumulated(bufEmpty, 0, 100L))
        assertEquals(0L, emptyTracker.thinkingStartedMs)
        bufEmpty.append("\n\n").append(close)
        assertNull(emptyTracker.onAccumulated(bufEmpty, open.length, 450L))
        assertNull(emptyTracker.completedSeconds)
        assertNull(emptyTracker.finalizeAt(bufEmpty.toString(), 600L))

        val realTracker = ReasoningTracker()
        val bufReal = StringBuilder()
        bufReal.append(open).append("checking")
        assertNull(realTracker.onAccumulated(bufReal, 0, 1000L))
        assertEquals(1000L, realTracker.thinkingStartedMs)
        bufReal.append(close).append("Hi!")
        val elapsed = realTracker.onAccumulated(bufReal, open.length + 4, 2400L)
        assertNotNull(elapsed)
        assertEquals(1.4, elapsed!!, 0.01)
    }

    @Test fun reasoningTrackerAccumulatesRepeatedBlocksWithoutOverwriting() {
        val tracker = ReasoningTracker()
        val buf = StringBuilder()
        buf.append(ThinkBlocks.SHORT_OPEN).append("step one")
        tracker.onAccumulated(buf, 0, 1_000L)
        buf.append(ThinkBlocks.SHORT_CLOSE).append("part A ")
        val first = tracker.onAccumulated(buf, 0, 1_500L)
        assertEquals(0.5, first!!, 0.01)

        val secondStart = buf.length
        buf.append(ThinkBlocks.SHORT_OPEN).append("step two")
        tracker.onAccumulated(buf, secondStart, 2_000L)
        buf.append(ThinkBlocks.SHORT_CLOSE).append("part B")
        val second = tracker.onAccumulated(buf, secondStart, 2_800L)
        assertEquals(1.3, second!!, 0.01)
        assertEquals(1.3, tracker.finalizeAt(buf.toString(), 3_000L)!!, 0.01)
    }

    @Test fun splitHandlesNewDelimitersMismatchedCloseAndStripsControlTokens() {
        val mismatched = ThinkBlocks.split("<think>idea</thinking>Final")
        assertEquals("idea", mismatched.think)
        assertEquals("Final", mismatched.answer)

        val thought = ThinkBlocks.split("<thought>check</thought>\nAnswer")
        assertEquals("check", thought.think)
        assertEquals("Answer", thought.answer)

        val bracket = ThinkBlocks.split("[THINK]trace[/THINK]Output")
        assertEquals("trace", bracket.think)
        assertEquals("Output", bracket.answer)

        val bot = ThinkBlocks.split("<|begin_of_thought|>deep<|end_of_thought|>Done")
        assertEquals("deep", bot.think)
        assertEquals("Done", bot.answer)

        val ctrl = ThinkBlocks.split("Hello<end_of_turn><unused12><|im_end|>!")
        assertNull(ctrl.think)
        assertEquals("Hello!", ctrl.answer)

        assertTrue(ThinkBlocks.promptStartsInReasoning("<|im_start|>assistant\n<think>\n"))
        assertFalse(ThinkBlocks.promptStartsInReasoning("<|im_start|>assistant\n"))
    }

    @Test fun kotlinStreamSplitterMatchesSharedT42VectorsAcrossChunkBoundaries() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) { it.parentFile }
            .take(6)
            .map { java.io.File(it, "rust/littlebit-core/tests/fixtures/t42_stream_vectors.tsv") }
            .firstOrNull { it.isFile }
        requireNotNull(root) { "t42_stream_vectors.tsv fixture not found" }

        fun unescape(s: String): String {
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        '0' -> {}
                        '\\' -> out.append('\\')
                        else -> {
                            out.append('\\')
                            out.append(s[i + 1])
                        }
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        var checked = 0
        for (rawLine in root.readLines()) {
            val line = rawLine.trimEnd('\r')
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split('\t')
            assertEquals("malformed fixture row: $line", 4, cols.size)
            val name = cols[0]
            val input = unescape(cols[1])
            val expR = unescape(cols[2])
            val expA = unescape(cols[3])

            val maxSize = input.length.coerceAtLeast(1)
            for (chunkSize in 1..maxSize) {
                val splitter = ThinkBlocks.StreamSplitter()
                val gotR = StringBuilder()
                val gotA = StringBuilder()
                var offset = 0
                while (offset < input.length) {
                    val end = (offset + chunkSize).coerceAtMost(input.length)
                    val d = splitter.feed(input.substring(offset, end), streaming = true)
                    gotR.append(d.reasoning)
                    gotA.append(d.answer)
                    offset = end
                }
                val tail = splitter.feed("", streaming = false)
                gotR.append(tail.reasoning)
                gotA.append(tail.answer)
                assertEquals("$name chunk=$chunkSize reasoning", expR, gotR.toString())
                assertEquals("$name chunk=$chunkSize answer", expA, gotA.toString())
            }
            checked++
        }
        assertTrue(checked >= 15)
    }

    @Test fun resilientSegmenterRecoversCleanlyAndReleasesHandles() {
        val seg = com.littlebit.chat.engine.StreamSegmenter.openResilient(initialInReasoning = false)
        seg.use { s ->
            val a = s.feed("<think>plan ", streaming = true)
            assertEquals("plan ", a?.reasoning.orEmpty())
            val b = s.feed("more</think>final", streaming = true)
            assertEquals("more", b?.reasoning.orEmpty())
            assertEquals("final", b?.answer.orEmpty())
            assertTrue(b?.reasoningClosed == true)
            s.finish()
        }
        // Calling feed after close gracefully recovers via Kotlin fallback without throwing.
        val afterClose = seg.feed("<think>after</think>ok", streaming = false)
        assertTrue(seg.recoveredToFallback)
        assertEquals("after", afterClose?.reasoning)
        assertEquals("ok", afterClose?.answer)
    }
}
