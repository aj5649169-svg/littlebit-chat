package com.littlebit.chat

import com.littlebit.chat.engine.speech.SpeechQueue
import com.littlebit.chat.engine.speech.SpeechText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Speech pipeline rules that can be verified without an Android device:
 * Markdown is already stripped upstream, so these tests pin symbol
 * normalisation, abbreviation-safe clause splitting and the playback state
 * machine that pause/resume/stop rely on.
 */
class SpeechPipelineTest {

    @Test
    fun `normalises symbols into speakable words`() {
        val out = SpeechText.normalize("A & B = 50% — done\u00A0now")
        assertEquals("A and B equals 50 percent, done now", out)
    }

    @Test
    fun `keeps sentence punctuation inside clauses`() {
        val clauses = SpeechText.clauses("First sentence. Second sentence! Third?")
        assertEquals(listOf("First sentence.", "Second sentence!", "Third?"), clauses)
    }

    @Test
    fun `does not split on common abbreviations`() {
        val clauses = SpeechText.clauses("See e.g. the first case. Then stop.")
        assertEquals(2, clauses.size)
        assertTrue(clauses[0].contains("e.g."))
    }

    @Test
    fun `splits a long sentence at commas under the limit`() {
        val long = (1..40).joinToString(", ") { "item $it" } + "."
        val clauses = SpeechText.clauses(long, max = 80)
        assertTrue(clauses.size > 1)
        assertTrue(clauses.all { it.length <= 80 })
        val words = { s: String -> s.replace(Regex("[,.]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() } }
        assertEquals(words(long), clauses.flatMap(words))
    }

    @Test
    fun `breaks text with no punctuation at spaces`() {
        val clauses = SpeechText.clauses("word ".repeat(80).trim(), max = 64)
        assertTrue(clauses.size > 1)
        assertTrue(clauses.all { it.length <= 64 })
    }

    @Test
    fun `blank input produces no clauses`() {
        assertTrue(SpeechText.clauses("   \n ").isEmpty())
    }

    @Test
    fun `queue advances clauses and finishes at the end`() {
        val queue = SpeechQueue(listOf("one", "two"))
        assertEquals("one", queue.current())
        assertTrue(queue.advance())
        assertEquals("two", queue.current())
        assertFalse(queue.advance())
        assertEquals(SpeechQueue.Phase.FINISHED, queue.phase)
        assertNull(queue.current())
    }

    @Test
    fun `pause holds the current clause and resume continues it`() {
        val queue = SpeechQueue(listOf("one", "two"))
        queue.advance()
        assertTrue(queue.pause())
        assertEquals("two", queue.current())
        assertEquals(SpeechQueue.Phase.PAUSED, queue.phase)
        assertFalse(queue.advance())
        assertTrue(queue.resume())
        assertEquals("two", queue.current())
    }

    @Test
    fun `stop cancels playback and ignores further transitions`() {
        val queue = SpeechQueue(listOf("one", "two"))
        queue.stop()
        assertFalse(queue.isActive)
        assertFalse(queue.resume())
        assertFalse(queue.pause())
        assertFalse(queue.advance())
        assertNull(queue.current())
    }

    @Test
    fun `empty queue is finished immediately`() {
        val queue = SpeechQueue(emptyList())
        assertEquals(SpeechQueue.Phase.FINISHED, queue.phase)
        assertNull(queue.current())
        assertFalse(queue.advance())
    }
}
