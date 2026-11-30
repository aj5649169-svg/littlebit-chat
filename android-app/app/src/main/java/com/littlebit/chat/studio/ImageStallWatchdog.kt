package com.littlebit.chat.studio

/**
 * IMG-00-E: detects a native image render that stopped making progress.
 *
 * The old watchdog only ran after the user tapped Cancel, so an untouched hang
 * sat at "Step 1 / 11, 40%" forever. This one runs during every render, uses
 * the native phase/step/attempt snapshot, and treats a repeated identical
 * snapshot as no progress. Pure Kotlin so the timing rules are unit-tested.
 */
class ImageStallWatchdog(
    private val loadingTimeoutMs: Long = 90_000L,
    private val samplingTimeoutMs: Long = 120_000L,
) {

    /** The fields that represent genuine forward progress. */
    data class Observation(
        val phase: Int,
        val step: Int,
        val total: Int,
        val attempt: Int,
    )

    data class Verdict(
        val stalled: Boolean,
        val silentForMs: Long,
        val phase: Int,
        val message: String,
    )

    private var started = false
    private var lastChangeMs = 0L
    private var last: Observation? = null
    private var latched = false

    fun reset(nowMs: Long) {
        started = true
        lastChangeMs = nowMs
        last = null
        latched = false
    }

    fun observe(nowMs: Long, observation: Observation?): Verdict {
        if (!started) reset(nowMs)
        if (observation != null) {
            if (last == null) {
                // The snapshot at render start is the baseline, not progress:
                // silence is measured from reset(), not from the first poll.
                last = observation
            } else if (observation != last) {
                last = observation
                lastChangeMs = nowMs
                latched = false
            }
        }
        val silentFor = (nowMs - lastChangeMs).coerceAtLeast(0L)
        val timeout = when (observation?.phase) {
            ImageProgress.PHASE_SAMPLING, ImageProgress.PHASE_VAE -> samplingTimeoutMs
            else -> loadingTimeoutMs
        }
        val stalled = !latched && silentFor >= timeout
        if (stalled) latched = true
        return Verdict(
            stalled = stalled,
            silentForMs = silentFor,
            phase = observation?.phase ?: ImageProgress.PHASE_LOADING,
            message = message(observation, silentFor),
        )
    }

    private fun message(observation: Observation?, silentForMs: Long): String {
        val phase = ImageProgress.phaseName(observation?.phase ?: ImageProgress.PHASE_LOADING)
        val attempt = observation?.attempt ?: 0
        val retry = if (attempt > 0) " on the CPU fallback" else ""
        return "No progress for ${silentForMs / 1000}s while $phase$retry."
    }
}
