package com.littlebit.chat

import com.littlebit.chat.studio.ImageProgress
import org.junit.Assert.*
import org.junit.Test

class ImageProgressTest {

    @Test fun loadingPhaseShowsPercent() {
        assertEquals("Loading weights… 50%", ImageProgress.label(ImageProgress.PHASE_LOADING, 5, 10, 0))
    }

    @Test fun loadingPhaseWithoutTotal() {
        assertEquals("Loading weights…", ImageProgress.label(ImageProgress.PHASE_LOADING, 0, 0, 0))
    }

    /**
     * IMG-00-B: the exact device snapshot. The render had just been prepared,
     * with 11 steps requested, and the old denominator inference displayed
     * "Step 1 / 11" at 40% for hours. The loading phase must win.
     */
    @Test fun `the initial eleven step loading snapshot is never step one`() {
        val label = ImageProgress.label(
            phase = ImageProgress.PHASE_LOADING,
            step = 0,
            total = 11,
            requested = 11,
        )
        assertEquals("Loading weights… 0%", label)
        assertFalse(label.contains("Step"))
        assertFalse(label.contains("40"))
        assertTrue(ImageProgress.percent(0, 11) == 0)
    }

    @Test fun samplingNeverReadsLoaderDenominatorAsSteps() {
        // requested=5 steps, but the loader reported 686 tensors -> must not read as "Step 1 / 686".
        assertEquals("Encoding prompt…", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 1, 686, 5))
    }

    @Test fun samplingStepLabelUsesRequestedDenominator() {
        assertEquals("Step 1 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 1, 5, 5))
        assertEquals("Step 3 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 3, 5, 5))
        assertEquals("Step 5 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 5, 5, 5))
    }

    @Test fun samplingStepClampedToValidRange() {
        assertEquals("Step 1 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 0, 5, 5))
        assertEquals("Step 5 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 9, 5, 5))
    }

    @Test fun samplingWithoutRequestedFallsBackToTotal() {
        assertEquals("Step 1 / 5", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 1, 5, 0))
        assertEquals("Sampling…", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 0, 0, 0))
    }

    @Test fun `img2img uses the strength adjusted effective step count`() {
        assertEquals(15, ImageProgress.effectiveSteps(steps = 20, hasInitImage = true, strength = .75f))
        assertEquals(1, ImageProgress.effectiveSteps(steps = 20, hasInitImage = true, strength = .01f))
        assertEquals(20, ImageProgress.effectiveSteps(steps = 20, hasInitImage = false, strength = .75f))
        assertEquals(20, ImageProgress.effectiveSteps(steps = 20, hasInitImage = true, strength = .75f, qwen = true))
    }

    @Test fun `img2img sampling is distinct from weight loading`() {
        val effective = ImageProgress.effectiveSteps(20, hasInitImage = true, strength = .75f)
        assertEquals("Loading weights… 43%", ImageProgress.label(ImageProgress.PHASE_LOADING, 300, 686, effective))
        assertEquals("Step 3 / 15", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 3, effective, effective))
    }

    @Test fun `ten steps at 0_75 denoise runs seven steps`() {
        assertEquals(7, ImageProgress.effectiveSteps(steps = 10, hasInitImage = true, strength = .75f))
        assertEquals(10, ImageProgress.effectiveSteps(steps = 10, hasInitImage = false, strength = .75f))
    }

    @Test fun `a sampler denominator one step off the request is still a step`() {
        // stable-diffusion.cpp rounds floor(10 * .75) to its own effective count;
        // a +/-1 denominator is still a sampler callback once the native phase
        // says sampling started.
        val effective = ImageProgress.effectiveSteps(10, hasInitImage = true, strength = .75f)
        assertEquals(7, effective)
        // The native callback's denominator (8) is authoritative; the estimate
        // (7) is only a fallback, so the label must not disagree with native.
        assertEquals("Step 3 / 8", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 3, 8, effective))
        assertEquals("Step 1 / 8", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 1, 8, effective))
    }

    /**
     * REG-05 device evidence: 2 requested steps at 0.75 strength, where the
     * estimate is 1 but the native sampler reports a denominator of 2. The UI
     * used to show "Step 1 / 1" while the native counters said 1/2.
     */
    @Test fun `a half strength two step run shows the native denominator`() {
        val effective = ImageProgress.effectiveSteps(2, hasInitImage = true, strength = .75f)
        assertEquals(1, effective)
        assertEquals("Step 1 / 2", ImageProgress.label(ImageProgress.PHASE_SAMPLING, 1, 2, effective))
        // Step zero is the running first step, not a completed one; the label
        // stays one-based while diagnostics skip step 0.
        assertEquals("Step 1 / 2", ImageProgress.samplingLabel(0, 2, effective))
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        assertEquals(
            "Step 1 / 2",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 1, 2, effective)),
        )
    }

    @Test fun `a retry is labelled separately from the first attempt`() {
        val retry = ImageProgress.label(ImageProgress.PHASE_LOADING, 5, 100, 7, attempt = 1)
        assertTrue(retry.startsWith("Retrying on CPU — "))
        assertEquals("Retrying on CPU — Step 2 / 7",
            ImageProgress.label(ImageProgress.PHASE_SAMPLING, 2, 7, 7, attempt = 1))
    }

    @Test fun `weights reaching one hundred percent switch to prompt encoding`() {
        assertEquals("Encoding prompt…", ImageProgress.label(ImageProgress.PHASE_LOADING, 686, 686, 7))
        assertEquals("Encoding prompt…", ImageProgress.label(ImageProgress.PHASE_LOADING, 100, 100, 0))
        assertEquals("Loading weights… 99%", ImageProgress.label(ImageProgress.PHASE_LOADING, 685, 686, 7))
    }

    @Test fun `a tracker never rewinds to weight loading after the checkpoint loaded`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        assertEquals(
            "Loading weights… 0%",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 0, 686, 7)),
        )
        assertEquals(
            "Encoding prompt…",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 7)),
        )
        assertEquals(
            "Step 1 / 8",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 1, 8, 7)),
        )
        // A lazy tensor load mid-sampling used to reset the label to
        // "Loading weights… 100%" and leave the Studio stuck there.
        assertEquals(
            "Step 1 / 8",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 7)),
        )
        assertEquals(
            "Step 2 / 8",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 2, 8, 7)),
        )
        assertEquals(
            "Decoding VAE…",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_VAE, 0, 0, 7)),
        )
        assertEquals(
            "Done",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_DONE, 0, 0, 7)),
        )
    }

    @Test fun `a new native attempt re-labels but keeps the bar monotonic`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        val (first, firstFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 4, 7, 7, attempt = 0),
        )
        assertEquals("Step 4 / 7", first)
        val (retry, retryFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 0, 7, 7, attempt = 1),
        )
        assertTrue(retry.startsWith("Retrying on CPU — "))
        assertTrue(retryFraction >= firstFraction)
    }

    @Test fun `a tracker reset starts a new run at weight loading`() {
        val tracker = ImageProgress.Tracker()
        tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 4))
        tracker.reset()
        assertEquals(
            "Loading weights… 50%",
            tracker.label(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 5, 10, 4)),
        )
    }

    @Test fun vaeAndDoneLabels() {
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 0, 0, 0))
        assertEquals("Done", ImageProgress.label(ImageProgress.PHASE_DONE, 0, 0, 0))
        assertEquals("Ready", ImageProgress.label(ImageProgress.PHASE_IDLE, 0, 0, 0))
    }

    @Test fun `vae tiles are shown but final sampler counters are not`() {
        assertEquals("Decoding VAE… 3 / 8", ImageProgress.label(ImageProgress.PHASE_VAE, 3, 8, 7))
        assertEquals("Decoding VAE… 8 / 8", ImageProgress.label(ImageProgress.PHASE_VAE, 8, 8, 7))
        assertEquals("Decoding VAE…", ImageProgress.label(ImageProgress.PHASE_VAE, 7, 7, 7))
    }

    @Test fun `vae decode and a retried sampler never rewind the bar`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 5))
        val (lastStep, lastFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 5, 5, 5),
        )
        assertEquals("Step 5 / 5", lastStep)
        val (decode, decodeFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_VAE, 0, 0, 5),
        )
        assertEquals("Decoding VAE…", decode)
        assertTrue(decodeFraction >= lastFraction)
        // A GPU->CPU retry can emit a fresh sampling snapshot with step 1.
        val (retried, retriedFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 1, 5, 5),
        )
        assertEquals("Decoding VAE…", retried)
        assertTrue(retriedFraction >= decodeFraction)

        // Cancel/reset clears the phase and the bar for the next run.
        tracker.reset()
        val (next, nextFraction) = tracker.update(
            ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 0, 686, 5),
        )
        assertEquals("Loading weights… 0%", next)
        assertEquals(0f, nextFraction, 0f)
    }

    @Test fun percentClampsToZeroAndHundred() {
        assertEquals(0, ImageProgress.percent(0, 0))
        assertEquals(50, ImageProgress.percent(5, 10))
        assertEquals(100, ImageProgress.percent(150, 100))
        assertEquals(0, ImageProgress.percent(5, 0))
    }

    @Test fun ofToleratesNullAndShortArrays() {
        assertEquals(ImageProgress.Snapshot(0, 0, 0, 0), ImageProgress.of(null))
        assertEquals(ImageProgress.Snapshot(0, 0, 0, 0), ImageProgress.of(intArrayOf(1, 2)))
        assertEquals(ImageProgress.Snapshot(2, 3, 5, 5), ImageProgress.of(intArrayOf(2, 3, 5, 5)))
        assertEquals(
            ImageProgress.Snapshot(2, 3, 5, 5, attempt = 1, samplingStarted = true),
            ImageProgress.of(intArrayOf(2, 3, 5, 5, 1, 1)),
        )
    }
}
