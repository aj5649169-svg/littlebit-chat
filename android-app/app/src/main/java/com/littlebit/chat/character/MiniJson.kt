package com.littlebit.chat.character

/**
 * Minimal recursive-descent JSON reader for character cards.
 *
 * The app has no JSON dependency and `org.json` is a stub in local JVM unit
 * tests, so card parsing needs its own value model. It accepts the standard
 * grammar plus the `NaN`/`Infinity` spellings that some export tools emit.
 *
 * Pure JVM: no Android types, no reflection.
 */
internal object MiniJson {

    fun parse(text: String): Any? = Reader(text).run {
        val value = readValue()
        skipWhitespace()
        value
    }

    fun stringOrEmpty(value: Any?): String = if (value is String) value else ""

    fun stringList(value: Any?): List<String> =
        if (value is List<*>) value.filterIsInstance<String>() else emptyList()

    fun stringMap(value: Any?): Map<String, String> {
        if (value !is Map<*, *>) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, item) in value) {
            if (key is String) out[key] = if (item is String) item else item?.toString().orEmpty()
        }
        return out
    }

    private class Reader(private val text: String) {
        private var index = 0

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (index >= text.length) return null
            return when (val c = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                else -> if (c == '-' || c.isDigit()) readNumber() else null
            }
        }

        private fun readObject(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            index++
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                return out
            }
            while (index < text.length) {
                skipWhitespace()
                if (index >= text.length || text[index] != '"') return out
                val key = readString()
                skipWhitespace()
                if (index < text.length && text[index] == ':') {
                    index++
                    out[key] = readValue()
                }
                skipWhitespace()
                if (index < text.length && text[index] == ',') {
                    index++
                    continue
                }
                if (index < text.length && text[index] == '}') {
                    index++
                    return out
                }
                return out
            }
            return out
        }

        private fun readArray(): List<Any?> {
            val out = ArrayList<Any?>()
            index++
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                return out
            }
            while (index < text.length) {
                out.add(readValue())
                skipWhitespace()
                if (index < text.length && text[index] == ',') {
                    index++
                    continue
                }
                if (index < text.length && text[index] == ']') {
                    index++
                    return out
                }
                return out
            }
            return out
        }

        private fun readString(): String {
            val out = StringBuilder()
            index++
            while (index < text.length) {
                var c = text[index]
                when {
                    c == '"' -> {
                        index++
                        return out.toString()
                    }
                    c == '\\' && index + 1 < text.length -> {
                        index++
                        c = text[index]
                        when (c) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                val hex = text.substring(index + 1, (index + 5).coerceAtMost(text.length))
                                out.append(hex.toIntOrNull(16)?.toChar() ?: '?')
                                index += 4
                            }
                            else -> out.append(c)
                        }
                        index++
                    }
                    else -> {
                        out.append(c)
                        index++
                    }
                }
            }
            return out.toString()
        }

        private fun readBoolean(): Any = when {
            text.startsWith("true", index) -> { index += 4; true }
            text.startsWith("false", index) -> { index += 5; false }
            else -> { index++; false }
        }

        private fun readNull(): Any? {
            if (text.startsWith("null", index)) index += 4
            return null
        }

        private fun readNumber(): Any? {
            val start = index
            if (index < text.length && (text[index] == '-' || text[index] == '+')) index++
            while (index < text.length && (text[index].isDigit() || text[index] in ".eE+-")) index++
            val raw = text.substring(start, index)
            return raw.toDoubleOrNull()
        }
    }
}

/** Escapes [value] for a JSON string literal, escape control characters. */
internal fun quoteJson(value: String): String {
    if (value.isEmpty()) return "\"\""
    val out = StringBuilder(value.length + 2)
    out.append('"')
    for (c in value) {
        when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c == '\b' -> out.append("\\b")
            c == '\u000C' -> out.append("\\f")
            c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
    }
    out.append('"')
    return out.toString()
}

/** Serializes a map of primitives, lists and nested maps in insertion order. */
internal fun writeJsonObject(value: Any?, out: StringBuilder, indent: Boolean = true) {
    when (value) {
        null -> out.append("null")
        is String -> out.append(quoteJson(value))
        is Boolean -> out.append(if (value) "true" else "false")
        is Int, is Long, is Float, is Double -> out.append(value.toString())
        is Map<*, *> -> {
            out.append('{')
            var first = true
            for ((key, item) in value) {
                if (!first) out.append(',')
                first = false
                out.append(quoteJson(key.toString()))
                out.append(':')
                writeJsonObject(item, out, indent)
            }
            out.append('}')
        }
        is List<*> -> {
            out.append('[')
            var first = true
            for (item in value) {
                if (!first) out.append(',')
                first = false
                writeJsonObject(item, out, indent)
            }
            out.append(']')
        }
        else -> out.append(quoteJson(value.toString()))
    }
}

/** Compact one-line JSON for maps and lists. */
internal fun toJson(value: Any?): String = StringBuilder().also { writeJsonObject(value, it) }.toString()