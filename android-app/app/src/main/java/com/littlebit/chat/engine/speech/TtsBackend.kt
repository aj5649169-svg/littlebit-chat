package com.littlebit.chat.engine.speech

/** One synthesised mono PCM buffer, 32-bit float samples in [-1, 1]. */
class FloatPcm(val samples: FloatArray, val sampleRateHz: Int)

/** A selectable voice, neural (model-provided) or platform-installed. */
data class TtsVoice(
    val id: String,
    val label: String,
    val locale: String,
    val neural: Boolean,
)

/**
 * Picks the voice a neural backend actually synthesises with.
 *
 * The requested id may be a stale setting, or the bundle may not contain the
 * default voice at all; synthesising with an id the model does not have fails
 * the whole clause, so an unknown request falls back to [preferred] and then to
 * the first installed voice. An empty catalogue (the backend cannot enumerate)
 * passes the request through unchanged.
 */
internal fun resolveVoiceId(
    available: List<TtsVoice>,
    requested: String?,
    preferred: String,
): String? {
    if (available.isEmpty()) return requested
    val match = requested?.let { id -> available.firstOrNull { it.id == id } }
    val fallback = available.firstOrNull { it.id == preferred } ?: available.first()
    return (match ?: fallback).id
}

data class TtsConfig(
    val voiceId: String? = null,
    val locale: String? = null,
    val speed: Float = 1f,
    val pitch: Float = 1f,
)

/**
 * One synthesis/playback implementation.
 *
 * Synthesis is separate from playback orchestration: a backend turns text into
 * [FloatPcm] and feeds [player]; the controller owns the clause queue, pause,
 * resume and cancellation. [speak] must return false (not throw) when it was
 * cancelled, and must always leave the player stopped.
 */
interface TtsBackend {

    val id: String

    /** Human-readable name shown next to the voice settings. */
    val label: String

    val isNeural: Boolean

    /** Whether the backend can pause mid-utterance and resume where it stopped. */
    val supportsPause: Boolean

    val player: PcmPlayer

    suspend fun prepare(): Boolean

    fun isReady(): Boolean

    fun voices(): List<TtsVoice>

    /** Synthesises and plays one clause; false when stopped/cancelled. */
    suspend fun speak(text: String, config: TtsConfig): Boolean

    fun pause()

    fun resume()

    fun stop()

    /**
     * Releases the native engine and playback resources.
     *
     * Returns true only when nothing of this backend still owns native memory
     * or an audio output. A backend that cannot close under an in-flight
     * synthesis returns false and finishes the close itself when that call
     * returns; callers must not treat that as released.
     */
    fun release(): Boolean
}
