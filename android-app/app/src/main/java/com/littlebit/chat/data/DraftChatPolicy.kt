package com.littlebit.chat.data

/**
 * Pure persistence and deletion policy for draft conversations.
 *
 * A fresh chat sits only in memory until the user sends at least one message,
 * renames it, or pins it. Deleting a persisted chat removes it from history
 * without spawning a ghost "New chat" entry under Today.
 */
object DraftChatPolicy {

    const val DEFAULT_DRAFT_TITLE = "New chat"
    const val EMPTY_HISTORY_LABEL = "No conversations yet"

    data class DeletionOutcome(
        val remainingIds: List<String>,
        val nextActiveId: String?,
        val openUnsavedDraft: Boolean,
    )

    fun shouldPersist(
        messageCount: Int,
        title: String,
        pinned: Boolean,
    ): Boolean = messageCount > 0 || pinned || (title.isNotBlank() && title != DEFAULT_DRAFT_TITLE)

    fun afterDelete(
        persistedIds: List<String>,
        deletedId: String,
        activeId: String?,
    ): DeletionOutcome {
        val remaining = persistedIds.filterNot { it == deletedId }
        if (activeId != deletedId) {
            return DeletionOutcome(
                remainingIds = remaining,
                nextActiveId = activeId,
                openUnsavedDraft = activeId == null || activeId !in remaining,
            )
        }
        val fallback = remaining.firstOrNull()
        return DeletionOutcome(
            remainingIds = remaining,
            nextActiveId = fallback,
            openUnsavedDraft = fallback == null,
        )
    }
}
