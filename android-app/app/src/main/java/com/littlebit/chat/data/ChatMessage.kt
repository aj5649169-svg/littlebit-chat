package com.littlebit.chat.data

import com.littlebit.chat.engine.ReplyTiming
import java.util.UUID

/**
 * One alternative reply for a swiped assistant turn.
 *
 * A message with no swipes stores its text in [ChatMessage.content] and keeps
 * `variants` empty, so every pre-swipe export, import and database row stays
 * byte-identical. The first swipe renames the existing reply to variant 0 and
 * appends the new one, which keeps `activeVariant` mapping stable across
 * reloads.
 */
data class ReplyVariant(
    val id: String,
    val content: String,
    val timingJson: String? = null,
    val createdAt: Long = 0L,
)

/**
 * One stored turn. Lives in its own file so the pure JSON/import helpers can be
 * unit-tested without pulling in the Compose-backed [ChatSession].
 *
 * [id] is stable across reloads so the chat list can key rows by message
 * instead of by list index. It defaults to a fresh UUID, which keeps every
 * existing positional/named construction site compiling untouched.
 */
data class ChatMessage(
    val role: String,
    val content: String,
    val fast: Boolean = false,
    val cutOff: Boolean = false,
    val timing: ReplyTiming? = null,
    val backend: String = "",
    val sources: List<String> = emptyList(),
    val searchQuery: String = "",
    /** Stable storage timestamp; zero means "not assigned yet". */
    val createdAt: Long = 0L,
    /** Stable row identity; survives list reordering and page loads. */
    val id: String = UUID.randomUUID().toString(),
    /**
     * App-private attachment file name (relative to `filesDir/attachments/`)
     * for a user turn that sent an image. Null for plain text turns.
     */
    val imagePath: String? = null,
    /** Swipe replies, empty until the reply is regenerated at least once. */
    val variants: List<ReplyVariant> = emptyList(),
    /** Index into [variants], always 0 while [variants] is empty. */
    val activeVariant: Int = 0,
    val sourceTitles: Map<String, String> = emptyMap(),
) {
    /** Number of swipe positions offered to the user. */
    val variantCount: Int get() = if (variants.isEmpty()) 1 else variants.size

    /** True when a `< 1 / 3 >` switcher is worth drawing. */
    val hasSwipes: Boolean get() = variants.size > 1

    /** Text of the visible reply, swipes included. */
    val visibleContent: String
        get() = if (variants.isEmpty()) content else variants[activeVariant.coerceIn(variants.indices)].content

    /**
     * Turns [content] into variant 0 and appends [replacement], returning the
     * message showing the new reply. Idempotent for repeated swipes.
     */
    fun swipeTo(replacement: String, timingJson: String? = null, now: Long = 0L): ChatMessage {
        val seed = if (variants.isEmpty()) {
            listOf(ReplyVariant(id = id + "#0", content = content, timingJson = null, createdAt = createdAt))
        } else {
            variants
        }
        val next = seed + ReplyVariant(
            id = "$id#${seed.size}",
            content = replacement,
            timingJson = timingJson,
            createdAt = if (now > 0L) now else createdAt,
        )
        return copy(variants = next, activeVariant = next.lastIndex)
    }

    /** Moves the active swipe by [delta], clamped to the stored range. */
    fun withVariantShift(delta: Int): ChatMessage {
        if (variants.isEmpty()) return this
        return copy(activeVariant = (activeVariant + delta).coerceIn(variants.indices))
    }

    /** Selects one swipe, or clears the list when [index] is not stored. */
    fun withVariantAt(index: Int): ChatMessage =
        if (variants.isEmpty() || index !in variants.indices) this else copy(activeVariant = index)

    /** Rewrites the active visible reply text while keeping swipe history intact. */
    fun withEditedContent(trimmed: String): ChatMessage {
        if (variants.isEmpty()) return copy(content = trimmed)
        val slot = activeVariant.coerceIn(variants.indices)
        val updatedVariants = variants.mapIndexed { idx, variant ->
            if (idx == slot) variant.copy(content = trimmed) else variant
        }
        return copy(
            content = if (slot == 0) trimmed else content,
            variants = updatedVariants,
        )
    }
}
