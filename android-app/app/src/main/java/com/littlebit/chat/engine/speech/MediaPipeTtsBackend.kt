package com.littlebit.chat.engine.speech

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.littlebit.chat.engine.vision.MultimodalBudget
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

    /** Serializes initialization, synthesis and playback for this native task. */
    private val speakLock = Mutex()

    private val lifecycle = Any()

    @Volatile private var engine: TextToSpeech? = null

    /** Identity of the bundle [engine] was opened from. */
    @Volatile private var loadedStamp: String? = null

    @Volatile private var closing = false

    @Volatile
    internal var diagnostic: String? = null
        private set

    /** True only once the native task and player are actually released. */
    @Volatile private var closed = true

    /** Operations using the task; read and written under [lifecycle]. */
    private var inFlight = 0

    private var cachedVoices: List<TtsVoice> = emptyList()

    override suspend fun prepare(): Boolean {
        if (!beginOperation()) return false
        try {
            return speakLock.withLock {
                withContext(Dispatchers.IO) {
                    if (closing) return@withContext false
                    val stamp = SpeechModelStore.ttsStamp(context)
                    if (engine != null && loadedStamp == stamp) return@withContext true
                    synchronized(lifecycle) { closeEngine() }
                    diagnostic = null
                    var voices: List<TtsVoice> = emptyList()
                    try {
                        val model = SpeechModelStore.ttsFile(context)
                        check(SpeechModelStore.usable(model)) { "The installed Kokoro bundle is missing or incomplete." }
                        val created = prepareSpeechTask(
                            create = { MediaPipeSpeech.createTextToSpeech(context, model) },
                            probe = { task ->
                                voices = task.listVoices().map { voice ->
                                    TtsVoice(
                                        id = voice.voiceId,
                                        label = voice.displayName.ifBlank { voice.voiceId },
                                        locale = voice.locale,
                                        neural = true,
                                    )
                                }
                                val voice = resolveVoiceId(voices, null, SpeechModelStore.TTS_DEFAULT_VOICE)
                                check(task.synthesize(WARM_UP, SynthesisOptions(voiceId = voice)).samples.isNotEmpty()) {
                                    "Kokoro warm-up produced no audio."
                                }
                            },
                        )
                        synchronized(lifecycle) {
                            engine = created
                            loadedStamp = stamp
                            cachedVoices = voices
                            !closing
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Throwable) {
                        reportFailure("Kokoro initialization failed", error)
                        false
                    }
                }
            }
        } finally {
            endOperation()
        }
    }

    private fun reportFailure(stage: String, error: Throwable) {
        Log.w(TAG, stage, error)
        diagnostic = speechFailure(stage, error)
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
        if (!beginOperation()) return false
        try {
            return speakLock.withLock {
                val tts = engine ?: return false
                if (closing) return false
                diagnostic = null
                player.beginRequest()
                val startedAt = SystemClock.elapsedRealtime()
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
                    reportFailure("Kokoro synthesis failed", error)
                    null
                }
                // A null result means synthesis was cancelled or rejected; the
                // queue treats it as "not spoken" and the controller stops.
                val result = audio ?: return false
                val synthMs = SystemClock.elapsedRealtime() - startedAt
                try {
                    withContext(Dispatchers.IO) {
                        check(result.samples.isNotEmpty()) { "Kokoro produced no audio." }
                        player.play(
                            samples = result.samples,
                            sampleRateHz = result.sampleRateHz,
                            speed = config.speed,
                            pitch = config.pitch,
                        )
                    }.also { if (!it) diagnostic = "Kokoro audio playback could not complete." }
                        .also {
                            Log.d(
                                TAG,
                                MultimodalBudget.describeStages(
                                    "tts",
                                    listOf(
                                        "synth" to synthMs,
                                        "play" to SystemClock.elapsedRealtime() - startedAt - synthMs,
                                    ),
                                ),
                            )
                        }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    reportFailure("Kokoro audio playback failed", error)
                    false
                }
            }
        } finally {
            endOperation()
        }
    }

    private fun beginOperation(): Boolean = synchronized(lifecycle) {
        if (closing) return@synchronized false
        inFlight += 1
        closed = false
        true
    }

    private fun endOperation() = synchronized(lifecycle) {
        inFlight -= 1
        if (closing && inFlight == 0) closeNow()
    }

    override fun pause() = player.pause()

    override fun resume() = player.resume()

    override fun stop() = synchronized(lifecycle) {
        runCatching { engine?.cancel() }
        player.stop()
    }

    override fun release(): Boolean = synchronized(lifecycle) {
        closing = true
        stop()
        if (inFlight == 0) closeNow()
        closed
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
    fun isClosing(): Boolean = closing

    /** Closes the native task and releases the player; only with nothing in flight. */
    private fun closeNow() {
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

    }
}
