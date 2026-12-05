package com.littlebit.chat

import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.lore.LoreEntry
import com.littlebit.chat.data.lore.LorePosition
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.data.prompt.AuthorNote
import com.littlebit.chat.data.prompt.ContextPlanner
import com.littlebit.chat.data.prompt.LexicalContextRetriever
import com.littlebit.chat.data.prompt.PromptAssembler
import com.littlebit.chat.data.prompt.RetrievalMode
import com.littlebit.chat.engine.TokenEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextPlannerAndRetrievalTest {

    @Test
    fun `long conversation rescues relevant older turn via lexical retrieval and stays bounded`() {
        val history = buildList {
            add(ChatMessage("user", "My favorite deployment database engine is PostgreSQL 16 on port 5439."))
            add(ChatMessage("assistant", "Noted: PostgreSQL 16 on port 5439."))
            for (idx in 1..40) {
                add(ChatMessage("user", "General filler question number $idx about cooking pasta and weather."))
                add(ChatMessage("assistant", "General filler answer number $idx with unrelated commentary."))
            }
        }
        val plan = ContextPlanner.planTurn(
            contextCapacity = 900,
            baseSystemPrompt = "You are a concise assistant.",
            noteLines = emptyList(),
            lorebook = null,
            loreScanLines = emptyList(),
            authorNote = AuthorNote(),
            summary = null,
            history = history,
            userText = "Which PostgreSQL port did I specify earlier?",
            countTokens = { TokenEstimator.estimate(it) },
        )

        assertEquals(RetrievalMode.LEXICAL, plan.retrievalMode)
        assertTrue(plan.history.size < history.size)
        assertTrue(plan.retrievedTurns.any { it.turn.message.content.contains("5439") })
        assertTrue(plan.retrievedBlock.orEmpty().contains("lexical match"))
        assertTrue(plan.allocation.output >= 128)
        assertTrue(plan.allocation.used <= 900)
    }

    @Test
    fun `small 512 context window protects system prompt user message output reserve and caps lore`() {
        val bigLore = Lorebook(
            id = "lore",
            name = "Big",
            entries = (1..8).map { idx ->
                LoreEntry(
                    id = "e$idx",
                    keys = listOf("dragon"),
                    content = "Dragon entry $idx " + "Scale armor and fire breath details. ".repeat(6),
                    position = LorePosition.AFTER_CHAR,
                    priority = 100 - idx,
                )
            },
        )
        val notes = listOf("Important note: Keep answers strictly brief.")
        val plan = ContextPlanner.planTurn(
            contextCapacity = 512,
            baseSystemPrompt = "System instructions.",
            noteLines = notes,
            lorebook = bigLore,
            loreScanLines = listOf("Tell me about dragon lore."),
            authorNote = AuthorNote(),
            summary = "Long prior summary that should yield when small window needs space.",
            history = listOf(
                ChatMessage("user", "Earlier user turn."),
                ChatMessage("assistant", "Earlier assistant turn."),
            ),
            userText = "Summarize dragon lore.",
            countTokens = { TokenEstimator.estimate(it) },
        )

        assertEquals(128, plan.allocation.output)
        assertTrue("notes budget must stay capped at <= 1/4 free window", plan.allocation.notes <= (512 - 128) / 4)
        assertTrue("lore must respect dynamic notes budget", plan.loreMatches.size < 8)
    }

    @Test
    fun `lexical retriever does not invent irrelevant hits on unmatched query`() {
        val history = listOf(
            ChatMessage("user", "Discuss orbital mechanics and Hohmann transfers."),
            ChatMessage("assistant", "Delta-v calculations explained."),
        )
        val plan = ContextPlanner.planTurn(
            contextCapacity = 2048,
            baseSystemPrompt = "System.",
            noteLines = emptyList(),
            lorebook = null,
            loreScanLines = emptyList(),
            authorNote = AuthorNote(),
            summary = null,
            history = history,
            userText = "What is the recipe for sourdough bread?",
            countTokens = { TokenEstimator.estimate(it) },
        )
        val zeroHits = LexicalContextRetriever.retrieve(
            query = "completely disjoint bananas helicopters",
            candidates = history.mapIndexed { i, m -> com.littlebit.chat.data.prompt.IndexedTurn(i, m) },
            tokenBudget = 256,
            countTokens = { TokenEstimator.estimate(it) },
        )
        assertTrue(zeroHits.selected.isEmpty())
        assertNull(plan.retrievedBlock)
    }

    @Test
    fun `prompt hash invalidates on custom template and retrieved context changes`() {
        val a = PromptAssembler.assemble(
            systemPrompt = "Sys",
            characterCard = null,
            userPersona = "",
            userName = "",
            loreMatches = emptyList(),
            authorNote = AuthorNote(),
            chatSummary = null,
            history = emptyList(),
            userText = "Hi",
            fast = false,
            chatTemplate = "custom",
            customTemplate = "A {{prompt}}",
            retrievedContext = null,
        )
        val b = PromptAssembler.assemble(
            systemPrompt = "Sys",
            characterCard = null,
            userPersona = "",
            userName = "",
            loreMatches = emptyList(),
            authorNote = AuthorNote(),
            chatSummary = null,
            history = emptyList(),
            userText = "Hi",
            fast = false,
            chatTemplate = "custom",
            customTemplate = "B {{prompt}}",
            retrievedContext = null,
        )
        val c = PromptAssembler.assemble(
            systemPrompt = "Sys",
            characterCard = null,
            userPersona = "",
            userName = "",
            loreMatches = emptyList(),
            authorNote = AuthorNote(),
            chatSummary = null,
            history = emptyList(),
            userText = "Hi",
            fast = false,
            chatTemplate = "custom",
            customTemplate = "A {{prompt}}",
            retrievedContext = "Relevant earlier turns (lexical match):\n- User: port 5439",
        )
        assertNotEquals(a.promptHash, b.promptHash)
        assertNotEquals(a.promptHash, c.promptHash)
        assertFalse(a.system.contains("lexical match"))
        assertTrue(c.system.contains("lexical match"))
    }
}
