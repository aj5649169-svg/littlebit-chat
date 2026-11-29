package com.littlebit.chat

import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.lore.LoreEntry
import com.littlebit.chat.data.lore.LoreMatch
import com.littlebit.chat.data.lore.LorePosition
import com.littlebit.chat.data.prompt.AuthorNote
import com.littlebit.chat.data.prompt.PromptAssembler
import com.littlebit.chat.engine.ChatTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unified prompt assembly: macros, lore placement, summary and the KV hash. */
class PromptAssemblerTest {

    private fun turn(role: String, content: String) = ChatMessage(role, content)

    private val card = CharacterCard(
        id = "c",
        name = "Elena",
        description = "A cartographer",
        personality = "curious",
        scenario = "a port town",
    )

    private fun assemble(
        matches: List<LoreMatch> = emptyList(),
        note: AuthorNote = AuthorNote(),
        summary: String? = null,
        history: List<ChatMessage> = listOf(turn("user", "hi")),
        userText: String = "and the weather?",
        template: String = ChatTemplate.MODEL_DEFAULT.id,
        fast: Boolean = false,
    ) = PromptAssembler.assemble(
        systemPrompt = "You are helpful.",
        characterCard = card,
        userPersona = "Ravi",
        userName = "Ravi",
        loreMatches = matches,
        authorNote = note,
        chatSummary = summary,
        history = history,
        userText = userText,
        fast = fast,
        chatTemplate = template,
        customTemplate = "",
    )

    private fun match(id: String, content: String, position: LorePosition, depth: Int = 4) = LoreMatch(
        LoreEntry(id = id, keys = listOf("k"), content = content, position = position, depth = depth),
    )

    @Test
    fun `the system block carries the card fields`() {
        val system = assemble().system
        assertTrue(system.contains("You are helpful."))
        assertTrue(system.contains("A cartographer"))
        assertTrue(system.contains("curious"))
        assertTrue(system.contains("a port town"))
    }

    @Test
    fun `macros expand on card and system fields only`() {
        val prompt = PromptAssembler.assemble(
            systemPrompt = "Speak to {{user}} in {{scenario}}.",
            characterCard = card,
            userPersona = "Ravi",
            userName = "Ravi",
            loreMatches = emptyList(),
            authorNote = AuthorNote(),
            chatSummary = null,
            history = listOf(turn("user", "{{char}} is not a template")),
            userText = "{{char}} typed by the user",
            fast = false,
            chatTemplate = ChatTemplate.MODEL_DEFAULT.id,
            customTemplate = "",
        )
        // The authored templates resolve both macros at once.
        assertTrue(prompt.system.contains("Speak to Ravi in a port town."))
        // Raw user text is never macro-expanded.
        assertEquals("{{char}} typed by the user", prompt.turns.last().content)
        assertTrue(prompt.turns.any { it.content == "{{char}} is not a template" })
    }

    @Test
    fun `before_char lore joins the system block`() {
        val system = assemble(matches = listOf(match("b", "The town is foggy.", LorePosition.BEFORE_CHAR))).system
        assertTrue(system.contains("The town is foggy."))
    }

    @Test
    fun `before_char lore sits ahead of the character card`() {
        val system = assemble(matches = listOf(match("b", "The town is foggy.", LorePosition.BEFORE_CHAR))).system
        assertTrue(system.contains("a port town"))
        assertTrue(system.indexOf("The town is foggy.") < system.indexOf("a port town"))
    }

    @Test
    fun `after_char lore is appended after the card`() {
        val system = assemble(matches = listOf(match("a", "End of world info.", LorePosition.AFTER_CHAR))).system
        assertTrue(system.indexOf("a port town") < system.indexOf("End of world info."))
    }

    @Test
    fun `at_depth lore is injected at the requested depth`() {
        val history = listOf(turn("user", "one"), turn("assistant", "two"), turn("user", "three"))
        val turns = assemble(
            matches = listOf(match("d", "Deep note.", LorePosition.AT_DEPTH, depth = 1)),
            history = history,
            userText = "four",
        ).turns
        // Depth 1 lands directly above the newest turn.
        assertEquals("Deep note.", turns[turns.size - 2].content)
        assertEquals("user", turns.last().role)
        assertEquals("four", turns.last().content)
    }

    @Test
    fun `the author note is placed by the same rule`() {
        val history = listOf(turn("user", "one"), turn("assistant", "two"))
        val turns = assemble(note = AuthorNote("Stay terse.", depth = 1), history = history, userText = "three").turns
        assertEquals("Stay terse.", turns[turns.size - 2].content)
        assertEquals("three", turns.last().content)
    }

    @Test
    fun `two depth notes keep their relative order`() {
        val history = listOf(turn("user", "one"), turn("assistant", "two"), turn("user", "three"))
        val turns = assemble(
            matches = listOf(match("deep", "Deep.", LorePosition.AT_DEPTH, depth = 3)),
            note = AuthorNote("Shallow.", depth = 1),
            history = history,
            userText = "four",
        ).turns
        // Base is [one, two, three, four]; the deepest note lands first.
        assertEquals(6, turns.size)
        assertEquals("Deep.", turns[1].content)
        assertEquals("Shallow.", turns[4].content)
        assertEquals("four", turns.last().content)
    }

    @Test
    fun `the summary rides the system block`() {
        val system = assemble(summary = "user plans Kyoto in April").system
        assertTrue(system.contains("Summary of earlier turns"))
        assertTrue(system.contains("user plans Kyoto in April"))
    }

    @Test
    fun `model_default renders through the injected engine path`() {
        val rendered = PromptAssembler.assemble(
            systemPrompt = "System",
            characterCard = null,
            userPersona = "Ravi",
            userName = "Ravi",
            loreMatches = emptyList(),
            authorNote = AuthorNote(),
            chatSummary = null,
            history = listOf(turn("user", "hi")),
            userText = "again",
            fast = false,
            chatTemplate = ChatTemplate.MODEL_DEFAULT.id,
            customTemplate = "",
            modelDefaultRenderer = { system, turns -> "$system|${turns.size}" },
        )
        assertEquals("System|2", rendered.text)
    }

    @Test
    fun `a named template renders and stays neutral`() {
        val prompt = assemble(template = ChatTemplate.CHATML.id)
        assertTrue(prompt.text.contains("You are helpful."))
        assertTrue(prompt.text.contains("A cartographer"))
        assertTrue(prompt.text.contains("and the weather?"))
        // MODEL_DEFAULT neutrality is preserved: no Kotlin-side rendering.
        assertTrue(PromptAssembler.assemble(
            systemPrompt = "S", characterCard = null, userPersona = "R", userName = "R",
            loreMatches = emptyList(), authorNote = AuthorNote(), chatSummary = null,
            history = emptyList(), userText = "u", fast = false,
            chatTemplate = ChatTemplate.MODEL_DEFAULT.id, customTemplate = "",
        ).text.isEmpty())
    }

    @Test
    fun `the hash changes when any assembled input changes`() {
        val base = assemble().promptHash
        assertEquals(base, assemble().promptHash)
        assertNotEquals(base, assemble(userText = "different").promptHash)
        assertNotEquals(
            base,
            assemble(matches = listOf(match("b", "New lore.", LorePosition.BEFORE_CHAR))).promptHash,
        )
        assertNotEquals(base, assemble(note = AuthorNote("Be terse.")).promptHash)
        assertNotEquals(base, assemble(note = AuthorNote("Be terse.", depth = 2)).promptHash)
        assertNotEquals(base, assemble(summary = "a summary").promptHash)
        assertNotEquals(base, assemble(template = ChatTemplate.CHATML.id).promptHash)
        assertNotEquals(base, assemble(history = listOf(turn("user", "other"))).promptHash)
        val fast = assemble(fast = true)
        assertNotEquals(base, fast.promptHash)
    }

    @Test
    fun `the hash is a full sha-256 hex string`() {
        val hash = assemble().promptHash
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `placeAtDepth clamps an absurd depth`() {
        val turns = listOf(ChatTemplate.Turn("user", "a"))
        val placed = PromptAssembler.placeAtDepth(turns, listOf("deep" to 99))
        assertEquals(2, placed.size)
        assertEquals("deep", placed[0].content)
        assertEquals("a", placed[1].content)
    }

    @Test
    fun `placeAtDepth is a pure re-placement`() {
        val turns = listOf(ChatTemplate.Turn("user", "a"), ChatTemplate.Turn("user", "b"))
        val notes = listOf("x" to 1)
        assertEquals(
            PromptAssembler.placeAtDepth(turns, notes),
            PromptAssembler.placeAtDepth(turns, notes),
        )
    }

    @Test
    fun `normalizeDepth keeps a usable range`() {
        assertEquals(1, PromptAssembler.normalizeDepth(0))
        assertEquals(1, PromptAssembler.normalizeDepth(-3))
        assertEquals(4, PromptAssembler.normalizeDepth(4))
        assertEquals(99, PromptAssembler.normalizeDepth(500))
    }
}