package com.littlebit.chat.engine

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.engine.speech.AudioFocusGate
import com.littlebit.chat.engine.speech.MediaPipeTtsBackend
import com.littlebit.chat.engine.speech.SpeechModelStore
import com.littlebit.chat.engine.speech.SpeechQueue
import com.littlebit.chat.engine.speech.SpeechText
import com.littlebit.chat.engine.speech.TtsConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Offline read-aloud through the platform [TextToSpeech] engine. The engine is
 * created lazily on the first Speak tap and every call is marshalled to the
 * main thread, because [UtteranceProgressListener] callbacks arrive on a binder
 * thread while the audio-focus callbacks arrive on the main looper. A device
 * without a TTS engine or a matching voice gets a readable message, never a
 * crash. [shutdown] is called from `ChatViewModel.onCleared()`.
 *
 * This controller owns the clause queue ([SpeechQueue]), the sentence splitter
 * ([SpeechText]) and audio focus ([AudioFocusGate]); synthesis and playback are
 * delegated to one of two backends. When the owner has imported the Kokoro
 * bundle, [MediaPipeTtsBackend] synthesises on-device with no network at all;
 * otherwise the device's installed [TextToSpeech] engine is used, and a broken
 * bundle falls back to it rather than failing the feature. The queue is spoken
 * one clause at a time so a lost audio focus can hold the current clause and
 * resume it; the neural backend resumes mid-clause, the platform one restarts
 * the clause.
 */
class OfflineTtsController(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val engine = AtomicReference<TextToSpeech?>(null)

    /** Drives the neural backend, which suspends across synthesis and playback. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Created on the first neural read-aloud, kept for the controller's life. */
    private var neuralBackend: MediaPipeTtsBackend? = null

    private var neuralJob: Job? = null

    /** True while the current reply is being read by the neural backend. */
    @Volatile
    private var neuralActive = false

    /** Clauses of the reply being read; the single source of playback state. */
    private var queue: SpeechQueue? = null

    /** Bumped per speak/stop so callbacks from a replaced reply are ignored. */
    private var session = 0

    /** The utterance the platform engine is currently speaking, if any. */
    private var activeUtteranceId = ""

    /** Bumped per submission so a paused clause gets a fresh utterance id. */
    private var submission = 0L

    /** Message waiting for the engine to finish initialising. */
    private var pending: String? = null

    private val focus = AudioFocusGate(appContext)

    @Volatile private var ready = false
    @Volatile private var initFailed = false

    private val _speakingId = MutableStateFlow<String?>(null)
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    /**
     * True while the queue holds its clause because audio focus went to another
     * app (a call, an alarm, headphones unplugged). Read-aloud resumes on its
     * own when focus comes back; [stop] ends it instead.
     */
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * True between a read-aloud request and the first audible clause: the
     * device engine may still be initialising, or the neural bundle loading.
     * It is cleared when synthesis actually starts and on every stop/failure,
     * so the playback bar never claims audio that is not playing yet.
     */
    private val _preparing = MutableStateFlow(false)
    val preparing: StateFlow<Boolean> = _preparing.asStateFlow()

    /**
     * True while the last failure was a missing or unmatched voice (FEAT-02).
     * The chat screen turns this into a one-tap
     * [TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA] intent instead of a dead end.
     */
    private val _needsInstall = MutableStateFlow(false)
    val needsInstall: StateFlow<Boolean> = _needsInstall.asStateFlow()

    /**
     * A54: real word position inside the clause being spoken, published by the
     * platform engine's `onRangeStart`. It is a clause fraction, never a claim
     * about the whole reply, and stays at 0 when the engine reports no ranges.
     */
    private val _clauseProgress = MutableStateFlow(0f)
    val clauseProgress: StateFlow<Float> = _clauseProgress.asStateFlow()

    /** Characters of the clause handed to the platform engine; 0 when unspoken. */
    @Volatile
    private var clauseLength = 0

    fun dismissMessage() {
        _message.value = null
    }

    fun speak(messageId: String, rawText: String) = onMain { speakOnMain(messageId, rawText) }

    fun stop() = onMain { stopOnMain() }

    /**
     * CHAT-05: hands the Kokoro bundle's native memory back without tearing
     * down the controller, so a GGUF load or an image generation is not
     * competing with a resident speech model. The next [speak] re-opens it.
     *
     * An in-flight synthesis closes the task when it returns. The close and
     * bounded wait run on IO. The caller *awaits* it:
     * the next heavyweight engine must not allocate beside a speech model that
     * is still closing its native task.
     */
    suspend fun releaseModel(): Boolean {
        val backend = withContext(Dispatchers.Main.immediate) {
            stopOnMain()
            // Keep the instance while it closes: dropping it here let the next
            // speak open a second native task beside the one still draining.
            neuralBackend
        } ?: return true
        val closed = withContext(Dispatchers.IO) {
            backend.release() || backend.awaitClosed(RELEASE_GRACE_MS)
        }
        if (closed) {
            withContext(Dispatchers.Main.immediate) {
                if (neuralBackend === backend) neuralBackend = null
            }
        } else {
            _message.value = RELEASE_PENDING
        }
        return closed
    }

    fun shutdown() = onMain {
        stopOnMain()
        val backend = neuralBackend
        neuralBackend = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { backend?.release() }
            } finally {
                scope.cancel()
            }
        }
        ready = false
        initFailed = false
        val tts = engine.getAndSet(null)
        runCatching { tts?.shutdown() }
    }

    private fun speakOnMain(messageId: String, rawText: String) {
        // SpeechText splits at sentences and commas (and caps one utterance at
        // MAX_CLAUSE characters), which keeps the queue responsive on long
        // replies; the sanitizer has already removed Markdown and reasoning.
        val chunks = SpeechText.clauses(TtsTextSanitizer.sanitize(rawText))
        if (chunks.isEmpty()) {
            _message.value = NOTHING_TO_READ
            return
        }
        if (SpeechModelStore.hasTts(appContext)) {
            startNeural(chunks, messageId)
            return
        }
        val tts = engine.get() ?: createEngine()
        if (initFailed || tts == null) {
            _needsInstall.value = true
            _message.value = NO_VOICE
            return
        }
        armSession(chunks, messageId)
        if (!ready) {
            pending = messageId
            return
        }
        start(tts, messageId)
    }

    private fun armSession(chunks: List<String>, messageId: String) {
        // A new utterance owns the bar from zero. Neural playback never publishes
        // platform range updates, so leaving the previous fraction would keep
        // showing the last reply's progress against unrelated audio.
        _clauseProgress.value = 0f
        session += 1
        queue = SpeechQueue(chunks)
        _paused.value = false
        _message.value = null
        _needsInstall.value = false
        _preparing.value = true
        _speakingId.value = messageId
    }

    /**
     * Reads the armed queue with the imported Kokoro bundle, falling back to the
     * device voice when the model cannot be opened (truncated import, or a
     * bundle this device rejects) so the reply is never left in silence.
     */
    private fun startNeural(chunks: List<String>, messageId: String) {
        armSession(chunks, messageId)
        neuralActive = true
        val current = session
        // Replace the previous reply in one step: without the stop the old
        // clause keeps playing under the new one, and without the cancel its
        // native synthesis keeps the task busy.
        if (neuralJob != null) neuralBackend?.stop()
        neuralJob?.cancel()
        // T45: Kokoro maps a multi-hundred-megabyte bundle beside the chat
        // model. Refuse the neural path under memory pressure and use the
        // device voice instead of risking a kill mid-reply.
        val bundle = SpeechModelStore.ttsFile(appContext)
        val memory = MemoryPressure.admit(appContext, RamBudgetEstimator.Role.TTS, bundle.length())
        if (!memory.allowed) {
            neuralActive = false
            _preparing.value = false
            _message.value = "Read-aloud needs more memory: ${memory.reason}"
            startPlatform(current)
            return
        }
        neuralJob = scope.launch {
            val backend = neuralBackend
                ?: MediaPipeTtsBackend(appContext).also { neuralBackend = it }
            val loaded = backend.isReady() || withContext(Dispatchers.IO) {
                // A previous engine hand-off may still be closing this task;
                // opening or falling back while it drains would run two
                // engines at once, so wait for the close first.
                (!backend.isClosing() || backend.awaitClosed(RELEASE_GRACE_MS)) && backend.prepare()
            }
            if (current != session) return@launch
            if (!loaded) {
                neuralActive = false
                if (backend.isClosing()) {
                    fail(RELEASE_PENDING)
                } else {
                    val diagnostic = backend.diagnostic
                    startPlatform(current)
                    if (_message.value == null && diagnostic != null) {
                        _message.value = "$diagnostic Trying the device's offline voice."
                    }
                }
                return@launch
            }
            // The bundle is open; the first clause is about to be synthesised.
            _preparing.value = false
            runCatching { focus.request(::onFocusEvent) }
            readAloud(backend, current)
        }
    }

    /** Continues an already armed queue on the device's own engine. */
    private fun startPlatform(current: Int) {
        if (current != session) return
        val waiting = _speakingId.value ?: return
        val tts = engine.get() ?: createEngine()
        if (initFailed || tts == null) {
            _needsInstall.value = true
            fail(NO_VOICE)
            return
        }
        if (!ready) {
            pending = waiting
            _preparing.value = true
            return
        }
        start(tts, waiting)
    }

    private suspend fun readAloud(backend: MediaPipeTtsBackend, current: Int) {
        while (true) {
            if (current != session) return
            val active = queue ?: return
            // Hold here rather than synthesising a clause that cannot play yet.
            while (active.phase == SpeechQueue.Phase.PAUSED && current == session) {
                delay(PAUSE_POLL_MS)
            }
            if (current != session) return
            val clause = active.current()
            if (clause == null) {
                // play() returns once the samples are queued; wait for the
                // final syllable to reach the output instead of clipping it.
                withContext(Dispatchers.IO) { backend.player.drainTail() }
                if (current != session) return
                finish()
                return
            }
            val spoken = backend.speak(
                clause,
                TtsConfig(voiceId = SpeechModelStore.TTS_DEFAULT_VOICE),
            )
            if (current != session) return
            if (!spoken) {
                fail(backend.diagnostic ?: READ_FAILED)
                return
            }
            // A pause can land just as a clause ends, and a paused queue refuses
            // to advance; wait for the resume instead of cutting the reply short.
            while (active.phase == SpeechQueue.Phase.PAUSED && current == session) {
                delay(PAUSE_POLL_MS)
            }
            if (current != session) return
            if (!active.advance()) {
                withContext(Dispatchers.IO) { backend.player.drainTail() }
                if (current != session) return
                finish()
                return
            }
        }
    }

    private fun stopOnMain() {
        session += 1
        neuralActive = false
        neuralJob?.cancel()
        neuralJob = null
        queue?.stop()
        queue = null
        pending = null
        _speakingId.value = null
        _preparing.value = false
        _paused.value = false
        neuralBackend?.stop()
        runCatching { engine.get()?.stop() }
        focus.abandon()
    }

    private fun createEngine(): TextToSpeech? {
        initFailed = false
        val created = TextToSpeech(appContext) { status -> onInit(status) }
        engine.set(created)
        return created
    }

    private fun onInit(status: Int) = onMain {
        val tts = engine.get()
        if (status != TextToSpeech.SUCCESS || tts == null) {
            initFailed = true
            queue = null
            pending = null
            _speakingId.value = null
            _preparing.value = false
            _needsInstall.value = true
            _message.value = NO_VOICE
            return@onMain
        }
        val language = tts.setLanguage(Locale.getDefault())
        ready = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
        if (!ready) {
            queue = null
            pending = null
            _speakingId.value = null
            _preparing.value = false
            _needsInstall.value = true
            _message.value = NO_OFFLINE_VOICE
            return@onMain
        }
        _needsInstall.value = false
        if (!selectOfflineVoice(tts)) {
            queue = null
            pending = null
            _speakingId.value = null
            // A rejected voice is terminal: the bar must not stay preparing.
            _preparing.value = false
            return@onMain
        }
        runCatching { tts.setOnUtteranceProgressListener(listener) }
        val waiting = pending
        pending = null
        if (waiting != null) start(tts, waiting)
    }

    /**
     * Prefers a voice the device can speak without a network (TTS-08). The
     * platform engine otherwise picks the owner's configured voice, which may be
     * a network one that fails silently in the Offline edition.
     */
    private fun selectOfflineVoice(tts: TextToSpeech): Boolean {
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        // Older engines do not enumerate voices; the language check in [onInit]
        // is then the only signal available and synthesis stays as configured.
        if (voices.isEmpty()) return true
        val language = Locale.getDefault().language
        val offline = voices.filter { voice ->
            voice.locale.language == language &&
                !voice.isNetworkConnectionRequired &&
                voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
        }
        val chosen = offline.maxByOrNull { voice -> voice.quality }
        if (chosen == null) {
            // Fail closed: without this the engine speaks through whatever
            // (possibly network) voice the owner has configured, which the
            // Offline edition must never do.
            _needsInstall.value = true
            _message.value = NO_OFFLINE_VOICE
            ready = false
            return false
        }
        val applied = runCatching { tts.voice = chosen }.isSuccess
        val active = runCatching { tts.voice }.getOrNull()
        if (!applied || active?.isNetworkConnectionRequired == true) {
            _needsInstall.value = true
            _message.value = NO_OFFLINE_VOICE
            ready = false
            return false
        }
        return true
    }

    private fun start(tts: TextToSpeech, messageId: String) {
        _speakingId.value = messageId
        _preparing.value = false
        _paused.value = false
        // Audio focus is best effort: a denied request must not mute the reply.
        runCatching { focus.request(::onFocusEvent) }
        speakCurrent(tts, session)
    }

    private fun speakCurrent(tts: TextToSpeech, current: Int) {
        if (current != session) return
        val chunk = queue?.current()
        if (chunk == null) {
            finish()
            return
        }
        val index = queue?.position ?: 0
        // A54: a new clause restarts the fraction; the length is the denominator
        // that onRangeStart reports against.
        clauseLength = chunk.length
        _clauseProgress.value = 0f
        submission += 1
        val utterance = "s$current:clause:$index:$submission"
        activeUtteranceId = utterance
        val result = tts.speak(
            chunk,
            TextToSpeech.QUEUE_FLUSH,
            Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) },
            utterance,
        )
        if (result != TextToSpeech.SUCCESS) {
            _needsInstall.value = true
            fail(NO_VOICE)
        }
    }

    /**
     * Utterance ids carry the session they were queued for, so a `done` from a
     * reply the user already stopped cannot advance the reply that replaced it.
     */
    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) = onMain {
            // The bundle can call this from a binder thread; Main ordering keeps the
            // id check and the length read atomic with a replacement.
            if (utteranceId == null || utteranceId != activeUtteranceId) return@onMain
            val length = clauseLength
            if (length > 0) _clauseProgress.value = (end.toFloat() / length).coerceIn(0f, 1f)
        }

        override fun onDone(utteranceId: String?) = onMain {
            // Ownership first: a delayed completion for a replaced reply must not
            // clear the active reply's fraction.
            if (utteranceId?.startsWith("s$session:") != true || _paused.value) return@onMain
            _clauseProgress.value = 0f
            val tts = engine.get() ?: return@onMain
            val active = queue ?: return@onMain
            if (active.advance()) speakCurrent(tts, session) else finish()
        }

        override fun onError(utteranceId: String?) = onMain { failIfCurrent(utteranceId) }

        override fun onError(utteranceId: String?, errorCode: Int) = onMain { failIfCurrent(utteranceId) }
    }

    /**
     * An error from a stopped or replaced reply must not take down the reply
     * that replaced it: the platform service reports failures late, and the
     * listener is shared across sessions.
     */
    private fun failIfCurrent(utteranceId: String?) {
        if (utteranceId?.startsWith("s$session:") != true) return
        fail(NO_VOICE)
    }

    private fun onFocusEvent(event: AudioFocusGate.Event) = onMain {
        when (event) {
            AudioFocusGate.Event.PAUSE -> pauseOnMain()
            AudioFocusGate.Event.RESUME -> resumeOnMain()
            AudioFocusGate.Event.STOP -> stopOnMain()
            // DUCK: the platform engine has no volume ramp, and restarting the
            // clause to lower it would repeat words; a short notification wins.
            AudioFocusGate.Event.DUCK -> Unit
        }
    }

    private fun pauseOnMain() {
        val active = queue ?: return
        if (!active.pause()) return
        _paused.value = true
        // The neural player holds its place inside the clause, so it stops and
        // resumes the audio itself. TextToSpeech cannot: the queue holds the
        // clause and [resumeOnMain] speaks it again from its start instead.
        if (neuralActive) {
            neuralBackend?.pause()
            return
        }
        runCatching { engine.get()?.stop() }
    }

    private fun resumeOnMain() {
        val active = queue ?: return
        if (!active.resume()) return
        _paused.value = false
        if (neuralActive) {
            neuralBackend?.resume()
            return
        }
        val tts = engine.get()
        if (tts == null) {
            fail(NO_VOICE)
            return
        }
        speakCurrent(tts, session)
    }

    private fun finish() {
        session += 1
        neuralActive = false
        neuralJob = null
        queue = null
        pending = null
        _speakingId.value = null
        _paused.value = false
        focus.abandon()
    }

    private fun fail(text: String) {
        session += 1
        neuralActive = false
        neuralJob?.cancel()
        neuralJob = null
        neuralBackend?.stop()
        queue = null
        pending = null
        _speakingId.value = null
        _paused.value = false
        // Every terminal failure clears preparation, so no request can leave the
        // playback bar preparing after a neural backend or the platform refused.
        _preparing.value = false
        activeUtteranceId = ""
        _message.value = text
        runCatching { engine.get()?.stop() }
        focus.abandon()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }

    private companion object {
        const val NOTHING_TO_READ = "There is nothing to read aloud in this reply."
        const val NO_VOICE =
            "No offline text-to-speech voice is available. Install or enable one in Android Settings → Text-to-speech."
        const val NO_OFFLINE_VOICE =
            "No offline voice matches this language. Install one in Android Settings → Text-to-speech."
        const val READ_FAILED = "The on-device voice could not read this reply aloud."
        const val RELEASE_PENDING =
            "The on-device voice is still finishing its last sentence. Try again in a moment."

        /** Extra wait for a deferred close before a new engine may start. */
        const val RELEASE_GRACE_MS = 1_500L
        val PAUSE_POLL_MS = 50.milliseconds
    }
}
