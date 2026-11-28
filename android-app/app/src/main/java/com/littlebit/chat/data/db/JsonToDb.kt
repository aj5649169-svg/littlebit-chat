package com.littlebit.chat.data.db

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.engine.ReplyTiming

/**
 * Pure JVM migration from the legacy `chats.json` document into SQLite rows.
 *
 * The parser is intentionally small but complete for JSON: objects, arrays,
 * strings, numbers, booleans and null. It never touches `org.json`, whose
 * Android implementation is only a stub in local unit tests. [Sink] keeps the
 * migration independent of SQLite so the transaction boundary can be tested
 * without an Android runtime.
 */
object JsonToDb {

    interface Sink {
        /** Existing rows win, making a repeated migration idempotent. */
        fun hasChat(id: String): Boolean
        fun insertChat(chat: ChatRecord)
        fun insertMessage(message: MessageRecord)
        fun insertSource(messageId: String, url: String)
    }

    sealed interface Result {
        data class Success(
            val chatCount: Int,
            val messageCount: Int,
            val trimmed: Int,
        ) : Result

        data class Failure(val message: String) : Result
    }

    fun migrate(
        json: String,
        sink: Sink,
        sourceBytes: Long = json.toByteArray(Charsets.UTF_8).size.toLong(),
    ): Result {
        if (sourceBytes > ChatBudget.MAX_FILE_BYTES) {
            return Result.Failure(ChatBudget.overLimitMessage(sourceBytes))
        }
        if (json.isBlank()) return Result.Failure("The legacy chat history is empty.")

        val root = try {
            Parser(json).parse()
        } catch (t: Throwable) {
            return Result.Failure("Could not parse legacy chat history: ${t.message ?: t.javaClass.simpleName}")
        }
        val rootObject = root as? JObject
            ?: return Result.Failure("Legacy chat history must be a JSON object.")
        val chats = rootObject.values["chats"] as? JArray
            ?: return Result.Failure("Legacy chat history has no chats array.")

        var chatCount = 0
        var messageCount = 0
        var trimmedCount = 0
        for (chatValue in chats.values) {
            val chatObject = chatValue as? JObject
                ?: return Result.Failure("Legacy chat history contains a malformed chat.")
            val id = chatObject.string("id")
                ?: return Result.Failure("Legacy chat history contains a chat without an id.")
            if (sink.hasChat(id)) continue

            val updatedAt = chatObject.long("updatedAt") ?: 0L
            val legacyTrimmed = (chatObject.int("trimmed") ?: 0).coerceAtLeast(0)
            val messageValues = (chatObject.values["messages"] as? JArray)?.values.orEmpty()
            val parsedMessages = ArrayList<ParsedMessage>(messageValues.size)
            var markerTrimmed = 0
            for (messageValue in messageValues) {
                val messageObject = messageValue as? JObject
                    ?: return Result.Failure("Legacy chat '$id' contains a malformed message.")
                val role = messageObject.string("role")
                    ?: return Result.Failure("Legacy chat '$id' contains a message without a role.")
                val content = messageObject.string("content")
                    ?: return Result.Failure("Legacy chat '$id' contains a message without content.")
                if (role == "assistant" && content.isBlank()) continue
                if (role == "system") {
                    val markerCount = ChatBudget.trimmedNoticeCount(content)
                    if (markerCount != null) {
                        markerTrimmed = maxOf(markerTrimmed, markerCount)
                        continue
                    }
                }

                val timingValue = messageObject.values["timing"]
                val timing = if (timingValue == null || timingValue is JNull) {
                    null
                } else {
                    val timingObject = timingValue as? JObject
                        ?: return Result.Failure("Legacy chat '$id' contains malformed timing.")
                    ReplyTiming(
                        promptTokens = timingObject.int("promptTokens") ?: 0,
                        promptMs = timingObject.double("promptMs") ?: 0.0,
                        tokens = timingObject.int("tokens") ?: 0,
                        genMs = timingObject.double("genMs") ?: 0.0,
                        firstMs = timingObject.double("firstMs") ?: 0.0,
                        used = timingObject.int("used") ?: 0,
                        capacity = timingObject.int("capacity") ?: 0,
                    )
                }
                val sources = (messageObject.values["sources"] as? JArray)?.values.orEmpty().map { sourceValue ->
                    sourceValue as? JString
                        ?: return Result.Failure("Legacy chat '$id' contains a malformed source link.")
                    sourceValue.value
                }
                parsedMessages.add(
                    ParsedMessage(
                        role = role,
                        content = content,
                        fast = messageObject.boolean("fast") ?: false,
                        cutOff = messageObject.boolean("cutOff") ?: false,
                        backend = messageObject.string("backend").orEmpty(),
                        searchQuery = messageObject.string("searchQuery").orEmpty(),
                        timing = timing,
                        sources = sources,
                    ),
                )
            }

            val dropped = ChatBudget.trimmedCount(parsedMessages.size)
            val kept = if (dropped > 0) parsedMessages.drop(dropped) else parsedMessages
            val trimmed = maxOf(legacyTrimmed, markerTrimmed) + dropped
            val chat = ChatRecord(
                id = id,
                title = chatObject.string("title") ?: "New chat",
                createdAt = chatObject.long("createdAt") ?: updatedAt,
                updatedAt = updatedAt,
                pinned = chatObject.boolean("pinned") ?: false,
                trimmed = trimmed,
                assistantId = chatObject.string("assistantId").orEmpty(),
                link = chatObject.string("link").orEmpty(),
            )
            sink.insertChat(chat)

            kept.forEachIndexed { ordinal, message ->
                val record = MessageRecord(
                    id = ChatSql.messageId(id, ordinal),
                    chatId = id,
                    ordinal = ordinal,
                    role = message.role,
                    content = message.content,
                    fast = message.fast,
                    cutOff = message.cutOff,
                    backend = message.backend,
                    searchQuery = message.searchQuery,
                    timingJson = ChatSql.timingJson(message.timing),
                    createdAt = updatedAt,
                    sources = message.sources,
                )
                sink.insertMessage(record)
                message.sources.forEach { source -> sink.insertSource(record.id, source) }
                messageCount++
            }
            chatCount++
            trimmedCount += dropped
        }
        return Result.Success(chatCount, messageCount, trimmedCount)
    }

    private data class ParsedMessage(
        val role: String,
        val content: String,
        val fast: Boolean,
        val cutOff: Boolean,
        val backend: String,
        val searchQuery: String,
        val timing: ReplyTiming?,
        val sources: List<String>,
    )

    private sealed interface JValue
    private data class JString(val value: String) : JValue
    private data class JNumber(val value: Double) : JValue
    private data class JBoolean(val value: Boolean) : JValue
    private data object JNull : JValue
    private data class JArray(val values: List<JValue>) : JValue
    private data class JObject(val values: Map<String, JValue>) : JValue

    private fun JObject.string(key: String): String? = (values[key] as? JString)?.value
    private fun JObject.long(key: String): Long? = (values[key] as? JNumber)?.value?.toLong()
    private fun JObject.int(key: String): Int? = (values[key] as? JNumber)?.value?.toInt()
    private fun JObject.double(key: String): Double? = (values[key] as? JNumber)?.value
    private fun JObject.boolean(key: String): Boolean? = (values[key] as? JBoolean)?.value

    private class Parser(private val text: String) {
        private var index = 0

        fun parse(): JValue {
            skipWhitespace()
            val value = parseValue(0)
            skipWhitespace()
            if (index != text.length) fail("Unexpected trailing content")
            return value
        }

        private fun parseValue(depth: Int): JValue {
            if (depth > 64) fail("JSON nesting is too deep")
            skipWhitespace()
            if (index >= text.length) fail("Unexpected end of JSON")
            return when (text[index]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> JString(parseString())
                't' -> parseLiteral("true", JBoolean(true))
                'f' -> parseLiteral("false", JBoolean(false))
                'n' -> parseLiteral("null", JNull)
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Unexpected character '${text[index]}'")
            }
        }

        private fun parseObject(depth: Int): JObject {
            expect('{')
            val values = LinkedHashMap<String, JValue>()
            skipWhitespace()
            if (consume('}')) return JObject(values)
            while (true) {
                skipWhitespace()
                if (index >= text.length || text[index] != '"') fail("Expected an object key")
                val key = parseString()
                skipWhitespace()
                expect(':')
                values[key] = parseValue(depth + 1)
                skipWhitespace()
                if (consume('}')) return JObject(values)
                expect(',')
            }
        }

        private fun parseArray(depth: Int): JArray {
            expect('[')
            val values = ArrayList<JValue>()
            skipWhitespace()
            if (consume(']')) return JArray(values)
            while (true) {
                values.add(parseValue(depth + 1))
                skipWhitespace()
                if (consume(']')) return JArray(values)
                expect(',')
            }
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (index < text.length) {
                val c = text[index++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (index >= text.length) fail("Unfinished escape sequence")
                        when (val escaped = text[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) fail("Unfinished unicode escape")
                                val code = text.substring(index, index + 4).toIntOrNull(16)
                                    ?: fail("Invalid unicode escape")
                                out.append(code.toChar())
                                index += 4
                            }
                            else -> fail("Invalid escape sequence")
                        }
                    }
                    c.code < 0x20 -> fail("Unescaped control character in JSON string")
                    else -> out.append(c)
                }
            }
            fail("Unterminated JSON string")
        }

        private fun parseNumber(): JNumber {
            val start = index
            if (consume('-')) Unit
            while (index < text.length && text[index].isDigit()) index++
            if (index < text.length && text[index] == '.') {
                index++
                while (index < text.length && text[index].isDigit()) index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val value = text.substring(start, index).toDoubleOrNull() ?: fail("Invalid JSON number")
            return JNumber(value)
        }

        private fun <T> parseLiteral(literal: String, value: T): T {
            if (!text.startsWith(literal, index)) fail("Invalid JSON literal")
            index += literal.length
            return value
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun expect(expected: Char) {
            if (index >= text.length || text[index] != expected) fail("Expected '$expected'")
            index++
        }

        private fun consume(expected: Char): Boolean {
            if (index < text.length && text[index] == expected) {
                index++
                return true
            }
            return false
        }

        private fun fail(message: String): Nothing = throw IllegalArgumentException("$message at offset $index")
    }
}
