package com.littlebit.chat.data.import

import com.littlebit.chat.data.ChatImport
import com.littlebit.chat.data.ChatImportResult
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ImportedChat

/**
 * Unified chat import router across LittleBit Chat JSON, SillyTavern `.jsonl`,
 * and OpenAI `conversations.json`.
 *
 * Pure Kotlin so format routing and error reporting stay unit-tested on the JVM.
 */
object ChatImporter {

    enum class Format { CHAT_JSON, OPENAI_JSON, SILLYTAVERN_JSONL }

    data class Detected(val format: Format, val chats: List<ImportedChat>)

    sealed interface Result {
        data class Success(val detected: Detected) : Result
        data class Failure(val message: String) : Result
    }

    fun parse(text: String): Result {
        if (text.isBlank()) return Result.Failure("That file is empty.")
        val trimmed = text.trimStart()
        val looksLikeJsonl = !trimmed.startsWith("[") &&
            text.lineSequence().filter { it.isNotBlank() }.take(3).count() > 1 &&
            (text.contains("\"mes\"") || text.contains("\"swipes\"") || text.contains("\"user_name\""))
        val looksLikeOpenAi = trimmed.startsWith("[") ||
            (text.contains("\"mapping\"") && text.contains("\"current_node\""))

        val order = when {
            looksLikeJsonl -> listOf(Format.SILLYTAVERN_JSONL, Format.CHAT_JSON, Format.OPENAI_JSON)
            looksLikeOpenAi -> listOf(Format.OPENAI_JSON, Format.CHAT_JSON, Format.SILLYTAVERN_JSONL)
            else -> listOf(Format.CHAT_JSON, Format.OPENAI_JSON, Format.SILLYTAVERN_JSONL)
        }

        var primaryFailure: String? = null
        for (format in order) {
            when (format) {
                Format.CHAT_JSON -> when (val res = ChatImport.parse(text)) {
                    is ChatImportResult.Success ->
                        return Result.Success(Detected(Format.CHAT_JSON, res.chats))
                    is ChatImportResult.Failure ->
                        if (primaryFailure == null) primaryFailure = res.message
                }
                Format.OPENAI_JSON -> when (val res = OpenAiConversations.parse(text)) {
                    is OpenAiConversations.Result.Success ->
                        return Result.Success(
                            Detected(
                                Format.OPENAI_JSON,
                                res.chats.map { ImportedChat(it.title, it.messages) },
                            ),
                        )
                    is OpenAiConversations.Result.Failure ->
                        if (primaryFailure == null) primaryFailure = res.message
                }
                Format.SILLYTAVERN_JSONL -> when (val res = SillyTavernJsonl.parse(text)) {
                    is SillyTavernJsonl.Result.Success ->
                        return Result.Success(
                            Detected(
                                Format.SILLYTAVERN_JSONL,
                                res.chats.map { ImportedChat(it.title, it.messages) },
                            ),
                        )
                    is SillyTavernJsonl.Result.Failure ->
                        if (primaryFailure == null) primaryFailure = res.message
                }
            }
        }
        return Result.Failure(
            primaryFailure ?: "Unrecognized chat file. Choose a LittleBit Chat JSON, SillyTavern JSONL, or OpenAI conversations.json export.",
        )
    }

    /** Replaces the text of one message while preserving any other swipe variants. */
    fun replaceVisibleText(message: ChatMessage, updated: String): ChatMessage =
        message.withEditedContent(updated)
}
