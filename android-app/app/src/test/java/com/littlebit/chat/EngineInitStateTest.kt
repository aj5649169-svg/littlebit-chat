package com.littlebit.chat

import com.littlebit.chat.engine.EngineInitState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v2.0.0 startup crash reported `ExceptionInInitializerError` on
 * `Thread: LittleBit inference`. These cover the message the banner shows.
 */
class EngineInitStateTest {

    @Test
    fun `a missing library keeps the loader text`() {
        val message = EngineInitState.describe(
            UnsatisfiedLinkError("""dlopen failed: library "libllama_jni.so" not found"""),
        )
        assertEquals(
            """${EngineInitState.PREFIX}: dlopen failed: library "libllama_jni.so" not found""",
            message,
        )
    }

    @Test
    fun `exception in initializer unwraps to the real cause`() {
        val message = EngineInitState.describe(
            ExceptionInInitializerError(UnsatisfiedLinkError("nativeInit could not link")),
        )
        assertEquals("${EngineInitState.PREFIX}: nativeInit could not link", message)
        assertFalse(message.contains("ExceptionInInitializerError"))
        assertFalse(message.contains("Could not initialize class"))
    }

    @Test
    fun `a wrapper without a cause is an initialization failure not a missing library`() {
        val message = EngineInitState.describe(ExceptionInInitializerError())
        assertEquals("${EngineInitState.PREFIX}: ${EngineInitState.INITIALIZATION_FAILED}", message)
        assertFalse(message.contains(EngineInitState.MISSING_LIBRARY))
    }

    @Test
    fun `no class def found never leaks the class name or blames the library`() {
        val message = EngineInitState.describe(
            NoClassDefFoundError("Could not initialize class com.littlebit.chat.engine.LlamaJni"),
        )
        assertEquals("${EngineInitState.PREFIX}: ${EngineInitState.INITIALIZATION_FAILED}", message)
        assertFalse(message.contains("LlamaJni"))
        assertFalse(message.contains(EngineInitState.MISSING_LIBRARY))
    }

    @Test
    fun `a security rejection explains itself`() {
        val blocked = EngineInitState.describe(SecurityException("Permission denied"))
        assertTrue(blocked.endsWith("Permission denied"))
        val bare = EngineInitState.describe(SecurityException())
        assertTrue(bare.contains("not allowed"))
    }

    @Test
    fun `memory failure is reported as memory`() {
        assertTrue(EngineInitState.describe(OutOfMemoryError()).contains("memory"))
    }

    @Test
    // The message-less throwable is the fixture: the test asserts the fallback
    // text produced when an exception carries no message.
    @Suppress("ThrowingExceptionsWithoutMessageOrCause")
    fun `a plain throwable falls back to its own type`() {
        assertEquals("${EngineInitState.PREFIX}: IllegalStateException", EngineInitState.describe(IllegalStateException()))
    }

    @Test
    fun `a long message is capped`() {
        val message = EngineInitState.describe(IllegalStateException("x".repeat(5_000)))
        assertEquals(EngineInitState.PREFIX.length + 2 + 180, message.length)
    }

    @Test
    fun `a cyclic cause chain terminates`() {
        val first = IllegalStateException("first")
        val second = IllegalStateException("second")
        first.initCause(second)
        second.initCause(first)
        val message = EngineInitState.describe(first)
        assertTrue(message.startsWith(EngineInitState.PREFIX))
        assertTrue(message.length > EngineInitState.PREFIX.length + 2)
    }

    @Test
    fun `unwrap returns the throwable that carries the reason`() {
        val cause = UnsatisfiedLinkError("boom")
        val same = EngineInitState.unwrap(ExceptionInInitializerError(cause))
        assertTrue(same === cause)
    }

    @Test
    @Suppress("ThrowingExceptionsWithoutMessageOrCause")
    fun `readable keeps an ordinary message and explains an init wrapper`() {
        assertEquals("No model loaded", EngineInitState.readable(IllegalStateException("No model loaded")))
        assertEquals(
            "${EngineInitState.PREFIX}: ${EngineInitState.INITIALIZATION_FAILED}",
            EngineInitState.readable(ExceptionInInitializerError()),
        )
        // A message-less throwable still gets a line rather than a blank banner.
        assertEquals(
            "${EngineInitState.PREFIX}: IllegalStateException",
            EngineInitState.readable(IllegalStateException()),
        )
    }

}
