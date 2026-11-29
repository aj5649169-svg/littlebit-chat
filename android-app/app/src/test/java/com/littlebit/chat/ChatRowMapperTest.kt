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
            createdAt = 1_700_000_000_000L,
            // The row id is the stored identity, so the round trip is exact.
            id = ChatSql.messageId("chat-a", 7),
        )

        val row = ChatSql.toMessageRecord(original, chatId = "chat-a", ordinal = 7)
        val restored = ChatSql.toChatMessage(row)

        assertEquals(original, restored)
        assertEquals("chat-a", row.chatId)
        assertEquals(7, row.ordinal)
        assertEquals(ChatSql.messageId("chat-a", 7), row.id)
        assertEquals(listOf("https://one.example", "https://two.example"), restored.sources)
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
