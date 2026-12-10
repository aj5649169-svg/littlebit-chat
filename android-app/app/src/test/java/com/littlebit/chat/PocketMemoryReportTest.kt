package com.littlebit.chat

import com.littlebit.chat.pocket.POCKET_MEMORY_NOT_REPORTED
import com.littlebit.chat.pocket.POCKET_MEMORY_SAMPLE_TTL_MS
import com.littlebit.chat.pocket.PocketBudgetVerdict
import com.littlebit.chat.pocket.PocketMemoryReport
import com.littlebit.chat.pocket.PocketSnapshot
import com.littlebit.chat.pocket.pocketBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The settings rows are the only place a user sees Pocket Station's real memory
 * numbers, and the worker start gate is the only place they change a decision.
 * Both read [PocketMemoryReport], so these tests pin the three ways that could
 * go wrong silently: a dropped value, a bytes/KiB/MiB mis-scale, and a stale
 * sample presented as live.
 */
class PocketMemoryReportTest {

    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    private fun report(
        cache: Long = 0L,
        free: Long = 0L,
        budget: Long = 0L,
        active: Boolean = false,
        capturedAt: Long = 0L,
    ) = PocketMemoryReport(
        cacheBytes = cache,
        freeBytes = free,
        budgetBytes = budget,
        activeGeneration = active,
        capturedAtMillis = capturedAt,
    )

    @Test
    fun `byte counts keep their unit instead of being rescaled`() {
        // A 2 GiB cache reported as 2.0 MiB (or as raw bytes) would still render
        // a plausible-looking number, so the exact strings are pinned.
        assertEquals("2.0 GiB", pocketBytes(2L * gib))
        assertEquals("512.0 MiB", pocketBytes(512L * mib))
        // One step below the next unit, and exactly at it, so an off-by-1024
        // scaling bug cannot pass as rounding.
        assertEquals("1023 B", pocketBytes(1023L))
        assertEquals("1.0 KiB", pocketBytes(1024L))
        assertEquals("1.5 KiB", pocketBytes(1536L))
        val view = report(cache = 2L * gib, free = 8L * gib, budget = gib, capturedAt = 1_000L)
            .describe(nowMillis = 1_200L)
        assertEquals("2.0 GiB", view.cache)
        assertEquals("8.0 GiB", view.free)
        assertFalse("a GiB reading must not fall back to raw bytes", view.cache.contains("2147483648"))
        assertFalse(view.free.contains("8589934592"))
    }

    @Test
    fun `absent fields read as unreported rather than zero bytes`() {
        val view = report(budget = gib, capturedAt = 1_000L).describe(nowMillis = 1_100L)
        assertFalse(report(budget = gib, capturedAt = 1_000L).reported)
        assertFalse(view.live)
        assertEquals(POCKET_MEMORY_NOT_REPORTED, view.cache)
        assertEquals(POCKET_MEMORY_NOT_REPORTED, view.free)
        assertEquals("unknown", view.active)
        assertEquals(PocketBudgetVerdict.UNKNOWN, view.verdict)
        assertFalse("nothing may be presented as live without a sample", view.live)
    }

    @Test
    fun `a default snapshot never shows a memory number`() {
        val memory = PocketSnapshot().memory
        assertFalse(memory.live)
        assertEquals(POCKET_MEMORY_NOT_REPORTED, memory.cache)
        assertEquals(POCKET_MEMORY_NOT_REPORTED, memory.free)
        assertEquals("unknown", memory.active)
        assertEquals(PocketBudgetVerdict.UNKNOWN, memory.verdict)
    }

    @Test
    fun `a sample inside the ttl is live and has no age suffix`() {
        val sample = report(cache = gib, free = 8L * gib, budget = gib, active = true, capturedAt = 1_000L)
        val view = sample.describe(nowMillis = 1_000L + POCKET_MEMORY_SAMPLE_TTL_MS)
        assertTrue(sample.reported)
        assertFalse(sample.isStale(1_000L + POCKET_MEMORY_SAMPLE_TTL_MS))
        assertTrue(view.live)
        assertEquals("1.0 GiB", view.cache)
        assertEquals("yes", view.active)
        assertFalse(view.cache.contains("ago"))
    }

    @Test
    fun `a sample one millisecond past the ttl is stale and never live`() {
        val sample = report(cache = gib, free = 8L * gib, budget = gib, active = true, capturedAt = 1_000L)
        val now = 1_000L + POCKET_MEMORY_SAMPLE_TTL_MS + 1L
        val view = sample.describe(nowMillis = now)
        assertTrue(sample.isStale(now))
        assertFalse(view.live)
        // The number survives, but only as an aged historical sample.
        assertTrue(view.cache.startsWith("1.0 GiB"))
        assertTrue(view.cache.contains("last sample 5s ago"))
        assertTrue(view.free.contains("last sample 5s ago"))
        assertFalse("a stale generation flag must not read as a live one", view.active == "yes")
        assertTrue(view.active.startsWith("unknown"))
    }

    @Test
    fun `a clock that moves backwards does not report a negative age`() {
        val sample = report(cache = 1L, free = 2L, capturedAt = 10_000L)
        assertEquals(0L, sample.ageMillis(nowMillis = 9_000L))
        assertFalse(sample.isStale(9_000L))
    }

    @Test
    fun `a budget above the reported free memory is a contradiction`() {
        val sample = report(cache = 0L, free = gib, budget = 4L * gib, capturedAt = 1_000L)
        assertEquals(PocketBudgetVerdict.EXCEEDS, sample.verdict())
        val view = sample.describe(nowMillis = 1_200L)
        assertTrue(view.verdictLine.contains("larger than"))
        assertTrue(view.verdictLine.contains("1.0 GiB"))
        assertTrue(view.verdictLine.contains("refuses to start"))
    }

    @Test
    fun `a tight budget is flagged before it becomes a failure`() {
        val tight = report(free = 10L * gib, budget = 9L * gib, capturedAt = 1_000L)
        assertEquals(PocketBudgetVerdict.TIGHT, tight.verdict())
        assertTrue(tight.describe(nowMillis = 1_100L).verdictLine.contains("90%"))
        // 85% exactly is still inside the band; a byte more is not.
        assertEquals(PocketBudgetVerdict.FITS, report(free = 100L, budget = 85L).verdict())
        assertEquals(PocketBudgetVerdict.TIGHT, report(free = 100L, budget = 86L).verdict())
    }

    @Test
    fun `a budget well inside free memory fits`() {
        val sample = report(cache = gib, free = 8L * gib, budget = 2L * gib, capturedAt = 1_000L)
        assertEquals(PocketBudgetVerdict.FITS, sample.verdict())
        val view = sample.describe(nowMillis = 1_100L)
        assertTrue(view.verdictLine.contains("Fits in"))
        assertTrue(view.verdictLine.contains("8.0 GiB"))
    }

    @Test
    fun `a stale contradiction is reported in the past tense`() {
        val sample = report(free = gib, budget = 4L * gib, capturedAt = 1_000L)
        val view = sample.describe(nowMillis = 1_000L + 12_000L)
        assertFalse(view.live)
        assertTrue(view.verdictLine.startsWith("Last sample"))
        assertTrue(view.verdictLine.contains("12s ago"))
        assertTrue(view.verdictLine.contains("then"))
        // Present-tense wording would be a lie about memory that is no longer known.
        assertFalse(view.verdictLine.contains("refuses to start until"))
    }

    @Test
    fun `a missing budget keeps the verdict unknown`() {
        val sample = report(cache = gib, free = 8L * gib, budget = 0L, capturedAt = 1_000L)
        assertEquals(PocketBudgetVerdict.UNKNOWN, sample.verdict())
        assertTrue(sample.describe(nowMillis = 1_100L).verdictLine.contains("No worker budget"))
    }
}
