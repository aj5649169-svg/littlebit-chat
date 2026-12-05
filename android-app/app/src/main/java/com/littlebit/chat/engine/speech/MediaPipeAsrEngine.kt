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

    /**
     * Stage timings for one finished session (T47): `asr transcribe=…ms …`.
     * Reported on the worker thread after inference, so the formatter never sits
     * on the capture path.
     */
    var onStages: ((Long, String) -> Unit)? = null

    private val lock = Any()

    @Volatile private var mode = MODE_IDLE

    @Volatile private var transcriber: AudioTranscriber? = null

    @Volatile private var recorder: AudioRecord? = null

    /** Stamp of the bundle [transcriber] was loaded from; replacement invalidates it. */
    private var modelStamp: String? = null

    private var releaseRequested = false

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

    /** Loads and probes the installed bundle before requesting microphone capture. */
    internal suspend fun prepare(): Result<Unit> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            runCatching {
                if (worker != null) throw SpeechTaskBusy("Previous dictation is still finishing.")
                check(!releaseRequested) { "The Parakeet model is being released." }
                val stamp = SpeechModelStore.asrStamp(context)
                if (transcriber != null && stamp == modelStamp) return@runCatching
                closeTranscriber()
                check(SpeechModelStore.hasAsr(context)) { "The installed Parakeet bundle is missing or incomplete." }
                transcriber = prepareSpeechTask(
                    create = { MediaPipeSpeech.createTranscriber(context, SpeechModelStore.asrFile(context)) },
                    probe = { audio ->
                        audio.prewarm()
                        audio.transcribe(FloatArray(MediaPipeSpeech.ASR_CHUNK_SAMPLES), false)
                        audio.finishStream()
                        audio.prewarm()
                    },
                )
                modelStamp = stamp
            }
        }
    }

    /** Opens the microphone and starts a new session after [prepare] succeeds. */
    internal fun start(): Result<Long> = synchronized(lock) {
        runCatching {
            check(!releaseRequested) { "The Parakeet model is being released." }
            if (mode == MODE_RUNNING) return@runCatching sessionId
            if (worker != null) throw SpeechTaskBusy("Previous dictation is still finishing.")
            check(transcriber != null && modelStamp == SpeechModelStore.asrStamp(context)) {
                "The Parakeet model changed before recording began. Tap the microphone to retry."
            }
            val chunks = ArrayBlockingQueue<FloatArray>(QUEUE_CHUNKS)
            val input = openRecorder()
            committed = ""
            committedSegments.clear()
            lastPreview = ""
            failure = null
            var recording = false
            try {
                input.startRecording()
                check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "AudioRecord did not enter the recording state."
                }
                recording = true
            } finally {
                if (!recording) input.release()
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
            id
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
        // The flag and the worker hand-over are decided under one lock: either the
        // worker still runs and closes the model in its finally block, or it is
        // already gone and this call closes it. Never both, never neither.
        val pending = synchronized(lock) {
            releaseRequested = true
            cancel()
            worker ?: run {
                closeTranscriber()
                return true
            }
        }
        // Waiting here tells the caller when the memory is really back instead
        // of handing the device over to another engine beside a live model.
        runCatching { pending.join(RELEASE_WAIT_MS) }
        return synchronized(lock) { transcriber == null }
    }

    private fun readLoop(input: AudioRecord, chunks: ArrayBlockingQueue<FloatArray>) {
        val buffer = ShortArray(MediaPipeSpeech.ASR_CHUNK_SAMPLES)
        try {
            while (mode == MODE_RUNNING) {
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
                        if (mode == MODE_RUNNING) failReader("The microphone stopped recording.")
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
            if (mode == MODE_RUNNING) {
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
        // T47: the three stages this engine actually spends time in. Timed here,
        // on the worker, because this is the only place that sees both the
        // per-chunk inference and the final flush.
        var transcribeMs = 0L
        var flushMs = 0L
        var prewarmMs = 0L
        var warmed = false
        try {
            if (audio == null) {
                report = "The dictation model is not loaded."
            } else {
                while (mode == MODE_RUNNING) {
                    val chunk = chunks.poll(POLL_MS, TimeUnit.MILLISECONDS)
                    if (chunk != null) {
                        val started = android.os.SystemClock.elapsedRealtime()
                        val partial = audio.transcribe(chunk, false)
                        transcribeMs += android.os.SystemClock.elapsedRealtime() - started
                        consume(id, partial)
                    }
                }
                // The reader stops as soon as the mode changes; give it a moment
                // to publish its last chunks, then drain what is left.
                reader?.join()
                val cancelled = mode == MODE_CANCEL
                if (cancelled) chunks.clear()
                while (true) {
                    val chunk = chunks.poll() ?: break
                    if (!cancelled) {
                        val started = android.os.SystemClock.elapsedRealtime()
                        val partial = audio.transcribe(chunk, false)
                        transcribeMs += android.os.SystemClock.elapsedRealtime() - started
                        consume(id, partial)
                    }
                }
                report = failure
                val flushStart = android.os.SystemClock.elapsedRealtime()
                val tail = audio.finishStream()
                flushMs = android.os.SystemClock.elapsedRealtime() - flushStart
                if (!cancelled) {
                    consume(id, tail)
                    deliverFinal(id)
                    // A cancelled session has no successor to keep warm, so the
                    // warm-up inference is skipped: it was pure cost on the
                    // release path (T47).
                    val warmStart = android.os.SystemClock.elapsedRealtime()
                    audio.prewarm()
                    prewarmMs = android.os.SystemClock.elapsedRealtime() - warmStart
                    warmed = true
                }
            }
        } catch (error: Throwable) {
            Log.w(TAG, "Dictation failed", error)
            report = speechFailure("Parakeet transcription failed", error)
            if (mode != MODE_CANCEL) deliverFinal(id)
        } finally {
            val cancelled = mode == MODE_CANCEL
            mode = MODE_IDLE
            // An inference exception can arrive while read() is still blocked.
            runCatching { recorder?.stop() }
            runCatching { reader?.join() }
            synchronized(lock) {
                queue = null
                reader = null
                if (releaseRequested || report != null) closeTranscriber()
                worker = null
            }
            val message = report ?: failure
            if (!cancelled && message != null) onError?.invoke(id, message)
            if (audio != null) {
                val stages = mutableListOf<Pair<String, Long>>()
                stages += "transcribe" to transcribeMs
                stages += "flush" to flushMs
                if (warmed) stages += "prewarm" to prewarmMs
                val line = com.littlebit.chat.engine.vision.MultimodalBudget
                    .describeStages("asr", stages)
                Log.d(TAG, line)
                onStages?.invoke(id, line)
            }
            onStopped?.invoke(id)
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
    private fun openRecorder(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(
            MediaPipeSpeech.ASR_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "AudioRecord rejected 16 kHz mono PCM input (code $minBuffer)." }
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
        if (built.state != AudioRecord.STATE_INITIALIZED) {
            built.release()
            error("AudioRecord could not initialize 16 kHz mono PCM input.")
        }
        return built
    }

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

        /** Bound on how long [release] waits for the worker to close the model. */
        const val RELEASE_WAIT_MS = 2_000L

        /** Process-wide session ids so a replaced engine cannot reuse one. */
        val NEXT_SESSION = AtomicLong(0L)

        /** 16-bit PCM full scale, converted to the float range Parakeet expects. */
        const val SHORT_SCALE = 32_768f
    }
}
