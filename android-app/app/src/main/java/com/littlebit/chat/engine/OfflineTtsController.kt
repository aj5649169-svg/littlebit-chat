package com.littlebit.chat.engine

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.littlebit.chat.engine.speech.AudioFocusGate
import com.littlebit.chat.engine.speech.SpeechQueue
import com.littlebit.chat.engine.speech.SpeechText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * This is the *platform* voice path, not the neural path: the recovered
 * `engine/speech` layer owns the clause queue ([SpeechQueue]), the sentence
 * splitter ([SpeechText]) and audio focus ([AudioFocusGate]), while synthesis
 * and playback stay with the device's installed engine (no model download, no
 * network). The queue is spoken one clause at a time instead of being handed to
 * `TextToSpeech` in one batch so a lost audio focus can hold the current clause
 * and resume it, which the platform engine alone cannot do.
 */
class OfflineTtsController(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val engine = AtomicReference<TextToSpeech?>(null)

    /** Clauses of the reply being read; the single source of playback state. */
    private var queue: SpeechQueue? = null

    /** Bumped per speak/stop so callbacks from a replaced reply are ignored. */
    private var session = 0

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
     * True while the last failure was a missing or unmatched voice (FEAT-02).
     * The chat screen turns this into a one-tap
     * [TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA] intent instead of a dead end.
     */
    private val _needsInstall = MutableStateFlow(false)
    val needsInstall: StateFlow<Boolean> = _needsInstall.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun speak(messageId: String, rawText: String) = onMain { speakOnMain(messageId, rawText) }

    fun stop() = onMain { stopOnMain() }

    fun shutdown() = onMain {
        stopOnMain()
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
        val tts = engine.get() ?: createEngine()
        if (initFailed || tts == null) {
            _needsInstall.value = true
            _message.value = NO_VOICE
            return
        }
        session += 1
        queue = SpeechQueue(chunks)
        _paused.value = false
        _message.value = null
        _needsInstall.value = false
        _speakingId.value = messageId
        if (!ready) {
            pending = messageId
            return
        }
        start(tts, messageId)
    }

    private fun stopOnMain() {
        session += 1
        queue?.stop()
        queue = null
        pending = null
        _speakingId.value = null
        _paused.value = false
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
            _needsInstall.value = true
            _message.value = NO_OFFLINE_VOICE
            return@onMain
        }
        _needsInstall.value = false
        runCatching { tts.setOnUtteranceProgressListener(listener) }
        val waiting = pending
        pending = null
        if (waiting != null) start(tts, waiting)
    }

    private fun start(tts: TextToSpeech, messageId: String) {
        _speakingId.value = messageId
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
        val result = tts.speak(
            chunk,
            TextToSpeech.QUEUE_FLUSH,
            Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) },
            "s$current:clause:$index",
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

        override fun onDone(utteranceId: String?) = onMain {
            if (utteranceId?.startsWith("s$session:") != true || _paused.value) return@onMain
            val tts = engine.get() ?: return@onMain
            val active = queue ?: return@onMain
            if (active.advance()) speakCurrent(tts, session) else finish()
        }

        override fun onError(utteranceId: String?) = onMain { fail(NO_VOICE) }

        override fun onError(utteranceId: String?, errorCode: Int) = onMain { fail(NO_VOICE) }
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
        // TextToSpeech cannot pause mid-utterance; the queue holds the clause
        // and [resumeOnMain] speaks it again from its start.
        runCatching { engine.get()?.stop() }
    }

    private fun resumeOnMain() {
        val active = queue ?: return
        if (!active.resume()) return
        _paused.value = false
        val tts = engine.get()
        if (tts == null) {
            fail(NO_VOICE)
            return
        }
        speakCurrent(tts, session)
    }

    private fun finish() {
        session += 1
        queue = null
        pending = null
        _speakingId.value = null
        _paused.value = false
        focus.abandon()
    }

    private fun fail(text: String) {
        session += 1
        queue = null
        pending = null
        _speakingId.value = null
        _paused.value = false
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
    }
}
