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
        if (refused) return false
        val model = SpeechModelStore.ttsFile(context)
        if (!SpeechModelStore.usable(model)) {
            refuse(stamp)
            return false
        }
        // Wait for any in-flight clause, then drop the engine that belongs to a
        // previous bundle before opening the new one.
        speakLock.withLock { closeEngine() }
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
                locale = voice.locale.orEmpty(),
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

    override fun isReady(): Boolean = engine != null

    override fun voices(): List<TtsVoice> = cachedVoices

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
                                voiceId = config.voiceId ?: SpeechModelStore.TTS_DEFAULT_VOICE,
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
            synchronized(lifecycle) { inFlight -= 1 }
        }
    }

    override fun pause() = player.pause()

    override fun resume() = player.resume()

    override fun stop() {
        // Cancelling the native task is what unblocks a suspend in speak().
        runCatching { engine?.cancel() }
        player.stop()
    }

    override fun release() {
        closing = true
        stop()
        val deadline = System.currentTimeMillis() + RELEASE_WAIT_MS
        var busy = true
        while (busy && System.currentTimeMillis() < deadline) {
            busy = synchronized(lifecycle) { inFlight > 0 }
            if (busy) Thread.sleep(10)
        }
        if (busy) {
            // Closing under an active native call would crash the process; the
            // process owns this engine from here on.
            Log.w(TAG, "Kokoro still busy; not closing it")
            return
        }
        closeEngine()
        player.release()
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
