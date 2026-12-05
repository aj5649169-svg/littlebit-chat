package com.littlebit.chat.engine.vision

/**
 * Bounded cost for one vision turn (T47).
 *
 * A 48 MP photo decoded at full size is several hundred megabytes of ARGB and
 * can terminate the process before the model ever sees a token. The
 * preprocessor already downsamples to [VisionImagePreprocessor.DEFAULT_MAX_EDGE];
 * this object is the explicit budget those numbers are checked against, and the
 * one place that reports how long the decode actually took, so a slow or
 * oversized image is visible in diagnostics instead of showing up as a stall.
 *
 * Pure Kotlin, unit-testable on the JVM.
 */
object MultimodalBudget {

    /** Visual tokens are quadratic in edge length; this is the practical ceiling. */
    const val MAX_PIXELS = 1_048_576 // 1024 x 1024

    /** Images smaller than this are not worth a separate encode pass. */
    const val MIN_EDGE = 32

    /** True when an image of this size fits the per-turn visual budget. */
    fun fits(width: Int, height: Int): Boolean =
        width >= MIN_EDGE && height >= MIN_EDGE && width.toLong() * height <= MAX_PIXELS

    /**
     * One-line diagnostic for a prepared image.
     *
     * [decodeMs] (bounded decode and orientation) and [convertMs] (ARGB to RGB24)
     * are reported separately, even when the image is within budget, because a
     * slow stage is the usual cause of a first-token stall on a vision turn.
     */
    fun describe(width: Int, height: Int, decodeMs: Long, convertMs: Long = 0L): String {
        val verdict = if (fits(width, height)) "ok" else "over-budget"
        return "decode=${decodeMs}ms convert=${convertMs}ms px=${width}x$height=${width.toLong() * height} $verdict"
    }

    /**
     * One-line diagnostic for a multi-stage operation (speech synthesis or
     * recognition). Each stage is reported as `name=ms` in the order given, and
     * negative durations (clock anomalies) are clamped to zero so a log line is
     * never misleading. Stages that did not run should be omitted by the caller.
     */
    fun describeStages(operation: String, stages: List<Pair<String, Long>>): String =
        buildString {
            append(operation)
            for ((name, ms) in stages) {
                append(' ').append(name).append('=').append(ms.coerceAtLeast(0L)).append("ms")
            }
        }
}
