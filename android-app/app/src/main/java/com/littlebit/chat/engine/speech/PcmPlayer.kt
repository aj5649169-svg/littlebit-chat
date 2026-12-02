package com.littlebit.chat.engine.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.util.Log
import kotlin.math.max

/**
 * Blocking mono float PCM playback on [AudioTrack].
 *
 * Owned by the synthesis worker; every method is safe to call from other
 * threads. [play] returns `false` when [stop] was called or the track reported
 * an error, so a cancelled request never leaves audio playing behind it, and a
 * failed write is never counted as playback.
 *
 * [stop] never releases the track while a write is still in flight: it pauses
 * and flushes to unblock the writer, which releases the stopped track when
 * its write returns. [drainTail] waits on the playback head position for the frames that
 * were actually written, so the final syllable is not clipped by a fixed delay.
 */
class PcmPlayer {

    private val lock = Any()
    private var track: AudioTrack? = null
    private var trackRate: Int = 0
    private var writtenFrames: Long = 0
    private var appliedSpeed: Float = 1f
    private var appliedPitch: Float = 1f

    /** Number of threads inside [play]; read under [lock]. */
    private var writer: AudioTrack? = null

    @Volatile private var paused = false

    @Volatile private var stopped = false

    val isPaused: Boolean get() = paused

    val isPlaying: Boolean
        get() = synchronized(lock) { track?.playState == AudioTrack.PLAYSTATE_PLAYING }

    private fun ensureTrack(sampleRateHz: Int): AudioTrack? {
        synchronized(lock) {
            val rate = if (sampleRateHz in 8_000..48_000) sampleRateHz else 24_000
            track?.let { existing ->
                if (trackRate == rate && existing.state == AudioTrack.STATE_INITIALIZED) return existing
                runCatching { existing.pause() }
                runCatching { existing.flush() }
                runCatching { existing.release() }
                track = null
            }
            val minBuffer = AudioTrack.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufferBytes = max(minBuffer, rate / 2 * 4)
            val built = runCatching {
                AudioTrack.Builder()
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
            }.getOrNull()
            if (built == null || built.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { built?.release() }
                Log.w(TAG, "AudioTrack could not be initialised at ${rate} Hz")
                return null
            }
            track = built
            trackRate = rate
            writtenFrames = 0L
            appliedSpeed = 1f
            appliedPitch = 1f
            return built
        }
    }

    private fun applyRate(out: AudioTrack, speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.25f, 4f)
        val p = pitch.coerceIn(0.5f, 2f)
        synchronized(lock) {
            if (s == appliedSpeed && p == appliedPitch) return
            runCatching {
                out.playbackParams = PlaybackParams().setSpeed(s).setPitch(p)
                appliedSpeed = s
                appliedPitch = p
            }
        }
    }

    /**
     * Writes [samples] to the output. Blocks until the buffer is consumed or
     * [stop] is called; returns false when playback was cancelled or the track
     * rejected the write.
     */
    fun play(samples: FloatArray, sampleRateHz: Int, speed: Float, pitch: Float): Boolean {
        val out = synchronized(lock) {
            if (stopped || samples.isEmpty()) return !stopped
            val current = ensureTrack(sampleRateHz) ?: return false
            writer = current
            current
        }
        try {
            applyRate(out, speed, pitch)
            if (out.playState != AudioTrack.PLAYSTATE_PLAYING) {
                if (!runCatching { out.play() }.isSuccess) {
                    Log.w(TAG, "AudioTrack refused to start")
                    return false
                }
            }
            var offset = 0
            var idleWrites = 0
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
                if (written < 0) {
                    Log.w(TAG, "AudioTrack write failed ($written)")
                    return false
                }
                if (written == 0) {
                    // WRITE_BLOCKING should not return 0; never spin forever.
                    if (++idleWrites > MAX_IDLE_WRITES) {
                        Log.w(TAG, "AudioTrack accepted no samples")
                        return false
                    }
                    Thread.sleep(5)
                    continue
                }
                idleWrites = 0
                offset += written
                synchronized(lock) { if (track === out) writtenFrames += written }
            }
            return !stopped
        } finally {
            synchronized(lock) {
                writer = null
                if (track !== out) runCatching { out.release() }
            }
        }
    }

    fun pause() {
        paused = true
        synchronized(lock) { runCatching { track?.pause() } }
    }

    fun resume() {
        paused = false
        synchronized(lock) { runCatching { track?.play() } }
    }

    fun stop(): Unit = synchronized(lock) {
        stopped = true
        paused = false
        val current = track
        track = null
        trackRate = 0
        writtenFrames = 0L
        if (current != null) {
            runCatching { current.pause() }
            runCatching { current.flush() }
            if (writer !== current) runCatching { current.release() }
        }
    }

    /** Waits for all accepted PCM frames, including the final partial buffer. */
    fun drainTail(timeoutMs: Long = DRAIN_TIMEOUT_MS) {
        if (stopped) return
        val out: AudioTrack
        val target: Long
        synchronized(lock) {
            out = track ?: return
            target = writtenFrames
        }
        if (target <= 0) return
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!stopped && System.currentTimeMillis() < deadline) {
            val head = synchronized(lock) {
                if (track !== out) return
                runCatching { out.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(-1L)
            }
            if (head < 0) return
            if (head >= target) return
            Thread.sleep(10)
        }
    }

    /** Resets the stop flag for the next utterance; keeps the track for reuse. */
    fun beginRequest() {
        // A pause or stop that arrived during synthesis must survive the start
        // of the next clause, so only the stop latch is cleared here.
        stopped = false
    }

    fun release() {
        stop()
    }

    private companion object {
        const val TAG = "PcmPlayer"

        const val DRAIN_TIMEOUT_MS = 3_000L

        const val MAX_IDLE_WRITES = 20
    }
}
