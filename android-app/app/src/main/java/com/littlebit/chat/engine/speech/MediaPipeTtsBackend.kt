package com.littlebit.chat.engine.speech

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Neural read-aloud through MediaPipe's [TextToSpeech] task and the Kokoro
 * bundle the owner imported via [SpeechModelStore].
 *
 * Synthesis runs on [Dispatchers.IO] because opening the bundle loads a
 * multi-hundred-megabyte model, and each clause is synthesised in full before
 * [PcmPlayer] plays it. Holding whole clauses in memory is what lets pause and
 * resume work mid-utterance, which the platform engine cannot do.
 *
 * The loaded engine is tied to the exact bundle it was opened from: importing a
 * new bundle closes the old engine before the next clause, instead of reading
 * aloud through a file that no longer exists. [speak] calls are serialised, and
 * [release] never closes the native task under an in-flight call.
 */
class MediaPipeTtsBackend(private val context: Context) : TtsBackend {

    override val id: String = "mediapipe-kokoro"

    override val label: String = "Kokoro (on-device model)"

    override val isNeural: Boolean = true

    override val supportsPause: Boolean = true

    override val player: PcmPlayer = PcmPlayer()

    private val prepareLock = Mutex()

    /** One synthesis and playback at a time: MediaPipe's task is not reentrant. */
    private val speakLock = Mutex()

    private val lifecycle = Any()

    @Volatile private var engine: TextToSpeech? = null

    /** Identity of the bundle [engine] was opened from. */
    @Volatile private var loadedStamp: String? = null

    /** A missing or unusable bundle will not become usable without a new import. */
    @Volatile private var refused = false

    @Volatile private var refusedStamp: String? = null

    @Volatile private var closing = false

    /** A release timed out while a clause was synthesising; that call closes. */
    @Volatile private var deferredClose = false

    /** True only once the native task and player are actually released. */
    @Volatile private var closed = true

    /** Threads inside [speak]; read and written under [lifecycle]. */
    private var inFlight = 0

    private var cachedVoices: List<TtsVoice> = emptyList()

    override suspend fun prepare(): Boolean = prepareLock.withLock {
        if (closing) return false
        val stamp = SpeechModelStore.ttsStamp(context)
        if (refused && refusedStamp != stamp) {
            // The owner imported a different bundle; try once more.
            refused = false
            refusedStamp = null
        }
        if (engine != null && loadedStamp == stamp) return true
        // The installed bundle changed or vanished: the engine opened from the
        // old file is stale and is closed here even when the replacement is
        // unusable, or its hundreds of megabytes stay resident for the process.
        if (engine != null) speakLock.withLock { closeEngine() }
        if (refused) return false
        val model = SpeechModelStore.ttsFile(context)
        if (!SpeechModelStore.usable(model)) {
            refuse(stamp)
            return false
        }
        val created = open(model) ?: run {
            refuse(stamp)
            return false
        }
        if (closing) {
            runCatching { created.close() }
            return false
        }
        engine = created
        loadedStamp = stamp
        closed = false
        return true
    }

    private suspend fun open(model: java.io.File): TextToSpeech? {
        val created = ioCatching { MediaPipeSpeech.createTextToSpeech(context, model) } ?: return null
        val voices = ioCatching {
            // Kokoro compiles its graph on the first synthesis; doing a
            // throwaway utterance here keeps the first real clause prompt.
            runCatching { created.synthesize(WARM_UP) }
            created.listVoices()
        }
        if (voices == null) {
            runCatching { created.close() }
            return null
        }
        cachedVoices = voices.map { voice ->
            TtsVoice(
                id = voice.voiceId,
                label = voice.displayName.ifBlank { voice.voiceId },
                locale = voice.locale,
                neural = true,
            )
        }
        return created
    }

    private fun refuse(stamp: String?) {
        refused = true
        refusedStamp = stamp
    }

    /** Runs [block] on IO, rethrowing coroutine cancellation untouched. */
    private suspend fun <T> ioCatching(block: () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Throwable) {
        Log.w(TAG, "Kokoro call failed: ${error.message}")
        null
    }

    /**
     * True only when the loaded engine belongs to the bundle installed *now*.
     *
     * A replaced or removed bundle makes the engine stale even though the
     * native task still answers, so [prepare] closes it and opens the new file
     * instead of reading through a model that no longer exists.
     */
    override fun isReady(): Boolean = !closing && engine != null &&
        loadedStamp == SpeechModelStore.ttsStamp(context)

    override fun voices(): List<TtsVoice> = cachedVoices

    /**
     * Maps a requested voice onto one the loaded bundle actually contains, so a
     * stale setting or a bundle without `af_heart` cannot make synthesis fail.
     */
    private fun resolveVoice(requested: String?): String? =
        resolveVoiceId(cachedVoices, requested, SpeechModelStore.TTS_DEFAULT_VOICE)

    override suspend fun speak(text: String, config: TtsConfig): Boolean {
        if (closing) return false
        synchronized(lifecycle) { inFlight += 1 }
        try {
            return speakLock.withLock {
                val tts = engine ?: return false
                if (closing) return false
                player.beginRequest()
                val audio = try {
                    withContext(Dispatchers.IO) {
                        tts.synthesizeAsync(
                            text,
                            SynthesisOptions(
                                voiceId = resolveVoice(config.voiceId)
                                    ?: SpeechModelStore.TTS_DEFAULT_VOICE,
                                locale = config.locale,
                            ),
                        )
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    Log.w(TAG, "Synthesis failed: ${error.message}")
                    null
                }
                // A null result means synthesis was cancelled or rejected; the
                // queue treats it as "not spoken" and the controller stops.
                val result = audio ?: return false
                withContext(Dispatchers.IO) {
                    player.play(
                        samples = result.samples,
                        sampleRateHz = result.sampleRateHz,
                        speed = config.speed,
                        pitch = config.pitch,
                    )
                }
            }
        } finally {
            val drained = synchronized(lifecycle) {
                inFlight -= 1
                inFlight == 0
            }
            // A release that timed out handed the close to this call. `closing`
            // is already true, so no new clause can enter while it closes.
            if (drained && deferredClose) closeNow()
        }
    }

    override fun pause() = player.pause()

    override fun resume() = player.resume()

    override fun stop() {
        // Cancelling the native task is what unblocks a suspend in speak().
        runCatching { engine?.cancel() }
        player.stop()
    }

    override fun release(): Boolean {
        closing = true
        stop()
        val deadline = System.currentTimeMillis() + RELEASE_WAIT_MS
        var busy = true
        while (busy && System.currentTimeMillis() < deadline) {
            busy = synchronized(lifecycle) { inFlight > 0 }
            if (busy) Thread.sleep(10)
        }
        if (busy) {
            // Closing under an active native call would crash the process. The
            // clause still inside the task closes the engine when it returns,
            // so the model is never abandoned for the life of the process.
            deferredClose = true
            Log.w(TAG, "Kokoro still busy; closing when the clause returns")
            return false
        }
        closeNow()
        return closed
    }

    /**
     * Waits (bounded) for a deferred close to finish.
     *
     * The engine hand-off calls this before letting another model allocate: a
     * release that was reported as complete while the native task was still
     * alive let a GGUF load race Kokoro for the same memory.
     */
    fun awaitClosed(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!closed && System.currentTimeMillis() < deadline) Thread.sleep(10)
        return closed
    }

    /** True while a release is still waiting for an in-flight clause. */
    fun isClosing(): Boolean = closing && !closed

    /** Closes the native task and releases the player; only with nothing in flight. */
    private fun closeNow() {
        if (closed) return
        deferredClose = false
        closeEngine()
        runCatching { player.release() }
        closed = true
        // Fully released: a later speak/prepare may open the bundle again.
        closing = false
    }

    private fun closeEngine() {
        val previous = engine
        engine = null
        loadedStamp = null
        cachedVoices = emptyList()
        runCatching { previous?.close() }
    }

    private companion object {
        const val TAG = "MediaPipeTts"

        /** Short warm-up phrase; discarded, never played. */
        const val WARM_UP = "Hi."

        const val RELEASE_WAIT_MS = 3_000L
    }
}
