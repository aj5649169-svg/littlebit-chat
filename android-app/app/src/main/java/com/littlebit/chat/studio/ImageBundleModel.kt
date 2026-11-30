package com.littlebit.chat.studio

import java.io.File

/**
 * Validation for a staged Alibaba MNN Stable Diffusion 1.5 bundle.
 *
 * Canonical bundles (`taobao-mnn/stable-diffusion-v1-5-mnn-*`) contain:
 *   text_encoder.mnn(.weight), unet.mnn(.weight), vae_decoder.mnn(.weight),
 *   vocab.json and merges.txt.
 *
 * `vae_encoder.mnn` is optional and only enables photo edits (img2img /
 * inpainting). The native resolver also accepts `clip*.mnn` spelling, so this
 * object is intentionally name-tolerant while still rejecting random files.
 *
 * Pure Kotlin: unit-testable on the JVM.
 */
object ImageBundleModel {

    const val DISPLAY_SIZE = "1.1–2.5 GB"
    const val TEXT_ENCODER = "text_encoder.mnn"
    const val UNET = "unet.mnn"
    const val VAE_DECODER = "vae_decoder.mnn"
    const val VAE_ENCODER = "vae_encoder.mnn"

    private val allowedExtensions = setOf("mnn", "weight", "json", "txt", "mtok")

    fun allowed(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in allowedExtensions

    enum class Kind { TEXT_ENCODER, UNET, VAE_DECODER, VAE_ENCODER, OTHER }

    fun classify(name: String): Kind {
        val lower = name.substringAfterLast('/').substringAfterLast('\\').lowercase()
        if (!lower.endsWith(".mnn")) return Kind.OTHER
        val encoder = "encoder" in lower
        val decoder = "decoder" in lower
        return when {
            "unet" in lower -> Kind.UNET
            "text_encoder" in lower -> Kind.TEXT_ENCODER
            "clip" in lower && !encoder && !decoder -> Kind.TEXT_ENCODER
            "vae" in lower && decoder -> Kind.VAE_DECODER
            "vae" in lower && encoder -> Kind.VAE_ENCODER
            else -> Kind.OTHER
        }
    }

    /** Returns a readable error, or null when the bundle is complete. */
    fun validate(fileNames: List<String>): String? {
        val kinds = fileNames.map(::classify).toSet()
        val lower = fileNames.map { it.lowercase() }
        if (Kind.TEXT_ENCODER !in kinds) return "Bundle is missing text_encoder.mnn (or clip.mnn)."
        if (Kind.UNET !in kinds) return "Bundle is missing unet.mnn."
        if (Kind.VAE_DECODER !in kinds) return "Bundle is missing vae_decoder.mnn."
        if ("vocab.json" !in lower) return "Bundle is missing vocab.json (CLIP tokenizer)."
        if ("merges.txt" !in lower) return "Bundle is missing merges.txt (CLIP BPE merges)."
        return null
    }

    fun hasEncoder(fileNames: List<String>): Boolean =
        fileNames.any { classify(it) == Kind.VAE_ENCODER }

    fun fileNames(dir: File): List<String> {
        if (!dir.isDirectory) return emptyList()
        val result = mutableListOf<String>()
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) result += fileNames(file) else result += file.name
        }
        return result
    }

    fun totalBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { totalBytes(it) } ?: 0L
    }
}
