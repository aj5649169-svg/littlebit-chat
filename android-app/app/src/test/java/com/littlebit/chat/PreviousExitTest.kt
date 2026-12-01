package com.littlebit.chat

import com.littlebit.chat.data.PreviousExit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ApplicationExitInfo recovery: readable, bounded, content-free one line. */
class PreviousExitTest {

    @Test
    fun `reason codes map to ApplicationExitInfo names`() {
        assertEquals("CRASH_NATIVE", PreviousExit.reasonLabel(5))
        assertEquals("ANR", PreviousExit.reasonLabel(6))
        assertEquals("LOW_MEMORY", PreviousExit.reasonLabel(3))
        assertEquals("UNKNOWN(99)", PreviousExit.reasonLabel(99))
    }

    @Test
    fun `native crash is recognised for the stronger notice`() {
        assertTrue(PreviousExit.isNativeCrash(record(reason = 5)))
        assertFalse(PreviousExit.isNativeCrash(record(reason = 6)))
    }

    @Test
    fun `format is one line with reason, library detail, memory and age`() {
        val line = PreviousExit.format(
            record(reason = 5, description = "libsd_jni.so", importance = 100, pssKb = 1_863_680, timestamp = 1_000),
            processStartWallMs = 181_000,
        )
        assertFalse(line.contains('\n'))
        assertTrue(line.startsWith("reason=CRASH_NATIVE code=5 importance=100"))
        assertTrue(line.contains("detail=libsd_jni.so"))
        assertTrue(line.contains("pssMb=1820"))
        assertTrue(line.endsWith("age=3m"))
    }

    @Test
    fun `multiline and future timestamps never break the line`() {
        val line = PreviousExit.format(
            record(reason = 3, description = "low\nmemory\tdetail", timestamp = 9_000),
            processStartWallMs = 1_000,
        )
        assertFalse(line.contains('\n'))
        assertFalse(line.contains('\t'))
        assertTrue(line.contains("detail=low memory detail"))
        assertFalse("a future timestamp has no age", line.contains("age="))
    }

    @Test
    fun `age is compact across minutes, hours and days`() {
        assertEquals("unknown", PreviousExit.ageLabel(-5))
        assertEquals("42s", PreviousExit.ageLabel(42_000))
        assertEquals("3m", PreviousExit.ageLabel(181_000))
        assertEquals("2h", PreviousExit.ageLabel(7_500_000))
        assertEquals("4d", PreviousExit.ageLabel(4L * 86_400_000L))
    }

    private fun record(
        reason: Int,
        description: String = "",
        importance: Int = 0,
        pssKb: Long = 0L,
        timestamp: Long = 0L,
    ) = PreviousExit.Record(
        reasonCode = reason,
        description = description,
        importance = importance,
        pssKb = pssKb,
        timestampMs = timestamp,
    )
}
