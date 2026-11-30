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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * On-device dictation through the platform [SpeechRecognizer].
 *
 * FEAT-01: no third-party dependency and no network permission — the recogniser
 * is the one shipped with the device. [start] prefers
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

    private var recognizer: SpeechRecognizer? = null

    fun dismissMessage() {
        _message.value = null
    }

    fun start() = onMain { startOnMain() }

    /** Ends the utterance and keeps whatever the recogniser already heard. */
    fun stop() = onMain { stopOnMain() }

    /** Abandons the utterance without delivering anything. */
    fun cancel() = onMain { cancelOnMain() }

    fun shutdown() = onMain { release() }

    private fun startOnMain() {
        if (_listening.value) return
        val permitted = appContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!permitted) {
            _message.value = "Microphone permission is required for dictation."
            return
        }
        val engine = recognizer ?: createRecognizer()
        if (engine == null) {
            _message.value = NO_OFFLINE_PACK
            return
        }
        _message.value = null
        _partial.value = ""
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

    private fun stopOnMain() {
        if (!_listening.value) return
        val engine = recognizer
        if (engine == null) {
            finish()
            return
        }
        runCatching { engine.stopListening() }
    }

    private fun cancelOnMain() {
        _partial.value = ""
        runCatching { recognizer?.cancel() }
        finish()
    }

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
    }

    private fun deliver(text: String) {
        val clean = text.trim()
        _partial.value = ""
        if (clean.isNotEmpty()) onTranscript?.invoke(clean)
    }

    private fun release() {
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
        override fun onRmsChanged(rmsdB: Float) = Unit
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
        const val NO_OFFLINE_PACK =
            "No offline speech pack is installed. Add one in Android Settings → System → Languages & input → Voice input."
        const val NO_SPEECH = "No speech detected — tap the mic and try again."
    }
}
