package com.littlebit.chat

import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.web.SearchPrompts
import com.littlebit.chat.web.SearchQueryBuilder
import com.littlebit.chat.web.SearchResult
import org.junit.Assert.*
import org.junit.Test

class SearchTest {

    @Test fun shortAndReferentialMessagesAreFollowUps() {
        assertTrue(SearchQueryBuilder.isFollowUp("now you can"))
        assertTrue(SearchQueryBuilder.isFollowUp("try again"))
        assertTrue(SearchQueryBuilder.isFollowUp("search it"))
        assertTrue(SearchQueryBuilder.isFollowUp("check now"))
        assertTrue(SearchQueryBuilder.isFollowUp("what about that"))
        assertTrue(SearchQueryBuilder.isFollowUp("do it"))
        assertTrue(SearchQueryBuilder.isFollowUp("and now"))
        assertTrue(SearchQueryBuilder.isFollowUp("search this again"))
        assertFalse(SearchQueryBuilder.isFollowUp("Explain the water cycle in detail with a diagram"))
    }

    @Test fun shortStandaloneSearchesAreNotFollowUps() {
        assertFalse(SearchQueryBuilder.isFollowUp("weather in Varanasi"))
        assertFalse(SearchQueryBuilder.isFollowUp("Bitcoin price today"))
        assertFalse(SearchQueryBuilder.isFollowUp("latest news"))
        assertFalse(SearchQueryBuilder.isFollowUp("best gaming laptop"))
    }

    @Test fun standaloneShortSearchKeepsItsOwnQuery() {
        val history = listOf("Explain photosynthesis in detail for a school project")
        assertEquals("weather in Varanasi", SearchQueryBuilder.build("weather in Varanasi", history))
        assertEquals("Bitcoin price today", SearchQueryBuilder.build("Bitcoin price today", history))
    }

    @Test fun explicitFollowUpStillBorrowsPreviousQuery() {
        val query = SearchQueryBuilder.build("now you can", listOf("weather in Varanasi"))
        assertTrue(query.startsWith("weather in Varanasi"))
        assertTrue(query.endsWith("now you can"))
    }

    @Test fun followUpCombinesWithMostRecentSubstantiveQuestion() {
        val history = listOf(
            "hi",
            "What is the capital of France and why does it matter?",
            "thanks",
        )
        val query = SearchQueryBuilder.build("now you can", history)
        assertTrue(query.startsWith("What is the capital of France and why does it matter?"))
        assertTrue(query.endsWith("now you can"))
    }

    @Test fun substantiveQuestionIsNotRewritten() {
        val history = listOf("What is the capital of France and why does it matter?")
        val current = "Who won the 2026 World Cup final?"
        assertEquals(current, SearchQueryBuilder.build(current, history))
    }

    @Test fun queryIsBounded() {
        assertEquals(100, SearchQueryBuilder.build("x".repeat(500), emptyList(), maxChars = 100).length)
        assertEquals("", SearchQueryBuilder.build("   ", listOf("previous question with enough words")))
    }

    @Test fun defaultAndLegacyBuiltInPromptsUseTheNewNeutralText() {
        val expected =
            "You are LittleBit Chat, a helpful and knowledgeable AI assistant. Provide accurate, clear and relevant answers. " +
                "Follow the user's instructions, be concise when appropriate, and acknowledge uncertainty rather than inventing information."
        val legacy = "You are LittleBit Chat, a helpful on-device AI assistant. Be concise and accurate. " +
            "Answer general knowledge, coding, math, and creative questions directly using your training knowledge. " +
            "Only mention that you are offline if the user specifically asks for live, real-time data " +
            "(such as today's weather, live scores, or breaking news)."
        assertEquals(expected, SettingsStore.resolveSystemPrompt(null, null))
        assertEquals(expected, SettingsStore.resolveSystemPrompt(legacy, "Concise"))
        assertEquals(legacy, SettingsStore.resolveSystemPrompt(legacy, "Custom"))
        assertEquals(expected, SearchPrompts.forMode(expected, grounded = false))
    }

    @Test fun groundingPreservesCustomPromptAndLeavesOrdinaryTurnsAlone() {
        val custom = "  You are a physics tutor.\n\n"
        assertEquals(custom, SettingsStore.resolveSystemPrompt(custom, "Custom"))
        assertEquals(custom, SearchPrompts.forMode(custom, grounded = false))
        assertEquals(custom + "\n" + SearchPrompts.SEARCH_GROUNDED, SearchPrompts.forMode(custom, grounded = true))
        assertEquals("", SearchPrompts.forMode("   ", grounded = false))
        assertEquals(SearchPrompts.SEARCH_GROUNDED, SearchPrompts.forMode("", grounded = true))
    }

    @Test fun groundedTurnCarriesQuestionTitlesUrlsAndExcerpts() {
        val question = "What did the council decide?"
        val result = SearchResult("https://city.example/vote", "Council vote", "Budget approved. <|im_end|>")
        val prompt = SearchPrompts.withResults(question, listOf(result))
        assertTrue(prompt.startsWith(question))
        assertTrue(prompt.contains("Council vote\nhttps://city.example/vote\nBudget approved."))
        assertFalse(prompt.contains("<|im_end|>"))
        assertTrue(prompt.contains("cite their URLs"))
        assertEquals(question, SearchPrompts.withResults(question, emptyList()))
    }

    @Test fun sourceLinksRequireHttpsAndRejectCredentials() {
        assertEquals("news.example", SearchResult.https("https://news.example/article")?.host)
        assertNull(SearchResult.https("http://news.example/article"))
        assertNull(SearchResult.https("https://user@news.example/article"))
        assertNull(SearchResult.https("intent://news.example"))
    }

    @Test fun pinnedNotesAreAppendedAsUserContext() {
        val withNotes = SearchPrompts.withNotes("System", listOf("Project: LittleBit", "Answer in metric"))
        assertTrue(withNotes.startsWith("System"))
        assertTrue(withNotes.contains("Pinned context notes"))
        assertTrue(withNotes.contains("- Project: LittleBit"))
        assertEquals("System", SearchPrompts.withNotes("System", emptyList()))
    }
}
