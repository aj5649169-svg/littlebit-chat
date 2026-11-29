package com.littlebit.chat

import com.littlebit.chat.data.ChatImport
import com.littlebit.chat.data.ChatImportResult
import com.littlebit.chat.data.ChatJson
import com.littlebit.chat.data.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Swipe variant model and the JSON round trip that preserves them. */
class VariantListTest {

    private fun assistantReply(content: String, id: String) =
        ChatMessage(role = "assistant", content = content, id = id)

    @Test
    fun `a plain reply has no swipes`() {
        val message = ChatMessage("assistant", "one answer")
        assertEquals(1, message.variantCount)
        assertFalse(message.hasSwipes)
        assertEquals("one answer", message.visibleContent)
        assertTrue(message.variants.isEmpty())
    }

    @Test
    fun `first swipe keeps the original as variant zero`() {
        val original = assistantReply("first", id = "m1")
        val swiped = original.swipeTo("second")
        assertEquals(2, swiped.variantCount)
        assertTrue(swiped.hasSwipes)
        assertEquals("first", swiped.variants[0].content)
        assertEquals("second", swiped.variants[1].content)
        assertEquals(1, swiped.activeVariant)
        assertEquals("second", swiped.visibleContent)
    }

    @Test
    fun `further swipes append instead of replacing`() {
        val message = assistantReply("a", id = "m1")
            .swipeTo("b")
            .swipeTo("c")
        assertEquals(3, message.variants.size)
        assertEquals(listOf("a", "b", "c"), message.variants.map { it.content })
        assertEquals(2, message.activeVariant)
        assertEquals("c", message.visibleContent)
    }

    @Test
    fun `variant ids are distinct and stable`() {
        val swiped = assistantReply("a", id = "m1").swipeTo("b").swipeTo("c")
        val ids = swiped.variants.map { it.id }
        assertEquals(ids.distinct().size, ids.size)
        swiped.variants.forEach { assertTrue(it.id.startsWith("m1#")) }
    }

    @Test
    fun `navigation clamps at both ends`() {
        val swiped = assistantReply("a", id = "m1").swipeTo("b").swipeTo("c")
        assertEquals(2, swiped.activeVariant)
        assertEquals(2, swiped.withVariantShift(5).activeVariant)
        assertEquals(0, swiped.withVariantShift(-9).activeVariant)
        assertEquals(1, swiped.withVariantShift(-1).activeVariant)
    }

    @Test
    fun `selecting an unknown swipe is ignored`() {
        val swiped = assistantReply("a", id = "m1").swipeTo("b")
        assertEquals(1, swiped.activeVariant)
        assertEquals(1, swiped.withVariantAt(7).activeVariant)
        assertEquals(1, swiped.withVariantAt(-1).activeVariant)
        val plain = ChatMessage("assistant", "no swipes")
        assertEquals(0, plain.withVariantAt(3).activeVariant)
        assertTrue(plain.withVariantAt(3).variants.isEmpty())
    }

    @Test
    fun `message ids are unique by default`() {
        assertNotEquals(ChatMessage("user", "x").id, ChatMessage("user", "x").id)
    }

    @Test
    fun `exported swipes import back unchanged`() {
        val session = ChatJson.EncodedSession(
            id = "chat-1",
            title = "Trip",
            updatedAt = 7L,
            messages = listOf(
                ChatMessage("user", "hi"),
                assistantReply("first", id = "msg-1").swipeTo("second"),
            ),
        )
        val json = ChatJson.encode(listOf(session))
        // Swipes are present, so they must round trip.
        assertTrue(json.contains("\"variants\""))
        assertTrue(json.contains("\"activeVariant\":1"))
        val parsed = ChatImport.parse(json)
        assertTrue(parsed is ChatImportResult.Success)
        val imported = (parsed as ChatImportResult.Success).chats[0].messages
        assertEquals(2, imported.size)
        val reply = imported[1]
        assertEquals(listOf("first", "second"), reply.variants.map { it.content })
        assertEquals(1, reply.activeVariant)
        assertEquals("second", reply.visibleContent)
        assertEquals("msg-1", reply.id)
    }

    @Test
    fun `a pre-swipe export imports as a plain reply`() {
        val json = ChatJson.encode(
            listOf(
                ChatJson.EncodedSession(
                    id = "c",
                    title = "T",
                    updatedAt = 1L,
                    messages = listOf(ChatMessage("user", "hello"), ChatMessage("assistant", "world")),
                ),
            ),
        )
        assertFalse("no swipes means no variants key", json.contains("\"variants\""))
        val parsed = ChatImport.parse(json)
        assertTrue(parsed is ChatImportResult.Success)
        val messages = (parsed as ChatImportResult.Success).chats[0].messages
        assertEquals(2, messages.size)
        assertTrue(messages[1].variants.isEmpty())
        assertEquals(0, messages[1].activeVariant)
        assertEquals("world", messages[1].content)
    }

    @Test
    fun `a variant timeline with braces imports intact`() {
        val swiped = assistantReply("plan { with } braces", id = "msg-2").swipeTo("second [ ]")
        val json = ChatJson.encode(
            listOf(
                ChatJson.EncodedSession(
                    id = "c",
                    title = "T",
                    updatedAt = 1L,
                    messages = listOf(swiped),
                ),
            ),
        )
        val parsed = ChatImport.parse(json) as ChatImportResult.Success
        val reply = parsed.chats[0].messages[0]
        assertEquals(2, reply.variants.size)
        assertEquals("plan { with } braces", reply.variants[0].content)
        assertEquals("second [ ]", reply.variants[1].content)
    }
}
