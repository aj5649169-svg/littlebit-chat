package com.littlebit.chat.character

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * Byte-level PNG `tEXt` chunk reader/writer for the "chara" keyword.
 *
 * SillyTavern ships cards as a PNG whose first `tEXt` chunk with keyword `chara`
 * holds Base64-encoded UTF-8 JSON. Everything here is pure JVM byte work — no
 * Android types, no image decoding — so the round trip is unit-testable and a
 * corrupt header is a clean failure instead of a crash.
 *
 * Writes put the text chunk directly after `IHDR`, which is the position every
 * known editor reads from.
 */
object PngTextChunk {

    const val PNG_MAGIC = 0x89504E47
    const val KEYWORD = "chara"

    /** Chunk type codes. */
    const val IHDR = 0x49484452
    const val TEXT = 0x74455874
    const val IEND = 0x49454E44

    private val SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    /** True when [bytes] starts with a PNG signature. */
    fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

    /** Decoded UTF-8 JSON of the `chara` chunk, or null when absent. */
    fun readText(bytes: ByteArray, keyword: String = KEYWORD): String? {
        if (!isPng(bytes)) return null
        var at = SIGNATURE.size
        while (at + 8 <= bytes.size) {
            val length = readInt(bytes, at)
            val type = readInt(bytes, at + 4)
            val dataStart = at + 8
            val end = chunkEnd(dataStart, length, bytes.size)
            if (end < 0) return null
            val data = bytes.copyOfRange(dataStart, dataStart + length)
            if (type == TEXT) {
                val separator = data.indexOf(0)
                if (separator >= 0) {
                    val name = String(data, 0, separator, Charsets.ISO_8859_1)
                    if (name == keyword) {
                        return String(data, separator + 1, data.size - separator - 1, Charsets.UTF_8)
                    }
                }
            }
            if (type == IEND) return null
            at = end
        }
        return null
    }

    /** Every `tEXt` keyword/value pair, in file order. */
    fun readAllText(bytes: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (!isPng(bytes)) return out
        var at = SIGNATURE.size
        while (at + 8 <= bytes.size) {
            val length = readInt(bytes, at)
            val type = readInt(bytes, at + 4)
            val dataStart = at + 8
            val end = chunkEnd(dataStart, length, bytes.size)
            if (end < 0) break
            if (type == TEXT) {
                val data = bytes.copyOfRange(dataStart, dataStart + length)
                val separator = data.indexOf(0)
                if (separator >= 0) {
                    val name = String(data, 0, separator, Charsets.ISO_8859_1)
                    val value = String(data, separator + 1, data.size - separator - 1, Charsets.UTF_8)
                    out[name] = value
                }
            }
            if (type == IEND) break
            at = end
        }
        return out
    }

    /**
     * Rewrites or inserts the `chara` text chunk, keeping every other byte of
     * [bytes] — including other text chunks and the compressed image data — in
     * place.
     */
    fun writeText(bytes: ByteArray, value: String, keyword: String = KEYWORD): ByteArray {
        require(isPng(bytes)) { "Not a PNG file" }
        val chunk = textChunk(keyword, value)
        val chunks = ArrayList<ByteArray>()
        var at = SIGNATURE.size
        var inserted = false
        chunks.add(SIGNATURE)
        while (at + 8 <= bytes.size) {
            val length = readInt(bytes, at)
            val type = readInt(bytes, at + 4)
            val dataStart = at + 8
            val end = chunkEnd(dataStart, length, bytes.size)
            if (end < 0) break
            val whole = bytes.copyOfRange(at, end)
            if (type == TEXT) {
                val data = bytes.copyOfRange(dataStart, dataStart + length)
                val separator = data.indexOf(0)
                val name = if (separator >= 0) String(data, 0, separator, Charsets.ISO_8859_1) else ""
                if (name == keyword) {
                    // Replace in place; keeps the keyword slot at its position.
                    if (!inserted) {
                        chunks.add(chunk)
                        inserted = true
                    }
                    at = end
                    continue
                }
            }
            if (!inserted && type != IHDR) {
                chunks.add(chunk)
                inserted = true
            }
            chunks.add(whole)
            at = end
            if (type == IEND) break
        }
        if (!inserted) chunks.add(chunk)
        return concat(chunks)
    }

    /** Stamps a card onto a PNG imported from disk. */
    fun embedCard(png: ByteArray, card: CharacterCard, keyword: String = KEYWORD): ByteArray =
        writeText(png, CharacterJson.write(card), keyword)

    /** Reads a card out of a PNG, Base64-decoding when the writer wrapped it. */
    fun readCard(png: ByteArray, keyword: String = KEYWORD): CharacterJson.Result? {
        val raw = readText(png, keyword) ?: return null
        val decoded = if (raw.startsWith("{")) raw else decodeCardText(raw)
        if (decoded.isBlank()) return null
        return CharacterJson.parse(decoded)
    }

    /** SillyTavern stores the JSON Base64-encoded; accept both spellings. */
    private fun decodeCardText(raw: String): String {
        val normalized = raw.filter { !it.isWhitespace() }
        if (!normalized.matches(Regex("[A-Za-z0-9+/=_-]+"))) return ""
        val standard = normalized.replace('-', '+').replace('_', '/')
        val padded = standard.padEnd((standard.length + 3) / 4 * 4, '=')
        return runCatching {
            String(java.util.Base64.getDecoder().decode(padded), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun textChunk(keyword: String, value: String): ByteArray {
        val keywordBytes = keyword.toByteArray(Charsets.ISO_8859_1)
        require(keywordBytes.isNotEmpty() && keywordBytes.size <= 79) { "Invalid keyword length" }
        val valueBytes = value.toByteArray(Charsets.UTF_8)
        require(valueBytes.size <= 0x7FFFFFFF) { "Chunk too large" }
        val data = ByteArrayOutputStream(keywordBytes.size + 1 + valueBytes.size)
        data.write(keywordBytes)
        data.write(0)
        data.write(valueBytes)
        return chunk(TEXT, data.toByteArray())
    }

    private fun chunk(type: Int, data: ByteArray): ByteArray {
        // Length + type + data + CRC must fit the Int header field and the
        // backing array; the PNG format itself caps a chunk at 2^31-1 bytes.
        require(data.size <= Int.MAX_VALUE - 12) { "Chunk too large" }
        val out = ByteArrayOutputStream(8 + data.size + 4)
        out.write(intBytes(data.size))
        out.write(intBytes(type))
        out.write(data)
        val crc = CRC32()
        crc.update(intBytes(type))
        crc.update(data)
        out.write(intBytes(crc.value.toInt()))
        return out.toByteArray()
    }

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    private fun readInt(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    /**
     * End offset of a chunk (data start + declared length + CRC), or -1 when
     * the header would read past [size]. The sum is computed in Long: a corrupt
     * header can declare `Int.MAX_VALUE`, and `dataStart + length + 4` would
     * wrap to a negative Int and slip through a plain Int bounds check.
     */
    private fun chunkEnd(dataStart: Int, length: Int, size: Int): Int {
        if (length < 0) return -1
        val end = dataStart.toLong() + length.toLong() + 4L
        return if (end <= size.toLong()) end.toInt() else -1
    }

    private fun concat(parts: List<ByteArray>): ByteArray {
        var size = 0L
        for (part in parts) size += part.size
        require(size <= Int.MAX_VALUE.toLong()) { "Card image too large" }
        val out = ByteArray(size.toInt())
        var at = 0
        for (part in parts) {
            part.copyInto(out, at)
            at += part.size
        }
        return out
    }
}