package com.littlebit.chat.data.import

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.character.MiniJson

/**
 * OpenAI `conversations.json` export reader.
 *
 * The export is a list of conversations, each a `mapping` of node id to node.
 * Every node points at its `parent`, and the newest node is named by
 * `current_node`, so the conversation is recovered by walking parents backward
 * from `current_node` and reversing — not by trusting key order.
 *
 * The walk is cycle-safe (a visited set) and depth-capped, so a hand-edited or
 * corrupt export produces a shorter log instead of hanging the app.
 *
 * Pure JVM: no `org.json`, no Android types.
 */
object OpenAiConversations {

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

    /** Longest parent chain followed before giving up. */
    private const val MAX_WALK = 4_000

    /** Parses [text]; blank, oversized or unrecognised files fail cleanly. */
    fun parse(text: String): Result {
        if (text.isBlank()) return Result.Failure("That file is empty.")
        if (text.length > ChatBudget.MAX_FILE_BYTES) {
            return Result.Failure(ChatBudget.overLimitMessage(text.length.toLong()))
        }
        val root = MiniJson.parse(text)
        val conversations = when (root) {
            is List<*> -> root.filterIsInstance<Map<*, *>>()
            is Map<*, *> -> listOf(root)
            else -> emptyList()
        }
        if (conversations.isEmpty()) {
            return Result.Failure("No conversations found in that export.")
        }
        val chats = ArrayList<ImportedChat>(conversations.size)
        for (conversation in conversations) {
            val messages = linearMessages(conversation)
            if (messages.isNotEmpty()) {
                chats.add(ImportedChat(titleFor(conversation, messages), messages))
            }
        }
        if (chats.isEmpty()) return Result.Failure("No chat messages found in that export.")
        return Result.Success(chats)
    }

    /** Walks [conversation] from `current_node` up to the root, in order. */
    fun linearMessages(conversation: Map<*, *>): List<ChatMessage> {
        val mapping = conversation["mapping"] as? Map<*, *> ?: return emptyList()
        val current = (conversation["current_node"] as? String)
            ?: (mapping.keys.firstOrNull { it is String } as? String)
            ?: return emptyList()
        val reversed = ArrayList<ChatMessage>()
        val visited = HashSet<String>()
        var nodeId: String? = current
        while (nodeId != null && nodeId.isNotBlank() && reversed.size < MAX_WALK) {
            if (!visited.add(nodeId)) break
            val node = mapping[nodeId] as? Map<*, *> ?: break
            val message = node["message"] as? Map<*, *>
            if (message != null) {
                messageOf(message)?.let { reversed.add(it) }
            }
            nodeId = node["parent"] as? String
        }
        reversed.reverse()
        return if (reversed.size > MAX_IMPORT_MESSAGES) {
            reversed.takeLast(MAX_IMPORT_MESSAGES)
        } else {
            reversed
        }
    }

    private fun messageOf(message: Map<*, *>): ChatMessage? {
        val author = message["author"] as? Map<*, *>
        val role = (author?.get("role") as? String)?.lowercase() ?: return null
        if (role !in setOf("user", "assistant", "system")) return null
        val content = message["content"] as? Map<*, *>
        val parts = content?.get("parts") as? List<*>
        val text = parts?.filterIsInstance<String>()?.joinToString("\n")?.trim().orEmpty()
        if (text.isBlank()) return null
        if (role == "system" && ChatBudget.isTrimmedNotice(text)) return null
        return ChatMessage(role = role, content = text)
    }

    private fun titleFor(conversation: Map<*, *>, messages: List<ChatMessage>): String {
        val explicit = (conversation["title"] as? String)?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit.take(80)
        val first = messages.firstOrNull { it.role == "user" }?.content
            ?: messages.firstOrNull()?.content
            ?: return "Imported chat"
        return first.trim().split(Regex("\\s+")).take(6).joinToString(" ").take(80).ifBlank { "Imported chat" }
    }
}