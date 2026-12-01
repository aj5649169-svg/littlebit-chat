package com.littlebit.chat

import com.littlebit.chat.engine.speech.SpeechModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * §9: a speech model is usable only when it is exactly the published bundle.
 * The size check is what stops a half-copied or truncated import from being
 * loaded as if it were complete.
 */
class SpeechModelStoreTest {

    private fun temp(name: String): File {
        val dir = Files.createTempDirectory("speech-store").toFile()
        dir.deleteOnExit()
        return File(dir, name)
    }

    @Test fun aCatalogBundleWithTheWrongLengthIsNotUsable() {
        val file = temp(SpeechModelStore.TTS_FILE)
        // Sparse file of the published length minus one byte: a truncated bundle.
        RandomAccessFile(file, "rw").use { it.setLength(SpeechModelStore.TTS_BYTES - 1) }
        assertFalse(SpeechModelStore.usable(file))
    }

    @Test fun anUnrecognisedButPlausibleFileIsUsable() {
        val file = temp("custom.litertlm")
        file.writeBytes(ByteArray(1 shl 20))
        assertTrue(SpeechModelStore.usable(file))
    }

    @Test fun anUnrecognisedTinyFileIsNotUsable() {
        val file = temp("custom.litertlm")
        file.writeBytes(ByteArray(1024))
        assertFalse(SpeechModelStore.usable(file))
    }

    @Test fun aMissingFileIsNotUsable() {
        assertFalse(SpeechModelStore.usable(temp(SpeechModelStore.ASR_FILE)))
    }

    @Test fun onlyCatalogNamesCarryAnExpectedSizeAndDigest() {
        assertEquals(SpeechModelStore.TTS_BYTES, SpeechModelStore.expectedBytes(File(SpeechModelStore.TTS_FILE)))
        assertEquals(SpeechModelStore.ASR_SHA256, SpeechModelStore.expectedSha256(File(SpeechModelStore.ASR_FILE)))
        assertNull(SpeechModelStore.expectedBytes(File("custom.litertlm")))
        assertNull(SpeechModelStore.expectedSha256(File("custom.litertlm")))
    }

    @Test fun sha256MatchesTheStandardDigest() {
        val file = temp("digest.bin")
        file.writeBytes("abc".toByteArray())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            SpeechModelStore.sha256(file),
        )
    }
}
