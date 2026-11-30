package com.littlebit.chat.studio

import kotlin.math.abs

/**
 * Turns the native progress snapshot into the one string the Studio shows.
 *
 * IMG-00-B: the old label inferred "sampling" from matching denominators. The
 * native side seeds `step=0, total=requested` while the checkpoint is still
 * loading, so that rule labelled the *initial* snapshot as "Step 1 / N, 40%".
 * The native engine now publishes an explicit phase, and this object only shows
 * a step when that phase is [PHASE_SAMPLING]. A loading snapshot can never be
 * promoted to a step again.
 *
 * A run also has a one-way transition inside one attempt: once weights reached
 * 100% the label never returns to "Loading weights…". img2img/inpainting runs
 * execute `floor(steps * denoise)` sampler steps, so a lazy tensor load during
 * the first diffusion pass must not masquerade as weight loading.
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

    /** VAE tiling emits tile indices, never the sampler's requested steps. */
    const val MAX_VAE_TILES = 256

    /** Shown once `MNN module load` finished and the text encoder starts. */
    const val ENCODING_LABEL = "Encoding prompt…"

    /** Safe accessor for `SdNative.progress()`; tolerates short/absent arrays. */
    fun of(snapshot: IntArray?): Snapshot {
        if (snapshot == null || snapshot.size < 4) return Snapshot(PHASE_IDLE, 0, 0, 0)
        return Snapshot(
            phase = snapshot[0],
            step = snapshot[1],
            total = snapshot[2],
            requested = snapshot[3],
            attempt = if (snapshot.size > 4) snapshot[4] else 0,
            samplingStarted = snapshot.size > 5 && snapshot[5] != 0,
        )
    }

    data class Snapshot(
        val phase: Int,
        val step: Int,
        val total: Int,
        val requested: Int,
        /** 0 for the original attempt, 1 for the single CPU fallback. */
        val attempt: Int = 0,
        /** True only after the native engine entered the sampler. */
        val samplingStarted: Boolean = false,
    ) {
        fun label(): String =
            ImageProgress.label(phase, step, total, requested, attempt)
    }

    fun percent(done: Int, all: Int): Int {
        if (all <= 0) return 0
        val value = done.toLong() * 100L / all.toLong()
        return value.coerceIn(0L, 100L).toInt()
    }

    /**
     * Steps actually executed by the MNN image engine for this request.
     *
     * Text-to-image runs every requested step. An img2img/inpainting request
     * starts at `steps * strength`, so its sampler callback has a smaller
     * denominator than the original request.
     */
    fun effectiveSteps(steps: Int, hasInitImage: Boolean, strength: Float, qwen: Boolean = false): Int {
        val requested = steps.coerceAtLeast(1)
        // Qwen image edits use ref_images, not init_image, so the sampler
        // keeps the full step count for that path.
        if (!hasInitImage || qwen) return requested
        val scaled = (requested * strength.coerceIn(0f, 1f)).toInt()
        return scaled.coerceAtLeast(1)
    }

    /**
     * True when [total] can be a sampler denominator.
     *
     * The native side computes its own `floor(steps * strength)`, which may
     * differ from [effectiveSteps] by one, so a small denominator within one of
     * [requested] still counts. Anything above [MAX_SAMPLING_STEPS] is a tensor
     * count. A missing request is accepted only because the native phase
     * already said sampling; the phase is the authority.
     */
    fun samplingDenominator(total: Int, requested: Int): Boolean {
        if (total <= 0 || total > MAX_SAMPLING_STEPS) return false
        if (requested <= 0) return true
        return abs(total - requested) <= 1
    }

    /** Kept for callers/tests that ask the old question; phase is authoritative now. */
    @Suppress("UNUSED_PARAMETER")
    fun isSampling(step: Int, total: Int, requested: Int): Boolean =
        samplingDenominator(total, requested)

    /** True once a weight-load callback reached its last tensor. */
    fun weightsFinished(step: Int, total: Int): Boolean = total > 0 && step >= total

    fun samplingLabel(step: Int, total: Int, requested: Int): String {
        // REG-05: the native callback's total is the authoritative number of
        // steps it is running. An img2img/inpainting run reports its own
        // floor(steps * strength), which can differ from our estimate by one;
        // a 2-step 0.75-strength request really samples 2 steps while the
        // estimate says 1. Prefer the callback and keep `requested` only as a
        // fallback for an empty denominator.
        val denom = if (total in 1..MAX_SAMPLING_STEPS) total else requested
        if (denom <= 0) return "Sampling…"
        return "Step ${step.coerceIn(1, denom)} / $denom"
    }

    fun weightsLabel(step: Int, total: Int): String =
        if (total > 0) "Loading weights… ${percent(step, total)}%" else "Loading weights…"

    fun vaeLabel(step: Int, total: Int, requested: Int): String {
        // The sampler leaves step == total == requested when decode starts;
        // that one snapshot is not a tile count. Later tile callbacks are.
        if (total <= 0 || total > MAX_VAE_TILES || (step == total && total == requested)) {
            return "Decoding VAE…"
        }
        return "Decoding VAE… ${step.coerceIn(0, total)} / $total"
    }

    /** A CPU fallback is a separate attempt and must say so. */
    fun retryPrefix(attempt: Int): String = if (attempt > 0) "Retrying on CPU — " else ""

    /** Human phase name for watchdogs and diagnostics. */
    fun phaseName(phase: Int): String = when (phase) {
        PHASE_LOADING -> "loading weights"
        PHASE_SAMPLING -> "sampling"
        PHASE_VAE -> "decoding the VAE"
        PHASE_DONE -> "finishing"
        else -> "preparing"
    }

    /**
     * Classifies one native progress callback.
     *
     * Kept for the legacy numeric protocol. The JNI bridge now reports an
     * explicit phase, so this is no longer used to build the label.
     */
    fun callbackPhase(currentPhase: Int, step: Int, total: Int, requested: Int): Int = when {
        currentPhase == PHASE_VAE -> PHASE_VAE
        samplingDenominator(total, requested) -> PHASE_SAMPLING
        weightsFinished(step, total) -> PHASE_LOADING
        else -> PHASE_LOADING
    }

    /**
     * Single snapshot label, used when no run history is available.
     *
     * The phase decides first: a [PHASE_LOADING] snapshot with
     * `step=0, total=11, requested=11` is "Loading weights… 0%", never
     * "Step 1 / 11".
     */
    fun label(
        phase: Int,
        step: Int,
        total: Int,
        requested: Int,
        attempt: Int = 0,
    ): String = when (phase) {
        PHASE_DONE -> "Done"
        // Tile callbacks use their own denominator. The final sampler counters
        // left in the snapshot are not tiles, so they keep the generic label.
        PHASE_VAE -> vaeLabel(step, total, requested)
        PHASE_SAMPLING -> when {
            // No denominator yet: the phase is authoritative and the counters
            // are simply not populated.
            total <= 0 -> "Sampling…"
            // The phase says sampling but the denominator is the loader's.
            !samplingDenominator(total, requested) -> ENCODING_LABEL
            else -> retryPrefix(attempt) + samplingLabel(step, total, requested)
        }
        // Weights just finished: prompt encoding runs before the first step.
        PHASE_LOADING ->
            if (weightsFinished(step, total)) ENCODING_LABEL
            else retryPrefix(attempt) + weightsLabel(step, total)
        PHASE_IDLE -> "Ready"
        else -> "Preparing…"
    }

    /**
     * Follows one render so the label is monotonic after the weights loaded.
     *
     * Call [reset] when a new render starts. While [update] is fed the polled
     * [Snapshot]s it keeps the last sampling step, so a lazy tensor load emitted
     * mid-sampling can never rewind the Studio to "Loading weights… 100%".
     * A new native attempt (GPU → CPU fallback) clears the step text but keeps
     * the bar monotonic, and says "Retrying on CPU — …" instead of pretending
     * the first attempt never happened.
     */
    class Tracker {

        private var weightsLoaded = false
        private var stepLabel: String? = null
        private var maxFraction = 0f
        private var decoding = false
        private var lastAttempt = 0

        fun reset() {
            weightsLoaded = false
            stepLabel = null
            maxFraction = 0f
            decoding = false
            lastAttempt = 0
        }

        /** Returns `(label, monotonicFraction)` for one polled snapshot. */
        fun update(snapshot: Snapshot?): Pair<String, Float> {
            val current = snapshot ?: return "Ready" to 0f
            if (current.attempt != lastAttempt) {
                lastAttempt = current.attempt
                weightsLoaded = false
                stepLabel = null
                decoding = false
            }
            if (current.phase == PHASE_DONE) {
                weightsLoaded = true
                maxFraction = 1f
                return "Done" to 1f
            }
            if (current.phase == PHASE_VAE) {
                weightsLoaded = true
                decoding = true
                // The decode owns the last stretch of the bar and may only
                // advance it, never rewind it. Tile counters come from VAE
                // tiling; the sampler's final counters stay generic.
                val tiles = current.total in 1..MAX_VAE_TILES &&
                    !(current.step == current.total && current.total == current.requested)
                if (!tiles) {
                    maxFraction = maxOf(maxFraction, 0.92f)
                    return "Decoding VAE…" to maxFraction
                }
                val tile = current.step.coerceIn(0, current.total)
                maxFraction = maxOf(maxFraction, 0.92f + 0.07f * (tile.toFloat() / current.total))
                return vaeLabel(current.step, current.total, current.requested) to maxFraction
            }
            if (current.phase == PHASE_IDLE) return "Ready" to maxFraction
            // Once decode started, a stale sampler snapshot from a retried /
            // fallback attempt must never surface "Step 1 / N" again.
            if (decoding) {
                maxFraction = maxOf(maxFraction, 0.92f)
                return "Decoding VAE…" to maxFraction
            }
            if (current.phase == PHASE_SAMPLING) {
                if (!samplingDenominator(current.total, current.requested)) {
                    // A sampler phase with a loader denominator cannot be a
                    // step. Keep the last honest text instead of inventing one.
                    maxFraction = maxOf(maxFraction, 0.33f)
                    return (stepLabel ?: ENCODING_LABEL) to maxFraction
                }
                weightsLoaded = true
                // Same authority as samplingLabel(): the callback denominator,
                // not our estimate, drives both the text and the bar.
                val denom = (if (current.total in 1..MAX_SAMPLING_STEPS) current.total else current.requested)
                    .coerceAtLeast(1)
                val step = current.step.coerceIn(1, denom)
                maxFraction = maxOf(maxFraction, 0.35f + (step.toFloat() / denom) * 0.55f)
                val text = retryPrefix(current.attempt) +
                    samplingLabel(current.step, current.total, current.requested)
                stepLabel = text
                return text to maxFraction
            }
            // PHASE_LOADING.
            if (weightsFinished(current.step, current.total)) {
                // MNN module load finished loading the checkpoint.
                weightsLoaded = true
                maxFraction = maxOf(maxFraction, 0.32f)
                return (stepLabel ?: ENCODING_LABEL) to maxFraction
            }
            if (weightsLoaded && stepLabel != null) {
                // Weights are resident: a lazy load during the first diffusion
                // pass keeps the last step visible, and prompt encoding comes
                // first.
                maxFraction = maxOf(maxFraction, 0.33f)
                // stepLabel is a mutable property, so the null check above does
                // not smart-cast it; keep the declared Pair<String, Float> type.
                return (stepLabel ?: ENCODING_LABEL) to maxFraction
            }
            val frac = if (current.total > 0) {
                (percent(current.step, current.total) / 100f) * 0.30f
            } else {
                0.02f
            }
            maxFraction = maxOf(maxFraction, frac)
            val text = retryPrefix(current.attempt) + weightsLabel(current.step, current.total)
            return text to maxFraction
        }

        fun label(snapshot: Snapshot?): String = update(snapshot).first
    }
}
