package com.littlebit.chat.studio

import com.littlebit.chat.character.MiniJson
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Optional Fast VAE (TAESD, `madebyollin/taesd`, MIT).
 *
 * stable-diffusion.cpp reads it through `sd_ctx_params_t.taesd_path`, so the
 * file has to be a real app-private path: Image Studio stages a SAF pick into
 * [ImageModelStaging.directory] under [FILE_NAME], exactly like image weights.
 * Decoding drops from tens of seconds to roughly 1-3 s with a smaller RAM peak.
 *
 * Validation is content-based. A SafeTensors file starts with a little-endian
 * u64 header length followed by a JSON object whose keys are tensor names, so we
 * identify a TAESD by its `decoder.*` tensors rather than by filename. That
 * accepts a browser-renamed download (`diffusion_pytorch_model (1).safetensors`,
 * `taesd (2).safetensors`) and rejects an arbitrary `.safetensors` checkpoint.
 *
 * Pure Kotlin: unit-testable on the JVM.
 */
object TaesdModel {

    const val FILE_NAME = "diffusion_pytorch_model.safetensors"

    /**
     * Official madebyollin/taesd weights. The complete encoder+decoder file is
     * `diffusion_pytorch_model.safetensors` (~9.8 MB); the decoder-only variant
     * `taesd_decoder.safetensors` is ~4.9 MB and is also accepted, because text
     * to image only needs the decoder (img2img needs the encoder as well).
     */
    const val URL = "https://huggingface.co/madebyollin/taesd/resolve/main/diffusion_pytorch_model.safetensors"
    const val DISPLAY_SIZE = "~9.8 MB"

    /** Decoder-only is ~4.9 MB; anything under 1 MB is not a TAESD model. */
    const val MIN_BYTES = 1_000_000L

    /** A SafeTensors JSON header larger than this is not a TAESD file. */
    const val MAX_HEADER_BYTES = 16L * 1024L * 1024L

    private const val ENCODER_ONLY =
        "Encoder-only TAESD cannot decode images. Choose the full encoder+decoder model."

    /**
     * Upper bound on how much of the file we read to find the header.
     *
     * The header length is the first 8 bytes, so the probe reads those and then
     * exactly the declared header. The cap keeps a corrupt length from asking
     * for a multi-gigabyte allocation.
     */
    private const val MAX_PROBE_BYTES = MAX_HEADER_BYTES + 8L

    fun stagedFile(dir: File): File = File(dir, FILE_NAME)

    fun find(dir: File): File? = stagedFile(dir).takeIf { it.isFile && it.length() >= MIN_BYTES }

    /**
     * Reads the SafeTensors JSON header from [input] without consuming the file.
     *
     * Returns null when the length prefix is impossible for [fileSize] or the
     * JSON object is empty. Never throws for malformed input.
     */
    fun readHeader(input: InputStream, fileSize: Long): ByteArray? = try {
        val prefix = ByteArray(8)
        var read = 0
        while (read < 8) {
            val n = input.read(prefix, read, 8 - read)
            if (n <= 0) break
            read += n
        }
        if (read < 8) {
            null
        } else {
            val declared = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).long
            val fitsFile = declared > 2 && declared <= MAX_HEADER_BYTES &&
                (fileSize <= 0 || declared + 8 <= fileSize)
            if (!fitsFile) {
                null
            } else {
                val header = ByteArray(declared.toInt())
                var got = 0
                while (got < header.size) {
                    val n = input.read(header, got, header.size - got)
                    if (n <= 0) break
                    got += n
                }
                if (got == header.size) header else null
            }
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * Null when [displayName] / [bytes] / [header] describe a usable TAESD file.
     *
     * [header] is the SafeTensors JSON header from [readHeader]. When it is null
     * (the caller could not open the file) validation falls back to the filename
     * signals only, so the picker still rejects obvious mistakes.
     */
    fun validate(
        displayName: String,
        bytes: Long,
        header: ByteArray? = null,
        headerRead: Boolean = false,
    ): String? {
        val name = displayName.lowercase()
        if (!name.endsWith(".safetensors")) {
            return "Fast VAE needs a SafeTensors model, not a GGUF or checkpoint."
        }
        if (bytes in 0 until MIN_BYTES) {
            return "This file is too small to be a TAESD model ($DISPLAY_SIZE expected for the full encoder+decoder)."
        }
        if (header == null) {
            if (headerRead) {
                // A probe was attempted and failed: the file's own header is not
                // readable SafeTensors, so a matching filename must not rescue it.
                return "This file is not a valid SafeTensors model: its header could not be read."
            }
            // The caller never probed (legacy two-argument call). Name signals are
            // the only evidence left, so keep the strict check rather than letting
            // an unreadable VAE checkpoint through.
            return when {
                name.contains("encoder") -> ENCODER_ONLY
                name.startsWith("taesd") || name.startsWith("diffusion_pytorch_model") -> null
                else -> "That does not look like a TAESD model from madebyollin/taesd."
            }
        }
        if (header.isEmpty()) {
            return "This file is not a valid SafeTensors model: its header is empty."
        }
        val tensors = tensorNames(header)
            ?: return "This file is not a valid SafeTensors model: its header is unreadable."
        if (tensors.isEmpty()) {
            return "This file contains no SafeTensors tensors."
        }
        // Official TAESD tensors are `decoder.<n>.<param>` in the original
        // weights and `decoder.layers.<n>.<param>` in Diffusers' 9.79 MB
        // diffusion_pytorch_model.safetensors, optionally prefixed with
        // `taesd.`. A bare substring check also accepted unrelated checkpoints
        // such as `transformer.decoder.layers.0.weight`.
        // `containsMatchIn`, not `matches`: Kotlin's `matches` requires the whole
        // tensor name, so an anchored prefix pattern would reject every real
        // `decoder.<n>.<param>` key.
        val hasDecoder = tensors.any { TAESD_DECODER.containsMatchIn(it) }
        if (!hasDecoder) {
            return if (tensors.any { it.contains("encoder", ignoreCase = true) }) {
                ENCODER_ONLY
            } else {
                "That SafeTensors file has no TAESD decoder tensors."
            }
        }
        return null
    }

    /**
     * Tensor names declared in a SafeTensors JSON header.
     *
     * Only entries that carry a `dtype` field are tensors, which skips the
     * `__metadata__` object. Returns null when the bytes are not a JSON object.
     */
    fun tensorNames(header: ByteArray): List<String>? {
        val text = String(header, Charsets.UTF_8).trimEnd('\u0000', '\n', ' ')
        // A structural parse, not a pattern match: `{"decoder.0.weight":{"dtype":}}`
        // is malformed JSON that a regex happily "found" tensors in.
        val root = MiniJson.parse(text) as? Map<*, *> ?: return null
        val names = ArrayList<String>()
        for ((key, value) in root) {
            val name = key as? String ?: continue
            val entry = value as? Map<*, *> ?: continue
            // `__metadata__` is an object with no dtype, so it is not a tensor.
            if (entry.containsKey("dtype")) names.add(name)
        }
        return names
    }

    private val TAESD_DECODER = Regex("^(?:taesd\\.)?decoder\\.(?:layers\\.)?\\d+\\.")
}
