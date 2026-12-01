package com.littlebit.chat.engine.speech

import android.content.Context
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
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
 */
class MediaPipeTtsBackend(private val context: Context) : TtsBackend {

    override val id: String = "mediapipe-kokoro"

    override val label: String = "Kokoro (on-device model)"

    override val isNeural: Boolean = true

    override val supportsPause: Boolean = true

    override val player: PcmPlayer = PcmPlayer()

    private val prepareLock = Mutex()

    @Volatile private var engine: TextToSpeech? = null

    /** A missing or unusable bundle will not become usable without a new import. */
    @Volatile private var refused = false

    private var cachedVoices: List<TtsVoice> = emptyList()

    override suspend fun prepare(): Boolean {
        prepareLock.withLock {
            if (engine != null) return true
            if (refused) return false
            val model = SpeechModelStore.ttsFile(context)
            if (!SpeechModelStore.usable(model)) {
                refused = true
                return false
            }
            val created = runCatching {
                withContext(Dispatchers.IO) { MediaPipeSpeech.createTextToSpeech(context, model) }
            }.getOrNull() ?: run {
                refused = true
                return false
            }
            val voices = runCatching {
                withContext(Dispatchers.IO) {
                    // Kokoro compiles its graph on the first synthesis; doing a
                    // throwaway utterance here keeps the first real clause prompt.
                    runCatching { created.synthesize(WARM_UP) }
                    created.listVoices()
                }
            }.getOrNull()
            if (voices == null) {
                runCatching { created.close() }
                refused = true
                return false
            }
            cachedVoices = voices.map { voice ->
                TtsVoice(
                    id = voice.voiceId,
                    label = voice.displayName.ifBlank { voice.voiceId },
                    locale = voice.locale.orEmpty(),
                    neural = true,
                )
            }
            engine = created
            return true
        }
    }

    override fun isReady(): Boolean = engine != null

    override fun voices(): List<TtsVoice> = cachedVoices

    override suspend fun speak(text: String, config: TtsConfig): Boolean = withContext(Dispatchers.IO) {
        val tts = engine ?: return@withContext false
        player.beginRequest()
        val audio = runCatching {
            tts.synthesizeAsync(
                text,
                SynthesisOptions(
                    voiceId = config.voiceId ?: SpeechModelStore.TTS_DEFAULT_VOICE,
                    locale = config.locale,
                ),
            )
        }.getOrNull()
        // A null result means synthesis was cancelled or rejected; the queue
        // treats it as "not spoken" and the controller stops the reply.
        val result = audio ?: return@withContext false
        player.play(
            samples = result.samples,
            sampleRateHz = result.sampleRateHz,
            speed = config.speed,
            pitch = config.pitch,
        )
    }

    override fun pause() = player.pause()

    override fun resume() = player.resume()

    override fun stop() {
        // Cancelling the native task is what unblocks a suspend in speak().
        runCatching { engine?.cancel() }
        player.stop()
    }

    override fun release() {
        stop()
        val tts = engine
        engine = null
        runCatching { tts?.close() }
        player.release()
    }

    private companion object {
        /** Short warm-up phrase; discarded, never played. */
        const val WARM_UP = "Hi."
    }
}
