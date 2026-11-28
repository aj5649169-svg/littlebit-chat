package com.littlebit.chat.studio

/** Pure size guard for the optional TAESD fast VAE. */
object TaesdGuard {

    /** The official encoder+decoder model is about 9.8 MB; decoder-only is about 4.9 MB. */
    const val FULL_TAESD_MIN_BYTES: Long = 7L * 1024L * 1024L

    const val DECODER_ONLY_NOTICE =
        "Staged TAESD is decoder-only (~4.9 MB); using full tiled VAE for photo edits"

    data class Decision(val useTaesd: Boolean, val notice: String? = null)

    /**
     * Decoder-only TAESD can accelerate text-to-image decoding, but it cannot
     * encode a photo for img2img/inpainting. Photo edits therefore fall back to
     * the full tiled VAE instead of failing inside the native encoder.
     */
    fun evaluate(
        sizeBytes: Long?,
        hasInitImage: Boolean,
        enabled: Boolean = true,
    ): Decision {
        if (!enabled || sizeBytes == null) return Decision(useTaesd = false)
        if (hasInitImage && sizeBytes < FULL_TAESD_MIN_BYTES) {
            return Decision(useTaesd = false, notice = DECODER_ONLY_NOTICE)
        }
        return Decision(useTaesd = true)
    }
}
