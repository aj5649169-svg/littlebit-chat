package com.littlebit.chat.engine

/** Effective parameters reported back from the loaded native llama context. */
data class EffectiveEngineConfig(
    val decodeThreads: Int,
    val prefillThreads: Int,
    val batch: Int,
    val microBatch: Int,
    val gpuLayers: Int,
    val flashAttention: Boolean,
    val useMmap: Boolean,
    val kvCacheType: String,
) {
    companion object {
        fun fromNative(values: IntArray?): EffectiveEngineConfig? {
            if (values == null || values.size < 8) return null
            val kvLabel = when (values[7]) {
                2 -> "Q8_0"
                1 -> "Q8_0_K"
                else -> "F16"
            }
            return EffectiveEngineConfig(
                decodeThreads = values[0],
                prefillThreads = values[1],
                batch = values[2],
                microBatch = values[3],
                gpuLayers = values[4],
                flashAttention = values[5] != 0,
                useMmap = values[6] != 0,
                kvCacheType = kvLabel,
            )
        }
    }
}

/** User/caller requested parameters before policy planning and hardware caps. */
data class RequestedEngineConfig(
    val contextSize: Int,
    val threads: Int,
    val gpuLayers: Int,
    val batch: Int,
    val flashAttention: Boolean,
    val kvQ8: Boolean = false,
)

data class ModelInfo(
    val description: String,
    val sizeBytes: Long,
    val fileType: String,
    val gpuLayers: Int = 0,
    val architecture: String = "",
    val effectiveConfig: EffectiveEngineConfig? = null,
)

data class SamplingParams(
    /** Complete local sampler configuration serialized through the fixed JNI ABI. */
    val sampler: SamplerConfig = SamplerConfig.DEFAULT,
    val maxTokens: Int = 1024,
    val thinkingBudget: Int = -1,
    /** Hard stops enforced on the decoded text stream (max 8, 64 chars each). */
    val stopStrings: List<String> = emptyList(),
)

data class GenerateResult(
    val status: Int,
    val tokens: Int,
    val tokensPerSec: Double,
    val output: String,
    val error: String? = null,
    val timing: ReplyTiming? = null,
) {
    val isStopped get() = status == STATUS_STOPPED
    val isContextFull get() = status == STATUS_CONTEXT_FULL

    companion object {
        const val STATUS_OK = 0
        const val STATUS_STOPPED = 1
        const val STATUS_CONTEXT_FULL = 2
        const val STATUS_ERROR = -1
    }
}


/**
 * Placeholder a multimodal prompt carries where the image belongs. The native
 * side substitutes the loaded projector's own marker token, so no model-specific
 * token text ever crosses into Kotlin.
 */
const val VISION_IMAGE_MARKER = "{{IMAGE}}"

/** Blocking operations are serialized on the inference dispatcher. stop() is thread-safe. */
interface LlmEngine {
    val isLoaded: Boolean
    fun loadModel(path: String, contextSize: Int, threads: Int, nGpuLayers: Int, batch: Int,
                  flash: Boolean, onProgress: ((Float) -> Unit)? = null): ModelInfo
    fun generate(prompt: String, params: SamplingParams, prefill: (Int, Int) -> Unit = { _, _ -> },
                 onToken: (String) -> Unit = {}): GenerateResult
    fun continueGenerate(params: SamplingParams, onToken: (String) -> Unit): GenerateResult
    fun formatChat(systemPrompt: String, messages: List<Pair<String, String>>, thinking: Boolean = false): String
    fun promptSize(prompt: String): Int

    /**
     * Loads an mmproj GGUF projector for the already-loaded text model.
     *
     * Blocking. Throws [IllegalStateException] with a readable reason when the
     * file is unreadable, produced by another llama.cpp build or has no vision
     * encoder. Replaces a previously loaded projector.
     */
    fun loadProjector(path: String)

    /** Frees the loaded projector, keeping the text model. No-op when none. */
    fun unloadProjector()

    /** True only when a projector is loaded and actually advertises vision. */
    fun supportsVision(): Boolean

    /**
     * One image turn. [rgb] is tightly packed RGB888 of [width] x [height];
     * [prompt] must contain a single `{{IMAGE}}` slot. The native side clears
     * the KV cache first, evaluates the image and text, then streams tokens.
     * Later text turns re-prefill because the cached positions are invalidated.
     */
    fun generateVision(
        prompt: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
        params: SamplingParams,
        prefill: (Int, Int) -> Unit = { _, _ -> },
        onToken: (String) -> Unit = {},
    ): GenerateResult

    /** Real token count for [text]; [parseSpecial] treats special tokens as one token each. */
    fun countTokens(text: String, parseSpecial: Boolean = true): Int
    fun metrics(): DoubleArray
    fun benchmarkContext(): LlmEngine
    fun setThreads(threads: Int)
    fun setThreadPool(decodeThreads: Int, prefillThreads: Int) = setThreads(decodeThreads)
    fun effectiveConfig(): EffectiveEngineConfig? = null
    fun capabilities(): BackendCapabilities = BackendCapabilities()
    fun attachDraft(path: String, threads: Int, progress: (Float) -> Unit)
    fun clearDraft()
    fun reset()
    fun stop()
    fun unload()

    /**
     * CHAT-04: true while a blocking native call is inside the JNI layer.
     *
     * Memory-pressure and idle eviction read this so a free is never issued
     * underneath a worker that is still decoding.
     */
    val hasActiveNativeCall: Boolean get() = false

    /** Writes the live KV state + token list. Returns the token count, or -1. */
    fun saveKvCache(path: String): Int

    /** Restores a state file into the context. Returns the token count, or -1. */
    fun loadKvCache(path: String): Int
}
