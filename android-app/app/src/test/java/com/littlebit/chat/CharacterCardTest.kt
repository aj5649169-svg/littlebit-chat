package com.littlebit.chat

import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.CharacterJson
import com.littlebit.chat.character.CharacterLink
import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.Assistants
import com.littlebit.chat.data.AssistantCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Card parsing, serialization and the assistant codec that carries links. */
class CharacterCardTest {

    private val v2Json = """
        {"spec":"chara_card_v2","data":{
          "name":"Elena",
          "description":"A cartographer of lost rivers.",
          "personality":"curious, blunt",
          "scenario":"a rain-soaked port town",
          "first_mes":"Elena looks up from her charts.",
          "mes_example":"<START>\n{{user}}: hello",
          "system_prompt":"Stay in character.",
          "post_history_instructions":"Keep replies under 80 words.",
          "alternate_greetings":["Elena nods.","Elena is late."],
          "creator_notes":"v2 sample",
          "tags":["adventure","female"],
          "extensions":{"littlebit_id":"card-elena","fav":true}
        }}
    """.trimIndent()

    private val v1Json = """
        {"name":"Legacy Artist","description":"paints in oils",
         "personality":"quiet","scenario":"a studio at night",
         "first_mes":"Hello there.","mes_example":"<START>"}
    """.trimIndent()

    @Test
    fun `a v2 card is parsed field for field`() {
        val result = CharacterJson.parse(v2Json)
        assertTrue(result is CharacterJson.Result.Success)
        val card = (result as CharacterJson.Result.Success).card
        assertEquals("Elena", card.name)
        assertEquals("A cartographer of lost rivers.", card.description)
        assertEquals("curious, blunt", card.personality)
        assertEquals("a rain-soaked port town", card.scenario)
        assertEquals("Elena looks up from her charts.", card.firstMessage)
        assertEquals("<START>\n{{user}}: hello", card.messageExample)
        assertEquals("Stay in character.", card.systemPrompt)
        assertEquals("Keep replies under 80 words.", card.postHistoryInstructions)
        assertEquals(listOf("Elena nods.", "Elena is late."), card.alternateGreetings)
        assertEquals("v2 sample", card.creatorNotes)
        assertEquals(listOf("adventure", "female"), card.tags)
        assertEquals(CharacterCard.SPEC_V2, card.spec)
        assertEquals("card-elena", card.id)
    }

    @Test
    fun `a v1 flat card is lifted into the same shape`() {
        val result = CharacterJson.parse(v1Json, fallbackId = "legacy")
        assertTrue(result is CharacterJson.Result.Success)
        val card = (result as CharacterJson.Result.Success).card
        assertEquals(CharacterCard.SPEC_V1, card.spec)
        assertEquals("Legacy Artist", card.name)
        assertEquals("paints in oils", card.description)
        assertEquals("a studio at night", card.scenario)
        assertEquals("Hello there.", card.firstMessage)
        // v1 cards never had these, so they stay absent rather than empty.
        assertNull(card.systemPrompt)
        assertNull(card.postHistoryInstructions)
        assertEquals("legacy", card.id)
        assertFalse(card.isBlank)
    }

    @Test
    fun `write then parse is lossless`() {
        val original = (CharacterJson.parse(v2Json) as CharacterJson.Result.Success).card
        val restored = (CharacterJson.parse(CharacterJson.write(original)) as CharacterJson.Result.Success).card
        assertEquals(original.name, restored.name)
        assertEquals(original.description, restored.description)
        assertEquals(original.personality, restored.personality)
        assertEquals(original.scenario, restored.scenario)
        assertEquals(original.firstMessage, restored.firstMessage)
        assertEquals(original.messageExample, restored.messageExample)
        assertEquals(original.systemPrompt, restored.systemPrompt)
        assertEquals(original.postHistoryInstructions, restored.postHistoryInstructions)
        assertEquals(original.alternateGreetings, restored.alternateGreetings)
        assertEquals(original.creatorNotes, restored.creatorNotes)
        assertEquals(original.tags, restored.tags)
        assertEquals(original.id, restored.id)
        // Written as the documented v2 shape regardless of the input spec.
        assertEquals(CharacterCard.SPEC_V2, restored.spec)
    }

    @Test
    fun `unicode and escapes survive the round trip`() {
        val card = CharacterCard(
            id = "id-1",
            name = "Elena \"The Cartographer\"",
            description = "line one\nline two\twith a tab and a \\ backslash",
            firstMessage = "Überraschung — 日本語 🗺️",
        )
        val restored = (CharacterJson.parse(CharacterJson.write(card)) as CharacterJson.Result.Success).card
        assertEquals(card.name, restored.name)
        assertEquals(card.description, restored.description)
        assertEquals(card.firstMessage, restored.firstMessage)
    }

    @Test
    fun `an empty or junk document fails cleanly`() {
        assertTrue(CharacterJson.parse("") is CharacterJson.Result.Failure)
        assertTrue(CharacterJson.parse("not json at all") is CharacterJson.Result.Failure)
        assertTrue(CharacterJson.parse("[1,2,3]") is CharacterJson.Result.Failure)
    }

    @Test
    fun `a truncated document is refused instead of returning missing fields`() {
        // Ends mid-object: must not parse into a half-populated card that could
        // overwrite a stored one on re-import.
        val truncated = """{"spec":"chara_card_v2","data":{"name":"Elena","description":"A carto"""
        assertTrue(CharacterJson.parse(truncated) is CharacterJson.Result.Failure)
        // A closed document still parses, so the refusal is about truncation.
        val complete = """{"spec":"chara_card_v2","data":{"name":"Elena"}}"""
        assertTrue(CharacterJson.parse(complete) is CharacterJson.Result.Success)
        val trailing = """{"spec":"chara_card_v2","data":{"name":"Elena"}} extra"""
        assertTrue(CharacterJson.parse(trailing) is CharacterJson.Result.Failure)
        val missingColon = """{"spec" "chara_card_v2"}"""
        assertTrue(CharacterJson.parse(missingColon) is CharacterJson.Result.Failure)
        val unclosedString = """{"spec":"chara_card_v2"""
        assertTrue(CharacterJson.parse(unclosedString) is CharacterJson.Result.Failure)
    }

    @Test
    fun `explicit nulls become absent card fields`() {
        val withNulls = """
            {"spec":"chara_card_v2","data":{
              "name":"Elena","description":null,"first_mes":null,"tags":["a",null,"b"]}}
        """.trimIndent()
        val card = (CharacterJson.parse(withNulls) as CharacterJson.Result.Success).card
        assertEquals("Elena", card.name)
        assertNull(card.systemPrompt)
        assertEquals("", card.description)
        assertEquals(listOf("a", "b"), card.tags.filter { it.isNotBlank() })
    }

    @Test
    fun `a document above the size cap is refused before parsing`() {
        // Building the document just past the cap keeps the assertion honest
        // without a second full parse of the oversized string.
        val oversized = "x".repeat(CharacterJson.MAX_DECODED_CHARS.toInt() + 16)
        assertTrue(CharacterJson.parse(oversized) is CharacterJson.Result.Failure)
        assertEquals(CharacterJson.MAX_DECODED_CHARS, 2L * 1024 * 1024)
    }

    @Test
    fun `a blank card is detected`() {
        assertTrue(CharacterCard.blank().isBlank)
        assertTrue(CharacterCard(id = "x", name = "  ").isBlank)
        assertFalse(CharacterCard(id = "x", name = "Elena").isBlank)
        assertEquals("Unnamed card", CharacterCard.blank().label)
    }

    @Test
    fun `assistant links round trip through the codec`() {
        val assistant = Assistant(
            id = "elena",
            name = "Elena",
            systemPrompt = "You are Elena.",
            temperature = 0.9,
            linkedCharacterId = "card-elena",
            templateId = "chatml",
            samplerPresetId = "preset-1",
            modelUri = "content://models/llama.gguf",
        )
        val restored = AssistantCodec.decode(AssistantCodec.encode(listOf(assistant)))
        assertEquals(1, restored.size)
        val card = restored[0]
        assertEquals(assistant.id, card.id)
        assertEquals(assistant.name, card.name)
        assertEquals(assistant.systemPrompt, card.systemPrompt)
        assertEquals(assistant.temperature, card.temperature)
        assertEquals("card-elena", card.linkedCharacterId)
        assertEquals("chatml", card.templateId)
        assertEquals("preset-1", card.samplerPresetId)
        assertEquals("content://models/llama.gguf", card.modelUri)
        assertTrue(card.hasCharacterLink)
    }

    @Test
    fun `a pre-link assistant still decodes with blank links`() {
        // Six-field rows written before character links existed.
        val legacy = AssistantCodec.encode(
            listOf(Assistant("coder", "Coder", "You code.", 0.7, 2048, null)),
        )
        val restored = AssistantCodec.decode(legacy)
        assertEquals(1, restored.size)
        val assistant = restored[0]
        assertEquals("coder", assistant.id)
        assertEquals(0.7, assistant.temperature!!, 0.0)
        assertEquals(2048, assistant.maxTokens)
        assertEquals("", assistant.linkedCharacterId)
        assertEquals("", assistant.templateId)
        assertEquals("", assistant.samplerPresetId)
        assertEquals("", assistant.modelUri)
        assertFalse(assistant.hasCharacterLink)
    }

    @Test
    fun `link state reports emptiness`() {
        assertTrue(CharacterLink().isEmpty)
        assertTrue(CharacterLink(modelUri = "").isEmpty)
        val link = CharacterLink(characterId = "c", modelUri = "m")
        assertTrue(link.hasCharacter)
        assertFalse(link.isEmpty)
        // The default assistant list stays link-free.
        assertTrue(Assistants.defaults.all { !it.hasCharacterLink })
        assertNotNull(Assistants.defaults.firstOrNull())
    }
}