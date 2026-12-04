package com.littlebit.chat.engine.speech

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * App-private storage for the optional on-device speech models.
 *
 * Nothing is bundled and nothing is downloaded: the Offline edition has no
 * network permission, so the owner imports the `.litertlm` bundles from the
 * system picker once. Files are copied to a temporary name, checked against the
 * catalog digest and size, and only then renamed over the target, so an
 * interrupted or corrupt import can never be mistaken for a usable model and a
 * working model is never replaced by a bad one.
 */
object SpeechModelStore {

    const val TTS_ID = "kokoro"
    const val ASR_ID = "parakeet"

    /** MediaPipe LiteRT-LM Kokoro-82M bundle; Apache-2.0. */
    const val TTS_FILE = "kokoro_int8_fp16.litertlm"
    const val TTS_SHA256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1"
    const val TTS_BYTES = 294_783_298L
    const val TTS_URL =
        "https://huggingface.co/litert-community/Kokoro-82M/resolve/main/kokoro_int8_fp16.litertlm"
    const val TTS_DEFAULT_VOICE = "af_heart"

    /** MediaPipe Parakeet-TDT 0.6B v3 bundle; CC-BY-4.0 (NVIDIA). */
    const val ASR_FILE = "parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm"
    const val ASR_SHA256 = "66c5a74cf6c2c1d2b990901f6cece5bb53e3214dbceafa0989900a6f0eeb3504"
    const val ASR_BYTES = 614_588_752L
    const val ASR_URL =
        "https://huggingface.co/litert-community/parakeet-tdt-0.6b-v3/resolve/main/parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm"

    private const val MIN_BYTES = 1_000_000L
    private const val MAX_BYTES = 3_000_000_000L

    /** Head room kept free while copying so the device does not run out. */
    private const val FREE_SPACE_MARGIN = 64L * 1024 * 1024

    fun root(context: Context): File = File(context.filesDir, "voice")

    fun ttsFile(context: Context): File = File(File(root(context), "tts"), TTS_FILE)

    fun asrFile(context: Context): File = File(File(root(context), "asr"), ASR_FILE)

    fun hasTts(context: Context): Boolean = usable(ttsFile(context))

    fun hasAsr(context: Context): Boolean = usable(asrFile(context))

    /** Exact byte count for a catalog bundle, or null for an unrecognised file. */
    fun expectedBytes(file: File): Long? = when (file.name) {
        TTS_FILE -> TTS_BYTES
        ASR_FILE -> ASR_BYTES
        else -> null
    }

    /** Expected digest for a catalog bundle, or null for an unrecognised file. */
    fun expectedSha256(file: File): String? = when (file.name) {
        TTS_FILE -> TTS_SHA256
        ASR_FILE -> ASR_SHA256
        else -> null
    }

    /**
     * True when the model is present and complete. Catalog bundles must match
     * the exact published size; anything else only has to be plausibly large.
     */
    fun usable(file: File): Boolean {
        if (!file.isFile) return false
        val expected = expectedBytes(file)
        return if (expected != null) file.length() == expected else file.length() >= MIN_BYTES
    }

    /**
     * Identity of an installed bundle. Backends keep this next to their loaded
     * native model and reload whenever the file is replaced or removed, so a
     * successful import can never leave the old model silently active.
     */
    fun stamp(context: Context, kind: String): String {
        val file = if (kind == ASR_ID) asrFile(context) else ttsFile(context)
        return if (file.isFile) "${file.absolutePath}:${file.length()}:${file.lastModified()}" else "absent"
    }

    fun ttsStamp(context: Context): String = stamp(context, TTS_ID)

    fun asrStamp(context: Context): String = stamp(context, ASR_ID)

    /** Streaming SHA-256 of [file], lower-case hex. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    /**
     * Copies a picked document into app storage, checking its size and SHA-256
     * before replacing the installed model. Returns the installed file or a
     * readable failure; never leaves a partial or corrupt file behind.
     */
    suspend fun import(
        context: Context,
        kind: String,
        uri: Uri,
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        val target = if (kind == ASR_ID) asrFile(context) else ttsFile(context)
        val tmp = File(target.parentFile, "${target.name}.part")
        return runCatching {
            withContext(Dispatchers.IO) {
                val directory = target.parentFile
                    ?: throw IOException("The model directory is unavailable.")
                directory.mkdirs()
                val expectedBytes = expectedBytes(target)
                val expectedSha = expectedSha256(target)
                val needed = (expectedBytes ?: MIN_BYTES) + FREE_SPACE_MARGIN
                // 0 means the volume did not report allocatable space; the copy
                // will fail cleanly on a full disk, so that is not "full".
                // getAllocatableBytes counts reclaimable cached data, which a raw
                // statvfs free-block figure (File.usableSpace) ignores.
                val free = runCatching {
                    context.getSystemService(android.os.storage.StorageManager::class.java)
                        ?.getAllocatableBytes(android.os.storage.StorageManager.UUID_DEFAULT) ?: 0L
                }.getOrDefault(0L)
                if (free > 0 && free < needed) {
                    throw IOException(
                        "Not enough free storage: ${needed / (1 shl 20)} MB is required to install this model.",
                    )
                }
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("The picked file could not be opened.")
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                input.use { source ->
                    tmp.outputStream().use { sink ->
                        val buffer = ByteArray(1 shl 20)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_BYTES) throw IOException("The model file is too large.")
                            digest.update(buffer, 0, read)
                            sink.write(buffer, 0, read)
                            if (expectedBytes != null && expectedBytes > 0) {
                                onProgress((total.toFloat() / expectedBytes).coerceIn(0f, 1f))
                            }
                        }
                        sink.flush()
                    }
                }
                if (expectedBytes != null) {
                    if (total != expectedBytes) {
                        throw IOException(
                            "That bundle is ${total / (1 shl 20)} MB; the ${target.name} release is " +
                                "${expectedBytes / (1 shl 20)} MB. Nothing was replaced.",
                        )
                    }
                } else if (total < MIN_BYTES) {
                    throw IOException("That file does not look like a speech model bundle.")
                }
                if (expectedSha != null) {
                    val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        throw IOException(
                            "The bundle failed its SHA-256 check. The installed model was kept.",
                        )
                    }
                }
                if (!tmp.renameTo(target)) {
                    // Same filesystem rename replaces atomically; a failure here
                    // means the working model is still in place and untouched.
                    throw IOException("The new model could not replace the installed one.")
                }
                onProgress(1f)
                target
            }
        }.onFailure { failure ->
            tmp.delete()
            // A cancelled import must stay cancelled: runCatching would
            // otherwise turn it into an ordinary failed Result.
            if (failure is CancellationException) throw failure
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
            bytes = TTS_BYTES,
        ),
        Entry(
            id = ASR_ID,
            title = "Parakeet-TDT 0.6B v3 (neural dictation)",
            detail = "CC-BY-4.0 · MediaPipe LiteRT-LM · 16 kHz English only",
            url = ASR_URL,
            sha256 = ASR_SHA256,
            bytes = ASR_BYTES,
        ),
    )
}
