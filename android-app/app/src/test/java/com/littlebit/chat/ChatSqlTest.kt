package com.littlebit.chat

import com.littlebit.chat.data.db.ChatSql
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSqlTest {

    @Test fun `schema creates chats messages and sources`() {
        assertTrue(ChatSql.CREATE_CHATS.contains("CREATE TABLE IF NOT EXISTS chats"))
        assertTrue(ChatSql.CREATE_MESSAGES.contains("CREATE TABLE IF NOT EXISTS messages"))
        assertTrue(ChatSql.CREATE_SOURCES.contains("CREATE TABLE IF NOT EXISTS sources"))
    }

    @Test fun `schema has the required message columns and chat index`() {
        for (column in listOf(
            ChatSql.Messages.ID,
            ChatSql.Messages.CHAT_ID,
            ChatSql.Messages.ORDINAL,
            ChatSql.Messages.ROLE,
            ChatSql.Messages.CONTENT,
            ChatSql.Messages.FAST,
            ChatSql.Messages.CUT_OFF,
            ChatSql.Messages.BACKEND,
            ChatSql.Messages.SEARCH_QUERY,
            ChatSql.Messages.TIMING_JSON,
            ChatSql.Messages.CREATED_AT,
            ChatSql.Messages.ACTIVE_VARIANT,
        )) {
            assertTrue("missing $column", ChatSql.CREATE_MESSAGES.contains(column))
        }
        assertTrue(ChatSql.CREATE_MESSAGES_INDEX.contains("messages(chat_id, ordinal)"))
    }

    @Test fun `schema has the rolling summary columns on chats`() {
        assertTrue(ChatSql.CREATE_CHATS.contains(ChatSql.Chats.SUMMARY_TEXT))
        assertTrue(ChatSql.CREATE_CHATS.contains(ChatSql.Chats.SUMMARIZED_UNTIL))
    }

    @Test fun `schema enables foreign keys and normal synchronous mode`() {
        assertTrue(ChatSql.PRAGMA_FOREIGN_KEYS.contains("foreign_keys=ON"))
        assertTrue(ChatSql.PRAGMA_SYNCHRONOUS_NORMAL.contains("synchronous=NORMAL"))
        assertTrue(ChatSql.PRAGMA_JOURNAL_MODE_WAL.contains("journal_mode=WAL"))
        assertTrue(ChatSql.CREATE_MESSAGES.contains("FOREIGN KEY"))
        assertTrue(ChatSql.CREATE_SOURCES.contains("FOREIGN KEY"))
    }

    @Test fun `page query is exclusive and newest first`() {
        val latest = ChatSql.pageQuery(beforeOrdinal = null)
        val older = ChatSql.pageQuery(beforeOrdinal = 42L)
        assertFalse(latest.contains("ordinal <"))
        assertTrue(older.contains("ordinal < ?"))
        assertTrue(older.contains("ORDER BY ordinal DESC"))
        assertTrue(older.contains("LIMIT ?"))
    }

    @Test fun `replacement keeps the global message budget`() {
        val plan = ChatSql.planReplacement(
            olderFirstOrdinal = 0,
            olderCount = 250,
            startOrdinal = 250,
            incomingCount = 100,
        )

        assertEquals(50, plan.removeOlder)
        assertEquals(0, plan.removeIncoming)
        assertEquals(250, plan.retainedIncomingStart)
        assertEquals(100, plan.retainedIncomingCount)
        assertEquals(50, plan.dropped)
    }

    @Test fun `replacement removes loaded prefix only after older rows are exhausted`() {
        val plan = ChatSql.planReplacement(
            olderFirstOrdinal = 100,
            olderCount = 150,
            startOrdinal = 250,
            incomingCount = 400,
        )

        assertEquals(150, plan.removeOlder)
        assertEquals(100, plan.removeIncoming)
        assertEquals(100, plan.retainedIncomingStart)
        assertEquals(300, plan.retainedIncomingCount)
        assertEquals(250, plan.dropped)
    }

    @Test fun `replacement without older rows keeps the loaded range contiguous`() {
        val plan = ChatSql.planReplacement(
            olderFirstOrdinal = null,
            olderCount = 0,
            startOrdinal = 200,
            incomingCount = 305,
        )

        assertEquals(0, plan.removeOlder)
        assertEquals(5, plan.removeIncoming)
        assertEquals(200, plan.retainedIncomingStart)
        assertEquals(300, plan.retainedIncomingCount)
        assertEquals(5, plan.dropped)
    }
}
