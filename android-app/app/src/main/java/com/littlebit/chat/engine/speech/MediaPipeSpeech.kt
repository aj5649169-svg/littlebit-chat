package com.littlebit.chat.engine.speech

import android.content.Context
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import java.io.File

/**
 * Thin factories around MediaPipe's audio tasks, shared by the read-aloud and
 * dictation engines.
 *
 * Both tasks load the `.litertlm` bundle the owner imported through
 * [SpeechModelStore]; there is no download path and no fallback URL, which is
 * what keeps the Offline edition free of network permission.
 */
internal object MediaPipeSpeech {

    /** Scratch space MediaPipe may use to unpack/compile the Kokoro bundle. */
    const val TTS_CACHE_DIR = "mediapipe_tts_cache"

    /** Scratch space Parakeet uses for its decoder state. */
    const val ASR_CACHE_DIR = "mediapipe_asr_cache"

    /** Parakeet-TDT v3 bundles are trained on 16 kHz mono English speech. */
    const val ASR_SAMPLE_RATE_HZ = 16_000

    /**
     * 100 ms per chunk, matching Google's Edge Gallery ASR service. Smaller
     * chunks keep interim transcripts responsive without starving the model.
     */
    const val ASR_CHUNK_SAMPLES = 1_600

    fun createTextToSpeech(context: Context, model: File): TextToSpeech {
        val cache = File(context.cacheDir, TTS_CACHE_DIR).apply { mkdirs() }
        return TextToSpeech.create(
            TextToSpeechOptions(
                baseOptions = BaseOptions.builder()
                    .setModelAssetPath(model.absolutePath)
                    .build(),
                cacheDirectory = cache.absolutePath,
            ),
        )
    }

    fun createTranscriber(context: Context, model: File): AudioTranscriber {
        val cache = File(context.cacheDir, ASR_CACHE_DIR).apply { mkdirs() }
        return AudioTranscriber.createFromOptions(
            context,
            AudioTranscriber.AudioTranscriberOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder()
                        .setModelAssetPath(model.absolutePath)
                        .build(),
                )
                .setSampleRateHz(ASR_SAMPLE_RATE_HZ)
                .setEnableInterimResults(true)
                .setModelArchitecture(AudioTranscriber.ModelArchitecture.AUTO)
                .setCacheDir(cache.absolutePath)
                .build(),
        )
    }
}
