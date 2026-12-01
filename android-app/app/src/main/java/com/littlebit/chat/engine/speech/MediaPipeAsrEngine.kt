package com.littlebit.chat.engine.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Streaming on-device dictation through MediaPipe's [AudioTranscriber] and the
 * Parakeet bundle the owner imported.
 *
 * Audio is captured at 16 kHz mono (the rate Parakeet was trained on) in 100 ms
 * chunks and fed to the transcriber on a worker thread, following Google's Edge
 * Gallery ASR service. Interim transcripts update the composer as they arrive;
 * final segments are committed once and de-duplicated because the model keeps
 * returning the same final segment on later calls.
 *
 * The transcriber stays open between dictations and is pre-warmed after each
 * flush, so only the first dictation of a session pays the model load.
 */
class MediaPipeAsrEngine(private val context: Context) {

    var onPartial: ((String) -> Unit)? = null

    var onFinal: ((String) -> Unit)? = null

    var onError: ((String) -> Unit)? = null

    var onStopped: (() -> Unit)? = null

    private val lock = Any()

    @Volatile private var running = false

    @Volatile private var stopping = false

    @Volatile private var transcriber: AudioTranscriber? = null

    @Volatile private var recorder: AudioRecord? = null

    private var queue: ArrayBlockingQueue<FloatArray>? = null

    private var reader: Thread? = null

    private var worker: Thread? = null

    private var committed = ""

    private val committedSegments = mutableSetOf<String>()

    /** Opens the microphone and starts streaming; false when unavailable. */
    fun start(): Boolean {
        synchronized(lock) {
            if (running) return true
            // A previous dictation may still be flushing its tail. Callers
            // retry rather than queue behind a model inference.
            if (worker?.isAlive == true) return false
            if (!SpeechModelStore.hasAsr(context)) return false
            val input = openRecorder() ?: return false
            val chunks = ArrayBlockingQueue<FloatArray>(QUEUE_CHUNKS)
            committed = ""
            committedSegments.clear()
            stopping = false
            if (!runCatching { input.startRecording() }.isSuccess) {
                input.release()
                return false
            }
            recorder = input
            queue = chunks
            running = true
            reader = Thread({ readLoop(input, chunks) }, "littlebit-asr-reader").apply {
                isDaemon = true
                start()
            }
            val model = SpeechModelStore.asrFile(context)
            worker = Thread({ workerLoop(model, chunks) }, "littlebit-asr-worker").apply {
                isDaemon = true
                start()
            }
            return true
        }
    }

    /** Ends the dictation and flushes the pending audio; callbacks report it. */
    fun stop() {
        if (!running) return
        stopping = true
        // Stopping the recorder unblocks its reader thread.
        runCatching { recorder?.stop() }
    }

    /** Abandons the current dictation without committing new text. */
    fun cancel() {
        running = false
        stopping = false
        queue?.clear()
        runCatching { recorder?.stop() }
    }

    /** Cancels dictation and closes the model once the worker has exited. */
    fun release() {
        cancel()
        val pending = worker
        Thread({
            runCatching { pending?.join(RELEASE_JOIN_MS) }
            // Closing while an inference is still running would take the
            // process down; leave the handle to the process instead.
            if (pending?.isAlive != true) {
                val audio = transcriber
                transcriber = null
                runCatching { audio?.close() }
            }
        }, "littlebit-asr-release").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLoop(input: AudioRecord, chunks: ArrayBlockingQueue<FloatArray>) {
        val buffer = ShortArray(MediaPipeSpeech.ASR_CHUNK_SAMPLES)
        try {
            while (running && !stopping) {
                val read = input.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read < 0) break
                if (read == 0) continue
                var offset = 0
                while (offset < read) {
                    val size = minOf(MediaPipeSpeech.ASR_CHUNK_SAMPLES, read - offset)
                    val chunk = FloatArray(size)
                    for (index in 0 until size) {
                        chunk[index] = buffer[offset + index] / SHORT_SCALE
                    }
                    if (!chunks.offer(chunk)) {
                        // Dropping the oldest chunk keeps capture real-time even
                        // if inference falls a whole window behind.
                        chunks.poll()
                        chunks.offer(chunk)
                    }
                    offset += size
                }
            }
        } catch (error: Throwable) {
            if (running) Log.w(TAG, "Microphone read failed", error)
        } finally {
            runCatching { input.stop() }
            runCatching { input.release() }
            if (recorder === input) recorder = null
        }
    }

    private fun workerLoop(model: File, chunks: ArrayBlockingQueue<FloatArray>) {
        try {
            var active = transcriber
            if (active == null) {
                active = MediaPipeSpeech.createTranscriber(context, model)
                transcriber = active
            }
            val audio = active
            audio.prewarm()
            // Polling with an idle deadline is what lets a stopped dictation
            // finish: the reader thread exits first, the last chunks drain, then
            // the tail is flushed instead of waiting for more audio forever.
            var idleSinceNanos = 0L
            while (running) {
                val chunk = chunks.poll(POLL_MS, TimeUnit.MILLISECONDS)
                if (chunk != null) {
                    idleSinceNanos = 0L
                    consume(audio.transcribe(chunk, false))
                    continue
                }
                if (!stopping) continue
                val now = System.nanoTime()
                if (idleSinceNanos == 0L) idleSinceNanos = now
                else if (now - idleSinceNanos >= STOP_GRACE_NANOS) break
            }
            if (stopping) {
                // The recorder stopped, but its last chunks are still queued.
                while (true) {
                    val chunk = chunks.poll() ?: break
                    consume(audio.transcribe(chunk, false))
                }
                consume(audio.finishStream())
                deliverFinal()
                // Keep the decoder state warm for an immediate re-tap.
                runCatching { audio.prewarm() }
            }
        } catch (error: Throwable) {
            if (running) onError?.invoke(describe(error))
        } finally {
            running = false
            stopping = false
            queue = null
            reader = null
            onStopped?.invoke()
        }
    }

    private fun consume(result: AudioTranscriberResult?) {
        if (result == null) return
        val segments = result.segments()
        for (segment in segments) {
            if (!segment.isFinal()) continue
            val text = segment.transcript().trim()
            if (text.isEmpty()) continue
            val key = "${segment.fromTimestampMs()}-${segment.toTimestampMs()}-$text"
            // Later calls repeat earlier finals; keep each one once.
            if (committedSegments.add(key)) {
                committed = if (committed.isEmpty()) text else "$committed $text"
            }
        }
        val interim = segments
            .filterNot { it.isFinal() }
            .joinToString(" ") { it.transcript().trim() }
            .trim()
        val preview = when {
            committed.isEmpty() -> interim
            interim.isEmpty() -> committed
            else -> "$committed $interim"
        }
        if (preview.isNotEmpty()) onPartial?.invoke(preview)
    }

    private fun deliverFinal() {
        val text = committed.trim()
        committed = ""
        if (text.isNotEmpty()) onFinal?.invoke(text)
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? = try {
        val minBuffer = AudioRecord.getMinBufferSize(
            MediaPipeSpeech.ASR_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufferBytes = maxOf(minBuffer, MediaPipeSpeech.ASR_CHUNK_SAMPLES * 2 * BUFFER_CHUNKS)
        val built = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(MediaPipeSpeech.ASR_SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufferBytes)
            .build()
        if (built.state == AudioRecord.STATE_INITIALIZED) {
            built
        } else {
            built.release()
            null
        }
    } catch (error: Throwable) {
        Log.w(TAG, "Microphone unavailable", error)
        null
    }

    private fun describe(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() }
            ?: error.javaClass.simpleName.ifBlank { "the dictation model failed" }

    private companion object {
        const val TAG = "MediaPipeAsr"

        /** The recorder keeps about a second of audio buffered ahead of the queue. */
        const val BUFFER_CHUNKS = 8

        /** Bounded hand-off: at most two seconds of audio waits for inference. */
        const val QUEUE_CHUNKS = 20

        const val POLL_MS = 50L

        /** How long a stopped dictation waits for its last chunk to queue. */
        const val STOP_GRACE_MS = 300L

        const val STOP_GRACE_NANOS = STOP_GRACE_MS * 1_000_000L

        const val RELEASE_JOIN_MS = 5_000L

        /** 16-bit PCM full scale, converted to the float range Parakeet expects. */
        const val SHORT_SCALE = 32_768f
    }
}
