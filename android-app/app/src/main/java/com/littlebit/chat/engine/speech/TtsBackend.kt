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

    fun release()
}
