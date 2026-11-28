package com.littlebit.chat

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ChatSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val messages = turns(4) + listOf(
            ChatMessage("assistant", "stray reply"),
            ChatMessage("tool", "ignored"),
            ChatMessage("assistant", "final"),
        )
        val selected = ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 6)
        // Everything before the reply that starts the recent window, so no
        // reply is summarized away from its question.
        assertEquals(5, selected.size)
        assertEquals("turn 4 content", selected.last().content)
    }

    @Test
    fun `synthetic trim markers are never summarized`() {
        val marker = ChatBudget.trimmedNotice(3)
        val messages = listOf(
            ChatMessage("system", marker),
            ChatMessage("user", "real question"),
            ChatMessage("assistant", "real reply"),
        ) + turns(4, role = "user")
        val selected = ChatSummary.selectTurnsToSummarize(messages, keepRecentCount = 6)
        assertTrue(selected.none { it.role == "system" })
        assertEquals("real question", selected[0].content)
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
}