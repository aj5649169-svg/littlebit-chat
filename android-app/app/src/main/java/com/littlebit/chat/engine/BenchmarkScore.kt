package com.littlebit.chat.engine

import kotlin.math.ln

/**
 * Turns raw benchmark numbers into one comparable 0..100 score (T48).
 *
 * The benchmark screen stored tokens/s, prompt time and memory as separate
 * numbers, so two runs on different presets could not be compared without the
 * user doing the arithmetic — and a slow run looked identical to a fast one in
 * the history list.
 *
 * The score is deliberately logarithmic in throughput: a 2x speedup is worth the
 * same number of points at 5 tok/s as at 50 tok/s, which is what makes devices
 * with very different absolute speeds rank sensibly. It is an ordering aid, not
 * a claim of quality, and it never replaces the raw numbers.
 *
 * Pure Kotlin, unit-tested on the JVM.
 */
object BenchmarkScore {

    /** Throughput that scores 0; below this the score clamps to 0. */
    const val FLOOR_TOKENS_PER_SEC = 0.5

    /** Throughput that scores [MAX]. */
    const val CEILING_TOKENS_PER_SEC = 64.0

    const val MAX = 100

    /**
     * Score for one measured run.
     *
     * @param tokensPerSec decoded tokens per second; non-finite or <= 0 scores 0.
     * @param tokens decoded token count; a run shorter than [MIN_TOKENS] is
     *   scaled down because short runs are dominated by warm-up noise.
     */
    fun of(tokensPerSec: Double, tokens: Int): Int {
        if (!tokensPerSec.isFinite() || tokensPerSec <= 0.0) return 0
        if (tokens <= 0) return 0
        val clamped = tokensPerSec.coerceIn(FLOOR_TOKENS_PER_SEC, CEILING_TOKENS_PER_SEC)
        val span = ln(CEILING_TOKENS_PER_SEC / FLOOR_TOKENS_PER_SEC)
        val ratio = ln(clamped / FLOOR_TOKENS_PER_SEC) / span
        val warmUp = (tokens.toDouble() / MIN_TOKENS).coerceIn(0.0, 1.0)
        return (ratio * warmUp * MAX).toInt().coerceIn(0, MAX)
    }

    /** Short buckets for the history list; never a substitute for the numbers. */
    fun label(score: Int): String = when {
        score >= 85 -> "Excellent"
        score >= 65 -> "Good"
        score >= 40 -> "Fair"
        score > 0 -> "Slow"
        else -> "No data"
    }

    /** Runs below this length are warm-up dominated. */
    const val MIN_TOKENS = 32
}
