package com.littlebit.chat.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.engine.speech.MediaPipeAsrEngine
import com.littlebit.chat.engine.speech.SpeechModelStore
import com.littlebit.chat.engine.speech.SpeechTaskBusy
import com.littlebit.chat.engine.speech.speechFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * On-device dictation, either through the imported Parakeet bundle
 * ([MediaPipeAsrEngine]) or through the platform [SpeechRecognizer].
 *
 * The neural path is chosen whenever the owner has imported the model, so
 * dictation never touches the network. In the Offline edition a missing bundle
 * is reported as unavailable: the platform recogniser is a separate app whose
 * own permissions could still reach the network, so it is never used there.
 * The Standard edition keeps it as a fallback; [start] prefers
 * `createOnDeviceSpeechRecognizer` (API 31+), so a device whose only recogniser
 * is a cloud one still fails fast with a readable notice instead of silently
 * uploading audio; `EXTRA_PREFER_OFFLINE` is set on every fallback path.
 *
 * All calls are marshalled to the main thread because [SpeechRecognizer] binds
 * its service there. [stop] asks for the final transcript, [cancel] abandons
 * the utterance — the two are different on purpose: destroying the recogniser
 * straight after `stopListening()` threw away the transcript the user had just
 * finished speaking.
 */
class OfflineAsrController(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    /** Receives the final transcript on the main thread. */
    var onTranscript: ((String) -> Unit)? = null

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    /** Best partial hypothesis so far, for the live composer preview. */
    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()

    /** One readable line when dictation cannot run; null once it succeeds. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * Measured input level, 0..1, from the platform recogniser's `onRmsChanged`.
     *
     * Null when the armed engine reports no amplitude — the neural bundle does
     * not — so the UI shows its idle rule instead of inventing a waveform.
     */
    private val _rms = MutableStateFlow<Float?>(null)
    val rms: StateFlow<Float?> = _rms.asStateFlow()

    private var recognizer: SpeechRecognizer? = null

    /** Created on the first neural dictation and kept for the controller's life. */
    private var neural: MediaPipeAsrEngine? = null

    /** True while the neural engine, not the platform recogniser, is armed. */
    private var neuralActive = false

    /** Id of the armed neural session; stale callbacks are ignored. */
    private var neuralSession = 0L

    /** True while the owner has asked for a neural dictation, including load. */
    private var neuralWanted = false

    /** Guards against stacking model loads when the mic is tapped repeatedly. */
    private var preparing = false

    /** Drives the model load off the main thread; cancelled by [shutdown]. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** A start that is waiting for a previous flush to release the model. */
    private var awaitingStart = false

    fun dismissMessage() {
        _message.value = null
    }

    fun start() = onMain { startOnMain() }

    /** Ends the utterance and keeps whatever the recogniser already heard. */
    fun stop() = onMain { stopOnMain() }

    /** Abandons the utterance without delivering anything. */
    fun cancel() = onMain { cancelOnMain() }

    fun shutdown() = onMain { release() }

    /**
     * CHAT-05: frees the Parakeet transcriber and keeps the controller alive.
     *
     * Dictation is cancelled first; [MediaPipeAsrEngine.release] then joins the
     * worker so the transcriber is closed, never freed mid-inference, and this
     * call returns only once the native model is really gone. The next start
     * prepares the model again.
     */
    suspend fun releaseModel(): Boolean {
        val engine = withContext(Dispatchers.Main.immediate) {
            val released = neural ?: return@withContext null
            neural = null
            neuralActive = false
            neuralWanted = false
            neuralSession += 1
            preparing = false
            finish()
            _partial.value = ""
            released
        } ?: return true
        // The transcriber closes only after its worker has left inference. A
        // false result means it is still draining, which the caller must not
        // report as released.
        return withContext(Dispatchers.IO) { engine.release() }
    }

    private fun startOnMain() {
        if (_listening.value) return
        awaitingStart = false
        val permitted = appContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!permitted) {
            _message.value = "Microphone permission is required for dictation."
            return
        }
        _message.value = null
        _partial.value = ""
        _rms.value = null
        if (SpeechModelStore.hasAsr(appContext)) {
            startNeuralOnMain()
            return
        }
        // The Offline edition has no INTERNET permission, but a platform
        // recogniser is a separate app that may have its own; never route the
        // owner's voice through a possibly network-backed service there.
        if (BuildConfig.OFFLINE) {
            _message.value = NO_NEURAL_ASR
            return
        }
        val engine = recognizer ?: createRecognizer()
        if (engine == null) {
            _message.value = NO_OFFLINE_PACK
            return
        }
        _listening.value = true
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // API 23+: never fall back to a network recogniser.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }
        runCatching { engine.startListening(request) }.onFailure { error ->
            _listening.value = false
            _message.value = "Dictation could not start: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    /**
     * Loads the Parakeet bundle (off the main thread, before the microphone is
     * opened) and then arms a fresh session, retrying briefly while a previous
     * dictation finishes flushing its queued audio and releases the model.
     */
    private fun startNeuralOnMain(attempt: Int = 0) {
        neuralWanted = true
        _listening.value = true
        val engine = neural ?: MediaPipeAsrEngine(appContext).also { created ->
            created.onPartial = { id, text ->
                onMain { if (!stale(created, id) && neuralActive) _partial.value = text }
            }
            created.onFinal = { id, text ->
                onMain {
                    if (stale(created, id)) return@onMain
                    deliver(text)
                }
            }
            created.onError = { id, text ->
                onMain {
                    if (stale(created, id)) return@onMain
                    _message.value = text
                }
            }
            // T47: one stage line per session, so a slow transcription is
            // visible in diagnostics instead of only as a late transcript.
            created.onStages = { _, line ->
                com.littlebit.chat.data.Diagnostics.record("asr", "ASR_STAGES", line)
            }
            created.onStopped = { id ->
                onMain {
                    if (stale(created, id)) return@onMain
                    neuralActive = false
                    neuralWanted = false
                    neuralSession = 0L
                    _partial.value = ""
                    finish()
                }
            }
            neural = created
        }
        if (preparing) return
        preparing = true
        scope.launch {
            // T45: Parakeet maps its own bundle beside the chat model. Refuse
            // the neural path under memory pressure rather than let Android
            // kill the process while the microphone is open.
            val bundle = SpeechModelStore.asrFile(appContext)
            val memory = MemoryPressure.admit(appContext, RamBudgetEstimator.Role.ASR, bundle.length())
            if (!memory.allowed) {
                preparing = false
                if (neural === engine) {
                    handleNeuralStartFailure(
                        attempt,
                        memory.reason ?: "Not enough memory for dictation",
                        IllegalStateException(memory.reason ?: "Not enough memory for dictation"),
                    )
                }
                return@launch
            }
            val prepared = engine.prepare()
            if (neural !== engine) return@launch
            preparing = false
            if (!neuralWanted) return@launch
            prepared.onFailure {
                handleNeuralStartFailure(attempt, "Parakeet model initialization failed", it)
                return@launch
            }
            val id = engine.start().getOrElse {
                handleNeuralStartFailure(attempt, "Microphone capture could not start", it)
                return@launch
            }
            awaitingStart = false
            neuralSession = id
            neuralActive = true
            _listening.value = true
        }
    }

    private fun handleNeuralStartFailure(attempt: Int, stage: String, error: Throwable) {
        if (error is SpeechTaskBusy && attempt < MAX_START_ATTEMPTS) {
            awaitingStart = true
            main.postDelayed(
                { if (neuralWanted && awaitingStart && !neuralActive) startNeuralOnMain(attempt + 1) },
                START_RETRY_MS,
            )
            return
        }
        awaitingStart = false
        neuralWanted = false
        neuralActive = false
        neuralSession = 0L
        Log.w(TAG, stage, error)
        _message.value = speechFailure(if (error is SpeechTaskBusy) "Dictation is busy" else stage, error)
        finish()
    }

    private fun stopOnMain() {
        awaitingStart = false
        if (neuralWanted && !neuralActive) {
            // Stopped while the model was still loading: nothing was captured.
            neuralWanted = false
            neural?.cancel()
            neuralSession = 0L
            finish()
            return
        }
        if (neuralActive) {
            // The engine flushes its queued audio, then reports through
            // onStopped; [_listening] stays true until that transcript lands.
            neuralWanted = false
            neural?.stop()
            return
        }
        if (!_listening.value) return
        val engine = recognizer
        if (engine == null) {
            finish()
            return
        }
        runCatching { engine.stopListening() }
    }

    private fun cancelOnMain() {
        awaitingStart = false
        _partial.value = ""
        _rms.value = null
        val hadNeural = neuralActive || neuralWanted
        neuralActive = false
        neuralWanted = false
        // Invalidate the session first: a queued onFinal/onError from it must
        // never append text after the owner cancelled.
        neuralSession = 0L
        if (hadNeural) neural?.cancel()
        runCatching { recognizer?.cancel() }
        finish()
    }

    /**
     * True when a callback cannot belong to the armed session: its id is stale,
     * or it comes from an engine instance that has already been replaced.
     */
    private fun stale(engine: MediaPipeAsrEngine, id: Long): Boolean =
        neural !== engine || id != neuralSession

    private fun createRecognizer(): SpeechRecognizer? {
        val preferOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onDeviceAvailable()
        val created = try {
            if (preferOnDevice) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (expected: Exception) {
            // Some API 31 devices advertise the on-device factory but have no
            // model installed; fall back rather than failing the whole feature.
            if (preferOnDevice) {
                runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
            } else {
                null
            }
        }
        if (created == null) return null
        if (!preferOnDevice && !SpeechRecognizer.isRecognitionAvailable(appContext)) {
            runCatching { created.destroy() }
            return null
        }
        created.setRecognitionListener(listener)
        recognizer = created
        return created
    }

    /** API 31/32 expose no on-device probe, so give the factory a chance. */
    private fun onDeviceAvailable(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
        } else {
            true
        }

    private fun finish() {
        _listening.value = false
        _rms.value = null
    }

    private fun deliver(text: String) {
        val clean = text.trim()
        _partial.value = ""
        _rms.value = null
        if (clean.isNotEmpty()) onTranscript?.invoke(clean)
    }

    private fun release() {
        awaitingStart = false
        neuralActive = false
        neuralWanted = false
        neuralSession = 0L
        preparing = false
        val backend = neural
        neural = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { backend?.release() }
            } finally {
                scope.cancel()
            }
        }
        finish()
        _partial.value = ""
        val engine = recognizer
        recognizer = null
        runCatching { engine?.cancel() }
        runCatching { engine?.destroy() }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == main.looper) block() else main.post(block)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) {
            // Platform dB is roughly -2..+10; map it to the meter's 0..1 range.
            _rms.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            val heard = _partial.value
            finish()
            // A stop often surfaces as NO_MATCH/CLIENT: keep what was heard
            // instead of dropping the user's sentence.
            if (heard.isNotBlank()) {
                deliver(heard)
                return
            }
            _message.value = describe(error)
        }

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            finish()
            if (text.isBlank()) {
                if (_partial.value.isBlank()) _message.value = NO_SPEECH
            } else {
                deliver(text)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.lastOrNull()
                .orEmpty()
            if (partial.isNotBlank()) _partial.value = partial
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is required for dictation."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recogniser is busy. Try again in a moment."
        // 12/13 are ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE.
        // They were added in API 31, so plain literals keep this usable on API 28.
        12, 13 -> NO_OFFLINE_PACK
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        -> "On-device dictation is unavailable; this device only offers a network recogniser."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NO_SPEECH
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn’t catch that — try again."
        SpeechRecognizer.ERROR_AUDIO -> "The microphone could not be read."
        else -> "Dictation stopped (error $error)."
    }

    private companion object {
        /** Two retries cover a worker still flushing the previous tail. */
        const val MAX_START_ATTEMPTS = 2
        const val START_RETRY_MS = 250L
        const val TAG = "OfflineAsr"
        const val NO_OFFLINE_PACK =
            "No offline speech pack is installed. Add one in Android Settings → System → Languages & input → Voice input."
        const val NO_SPEECH = "No speech detected — tap the mic and try again."
        const val NO_NEURAL_ASR =
            "On-device dictation needs the Parakeet bundle. Install it in Settings → Speech models."
    }
}
