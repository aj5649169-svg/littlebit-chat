package com.littlebit.chat.data

import android.os.ParcelFileDescriptor
import com.littlebit.chat.engine.GgufReport
import com.littlebit.chat.engine.RustCore
import java.io.File
import java.io.FileInputStream

/**
 * T44: GGUF structural validation and compatibility, before a model is loaded.
 *
 * The Rust policy core owns the byte-level rules; this object only reads a
 * bounded prefix and turns the report into a decision a caller can act on.
 * A missing core is always inconclusive (`ok = true`), because a check that did
 * not run must never reject a model.
 *
 * The distinction that matters: `-7` (`ERR_INCOMPLETE`) means the inspected
 * window ended while the real file continues — the native loader is still the
 * authority. `-2` (`ERR_TRUNCATED`) means the file itself ends before its own
 * header, which is a broken download.
 */
internal object ModelValidation {

    const val ROLE_TEXT = 0
    const val ROLE_PROJECTOR = 1

    /** GGUF metadata lives at the head of the file; never read a whole model. */
    const val PREFIX_BYTES = 4 shl 20

    // `ffi.rs` error codes.
    const val ERR_TRUNCATED = -2
    const val ERR_BAD_MAGIC = -3
    const val ERR_VERSION = -4
    const val ERR_COUNTS = -5
    const val ERR_METADATA = -6
    const val ERR_INCOMPLETE = -7
    const val ERR_DUPLICATE = -8
    const val ERR_TENSOR = -9
    const val ERR_ALIGNMENT = -10
    const val ERR_OVERFLOW = -11
    const val ERR_TENSOR_TYPE = -12

    // `model.rs` flag bits.
    const val FLAG_HAS_ARCHITECTURE = 1 shl 0
    const val FLAG_HAS_FILE_TYPE = 1 shl 1
    const val FLAG_HAS_TOKENIZER = 1 shl 2
    const val FLAG_HAS_CHAT_TEMPLATE = 1 shl 3
    const val FLAG_IS_PROJECTOR = 1 shl 4
    const val FLAG_IS_DIFFUSION = 1 shl 5
    const val FLAG_TENSOR_BOUNDS_CHECKED = 1 shl 6

    // `model.rs` compatibility bits.
    const val COMPAT_WARN_UNKNOWN_ARCHITECTURE = 1 shl 8
    const val COMPAT_WARN_UNKNOWN_QUANTIZATION = 1 shl 9
    const val COMPAT_WARN_MISSING_TOKENIZER = 1 shl 10
    const val COMPAT_WARN_NO_CHAT_TEMPLATE = 1 shl 11
    const val COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED = 1 shl 12

    const val COMPAT_ERR_PROJECTOR_AS_TEXT = 1 shl 16
    const val COMPAT_ERR_TEXT_AS_PROJECTOR = 1 shl 17
    const val COMPAT_ERR_DIFFUSION_AS_TEXT = 1 shl 18
    const val COMPAT_ERR_UNSUPPORTED_QUANTIZATION = 1 shl 19
    const val COMPAT_ERR_MISSING_ARCHITECTURE = 1 shl 20
    const val COMPAT_ERR_UNKNOWN_TENSOR_TYPE = 1 shl 21

    /** Result of a validation attempt. [ok] false blocks the load. */
    data class Verdict(
        val ok: Boolean,
        val message: String? = null,
        val warnings: List<String> = emptyList(),
        val report: GgufReport? = null,
    ) {
        /** True when the prefix ended before the header did (inconclusive). */
        val inconclusive: Boolean get() = ok && report?.status == ERR_INCOMPLETE
    }

    /** Validates a file (or a SAF descriptor) before anything is unloaded. */
    fun validate(
        file: File,
        fileSize: Long,
        fd: ParcelFileDescriptor? = null,
        role: Int = ROLE_TEXT,
    ): Verdict {
        val size = if (fileSize > 0L) fileSize else runCatching { file.length() }.getOrDefault(0L)
        if (size <= 0L) return Verdict(false, "The selected model file is empty.")
        val bytes = readPrefix(file, fd, PREFIX_BYTES) ?: return Verdict(true)
        return inspect(bytes, size, role)
    }

    /** Validates an already-read header window against the real file length. */
    fun inspect(bytes: ByteArray, fileSize: Long, role: Int): Verdict {
        val report = RustCore.ggufInspect(bytes, fileSize, role == ROLE_PROJECTOR)
            ?: return Verdict(true)
        return evaluate(report, role)
    }

    /** Pure evaluator: no IO, so it is covered by plain JVM tests. */
    fun evaluate(report: GgufReport, role: Int): Verdict {
        if (report.status != 0) {
            if (report.status == ERR_INCOMPLETE) {
                // The prefix ended inside the metadata but the real file
                // continues. The native loader remains the authority.
                return Verdict(true, report = report)
            }
            return Verdict(false, statusMessage(report.status), report = report)
        }
        compatibilityError(report, role)?.let { return Verdict(false, it, report = report) }
        return Verdict(true, warnings = warnings(report, role), report = report)
    }

    private fun compatibilityError(report: GgufReport, role: Int): String? {
        val compat = report.compat
        if (role == ROLE_PROJECTOR) {
            if ((compat and COMPAT_ERR_TEXT_AS_PROJECTOR) != 0) {
                return "This file is a language model, not a CLIP vision projector (mmproj)."
            }
            return null
        }
        return when {
            (compat and COMPAT_ERR_PROJECTOR_AS_TEXT) != 0 ->
                "This GGUF is a CLIP vision projector (mmproj), not a language model. " +
                    "Attach it to its model from Model Hub → model actions → Import vision projector."
            (compat and COMPAT_ERR_DIFFUSION_AS_TEXT) != 0 ->
                "This GGUF is a diffusion image model, not a text model. Open it in Image Studio instead."
            (compat and COMPAT_ERR_MISSING_ARCHITECTURE) != 0 ->
                "The GGUF does not declare a model architecture, so the text engine cannot load it."
            (compat and COMPAT_ERR_UNSUPPORTED_QUANTIZATION) != 0 ->
                "This GGUF uses a quantization this build does not support."
            (compat and COMPAT_ERR_UNKNOWN_TENSOR_TYPE) != 0 ->
                "The GGUF uses a tensor type this build does not know."
            else -> null
        }
    }

    private fun warnings(report: GgufReport, role: Int): List<String> = buildList {
        if (role != ROLE_PROJECTOR) {
            if ((report.compat and COMPAT_WARN_MISSING_TOKENIZER) != 0) {
                add("No tokenizer metadata was found; the engine may refuse this file.")
            }
            if ((report.compat and COMPAT_WARN_NO_CHAT_TEMPLATE) != 0) {
                add("No chat template was found; a default template will be used.")
            }
        }
        if ((report.compat and COMPAT_WARN_UNKNOWN_ARCHITECTURE) != 0) {
            add("Unknown architecture; the engine may refuse this file.")
        }
        if ((report.compat and COMPAT_WARN_UNKNOWN_QUANTIZATION) != 0) {
            add("Unknown quantization; the engine may refuse this file.")
        }
        if ((report.compat and COMPAT_WARN_TENSOR_BOUNDS_UNCHECKED) != 0) {
            add("Custom quantization: tensor bounds were not fully checked.")
        }
    }

    private fun statusMessage(status: Int): String = when (status) {
        ERR_TRUNCATED ->
            "The file ends before its GGUF header does. The download is incomplete; re-download the model."
        ERR_BAD_MAGIC -> "This is not a GGUF model (bad magic bytes)."
        ERR_VERSION -> "This GGUF uses a version this build does not support."
        ERR_COUNTS -> "The GGUF header declares implausible tensor or metadata counts."
        ERR_METADATA -> "The GGUF metadata is malformed or runs past the end of the file."
        ERR_DUPLICATE -> "The GGUF file contains duplicate metadata keys or tensor names."
        ERR_TENSOR -> "A tensor's data lies outside the file. The download may be incomplete."
        ERR_ALIGNMENT -> "The GGUF tensor table is misaligned."
        ERR_OVERFLOW -> "The GGUF header contains sizes that overflow."
        ERR_TENSOR_TYPE -> "The GGUF uses a tensor type this build does not know."
        else -> "GGUF header check failed (code $status)."
    }

    /**
     * Reads at most [limit] bytes. A SAF descriptor is duplicated first so
     * closing the reader cannot close the descriptor the engine later adopts.
     * Never reopens a `/proc/self/fd` path.
     */
    private fun readPrefix(file: File, fd: ParcelFileDescriptor?, limit: Int): ByteArray? =
        runCatching {
            val duplicate = fd?.dup()
            val input = if (duplicate != null) {
                FileInputStream(duplicate.fileDescriptor)
            } else {
                FileInputStream(file)
            }
            try {
                val buffer = ByteArray(limit)
                var read = 0
                while (read < limit) {
                    val count = input.read(buffer, read, limit - read)
                    if (count <= 0) break
                    read += count
                }
                if (read == 0) null else buffer.copyOf(read)
            } finally {
                if (duplicate != null) duplicate.close() else input.close()
            }
        }.getOrNull()
}
