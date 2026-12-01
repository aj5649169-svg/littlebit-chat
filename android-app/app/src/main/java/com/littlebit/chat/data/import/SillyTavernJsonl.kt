package com.littlebit.chat.data.import

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ReplyVariant
import com.littlebit.chat.character.MiniJson

/**
 * SillyTavern JSONL chat log reader.
 *
 * A SillyTavern export is one JSON object per line: a header carrying the
 * character and user names, then one line per message. Swipes arrive as an
 * array of alternative texts plus a `swipe_id` naming the visible one, so the
 * importer folds them into [ChatMessage.variants] instead of dropping them.
 *
 * Pure JVM: no `org.json`, no Android types.
 */
object SillyTavernJsonl {

    /** Result of parsing an export. */
    sealed interface Result {
        data class Success(val chats: List<ImportedChat>) : Result
        data class Failure(val message: String) : Result
    }

    data class ImportedChat(
        val title: String,
        val messages: List<ChatMessage>,
    )

    private const val MAX_IMPORT_MESSAGES = 400
    private val ALLOWED_ROLES = setOf("user", "assistant", "system")

    /** Parses [text]; a blank or oversized file is a clean failure. */
    fun parse(text: String): Result {
        if (text.isBlank()) return Result.Failure("That file is empty.")
        if (text.length > ChatBudget.MAX_FILE_BYTES) {
            return Result.Failure(ChatBudget.overLimitMessage(text.length.toLong()))
        }
        val objects = text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line -> MiniJson.parse(line) as? Map<*, *> }
            .toList()
        if (objects.isEmpty()) return Result.Failure("No chat messages found in that JSONL log.")

        val header = objects.firstOrNull { it.containsKey("user_name") || it.containsKey("character_name") }
        val messageLines = objects.filter { line ->
            line !== header && (line.containsKey("mes") || line.containsKey("swipes"))
        }

        val messages = ArrayList<ChatMessage>(messageLines.size)
        for (line in messageLines) {
            val explicitRole = (line["role"] as? String)?.lowercase()
            val role = when {
                explicitRole != null -> explicitRole
                line["is_system"] == true && line["is_user"] == false -> continue
                line["is_system"] == true -> "system"
                line["is_user"] == false -> "assistant"
                else -> "user"
            }
            if (role !in ALLOWED_ROLES) continue
            messageFrom(line, role)?.let { messages.add(it) }
        }
        if (messages.isEmpty()) return Result.Failure("No chat messages found in that JSONL log.")
        val bounded = if (messages.size > MAX_IMPORT_MESSAGES) {
            messages.takeLast(MAX_IMPORT_MESSAGES)
        } else {
            messages
        }
        return Result.Success(listOf(ImportedChat(titleFor(header, bounded), bounded)))
    }

    private fun messageFrom(line: Map<*, *>, role: String): ChatMessage? {
        val swipes = MiniJson.stringList(line["swipes"])
        val content = when {
            swipes.isNotEmpty() -> swipes[swipeIndexOf(line["swipe_id"], swipes)]
            else -> MiniJson.stringOrEmpty(line["mes"])
        }
        if (content.isBlank()) return null
        // The synthetic trim marker is metadata, never a stored message.
        if (role == "system" && ChatBudget.isTrimmedNotice(content)) return null
        val effectiveRole = if (role == "assistant") "assistant" else role
        if (swipes.size <= 1) {
            return ChatMessage(role = effectiveRole, content = content)
        }
        return ChatMessage(
            role = effectiveRole,
            content = content,
            variants = swipes.mapIndexed { index, text ->
                ReplyVariant(id = "swipe-$index", content = text, createdAt = 0L)
            },
            activeVariant = swipeIndexOf(line["swipe_id"], swipes),
        )
    }

    /**
     * Resolves `swipe_id` to a 0-based index.
     *
     * SillyTavern writes 1-based positions; some forks write 0-based. An absent
     * `swipe_id` means the newest reply is the visible one, which is what the
     * reader expects after loading a log.
     */
    private fun swipeIndexOf(rawSwipeId: Any?, swipes: List<String>): Int {
        val parsed = (rawSwipeId as? Number)?.toInt() ?: swipes.size
        // Only 0 can fall outside 1..size and still be a valid 0-based index, and
        // that case returns 0 below, so the separate 0-based branch was dead.
        return if (parsed in 1..swipes.size) parsed - 1 else 0
    }

    private fun titleFor(header: Map<*, *>?, messages: List<ChatMessage>): String {
        val character = (header?.get("character_name") as? String)?.takeIf { it.isNotBlank() }
        if (character != null) return character.take(80)
        val first = messages.firstOrNull { it.role == "user" }?.content
            ?: messages.firstOrNull()?.content
            ?: return "Imported chat"
        return first.trim().split(Regex("\\s+")).take(6).joinToString(" ").take(80).ifBlank { "Imported chat" }
    }
}