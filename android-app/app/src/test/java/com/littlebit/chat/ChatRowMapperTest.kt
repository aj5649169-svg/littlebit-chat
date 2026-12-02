package com.littlebit.chat

import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.data.db.ChatSql
import com.littlebit.chat.data.db.MessageRecord
import com.littlebit.chat.engine.ReplyTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRowMapperTest {

    @Test fun `message row round trip keeps every stored field`() {
        val original = ChatMessage(
            role = "assistant",
            content = "answer \"quoted\"\nnext line",
            fast = true,
            cutOff = true,
            timing = ReplyTiming(11, 12.5, 13, 14.5, 15.5, 16, 17),
            backend = "GPU · Vulkan",
            sources = listOf("https://one.example", "https://two.example"),
            searchQuery = "query",
            sourceTitles = mapOf("https://one.example" to "A source title"),
            createdAt = 1_700_000_000_000L,
            // A non-derived id: the fixture must fail if the mapper replaces a
            // message's own UUID with `chatId#ordinal`.
            id = "3f0c8b1e-6a42-4d1f-9a7e-8e5b2c9d0a11",
        )

        val row = ChatSql.toMessageRecord(original, chatId = "chat-a", ordinal = 7)
        val restored = ChatSql.toChatMessage(row)

        assertEquals(original, restored)
        assertEquals("chat-a", row.chatId)
        assertEquals(7, row.ordinal)
        assertEquals("3f0c8b1e-6a42-4d1f-9a7e-8e5b2c9d0a11", row.id)
        assertEquals(listOf("https://one.example", "https://two.example"), restored.sources)
    }

    @Test fun `a message keeps its own id when its ordinal changes`() {
        val message = ChatMessage("assistant", "stored", id = "uuid-7")
        val first = ChatSql.toMessageRecord(message, chatId = "chat-a", ordinal = 3)
        val moved = ChatSql.toMessageRecord(message, chatId = "chat-a", ordinal = 9)

        assertEquals("uuid-7", first.id)
        assertEquals("uuid-7", moved.id)
        assertEquals("uuid-7", ChatSql.toChatMessage(moved).id)
    }

    @Test fun `a blank id still falls back to the chat ordinal`() {
        val row = ChatSql.toMessageRecord(ChatMessage("user", "hi", id = ""), chatId = "chat-a", ordinal = 4)
        assertEquals(ChatSql.messageId("chat-a", 4), row.id)
    }

    @Test fun `missing timing maps to null instead of a partial timing`() {
        val row = MessageRecord(
            id = ChatSql.messageId("chat-a", 0),
            chatId = "chat-a",
            ordinal = 0,
            role = "user",
            content = "hello",
            timingJson = null,
            createdAt = 0L,
        )

        assertNull(ChatSql.toChatMessage(row).timing)
    }

    @Test fun `timing json round trip preserves fractional milliseconds`() {
        val timing = ReplyTiming(1, 2.25, 3, 4.75, 5.5, 6, 7)
        val json = ChatSql.timingJson(timing)

        assertTrue(json!!.contains("2.25"))
        assertEquals(timing, ChatSql.timingFromJson(json))
    }

    @Test fun `chat session row round trip keeps metadata and messages`() {
        val message = ChatMessage("user", "hello", createdAt = 42L)
        val session = ChatSession(
            id = "chat-a",
            title = "Trip",
            updatedAt = 100L,
            messages = mutableListOf(message),
            pinned = true,
            createdAt = 50L,
            assistantId = "assistant-a",
            link = "persona:general",
        ).also { it.trimmed = 7 }

        val row = ChatSql.fromChatSession(session)
        val restored = ChatSql.toChatSession(row, listOf(message))

        assertEquals(session.id, restored.id)
        assertEquals(session.title, restored.title)
        assertEquals(session.updatedAt, restored.updatedAt)
        assertEquals(session.createdAt, restored.createdAt)
        assertEquals(session.pinned, restored.pinned)
        assertEquals(session.trimmed, restored.trimmed)
        assertEquals(session.assistantId, restored.assistantId)
        assertEquals(session.link, restored.link)
        assertEquals(listOf(message), restored.messages)
    }
}
