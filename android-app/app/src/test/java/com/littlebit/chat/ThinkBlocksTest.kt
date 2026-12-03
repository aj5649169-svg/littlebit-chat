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
}
