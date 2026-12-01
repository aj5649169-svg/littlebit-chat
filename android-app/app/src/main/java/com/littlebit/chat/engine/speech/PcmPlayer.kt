package com.littlebit.chat.engine.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import kotlin.math.max

/**
 * Blocking mono float PCM playback on [AudioTrack].
 *
 * Owned by the synthesis worker; every method is safe to call from other
 * threads. [play] returns early with `false` when [stop] was called, so a
 * cancelled request never leaves audio playing behind it.
 */
class PcmPlayer {

    private val lock = Any()
    private var track: AudioTrack? = null
    private var trackRate: Int = 0
    private var appliedSpeed: Float = 1f
    private var appliedPitch: Float = 1f

    @Volatile private var paused = false

    @Volatile private var stopped = false

    val isPaused: Boolean get() = paused

    val isPlaying: Boolean
        get() = synchronized(lock) { track?.playState == AudioTrack.PLAYSTATE_PLAYING }

    private fun ensureTrack(sampleRateHz: Int): AudioTrack {
        synchronized(lock) {
            val rate = if (sampleRateHz in 8_000..48_000) sampleRateHz else 24_000
            track?.let { existing ->
                if (trackRate == rate) return existing
                runCatching { existing.stop() }
                existing.release()
                track = null
            }
            val minBuffer = AudioTrack.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufferBytes = max(minBuffer, rate / 2 * 4)
            val built = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
            track = built
            trackRate = rate
            appliedSpeed = 1f
            appliedPitch = 1f
            return built
        }
    }

    private fun applyRate(track: AudioTrack, speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.25f, 4f)
        val p = pitch.coerceIn(0.5f, 2f)
        if (s == appliedSpeed && p == appliedPitch) return
        runCatching {
            track.playbackParams = PlaybackParams().setSpeed(s).setPitch(p)
            appliedSpeed = s
            appliedPitch = p
        }
    }

    /**
     * Writes [samples] to the output. Blocks until the buffer is consumed or
     * [stop] is called; returns false when playback was cancelled.
     */
    fun play(samples: FloatArray, sampleRateHz: Int, speed: Float, pitch: Float): Boolean {
        if (stopped || samples.isEmpty()) return !stopped
        val out = ensureTrack(sampleRateHz)
        applyRate(out, speed, pitch)
        if (out.playState != AudioTrack.PLAYSTATE_PLAYING) {
            runCatching { out.play() }
        }
        var offset = 0
        while (offset < samples.size) {
            if (stopped) return false
            if (paused) {
                runCatching { out.pause() }
                while (paused && !stopped) Thread.sleep(15)
                if (stopped) return false
                runCatching { out.play() }
            }
            val chunk = minOf(4096, samples.size - offset)
            val written = out.write(samples, offset, chunk, AudioTrack.WRITE_BLOCKING)
            if (written < 0) return !stopped
            offset += written
        }
        return !stopped
    }

    fun pause() {
        paused = true
        synchronized(lock) { runCatching { track?.pause() } }
    }

    fun resume() {
        paused = false
        synchronized(lock) { runCatching { track?.play() } }
    }

    fun stop() {
        stopped = true
        paused = false
        synchronized(lock) {
            track?.let { existing ->
                runCatching { existing.pause() }
                runCatching { existing.flush() }
            }
            track?.release()
            track = null
            trackRate = 0
        }
    }

    /**
     * Gives the mixer a moment to consume the last queued frames so the final
     * syllable is not clipped when the track is released.
     */
    fun drainTail(pauseMs: Long = 120L) {
        if (stopped) return
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < pauseMs && !stopped) {
            Thread.sleep(20)
        }
    }

    /** Resets the stop flag for the next utterance; keeps the track for reuse. */
    fun beginRequest() {
        stopped = false
        paused = false
    }

    fun release() {
        stop()
    }
}
