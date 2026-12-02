package com.littlebit.chat.studio

/**
 * Legacy inpainting guard kept for callers that still pass a diffusion filename.
 *
 * The MNN bundle flow decides photo-edit support from the presence of
 * `vae_encoder.mnn` (see [ImageBundleModel.hasEncoder]); this object remains a
 * pure, unit-tested description of the old checkpoint rule so no caller that
 * still asks the question accepts an inpainting model without a photo + mask.
 *
 * Pure Kotlin: unit-testable on the JVM.
 */
object ImageModelGuard {

    const val INPAINTING_MESSAGE = "Inpainting checkpoints need a photo and a painted mask."

    /** True when the file name (any path separator, any case) says "inpaint". */
    fun isInpainting(modelName: String): Boolean {
        val name = modelName.substringAfterLast('/').substringAfterLast('\\')
        return name.contains("inpaint", ignoreCase = true)
    }

    /** Only classic (non-Qwen-edit) inpainting checkpoints require photo + mask. */
    fun requiresPhotoAndMask(modelName: String, qwen: Boolean): Boolean =
        !qwen && isInpainting(modelName)

    /** Whether Generate may be pressed at all. */
    fun canGenerate(modelName: String, qwen: Boolean, hasPhoto: Boolean, hasMask: Boolean): Boolean {
        if (modelName.isBlank()) return false
        if (!requiresPhotoAndMask(modelName, qwen)) return true
        return hasPhoto && hasMask
    }
}
