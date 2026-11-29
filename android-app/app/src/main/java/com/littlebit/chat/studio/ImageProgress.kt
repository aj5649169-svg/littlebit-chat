package com.littlebit.chat.studio

import kotlin.math.abs

/**
 * Turns the native progress snapshot into the one string the Studio shows.
 *
 * The native side reports four numbers because stable-diffusion.cpp drives a
 * single callback from two unrelated producers: the tensor loader (index over
 * the checkpoint's tensors — about 686 for an SD 1.5 file) and the sampler
 * (step over the effective steps). Treating the loader's denominator as a step
 * count is what surfaced as "Step 1 / 686" with Steps = 1.
 *
 * Rule: a sampling label may only ever use the requested step count as its
 * denominator, and a loader callback is never allowed to look like a step.
 *
 * A run also has a one-way transition: once the weights reached 100% the label
 * never returns to "Loading weights…". img2img/inpainting runs execute
 * `floor(steps * denoise)` sampler steps, so a lazy tensor load during the first
 * diffusion pass used to be misread as weight loading and froze the UI on
 * "Loading weights… 100%".
 *
 * Pure Kotlin so it is unit-testable on the JVM without Android.
 */
object ImageProgress {

    const val PHASE_IDLE = 0
    const val PHASE_LOADING = 1
    const val PHASE_SAMPLING = 2
    const val PHASE_VAE = 3
    const val PHASE_DONE = 4

    /**
     * Largest step count the native side accepts (`steps` is clamped to 40).
     * A larger denominator can only be the checkpoint's tensor loader.
     */
    const val MAX_SAMPLING_STEPS = 40

    /** Shown once `new_sd_ctx` finished and the text encoder starts. */
    const val ENCODING_LABEL = "Encoding prompt…"

    /** Safe accessor for `SdNative.progress()`; tolerates short/absent arrays. */
    fun of(snapshot: IntArray?): Snapshot {
        if (snapshot == null || snapshot.size < 4) return Snapshot(PHASE_IDLE, 0, 0, 0)
        return Snapshot(snapshot[0], snapshot[1], snapshot[2], snapshot[3])
    }

    data class Snapshot(val phase: Int, val step: Int, val total: Int, val requested: Int) {
        fun label(): String = ImageProgress.label(phase, step, total, requested)
    }

    fun percent(done: Int, all: Int): Int {
        if (all <= 0) return 0
        val value = done.toLong() * 100L / all.toLong()
        return value.coerceIn(0L, 100L).toInt()
    }

    /**
     * Steps actually executed by stable-diffusion.cpp for this request.
     *
     * Text-to-image runs every requested step. An img2img/inpainting request
     * starts at `steps * strength`, so its sampler callback has a smaller
     * denominator than the original request.
     */
    fun effectiveSteps(steps: Int, hasInitImage: Boolean, strength: Float): Int {
        val requested = steps.coerceAtLeast(1)
        if (!hasInitImage) return requested
        val scaled = (requested * strength.coerceIn(0f, 1f)).toInt()
        return scaled.coerceAtLeast(1)
    }

    /**
     * True when a callback is the sampler rather than the tensor loader.
     *
     * The native side computes its own `floor(steps * strength)`, which may
     * differ from [effectiveSteps] by one, so a small denominator within one of
     * [requested] still counts as a step. Anything above [MAX_SAMPLING_STEPS] is
     * a tensor count. Without a known [requested] the callback is never guessed
     * to be sampling.
     */
    fun isSampling(step: Int, total: Int, requested: Int): Boolean {
        if (total <= 0 || requested <= 0) return false
        return total <= MAX_SAMPLING_STEPS && abs(total - requested) <= 1
    }

    /** True once a weight-load callback reached its last tensor. */
    fun weightsFinished(step: Int, total: Int): Boolean = total > 0 && step >= total

    fun samplingLabel(step: Int, total: Int, requested: Int): String {
        val denom = if (requested > 0) requested else total
        if (denom <= 0) return "Sampling…"
        return "Step ${step.coerceIn(1, denom)} / $denom"
    }

    fun weightsLabel(step: Int, total: Int): String =
        if (total > 0) "Loading weights… ${percent(step, total)}%" else "Loading weights…"

    /**
     * Classifies one native progress callback.
     *
     * A sampler callback is identified by its requested-step denominator. A
     * different denominator during sampling is a lazy tensor load, so the UI
     * must return to [PHASE_LOADING] until the sampler reports again. VAE tile
     * callbacks keep the decode phase even though their denominator differs.
     */
    fun callbackPhase(currentPhase: Int, step: Int, total: Int, requested: Int): Int = when (currentPhase) {
        PHASE_VAE -> PHASE_VAE
        PHASE_SAMPLING, PHASE_LOADING -> when {
            isSampling(step, total, requested) -> PHASE_SAMPLING
            weightsFinished(step, total) -> PHASE_LOADING
            else -> PHASE_LOADING
        }
        else -> currentPhase
    }

    /** Single snapshot label, used when no run history is available. */
    fun label(phase: Int, step: Int, total: Int, requested: Int): String = when {
        phase == PHASE_DONE -> "Done"
        phase == PHASE_VAE -> "Decoding VAE…"
        isSampling(step, total, requested) -> samplingLabel(step, total, requested)
        // Weights just finished: prompt encoding runs before the first step.
        weightsFinished(step, total) -> ENCODING_LABEL
        phase == PHASE_SAMPLING ->
            // The phase says sampling but the denominator is the loader's.
            if (total > MAX_SAMPLING_STEPS) "Loading weights…" else samplingLabel(step, total, requested)
        phase == PHASE_LOADING -> weightsLabel(step, total)
        phase == PHASE_IDLE -> "Ready"
        else -> "Sampling…"
    }

    /**
     * Follows one render so the label is monotonic after the weights loaded.
     *
     * Call [reset] when a new render starts. While [label] is fed the polled
     * [Snapshot]s it keeps the last sampling step, so a lazy tensor load emitted
     * mid-sampling can never rewind the Studio to "Loading weights… 100%".
     */
    class Tracker {

        private var weightsLoaded = false
        private var stepLabel: String? = null

        fun reset() {
            weightsLoaded = false
            stepLabel = null
        }

        fun label(snapshot: Snapshot?): String {
            val current = snapshot ?: return "Ready"
            if (current.phase == PHASE_DONE) {
                weightsLoaded = true
                return "Done"
            }
            if (current.phase == PHASE_VAE) {
                weightsLoaded = true
                return "Decoding VAE…"
            }
            if (current.phase == PHASE_IDLE) return "Ready"
            if (isSampling(current.step, current.total, current.requested)) {
                weightsLoaded = true
                return samplingLabel(current.step, current.total, current.requested).also { stepLabel = it }
            }
            if (weightsFinished(current.step, current.total)) {
                // new_sd_ctx finished loading the checkpoint.
                weightsLoaded = true
            }
            if (!weightsLoaded) {
                return if (current.phase == PHASE_SAMPLING) "Loading weights…"
                else weightsLabel(current.step, current.total)
            }
            // Weights are resident: a lazy load during the first diffusion pass
            // keeps the last step visible, and prompt encoding comes first.
            return stepLabel ?: ENCODING_LABEL
        }
    }
}
