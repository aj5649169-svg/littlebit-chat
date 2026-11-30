package com.littlebit.chat

import com.littlebit.chat.studio.ImageProgress
import com.littlebit.chat.studio.ImageStallWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IMG-00-E: a render that stops advancing is detected without a Cancel tap. */
class ImageStallWatchdogTest {

    private fun watchdog() = ImageStallWatchdog(loadingTimeoutMs = 1_000, samplingTimeoutMs = 2_000)

    @Test
    fun `an unchanged loading snapshot stalls only after its timeout`() {
        val watchdog = watchdog()
        watchdog.reset(0)
        val loading = ImageStallWatchdog.Observation(ImageProgress.PHASE_LOADING, 0, 11, 0)
        assertFalse(watchdog.observe(500, loading).stalled)
        val verdict = watchdog.observe(1_000, loading)
        assertTrue(verdict.stalled)
        assertTrue(verdict.message.contains("loading weights"))
        // Latched: it must not fire once per poll.
        assertFalse(watchdog.observe(1_500, loading).stalled)
    }

    @Test
    fun `a step change resets the silence window`() {
        val watchdog = watchdog()
        watchdog.reset(0)
        val stepOne = ImageStallWatchdog.Observation(ImageProgress.PHASE_SAMPLING, 1, 11, 0)
        watchdog.observe(1_500, stepOne)
        val stepTwo = ImageStallWatchdog.Observation(ImageProgress.PHASE_SAMPLING, 2, 11, 0)
        assertFalse(watchdog.observe(2_000, stepTwo).stalled)
        assertEquals(0L, watchdog.observe(2_000, stepTwo).silentForMs)
    }

    @Test
    fun `sampling gets a longer budget than loading`() {
        val watchdog = watchdog()
        watchdog.reset(0)
        val sampling = ImageStallWatchdog.Observation(ImageProgress.PHASE_SAMPLING, 1, 11, 0)
        assertFalse(watchdog.observe(1_500, sampling).stalled)
        assertTrue(watchdog.observe(2_000, sampling).stalled)
    }

    @Test
    fun `a retry attempt names the CPU fallback`() {
        val watchdog = watchdog()
        watchdog.reset(0)
        val retry = ImageStallWatchdog.Observation(ImageProgress.PHASE_LOADING, 0, 11, 1)
        val verdict = watchdog.observe(1_000, retry)
        assertTrue(verdict.stalled)
        assertTrue(verdict.message.contains("CPU fallback"))
    }

    @Test
    fun `the initial zero snapshot is not instantly classified as a stall`() {
        val watchdog = watchdog()
        watchdog.reset(0)
        val initial = ImageStallWatchdog.Observation(ImageProgress.PHASE_LOADING, 0, 11, 0)
        assertFalse(watchdog.observe(0, initial).stalled)
        assertFalse(watchdog.observe(999, initial).stalled)
    }
}
