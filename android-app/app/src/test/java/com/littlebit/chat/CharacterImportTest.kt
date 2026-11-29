package com.littlebit.chat

import com.littlebit.chat.character.CharacterImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Import identity: a colliding document id must never overwrite a card. */
class CharacterImportTest {

    @Test
    fun `a colliding document id gets a fresh identity`() {
        val id = CharacterImport.importId("elena", "elena.png", setOf("elena")) { "fresh-uuid" }
        assertEquals("fresh-uuid", id)
        assertNotEquals("elena", id)
    }

    @Test
    fun `a free document id is kept`() {
        assertEquals("elena", CharacterImport.importId("elena", "elena.png", emptySet()))
    }

    @Test
    fun `the file name seeds the id when the document carries none`() {
        assertEquals("My_Card_json", CharacterImport.importId("", "My Card.json", emptySet()))
        assertEquals("My_Card_json", CharacterImport.importId("   ", "My Card.json", emptySet()))
    }

    @Test
    fun `a colliding file name also gets a fresh identity`() {
        val id = CharacterImport.importId("", "My Card.json", setOf("My_Card_json")) { "fresh" }
        assertEquals("fresh", id)
    }
}
