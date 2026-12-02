package com.littlebit.chat

import com.littlebit.chat.data.db.ChatSql
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fresh-install DDL and the v1 -> v2 migration must describe the same
 * schema. `ChatDb.onCreate` used to install only the v1 tables while the same
 * build wrote v2 rows, so a first launch crashed as soon as a summary or a
 * swipe was touched.
 */
class ChatDbSchemaTest {

    private val createScript = ChatSql.CREATE_STATEMENTS.joinToString("\n")

    @Test
    fun `fresh install creates the v2 chat columns`() {
        assertTrue(ChatSql.CREATE_CHATS.contains(ChatSql.Chats.SUMMARY_TEXT))
        assertTrue(ChatSql.CREATE_CHATS.contains(ChatSql.Chats.SUMMARIZED_UNTIL))
        assertTrue(ChatSql.CREATE_CHATS.contains("DEFAULT -1"))
    }

    @Test
    fun `fresh install creates active_variant on messages`() {
        assertTrue(ChatSql.CREATE_MESSAGES.contains(ChatSql.Messages.ACTIVE_VARIANT))
    }

    @Test
    fun `fresh install creates the variants table with cascade and its index`() {
        assertEquals(6, ChatSql.CREATE_STATEMENTS.size)
        assertTrue(createScript.contains("CREATE TABLE IF NOT EXISTS variants"))
        assertTrue(createScript.contains(ChatSql.Variants.MESSAGE_ID))
        assertTrue(createScript.contains("ON DELETE CASCADE"))
        assertTrue(createScript.contains("idx_variants_message_ordinal"))
    }

    @Test
    fun `every upgraded column also exists in the fresh schema`() {
        val columns = ChatSql.V2_STEPS.filterIsInstance<ChatSql.Step.AddColumn>()
        assertEquals(3, columns.size)
        columns.forEach { step ->
            assertTrue("missing ${step.column}", createScript.contains(step.column))
            assertTrue("missing table for ${step.column}", createScript.contains(step.table))
        }
    }

    @Test
    fun `fresh install creates image_path on messages`() {
        assertTrue(ChatSql.CREATE_MESSAGES.contains(ChatSql.Messages.IMAGE_PATH))
        assertTrue(ChatSql.CREATE_MESSAGES.contains("TEXT"))
    }

    @Test
    fun `the v3 upgrade only adds the nullable image column`() {
        val v3 = ChatSql.V3_STEPS
        assertEquals(1, v3.size)
        val column = v3.single() as ChatSql.Step.AddColumn
        assertEquals(ChatSql.Messages.IMAGE_PATH, column.column)
        assertEquals(ChatSql.Messages.TABLE, column.table)
        // Nullable and no default: existing rows keep reading as image-less.
        assertEquals(false, column.sql.contains("NOT NULL"))
        assertEquals(false, column.sql.contains("DEFAULT"))
        assertEquals(ChatSql.V3_STEPS.size, ChatSql.UPGRADE_STATEMENTS_V3.size)
        assertTrue(createScript.contains(ChatSql.Messages.IMAGE_PATH))
    }

    @Test
    fun `v4 adds a nullable title without changing existing source links`() {
        assertEquals("ALTER TABLE sources ADD COLUMN title TEXT", ChatSql.ADD_SOURCE_TITLE)
        assertTrue(ChatSql.CREATE_SOURCES.contains("title TEXT,"))
        assertTrue(ChatSql.CREATE_SOURCES.contains("PRIMARY KEY (message_id, url)"))
    }

    @Test
    fun `no column is added twice and nothing is dropped`() {
        val columns = ChatSql.V2_STEPS.filterIsInstance<ChatSql.Step.AddColumn>().map { it.column }
        assertEquals(columns.size, columns.toSet().size)
        assertEquals(ChatSql.V2_STEPS.size, ChatSql.UPGRADE_STATEMENTS.size)
        ChatSql.UPGRADE_STATEMENTS.forEach { statement ->
            assertTrue(statement, statement.startsWith("ALTER TABLE") || statement.startsWith("CREATE"))
        }
        assertFalse(createScript.contains("DROP TABLE"))
    }
}
