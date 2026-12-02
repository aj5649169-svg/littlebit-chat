package com.littlebit.chat.engine.speech

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Audio focus and headphone-unplug handling for spoken replies.
 *
 * Constructed on the main thread: [AudioManager] callbacks arrive on the main
 * looper. [request] is idempotent and [abandon] always releases both the focus
 * request and the noisy receiver, so a stopped or shutdown controller leaves no
 * system listeners behind.
 */
class AudioFocusGate(context: Context) {

    enum class Event { PAUSE, DUCK, RESUME, STOP }

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var request: AudioFocusRequest? = null
    private var noisy: BroadcastReceiver? = null

    @Volatile var hasFocus: Boolean = false
        private set

    private fun attributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun request(onEvent: (Event) -> Unit): Boolean {
        val manager = audio ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val existing = request
        if (existing != null && hasFocus) return true
        val built = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes())
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        hasFocus = true
                        onEvent(Event.RESUME)
                    }
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        hasFocus = false
                        onEvent(Event.STOP)
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        hasFocus = false
                        onEvent(Event.PAUSE)
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onEvent(Event.DUCK)
                }
            }
            .build()
        val granted = manager.requestAudioFocus(built) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        request = built
        hasFocus = granted
        if (!granted) return false
        registerNoisy(onEvent)
        return true
    }

    private fun registerNoisy(onEvent: (Event) -> Unit) {
        if (noisy != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onEvent(Event.PAUSE)
            }
        }
        runCatching {
            appContext.registerReceiver(receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisy = receiver
        }
    }

    fun abandon() {
        noisy?.let { receiver -> runCatching { appContext.unregisterReceiver(receiver) } }
        noisy = null
        request?.let { built -> runCatching { audio?.abandonAudioFocusRequest(built) } }
        request = null
        hasFocus = false
    }
}
