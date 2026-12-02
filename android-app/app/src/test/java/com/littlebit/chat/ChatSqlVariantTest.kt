package com.littlebit.chat

import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ReplyVariant
import com.littlebit.chat.data.db.ChatRecord
import com.littlebit.chat.data.db.ChatSql
import com.littlebit.chat.data.db.MessageRecord
import com.littlebit.chat.data.db.VariantRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2 schema mappers: swipes, summary columns and the upgrade statements. */
class ChatSqlVariantTest {

    @Test
    fun `a swiped message maps to rows and back`() {
        val message = ChatMessage(
            role = "assistant",
            content = "second reply",
            id = "chat-1#2",
            variants = listOf(
                ReplyVariant("chat-1#2#0", "first reply", timingJson = null, createdAt = 5L),
                ReplyVariant("chat-1#2#1", "second reply", timingJson = null, createdAt = 6L),
            ),
            activeVariant = 1,
        )
        val record = ChatSql.toMessageRecord(message = message, chatId = "chat-1", ordinal = 2)
        assertEquals(2, record.variants.size)
        assertEquals(1, record.activeVariant)
        record.variants.forEachIndexed { index, variant ->
            assertEquals(index, variant.ordinal)
            assertEquals("chat-1#2", variant.messageId)
        }

        val restored = ChatSql.toChatMessage(record)
        assertEquals(listOf("first reply", "second reply"), restored.variants.map { it.content })
        assertEquals(1, restored.activeVariant)
        assertEquals("second reply", restored.visibleContent)
        assertEquals("chat-1#2", restored.id)
    }

    @Test
    fun `a plain message keeps an empty variant list`() {
        val record = ChatSql.toMessageRecord(ChatMessage("user", "hi"), chatId = "c", ordinal = 0)
        assertTrue(record.variants.isEmpty())
        assertEquals(0, record.activeVariant)
        val restored = ChatSql.toChatMessage(record)
        assertEquals("hi", restored.content)
        assertTrue(restored.variants.isEmpty())
        assertEquals(0, restored.activeVariant)
    }

    @Test
    fun `a stale active variant index is clamped on read`() {
        val row = MessageRecord(
            id = "c#0",
            chatId = "c",
            ordinal = 0,
            role = "assistant",
            content = "one",
            variants = listOf(VariantRecord("c#0#0", "c#0", 0, "one")),
            activeVariant = 7,
        )
        val restored = ChatSql.toChatMessage(row)
        assertEquals(0, restored.activeVariant)
        assertEquals("one", restored.visibleContent)
    }

    @Test
    fun `variant rows are re-keyed to the message id`() {
        val message = ChatMessage(
            role = "assistant",
            content = "b",
            id = "ignored",
            variants = listOf(ReplyVariant("", "a"), ReplyVariant("", "b")),
            activeVariant = 1,
        )
        val rows = ChatSql.toVariantRecords(message, messageId = "c#9")
        assertEquals(listOf("c#9#0", "c#9#1"), rows.map { it.id })
        assertEquals(listOf(0, 1), rows.map { it.ordinal })
    }

    @Test
    fun `summary columns are carried on the chat record`() {
        val chat = ChatRecord(
            id = "c",
            title = "T",
            createdAt = 1L,
            updatedAt = 2L,
            pinned = false,
            trimmed = 3,
            summaryText = "notes",
            summarizedUntilOrdinal = 12,
        )
        assertEquals("notes", chat.summaryText)
        assertEquals(12, chat.summarizedUntilOrdinal)
        // Defaults keep an older row readable after the upgrade.
        val legacy = ChatRecord(id = "c2", title = "T", createdAt = 1L, updatedAt = 1L, pinned = false, trimmed = 0)
        assertEquals(null, legacy.summaryText)
        assertEquals(com.littlebit.chat.data.ChatSummary.NO_SUMMARY, legacy.summarizedUntilOrdinal)
    }

    @Test
    fun `the schema declares the v2 tables and columns`() {
        assertEquals(3, ChatSql.DATABASE_VERSION)
        assertTrue(ChatSql.CREATE_VARIANTS.contains("variants"))
        assertTrue(ChatSql.CREATE_VARIANTS.contains("ON DELETE CASCADE"))
        assertTrue(ChatSql.CREATE_VARIANTS_INDEX.contains("idx_variants_message_ordinal"))
        assertTrue(ChatSql.SELECT_VARIANTS.contains("FROM variants"))
        // Every upgrade statement is additive, so no user data is dropped.
        assertEquals(5, ChatSql.UPGRADE_STATEMENTS.size)
        ChatSql.UPGRADE_STATEMENTS.forEach { statement ->
            assertTrue(statement, statement.contains("ADD COLUMN") || statement.contains("CREATE"))
        }
    }

    @Test
    fun `the page query still binds one chat id`() {
        val query = ChatSql.pageQuery(beforeOrdinal = 4L)
        assertTrue(query.contains("WHERE chat_id = ?"))
        assertTrue(query.contains("AND ordinal < ?"))
        val first = ChatSql.pageQuery(null)
        assertTrue(first.contains("WHERE chat_id = ?"))
        assertTrue(first.contains("LIMIT ?"))
    }

    @Test
    fun `a stored summary survives the timing round trip`() {
        val timing = com.littlebit.chat.engine.ReplyTiming(
            promptTokens = 10,
            promptMs = 1.0,
            tokens = 4,
            genMs = 2.0,
            firstMs = 3.0,
            used = 14,
            capacity = 2048,
        )
        val json = ChatSql.timingJson(timing)
        assertEquals(timing, ChatSql.timingFromJson(json))
        // A swipe can carry its own timing independent of the message.
        val swiped = ChatMessage(
            role = "assistant",
            content = "new",
            id = "c#1",
            variants = listOf(
                ReplyVariant("c#1#0", "old", timingJson = null, createdAt = 1L),
                ReplyVariant("c#1#1", "new", timingJson = json, createdAt = 2L),
            ),
            activeVariant = 1,
            timing = timing,
        )
        val restored = ChatSql.toChatMessage(ChatSql.toMessageRecord(swiped, chatId = "c", ordinal = 1))
        assertEquals(timing, restored.timing)
        assertEquals(json, restored.variants[1].timingJson)
        assertEquals(timing, ChatSql.timingFromJson(restored.variants[1].timingJson))
    }

    @Test
    fun `chat column values carry the summary pair`() {
        val record = ChatRecord(
            id = "c",
            title = "T",
            createdAt = 1L,
            updatedAt = 2L,
            pinned = true,
            trimmed = 3,
            summaryText = "notes",
            summarizedUntilOrdinal = 9,
        )
        val columns = ChatSql.chatColumns(record)
        assertEquals("notes", columns[ChatSql.Chats.SUMMARY_TEXT])
        assertEquals(9, columns[ChatSql.Chats.SUMMARIZED_UNTIL])
        assertEquals(true, columns[ChatSql.Chats.PINNED])
        assertEquals(3, columns[ChatSql.Chats.TRIMMED])
        assertEquals(10, columns.size)
        // A blank summary is stored as SQL NULL, never as an empty string.
        assertEquals(null, ChatSql.chatColumns(record.copy(summaryText = "   "))[ChatSql.Chats.SUMMARY_TEXT])
        assertEquals(null, ChatSql.chatColumns(record.copy(summaryText = null))[ChatSql.Chats.SUMMARY_TEXT])
    }

    @Test
    fun `stored message ids stay unique across chats`() {
        assertEquals("uuid-1", ChatSql.storedMessageId("uuid-1", emptySet()))
        // A fork or a second import of the same document must not reuse a taken id.
        assertEquals("fresh", ChatSql.storedMessageId("uuid-1", setOf("uuid-1")) { "fresh" })
        assertEquals("fresh", ChatSql.storedMessageId("", emptySet()) { "fresh" })
    }

    @Test
    fun `a stored message id survives the record round trip`() {
        val message = ChatMessage(role = "user", content = "hi", id = "4b1d2a77-5a4b-4b1a-9a2e-0e7f6f6d1c11")
        val row = ChatSql.toMessageRecord(message, chatId = "c", ordinal = 12)
        assertEquals("4b1d2a77-5a4b-4b1a-9a2e-0e7f6f6d1c11", row.id)
        assertEquals("4b1d2a77-5a4b-4b1a-9a2e-0e7f6f6d1c11", ChatSql.toChatMessage(row).id)
    }
}