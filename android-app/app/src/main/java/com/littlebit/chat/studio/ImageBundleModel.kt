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
 * The native resolver (`mnn_engine.cpp resolve()`) only lists the bundle's top
 * level and loads external weights from `<graph>.mnn.weight`, so a bundle is
 * rejected unless every graph MNN will load has its sibling weight file. This
 * matches `ImageModelStaging`, which flattens ZIP entries to their base name.
 *
 * Pure Kotlin: unit-testable on the JVM.
 */
object ImageBundleModel {

    const val DISPLAY_SIZE = "1.1–2.5 GB"
    const val TEXT_ENCODER = "text_encoder.mnn"
    const val UNET = "unet.mnn"
    const val VAE_DECODER = "vae_decoder.mnn"
    const val VAE_ENCODER = "vae_encoder.mnn"

    /** External MNN weights are stored next to their graph with this suffix. */
    const val WEIGHT_SUFFIX = ".mnn.weight"

    /** Every official SD 1.5 MNN bundle is larger than this once unpacked. */
    const val MIN_TOTAL_BYTES = 200L * 1024 * 1024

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

    fun baseName(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')

    /** `unet.mnn` → `unet.mnn.weight`, which is what MNN looks for beside the graph. */
    fun weightName(graph: String): String = baseName(graph).lowercase().removeSuffix(".mnn") + WEIGHT_SUFFIX

    /** Returns a readable error, or null when the bundle is complete. */
    fun validate(fileNames: List<String>): String? {
        val kinds = fileNames.map(::classify).toSet()
        val lower = fileNames.map { baseName(it).lowercase() }.toSet()
        if (Kind.TEXT_ENCODER !in kinds) return "Bundle is missing text_encoder.mnn (or clip.mnn)."
        if (Kind.UNET !in kinds) return "Bundle is missing unet.mnn."
        if (Kind.VAE_DECODER !in kinds) return "Bundle is missing vae_decoder.mnn."
        if ("vocab.json" !in lower) return "Bundle is missing vocab.json (CLIP tokenizer)."
        if ("merges.txt" !in lower) return "Bundle is missing merges.txt (CLIP BPE merges)."
        // IMG-04: MNN loads external weights from a sibling `<graph>.mnn.weight`.
        // A graph without its weights still loads, then produces a blank image or
        // faults inside the interpreter, so reject the bundle up front.
        val graphs = fileNames.map(::baseName).filter { it.lowercase().endsWith(".mnn") }
        val unweighted = graphs.filter { weightName(it) !in lower }
        if (unweighted.isNotEmpty()) {
            return "Bundle is missing external weights for " +
                unweighted.joinToString(", ") + " (expected <graph>.mnn.weight)."
        }
        return null
    }

    /**
     * Stricter check used at import time: the name check above plus real file
     * sizes. A truncated download can keep every file name while every weight
     * is empty, which only shows up as a native crash during a render.
     */
    fun validate(dir: File): String? {
        if (!dir.isDirectory) return "The bundle directory is missing."
        val names = fileNames(dir)
        validate(names)?.let { return it }
        var total = 0L
        for (graph in names.map(::baseName).filter { it.lowercase().endsWith(".mnn") }) {
            val weights = File(dir, weightName(graph))
            if (!weights.isFile || weights.length() <= 0L) {
                return "Bundle weight file ${weightName(graph)} is empty or missing."
            }
            total += weights.length()
        }
        val sum = totalBytes(dir)
        if (sum < MIN_TOTAL_BYTES) {
            return "Bundle is only " + (sum / (1024 * 1024)) + " MB; it looks incomplete."
        }
        return null
    }

    fun hasEncoder(fileNames: List<String>): Boolean =
        fileNames.any { classify(it) == Kind.VAE_ENCODER }

    fun fileNames(dir: File): List<String> {
        // Staging flattens ZIP entries, so the names here match the native
        // resolver's single-directory listing.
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
