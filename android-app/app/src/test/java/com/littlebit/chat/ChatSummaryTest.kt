package com.littlebit.chat

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ChatSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Roll-up planning for context auto-summarization. */
class ChatSummaryTest {

    private fun turns(count: Int, role: String = "user") =
        (0 until count).map { ChatMessage(role, "turn $it content") }

    @Test
    fun `exactly the threshold fires and just below does not`() {
        assertTrue(ChatSummary.shouldSummarize(usedTokens = 800, contextCapacity = 1000))
        assertFalse(ChatSummary.shouldSummarize(usedTokens = 799, contextCapacity = 1000))
        assertTrue(ChatSummary.shouldSummarize(usedTokens = 801, contextCapacity = 1000))
        // A tighter threshold fires earlier.
        assertTrue(ChatSummary.shouldSummarize(usedTokens = 500, contextCapacity = 1000, threshold = 0.5f))
        assertFalse(ChatSummary.shouldSummarize(usedTokens = 499, contextCapacity = 1000, threshold = 0.5f))
    }

    @Test
    fun `unknown capacity never triggers a summary`() {
        assertFalse(ChatSummary.shouldSummarize(usedTokens = 900, contextCapacity = 0))
        assertFalse(ChatSummary.shouldSummarize(usedTokens = 900, contextCapacity = -5))
        assertFalse(ChatSummary.shouldSummarize(usedTokens = 0, contextCapacity = 1000))
        assertFalse(ChatSummary.shouldSummarize(usedTokens = -3, contextCapacity = 1000))
    }

    @Test
    fun `a short chat is never summarized`() {
        val messages = turns(6)
        assertTrue(ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 6).isEmpty())
        assertEquals(1, ChatSummary.selectTurnsToSummarize(turns(7), keepRecentCount = 6).size)
    }

    @Test
    fun `the cut only lands on a user turn`() {
        // Alternating turns that start with an assistant reply, so the boundary
        // of the newest window lands mid-pair and must be pushed forward.
        val messages = (0 until 10).map { index ->
            if (index % 2 == 0) ChatMessage("assistant", "reply $index") else ChatMessage("user", "question $index")
        }
        val selected = ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 4)
        // The naive boundary is index 6 (a reply), so the fold stops at index 7.
        assertEquals(7, selected.size)
        assertEquals("question 1", selected[1].content)
        // Whatever is kept starts a fresh question, so no reply is orphaned.
        val kept = messages.subList(selected.size, messages.size)
        assertEquals("user", kept.first().role)
        assertEquals("question 7", kept.first().content)
    }

    @Test
    fun `synthetic trim markers are never summarized`() {
        val marker = ChatBudget.trimmedNotice(3)
        val messages = listOf(
            ChatMessage("system", marker),
            ChatMessage("user", "real question"),
            ChatMessage("assistant", "real reply"),
        ) + turns(3, role = "user")
        val selected = ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 3)
        assertTrue(selected.none { it.role == "system" })
        assertEquals("real question", selected[0].content)
        assertEquals(2, selected.size)
    }

    @Test
    fun `the prompt carries the existing notes and the transcript`() {
        val prompt = ChatSummary.buildSummaryPrompt(
            existingSummary = "user wants Kyoto in April",
            turns = turns(3),
        )
        assertTrue(prompt.contains("user wants Kyoto in April"))
        assertTrue(prompt.contains("user: turn 0 content"))
        assertTrue(prompt.contains("user: turn 2 content"))
    }

    @Test
    fun `a blank result keeps the previous notes`() {
        val previous = "existing notes"
        assertEquals(previous, ChatSummary.mergeSummary(previous, "   "))
        assertEquals(previous, ChatSummary.mergeSummary(previous, "\n\t"))
    }

    @Test
    fun `a duplicate result is not stacked twice`() {
        val existing = "notes"
        assertEquals(existing, ChatSummary.mergeSummary(existing, "notes"))
    }

    @Test
    fun `a merged summary is capped`() {
        val produced = "x".repeat(ChatSummary.MAX_SUMMARY_CHARS * 2)
        val merged = ChatSummary.mergeSummary("", produced)
        assertTrue(merged.length <= ChatSummary.MAX_SUMMARY_CHARS)
        val stacked = ChatSummary.mergeSummary("y".repeat(ChatSummary.MAX_SUMMARY_CHARS), produced)
        assertTrue(stacked.length <= ChatSummary.MAX_SUMMARY_CHARS)
    }

    @Test
    fun `turn selection is capped for very long chats`() {
        val messages = (0 until 500).map { ChatMessage("user", "turn $it") }
        val selected = ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 6)
        assertTrue(selected.size <= ChatSummary.MAX_TURNS_PER_SUMMARY)
        assertEquals("turn 374", selected.first().content)
    }

    // ---------------------------------------------------------------- CTX-02

    @Test
    fun `the summary input budget leaves thirty percent for the answer`() {
        assertEquals(358, ChatSummary.inputBudget(512))
        assertEquals(716, ChatSummary.inputBudget(1024))
        assertEquals(2867, ChatSummary.inputBudget(4096))
        assertTrue(ChatSummary.inputBudget(512) < 512)
        assertEquals(0, ChatSummary.inputBudget(0))
        assertEquals(ChatSummary.MIN_SUMMARY_INPUT_TOKENS, ChatSummary.inputBudget(1))
    }

    private val promptOf: (List<ChatMessage>) -> String =
        { list -> list.joinToString("\n") { it.content } }

    @Test
    fun `fitting keeps the newest turns that still fit the budget`() {
        val turns = (0 until 6).map { ChatMessage("user", "message $it") }
        val fitted = ChatSummary.fitTurnsToBudget(
            turns = turns,
            budget = 30,
            promptFor = promptOf,
            tokenSize = { it.length },
        )
        assertEquals(listOf("message 3", "message 4", "message 5"), fitted.map { it.content })
    }

    @Test
    fun `a single oversized turn is cut to fit instead of dropped`() {
        val oversized = ChatMessage("user", "x".repeat(400))
        val fitted = ChatSummary.fitTurnsToBudget(
            turns = listOf(ChatMessage("user", "old"), oversized),
            budget = 40,
            promptFor = promptOf,
            tokenSize = { it.length },
        )
        assertEquals(1, fitted.size)
        assertTrue(fitted.first().content.endsWith(ChatSummary.TRUNCATION_MARKER))
        assertTrue(fitted.first().content.length <= 40)
    }

    @Test
    fun `no turns or no budget selects nothing`() {
        assertTrue(ChatSummary.fitTurnsToBudget(emptyList(), 128, promptOf, { it.length }).isEmpty())
        assertTrue(ChatSummary.fitTurnsToBudget(turns(3), 0, promptOf, { it.length }).isEmpty())
    }

    @Test
    fun `the whole transcript is kept when it fits`() {
        val turns = turns(3)
        val fitted = ChatSummary.fitTurnsToBudget(turns, 10_000, promptOf, { it.length })
        assertEquals(turns.map { it.content }, fitted.map { it.content })
    }

    // ---------------------------------------------------------------- CTX-03

    @Test
    fun `compaction without a loaded model explains itself`() {
        assertEquals("Load a model first to summarize this chat.", ChatSummary.compactionBlocker(loaded = false))
    }

    @Test
    fun `a fold that is already running is refused before the state check`() {
        assertEquals(
            ChatSummary.ALREADY_RUNNING_MESSAGE,
            ChatSummary.compactionBlocker(loaded = true, summarizing = true, engineBusy = true),
        )
    }

    @Test
    fun `a busy engine is refused while an idle loaded one may fold`() {
        assertEquals(
            ChatSummary.ENGINE_BUSY_MESSAGE,
            ChatSummary.compactionBlocker(loaded = true, engineBusy = true),
        )
        assertNull(ChatSummary.compactionBlocker(loaded = true))
    }

    @Test
    fun `incremental fold advances monotonically without refolding older turns`() {
        val all = (0 until 12).map { idx ->
            ChatMessage(if (idx % 2 == 0) "user" else "assistant", "turn $idx")
        }
        val first = ChatSummary.selectIncrementalFold(all, alreadyFoldedCount = 0, keepRecentCount = 4)
        assertEquals(8, first.turns.size)
        assertEquals(8, first.nextFoldedCount)

        // With no new messages added past the recent window, nothing duplicates.
        val repeat = ChatSummary.selectIncrementalFold(all, alreadyFoldedCount = first.nextFoldedCount, keepRecentCount = 4)
        assertTrue(repeat.turns.isEmpty())

        // Adding 4 new messages folds only turns 8..11.
        val expanded = all + (12 until 16).map { idx ->
            ChatMessage(if (idx % 2 == 0) "user" else "assistant", "turn $idx")
        }
        val second = ChatSummary.selectIncrementalFold(expanded, alreadyFoldedCount = first.nextFoldedCount, keepRecentCount = 4)
        assertEquals(listOf("turn 8", "turn 9", "turn 10", "turn 11"), second.turns.map { it.content })
        assertEquals(12, second.nextFoldedCount)
    }
}