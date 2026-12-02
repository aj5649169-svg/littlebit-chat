package com.littlebit.chat

import com.littlebit.chat.engine.speech.prepareSpeechTask
import com.littlebit.chat.engine.speech.speechFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SpeechTaskStartupTest {
    @Test
    fun `startup probe failure closes a native task and preserves its error`() {
        val task = FakeSpeechTask()
        val failure = UnsatisfiedLinkError("nativePrewarm")
        val result = runCatching { prepareSpeechTask({ task }) { throw failure } }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(1, task.closes)
        assertEquals(
            "Parakeet model initialization failed. nativePrewarm",
            speechFailure("Parakeet model initialization failed", failure),
        )
    }

    @Test
    fun `successful startup leaves the tested task open for inference`() {
        val task = FakeSpeechTask()
        var probes = 0
        val ready = prepareSpeechTask({ task }) {
            assertSame(task, it)
            probes += 1
        }

        assertSame(task, ready)
        assertEquals(1, probes)
        assertEquals(0, task.closes)
    }

    @Test
    fun `capture errors with no detail retain their exception category`() {
        assertEquals(
            "Microphone capture could not start. SecurityException",
            speechFailure("Microphone capture could not start", SecurityException()),
        )
    }

    private class FakeSpeechTask : AutoCloseable {
        var closes = 0

        override fun close() {
            closes += 1
        }
    }
}
