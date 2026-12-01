package com.littlebit.chat.engine.speech

/**
 * Pure-JVM playback state machine for a list of already-prepared clauses.
 *
 * Synthesis and playback are deliberately outside: the controller asks
 * [current] for the next clause, plays it, then calls [advance]. Pausing only
 * changes the state, so a backend that cannot pause natively can restart the
 * current clause on resume without losing its place in the reply.
 */
class SpeechQueue(
    chunks: List<String>,
    startIndex: Int = 0,
) {
    enum class Phase { IDLE, SPEAKING, PAUSED, FINISHED }

    private val chunks: List<String> = chunks.filter { it.isNotBlank() }
    private var index: Int = startIndex.coerceIn(0, this.chunks.size)
    var phase: Phase = if (this.chunks.isEmpty()) Phase.FINISHED else Phase.SPEAKING
        private set

    val size: Int get() = chunks.size
    val position: Int get() = index
    val isActive: Boolean get() = phase == Phase.SPEAKING || phase == Phase.PAUSED

    fun current(): String? {
        if (!isActive) return null
        return chunks.getOrNull(index)
    }

    fun peekNext(): String? = chunks.getOrNull(index + 1)

    /**
     * Moves to the next clause; reports false (and finishes) past the end.
     *
     * Only a speaking queue may advance: while [Phase.PAUSED] the current
     * clause is held, so resuming restarts it instead of skipping it.
     */
    fun advance(): Boolean {
        if (phase != Phase.SPEAKING) return false
        index += 1
        if (index >= chunks.size) {
            phase = Phase.FINISHED
            return false
        }
        phase = Phase.SPEAKING
        return true
    }

    /** True when a paused backend should resume mid-clause rather than skip it. */
    fun pause(): Boolean {
        if (phase != Phase.SPEAKING) return false
        phase = Phase.PAUSED
        return true
    }

    fun resume(): Boolean {
        if (phase != Phase.PAUSED) return false
        phase = Phase.SPEAKING
        return true
    }

    fun stop() {
        phase = Phase.FINISHED
        index = chunks.size
    }
}
