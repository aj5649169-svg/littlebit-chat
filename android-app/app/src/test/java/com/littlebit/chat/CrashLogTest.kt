package com.littlebit.chat

import com.littlebit.chat.data.CrashLog
import org.junit.Assert.*
import org.junit.Test

class CrashLogTest {
    @Test fun crashHeaderUsesRealNewlines() {
        val text = CrashLog.format("main", 1700L, "java.lang.IllegalStateException: boom\n\tat x.y(Z.kt:1)")
        assertTrue(text.startsWith("Thread: main\nTime: 1700\n\n"))
        assertTrue(text.contains("\tat x.y(Z.kt:1)"))
        assertFalse(text.contains("\\n"))
        assertTrue(text.endsWith("\n"))
    }

    @Test fun legacyEscapedNewlinesAreNormalized() {
        val normalized = CrashLog.normalize("Thread: main\\nTime: 1\\n\\njava.lang.RuntimeException: boom")
        assertTrue(normalized.startsWith("Thread: main\nTime: 1\n\n"))
        assertFalse(normalized.contains("\\n"))
    }

    @Test fun mixedLiteralAndRealNewlinesNormalizeCleanly() {
        val raw = "Thread: main\\nTime: 7\n\\njava.lang.RuntimeException: boom\\r\\n\\tat a.b(C.kt:2)"
        val normalized = CrashLog.normalize(raw)
        assertEquals("Thread: main\nTime: 7\n\njava.lang.RuntimeException: boom\n\tat a.b(C.kt:2)", normalized)
        assertFalse(normalized.contains("\\n"))
        assertFalse(normalized.contains("\\r"))
    }

    @Test fun normalizeKeepsRealIndentationAndCapsBlankRuns() {
        val raw = "Thread: main\nTime: 2\n\n\n\tat a.b(C.kt:2)   \n"
        val normalized = CrashLog.normalize(raw)
        assertEquals("Thread: main\nTime: 2\n\n\tat a.b(C.kt:2)\n", normalized)
        val formatted = CrashLog.format("main", 9L, "java.lang.IllegalStateException: x\\n\\tat y.Z(Z.kt:3)")
        assertEquals("Thread: main\nTime: 9\n\njava.lang.IllegalStateException: x\n\tat y.Z(Z.kt:3)\n", formatted)
    }

    // ---------------------------------------------------------------- STAB-04

    @Test fun theHeaderCarriesBuildAndDeviceIdentity() {
        val metadata = CrashLog.deviceMetadata(
            versionName = "2.0.0-alpha.1",
            versionCode = 24,
            flavor = "offline",
            manufacturer = "realme",
            model = "RMX1234",
            release = "16",
            sdk = 36,
        )
        val text = CrashLog.format("LittleBit inference", 5L, "java.lang.Error: x", metadata = metadata)
        assertTrue(text.startsWith("Thread: LittleBit inference\nTime: 5\n"))
        assertTrue(text.contains("Version: 2.0.0-alpha.1 (24)\n"))
        assertTrue(text.contains("Flavor: offline\n"))
        assertTrue(text.contains("Device: realme RMX1234\n"))
        assertTrue(text.contains("Android: 16 (API 36)\n"))
        // Identity sits above the blank line that starts the stack trace.
        assertTrue(text.indexOf("Android: 16") < text.indexOf("\n\njava.lang.Error"))
    }

    @Test fun aBlankMetadataValueIsSkipped() {
        val metadata = mapOf("Version" to "1.0 (1)", "Flavor" to "")
        val text = CrashLog.format("main", 1L, "trace", metadata = metadata)
        assertTrue(text.contains("Version: 1.0 (1)\n"))
        assertFalse(text.contains("Flavor:"))
    }

    @Test fun theCauseChainNamesTheFailureBehindTheWrapper() {
        val chain = CrashLog.causeChain(
            ExceptionInInitializerError(UnsatisfiedLinkError("dlopen failed: libllama_jni.so")),
        )
        assertTrue(chain.startsWith("ExceptionInInitializerError"))
        assertTrue(chain.contains("UnsatisfiedLinkError"))
        assertTrue(chain.contains("libllama_jni.so"))
    }

    @Test fun aCyclicCauseChainTerminates() {
        val first = IllegalStateException("first")
        val second = IllegalStateException("second")
        first.initCause(second)
        second.initCause(first)
        val chain = CrashLog.causeChain(first)
        assertTrue(chain.contains("first"))
        assertTrue(chain.length < 500)
    }

    @Test fun aCauseChainIsWrittenIntoTheHeader() {
        val chain = CrashLog.causeChain(RuntimeException("outer", IllegalStateException("inner")))
        val text = CrashLog.format("main", 3L, "trace", causeChain = chain)
        assertTrue(text.contains("Cause chain: RuntimeException: outer -> IllegalStateException: inner\n"))
    }
}
