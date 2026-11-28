package com.littlebit.chat

import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.CharacterJson
import com.littlebit.chat.character.PngTextChunk
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PNG `tEXt` embedding for character cards carried inside images. */
class PngTextChunkTest {

    /** A minimal but structurally valid 1x1 RGB PNG. */
    private fun samplePng(): ByteArray {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        val ihdr = chunk(PngTextChunk.IHDR, byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0))
        val raw = byteArrayOf(0, 0xFF.toByte(), 0x00, 0x00)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val buffer = ByteArray(64)
        val compressed = ByteArrayOutputStream()
        while (!deflater.finished()) {
            val read = deflater.deflate(buffer)
            compressed.write(buffer, 0, read)
        }
        deflater.end()
        val idat = chunk(0x49444154, compressed.toByteArray())
        val iend = chunk(PngTextChunk.IEND, ByteArray(0))
        return signature + ihdr + idat + iend
    }

    private fun chunk(type: Int, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(intBytes(data.size))
        out.write(intBytes(type))
        out.write(data)
        val crc = CRC32()
        crc.update(intBytes(type))
        crc.update(data)
        out.write(intBytes(crc.value.toInt()))
        return out.toByteArray()
    }

    private fun intBytes(value: Int) = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    private val card = CharacterCard(
        id = "card-png",
        name = "Elena",
        description = "A cartographer",
        firstMessage = "Hello.",
    )

    @Test
    fun `a PNG signature is detected`() {
        assertTrue(PngTextChunk.isPng(samplePng()))
        assertFalse(PngTextChunk.isPng(ByteArray(0)))
        assertFalse(PngTextChunk.isPng(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)))
        // A near-miss header (GIF89a) must not be treated as a PNG.
        assertFalse(PngTextChunk.isPng(byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x00, 0x00)))
    }

    @Test
    fun `a card round trips through a PNG`() {
        val embedded = PngTextChunk.embedCard(samplePng(), card)
        assertEquals("Hello.", (PngTextChunk.readText(embedded)).let { text ->
            (CharacterJson.parse(text!!) as CharacterJson.Result.Success).card.firstMessage
        })
        val restored = PngTextChunk.readCard(embedded)
        assertNotNull(restored)
        assertTrue(restored is CharacterJson.Result.Success)
        val readCard = (restored as CharacterJson.Result.Success).card
        assertEquals("Elena", readCard.name)
        assertEquals("A cartographer", readCard.description)
    }

    @Test
    fun `embedding preserves every other chunk`() {
        val original = samplePng()
        val embedded = PngTextChunk.writeText(original, "value", keyword = "other")
        // The new keyword is readable and the image still declares itself a PNG.
        assertEquals("value", PngTextChunk.readText(embedded, "other"))
        assertTrue(PngTextChunk.isPng(embedded))
        assertEquals(2, PngTextChunk.readAllText(embedded).size)
        // Stamping the card keeps the custom keyword.
        val stamped = PngTextChunk.embedCard(embedded, card)
        assertEquals("value", PngTextChunk.readText(stamped, "other"))
        assertNotNull(PngTextChunk.readCard(stamped))
    }

    @Test
    fun `re-embedding replaces the card in place`() {
        val first = PngTextChunk.embedCard(samplePng(), card)
        val second = PngTextChunk.embedCard(first, card.copy(name = "Renamed"))
        assertEquals("Renamed", (PngTextChunk.readCard(second) as CharacterJson.Result.Success).card.name)
        assertEquals(1, PngTextChunk.readAllText(second).size)
    }

    @Test
    fun `every chunk keeps a valid CRC`() {
        val embedded = PngTextChunk.embedCard(samplePng(), card)
        assertTrue(PngTextChunk.isPng(embedded))
        var at = 8
        var chunks = 0
        while (at + 8 <= embedded.size) {
            val length = intAt(embedded, at)
            val type = intAt(embedded, at + 4)
            require(length >= 0 && at + 12 + length <= embedded.size) { "Truncated chunk" }
            val crc = CRC32()
            crc.update(embedded, at + 4, 4 + length)
            val stored = intAt(embedded, at + 8 + length)
            assertEquals("CRC mismatch for chunk ${type.toChar()}", crc.value.toInt(), stored)
            chunks++
            at += 12 + length
            if (type == PngTextChunk.IEND) break
        }
        // signature, IHDR, chara, IDAT, IEND
        assertEquals(5, chunks)
    }

    @Test
    fun `a truncated or non-PNG file yields no card`() {
        assertNull(PngTextChunk.readText(ByteArray(20)))
        assertNull(PngTextChunk.readText(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)))
        assertEquals(emptyMap<String, String>(), PngTextChunk.readAllText(ByteArray(0)))
        assertNull(PngTextChunk.readCard(ByteArray(0)))
        // A PNG without a chara chunk reads as a clean failure, not a crash.
        val plain = samplePng()
        assertNull(PngTextChunk.readCard(plain))
    }

    @Test
    fun `an empty value round trips`() {
        val embedded = PngTextChunk.writeText(samplePng(), "", keyword = "empty")
        assertEquals("", PngTextChunk.readText(embedded, "empty"))
    }

    @Test
    fun `a long card value stays intact`() {
        val long = CharacterCard(
            id = "big",
            name = "Elena",
            description = "x".repeat(40_000),
        )
        val embedded = PngTextChunk.embedCard(samplePng(), long)
        val restored = PngTextChunk.readCard(embedded) as CharacterJson.Result.Success
        assertEquals(40_000, restored.card.description.length)
        // Writing the same value twice produces the same bytes.
        assertArrayEquals(embedded, PngTextChunk.embedCard(samplePng(), long))
    }

    private fun intAt(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)
}