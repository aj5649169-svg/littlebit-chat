package com.littlebit.chat.engine.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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
 * Lifecycle rules:
 * - [prepare] loads the model *before* the microphone is opened, so a cold
 *   start never loses the beginning of the utterance to a bounded capture
 *   queue.
 * - Every session has an id. Callbacks carry it, so a transcript, error or
 *   stop from a replaced session can never reach the current one.
 * - A cancelled session still flushes its decoder stream before the next one
 *   starts, so a cancelled utterance cannot contaminate the next transcript.
 * - The native transcriber is closed only on the worker thread after inference
 *   has finished, or by [release] when the worker has already handed over.
 *   Both decide under one lock, so a release request never leaks the model and
 *   never closes it mid-inference.
 */
class MediaPipeAsrEngine(private val context: Context) {

    var onPartial: ((Long, String) -> Unit)? = null

    var onFinal: ((Long, String) -> Unit)? = null

    var onError: ((Long, String) -> Unit)? = null

    var onStopped: ((Long) -> Unit)? = null

    private val lock = Any()

    @Volatile private var mode = MODE_IDLE

    @Volatile private var transcriber: AudioTranscriber? = null

    @Volatile private var recorder: AudioRecord? = null

    /** Stamp of the bundle [transcriber] was loaded from; replacement invalidates it. */
    private var modelStamp: String? = null

    @Volatile private var releaseRequested = false

    @Volatile private var sessionId = 0L

    /** Non-null when the reader thread could not keep capturing. */
    @Volatile private var failure: String? = null

    /**
     * Last interim hypothesis published by [consume]. A stop can land while the
     * decoder still has the last words as an interim segment; that text is the
     * user's utterance and must survive a failed final flush.
     */
    @Volatile private var lastPreview = ""

    private var queue: ArrayBlockingQueue<FloatArray>? = null

    private var reader: Thread? = null

    private var worker: Thread? = null

    private var committed = ""

    private val committedSegments = mutableSetOf<String>()

    /**
     * Loads (or reloads, when the installed bundle changed) the model off the
     * main thread. Returns false when no usable bundle is installed, a previous
     * session is still releasing, or the bundle could not be opened.
     */
    suspend fun prepare(): Boolean = withContext(Dispatchers.IO) {
        if (!SpeechModelStore.hasAsr(context)) return@withContext false
        synchronized(lock) {
            if (worker?.isAlive == true) return@synchronized false
            releaseRequested = false
            val stamp = SpeechModelStore.asrStamp(context)
            if (transcriber != null && stamp == modelStamp) return@synchronized true
            val stale = transcriber
            transcriber = null
            modelStamp = null
            if (stale != null) runCatching { stale.close() }
            val created = runCatching {
                MediaPipeSpeech.createTranscriber(context, SpeechModelStore.asrFile(context))
            }.onFailure { error -> Log.w(TAG, "Dictation model could not be opened", error) }.getOrNull()
            if (created == null) return@synchronized false
            transcriber = created
            modelStamp = stamp
            true
        }
    }

    /**
     * Opens the microphone and starts a new session. Returns its id, or 0 when
     * [prepare] has not completed or a previous dictation is still flushing.
     */
    fun start(): Long {
        synchronized(lock) {
            if (mode == MODE_RUNNING) return sessionId
            if (worker?.isAlive == true) return 0L
            if (transcriber == null) return 0L
            if (!SpeechModelStore.hasAsr(context)) return 0L
            val input = openRecorder() ?: return 0L
            val chunks = ArrayBlockingQueue<FloatArray>(QUEUE_CHUNKS)
            committed = ""
            committedSegments.clear()
            lastPreview = ""
            failure = null
            if (!runCatching { input.startRecording() }.isSuccess) {
                input.release()
                return 0L
            }
            // Ids are process-wide, not per engine instance: a replacement
            // engine starts its own counter again, and a late callback from the
            // engine it replaced must never match the session that replaced it.
            val id = NEXT_SESSION.incrementAndGet()
            sessionId = id
            recorder = input
            queue = chunks
            mode = MODE_RUNNING
            reader = Thread({ readLoop(input, chunks) }, "littlebit-asr-reader").apply {
                isDaemon = true
                start()
            }
            worker = Thread({ workerLoop(id, chunks) }, "littlebit-asr-worker").apply {
                isDaemon = true
                start()
            }
            return id
        }
    }

    /** Ends the dictation and flushes the pending audio; callbacks report it. */
    fun stop() {
        if (mode != MODE_RUNNING) return
        mode = MODE_STOP
        // Stopping the recorder unblocks its reader thread.
        runCatching { recorder?.stop() }
    }

    /** Abandons the current dictation without committing new text. */
    fun cancel() {
        val wasRunning = mode == MODE_RUNNING || mode == MODE_STOP
        if (wasRunning) mode = MODE_CANCEL
        queue?.clear()
        runCatching { recorder?.stop() }
    }

    /**
     * Cancels dictation and closes the model once the worker has exited. When
     * the worker is still draining, it closes the transcriber itself in its
     * finally block: the model is never closed during inference, and a release
     * is never abandoned because a join timed out. Returns true when the native
     * transcriber is closed by the time this call returns.
     */
    fun release(): Boolean {
        cancel()
        // The flag and the worker hand-over are decided under one lock: either the
        // worker still runs and closes the model in its finally block, or it is
        // already gone and this call closes it. Never both, never neither.
        val pending = synchronized(lock) {
            releaseRequested = true
            worker
        }
        if (pending == null) {
            closeTranscriber()
            return true
        }
        // Waiting here tells the caller when the memory is really back instead
        // of handing the device over to another engine beside a live model.
        runCatching { pending.join(RELEASE_WAIT_MS) }
        return synchronized(lock) { transcriber == null }
    }

    private fun readLoop(input: AudioRecord, chunks: ArrayBlockingQueue<FloatArray>) {
        val buffer = ShortArray(MediaPipeSpeech.ASR_CHUNK_SAMPLES)
        try {
            while (mode != MODE_IDLE && mode != MODE_CANCEL) {
                val read = input.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read < 0) {
                    // AudioRecord.stop() makes a blocking read return
                    // ERROR_INVALID_OPERATION (-3). That is the expected end of
                    // an intentional stop, not a capture failure: reporting it
                    // as one replaced the final transcript with an error.
                    if (mode == MODE_RUNNING) {
                        failReader("The microphone returned an error ($read).")
                    }
                    return
                }
                if (read == 0) {
                    if (input.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        failReader("The microphone stopped recording.")
                        return
                    }
                    continue
                }
                var offset = 0
                while (offset < read) {
                    val size = minOf(MediaPipeSpeech.ASR_CHUNK_SAMPLES, read - offset)
                    val chunk = FloatArray(size)
                    for (index in 0 until size) {
                        chunk[index] = buffer[offset + index] / SHORT_SCALE
                    }
                    if (!chunks.offer(chunk)) {
                        // Inference already had a full window of head room; keep
                        // the newest audio instead of growing without bound.
                        chunks.poll()
                        chunks.offer(chunk)
                    }
                    offset += size
                }
            }
        } catch (error: Throwable) {
            if (mode != MODE_IDLE && mode != MODE_CANCEL) {
                Log.w(TAG, "Microphone read failed", error)
                failReader("The microphone could not be read.")
            }
        } finally {
            runCatching { input.stop() }
            runCatching { input.release() }
            if (recorder === input) recorder = null
        }
    }

    /** Ends the capture session with a readable error instead of idling. */
    private fun failReader(message: String) {
        if (failure == null) failure = message
        if (mode == MODE_RUNNING) mode = MODE_STOP
    }

    private fun workerLoop(id: Long, chunks: ArrayBlockingQueue<FloatArray>) {
        val audio = transcriber
        var report: String? = null
        try {
            if (audio == null) {
                report = "The dictation model is not loaded."
            } else {
                runCatching { audio.prewarm() }
                while (mode == MODE_RUNNING) {
                    val chunk = chunks.poll(POLL_MS, TimeUnit.MILLISECONDS)
                    if (chunk != null) consume(id, audio.transcribe(chunk, false))
                }
                // The reader stops as soon as the mode changes; give it a moment
                // to publish its last chunks, then drain what is left.
                runCatching { reader?.join(STOP_GRACE_MS) }
                val cancelled = mode == MODE_CANCEL
                if (cancelled) chunks.clear()
                while (true) {
                    val chunk = chunks.poll() ?: break
                    if (!cancelled) consume(id, audio.transcribe(chunk, false))
                }
                report = failure
                if (cancelled) {
                    // Flush the decoder stream without committing text so the
                    // next session cannot inherit this utterance's state.
                    runCatching { audio.finishStream() }
                } else {
                    val tail = runCatching { audio.finishStream() }.getOrNull()
                    consume(id, tail)
                    // A stop that raced the decoder, or a microphone error after
                    // the user had already spoken, must not discard the words
                    // that were transcribed before it.
                    if (report == null) {
                        deliverFinal(id)
                    } else {
                        deliverRecovered(id)
                    }
                }
                // Keep the decoder warm for an immediate re-tap.
                runCatching { audio.prewarm() }
            }
        } catch (error: Throwable) {
            if (mode != MODE_CANCEL) {
                Log.w(TAG, "Dictation failed", error)
                report = describe(error)
            }
        } finally {
            val cancelled = mode == MODE_CANCEL
            mode = MODE_IDLE
            queue = null
            reader = null
            val message = report ?: failure
            if (!cancelled && message != null) onError?.invoke(id, message)
            onStopped?.invoke(id)
            val close = synchronized(lock) {
                worker = null
                releaseRequested
            }
            if (close) closeTranscriber()
        }
    }

    private fun consume(id: Long, result: AudioTranscriberResult?) {
        if (result == null) return
        if (mode == MODE_CANCEL) return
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
        if (preview.isNotEmpty()) {
            lastPreview = preview
            onPartial?.invoke(id, preview)
        }
    }

    private fun deliverFinal(id: Long) {
        val text = committed.trim().ifEmpty { lastPreview.trim() }
        committed = ""
        lastPreview = ""
        if (text.isNotEmpty()) onFinal?.invoke(id, text)
    }

    /**
     * Delivers what was heard before a stop/capture failure. The error itself
     * is reported by the caller (report != null); this only rescues the text so
     * a late AudioRecord error cannot make the owner's sentence disappear.
     */
    private fun deliverRecovered(id: Long) {
        val text = committed.trim().ifEmpty { lastPreview.trim() }
        committed = ""
        lastPreview = ""
        if (text.isNotEmpty()) onFinal?.invoke(id, text)
    }

    /** Closes the native model; only safe with no inference in flight. */
    private fun closeTranscriber() {
        synchronized(lock) {
            val audio = transcriber
            transcriber = null
            modelStamp = null
            if (audio != null) runCatching { audio.close() }
        }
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

        const val MODE_IDLE = 0
        const val MODE_RUNNING = 1
        const val MODE_STOP = 2
        const val MODE_CANCEL = 3

        /** The recorder keeps about a second of audio buffered ahead of the queue. */
        const val BUFFER_CHUNKS = 8

        /** Bounded hand-off: at most two seconds of audio waits for inference. */
        const val QUEUE_CHUNKS = 20

        const val POLL_MS = 50L

        /** How long a stopped dictation waits for its reader to publish the tail. */
        const val STOP_GRACE_MS = 300L

        /** Bound on how long [release] waits for the worker to close the model. */
        const val RELEASE_WAIT_MS = 2_000L

        /** Process-wide session ids so a replaced engine cannot reuse one. */
        val NEXT_SESSION = AtomicLong(0L)

        /** 16-bit PCM full scale, converted to the float range Parakeet expects. */
        const val SHORT_SCALE = 32_768f
    }
}
