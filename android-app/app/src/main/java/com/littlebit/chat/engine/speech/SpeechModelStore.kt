package com.littlebit.chat.engine.speech

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/**
 * App-private storage for the optional on-device speech models.
 *
 * Nothing is bundled and nothing is downloaded: the Offline edition has no
 * network permission, so the owner imports the `.litertlm` bundles from the
 * system picker once. Files are copied to a temporary name and then renamed, so
 * an interrupted import can never be mistaken for a usable model.
 */
object SpeechModelStore {

    const val TTS_ID = "kokoro"
    const val ASR_ID = "parakeet"

    /** MediaPipe LiteRT-LM Kokoro-82M bundle; Apache-2.0. */
    const val TTS_FILE = "kokoro_int8_fp16.litertlm"
    const val TTS_SHA256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1"
    const val TTS_URL =
        "https://huggingface.co/litert-community/Kokoro-82M/resolve/main/kokoro_int8_fp16.litertlm"
    const val TTS_DEFAULT_VOICE = "af_heart"

    /** MediaPipe Parakeet-TDT 0.6B v3 bundle; CC-BY-4.0 (NVIDIA). */
    const val ASR_FILE = "parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm"
    const val ASR_SHA256 = "66c5a74cf6c2c1d2b990901f6cece5bb53e3214dbceafa0989900a6f0eeb3504"
    const val ASR_URL =
        "https://huggingface.co/litert-community/parakeet-tdt-0.6b-v3/resolve/main/parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm"

    private const val MIN_BYTES = 1_000_000L
    private const val MAX_BYTES = 3_000_000_000L

    fun root(context: Context): File = File(context.filesDir, "voice")

    fun ttsFile(context: Context): File = File(File(root(context), "tts"), TTS_FILE)

    fun asrFile(context: Context): File = File(File(root(context), "asr"), ASR_FILE)

    fun hasTts(context: Context): Boolean = usable(ttsFile(context))

    fun hasAsr(context: Context): Boolean = usable(asrFile(context))

    /** True when the model is present and obviously complete. */
    fun usable(file: File): Boolean = file.isFile && file.length() >= MIN_BYTES

    /**
     * Copies a picked document into app storage. Returns the installed file or
     * a readable failure; never leaves a partial file behind.
     */
    fun import(context: Context, kind: String, uri: Uri): Result<File> {
        val target = if (kind == ASR_ID) asrFile(context) else ttsFile(context)
        val tmp = File(target.parentFile, "${target.name}.part")
        return runCatching {
            target.parentFile?.mkdirs()
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("The picked file could not be opened.")
            input.use { source ->
                tmp.outputStream().use { sink ->
                    val buffer = ByteArray(1 shl 20)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) throw IOException("The model file is too large.")
                        sink.write(buffer, 0, read)
                    }
                }
            }
            if (tmp.length() < MIN_BYTES) {
                throw IOException("That file does not look like a speech model bundle.")
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        }.onFailure {
            tmp.delete()
        }
    }

    /** Removes one installed model; the next synthesis/recognition falls back. */
    fun remove(context: Context, kind: String): Boolean =
        (if (kind == ASR_ID) asrFile(context) else ttsFile(context)).delete()

    /** Catalog rows for the settings screen (offline: URL is for the owner's browser). */
    data class Entry(
        val id: String,
        val title: String,
        val detail: String,
        val url: String,
        val sha256: String,
        val bytes: Long,
    )

    val catalog: List<Entry> = listOf(
        Entry(
            id = TTS_ID,
            title = "Kokoro-82M (neural voice)",
            detail = "Apache-2.0 · MediaPipe LiteRT-LM · 24 kHz · voices such as af_heart",
            url = TTS_URL,
            sha256 = TTS_SHA256,
            bytes = 0,
        ),
        Entry(
            id = ASR_ID,
            title = "Parakeet-TDT 0.6B v3 (neural dictation)",
            detail = "CC-BY-4.0 · MediaPipe LiteRT-LM · 16 kHz English",
            url = ASR_URL,
            sha256 = ASR_SHA256,
            bytes = 0,
        ),
    )
}
