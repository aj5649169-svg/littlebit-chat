package com.littlebit.chat

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatJson
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.db.ChatRecord
import com.littlebit.chat.data.db.ChatSql
import com.littlebit.chat.data.db.JsonToDb
import com.littlebit.chat.data.db.MessageRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonToDbTest {

    private class FakeSink : JsonToDb.Sink {
        val chats = linkedMapOf<String, ChatRecord>()
        val messages = linkedMapOf<String, MessageRecord>()
        val sources = linkedMapOf<String, MutableList<String>>()

        override fun hasChat(id: String): Boolean = chats.containsKey(id)
        override fun insertChat(chat: ChatRecord) { chats[chat.id] = chat }
        override fun insertMessage(message: MessageRecord) { messages[message.id] = message }
        override fun insertSource(messageId: String, url: String) {
            sources.getOrPut(messageId) { mutableListOf() }.add(url)
        }
    }

    private fun success(result: JsonToDb.Result): JsonToDb.Result.Success {
        assertTrue("expected migration success, got $result", result is JsonToDb.Result.Success)
        return result as JsonToDb.Result.Success
    }

    @Test fun `migration preserves metadata messages timing and sources`() {
        val json = ChatJson.encode(listOf(
            ChatJson.EncodedSession(
                id = "chat-a",
                title = "Trip",
                updatedAt = 1_700_000_000_000L,
                pinned = true,
                messages = listOf(
                    ChatMessage("user", "hello"),
                    ChatMessage(
                        "assistant",
                        "answer",
                        fast = true,
                        cutOff = true,
                        timing = com.littlebit.chat.engine.ReplyTiming(4, 5.5, 6, 7.5, 8.5, 9, 10),
                        backend = "CPU",
                        sources = listOf("https://one.example", "https://two.example"),
                        searchQuery = "travel",
                    ),
                ),
            ),
        ))
        val sink = FakeSink()

        val result = success(JsonToDb.migrate(json, sink))

        assertEquals(1, result.chatCount)
        assertEquals(2, result.messageCount)
        assertEquals("Trip", sink.chats.getValue("chat-a").title)
        assertTrue(sink.chats.getValue("chat-a").pinned)
        val messages = sink.messages.values.sortedBy { it.ordinal }
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals(listOf("https://one.example", "https://two.example"), sink.sources.getValue(messages[1].id))
        assertTrue(messages[1].fast)
        assertTrue(messages[1].cutOff)
        assertEquals("CPU", messages[1].backend)
        assertEquals("travel", messages[1].searchQuery)
        assertTrue(messages[1].timingJson!!.contains("\"tokens\":6"))
    }

    @Test fun `migration is idempotent when the chat already exists`() {
        val json = ChatJson.encode(listOf(
            ChatJson.EncodedSession("chat-a", "Trip", 5L, messages = listOf(ChatMessage("user", "hello"))),
        ))
        val sink = FakeSink()

        success(JsonToDb.migrate(json, sink))
        val second = success(JsonToDb.migrate(json, sink))

        assertEquals(0, second.chatCount)
        assertEquals(0, second.messageCount)
        assertEquals(1, sink.chats.size)
        assertEquals(1, sink.messages.size)
    }

    @Test fun `migration respects the per chat message budget`() {
        val messages = (0 until ChatBudget.MAX_MESSAGES_PER_CHAT + 5).map { index ->
            ChatMessage("user", "message $index")
        }
        val json = ChatJson.encode(listOf(
            ChatJson.EncodedSession("chat-a", "Long", 5L, messages = messages),
        ))
        val sink = FakeSink()

        val result = success(JsonToDb.migrate(json, sink))

        assertEquals(ChatBudget.MAX_MESSAGES_PER_CHAT, result.messageCount)
        assertEquals(5, result.trimmed)
        assertEquals(5, sink.chats.getValue("chat-a").trimmed)
        assertEquals("message 5", sink.messages.values.minBy { it.ordinal }.content)
    }

    @Test fun `malformed json fails without writing a partial migration`() {
        val sink = FakeSink()

        val result = JsonToDb.migrate("{\"chats\":[", sink)

        assertTrue(result is JsonToDb.Result.Failure)
        assertTrue(sink.chats.isEmpty())
        assertTrue(sink.messages.isEmpty())
    }

    @Test fun `oversized input is refused before parsing`() {
        val sink = FakeSink()

        val result = JsonToDb.migrate(
            "{\"chats\":[]}",
            sink,
            sourceBytes = ChatBudget.MAX_FILE_BYTES + 1,
        )

        assertTrue(result is JsonToDb.Result.Failure)
        assertTrue((result as JsonToDb.Result.Failure).message.contains("16 MB"))
        assertTrue(sink.chats.isEmpty())
    }

    @Test fun `message ids are stable for idempotent replacement`() {
        val json = ChatJson.encode(listOf(
            ChatJson.EncodedSession("chat-a", "Trip", 5L, messages = listOf(ChatMessage("user", "hello"))),
        ))
        val sink = FakeSink()
        success(JsonToDb.migrate(json, sink))

        val id = sink.messages.keys.single()
        assertEquals(ChatSql.messageId("chat-a", 0), id)
    }

    @Test fun `legacy trimmed marker does not consume the message budget`() {
        val realMessages = (0 until ChatBudget.MAX_MESSAGES_PER_CHAT).map { index ->
            ChatMessage("user", "message $index")
        }
        val marker = ChatMessage("system", ChatBudget.trimmedNotice(5))
        val json = ChatJson.encode(listOf(
            ChatJson.EncodedSession(
                id = "chat-a",
                title = "Long",
                updatedAt = 5L,
                trimmed = 5,
                messages = realMessages + marker,
            ),
        ))
        val sink = FakeSink()

        val result = success(JsonToDb.migrate(json, sink))

        assertEquals(ChatBudget.MAX_MESSAGES_PER_CHAT, result.messageCount)
        assertEquals(0, result.trimmed)
        assertEquals(5, sink.chats.getValue("chat-a").trimmed)
        assertEquals("message 0", sink.messages.values.minBy { it.ordinal }.content)
        assertTrue(sink.messages.values.none { it.role == "system" })
    }
}
