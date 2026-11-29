package com.littlebit.chat

import com.littlebit.chat.data.DraftChatPolicy
import com.littlebit.chat.ui.PermissionLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM contracts for draft chat persistence/deletion and human-readable permission labels. */
class DraftChatDeletionTest {

    @Test
    fun `empty default draft is not persisted`() {
        assertFalse(
            DraftChatPolicy.shouldPersist(
                messageCount = 0,
                title = DraftChatPolicy.DEFAULT_DRAFT_TITLE,
                pinned = false,
            ),
        )
        assertFalse(
            DraftChatPolicy.shouldPersist(
                messageCount = 0,
                title = "   ",
                pinned = false,
            ),
        )
    }

    @Test
    fun `chat persists once user sends a message, renames, or pins it`() {
        assertTrue(DraftChatPolicy.shouldPersist(1, DraftChatPolicy.DEFAULT_DRAFT_TITLE, false))
        assertTrue(DraftChatPolicy.shouldPersist(0, "Vulkan shader notes", false))
        assertTrue(DraftChatPolicy.shouldPersist(0, DraftChatPolicy.DEFAULT_DRAFT_TITLE, true))
    }

    @Test
    fun `deleting the only persisted chat leaves zero ghost new chat rows`() {
        val outcome = DraftChatPolicy.afterDelete(
            persistedIds = listOf("chat-only"),
            deletedId = "chat-only",
            activeId = "chat-only",
        )
        assertTrue(outcome.remainingIds.isEmpty())
        assertNull(outcome.nextActiveId)
        assertTrue(outcome.openUnsavedDraft)
        assertEquals("No conversations yet", DraftChatPolicy.EMPTY_HISTORY_LABEL)
    }

    @Test
    fun `deleting the active chat with remaining chats switches to the next persisted chat`() {
        val outcome = DraftChatPolicy.afterDelete(
            persistedIds = listOf("chat-1", "chat-2", "chat-3"),
            deletedId = "chat-1",
            activeId = "chat-1",
        )
        assertEquals(listOf("chat-2", "chat-3"), outcome.remainingIds)
        assertEquals("chat-2", outcome.nextActiveId)
        assertFalse(outcome.openUnsavedDraft)
    }

    @Test
    fun `deleting an inactive persisted chat preserves the active chat`() {
        val outcome = DraftChatPolicy.afterDelete(
            persistedIds = listOf("chat-1", "chat-2"),
            deletedId = "chat-2",
            activeId = "chat-1",
        )
        assertEquals(listOf("chat-1"), outcome.remainingIds)
        assertEquals("chat-1", outcome.nextActiveId)
        assertFalse(outcome.openUnsavedDraft)
    }

    @Test
    fun `permission labels map raw Android identifiers to calm chip labels`() {
        assertEquals(
            listOf("Generation progress", "Notifications", "Internet access"),
            PermissionLabels.labelsFor(
                listOf(
                    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
                    "android.permission.POST_NOTIFICATIONS",
                    "android.permission.INTERNET",
                    "android.permission.POST_NOTIFICATIONS",
                ),
            ),
        )
        assertEquals("Custom access", PermissionLabels.labelFor("android.permission.CUSTOM_ACCESS"))
    }
}
