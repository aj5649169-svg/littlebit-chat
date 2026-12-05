package com.littlebit.chat.engine

/**
 * Thin JNI bindings for libllama_jni.so.
 *
 * See cpp/llama_jni.cpp for the native implementation and the mapping of
 * each signature. [load] runs once, on first use, and records a failure
 * instead of throwing: an object initializer that throws reports
 * `ExceptionInInitializerError` on the inference thread, which kills the app
 * on the first "Hi" instead of showing what is wrong.
 *
 * The `external fun` list must stay byte-identical to `llama_jni.cpp`; the
 * linker does not check these names.
 */
internal object LlamaJni {

    @Volatile private var failure: String? = null
    @Volatile private var attempted = false

    /**
     * Loads libllama_jni.so exactly once. Null on success, one readable line on
     * failure. Never throws, and never retries a failed load.
     */
    @Synchronized
    fun load(): String? {
        if (!attempted) {
            attempted = true
            failure = try {
                System.loadLibrary("llama_jni")
                null
            } catch (t: Throwable) {
                EngineInitState.describe(t)
            }
        }
        return failure
    }

    external fun nativeInit()
    external fun nativeProbeCapabilities(): IntArray
    external fun nativeSetDiagnosticPath(path: String)

    external fun nativeLoadModel(
        path: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        nGpuLayers: Int,
        flash: Boolean,
        useMmap: Boolean,
        kvQ8: Boolean,
        ubatchCap: Int,
        prefillThreads: Int,
        progress: LlamaEngine.ProgressCallback?,
    ): Long

    /**
     * Loads an mmproj GGUF projector for the already-loaded text model.
     * Throws IllegalStateException with a readable reason when the file is
     * unreadable, belongs to another llama.cpp build or has no vision encoder.
     * Returns 0 on success.
     */
    external fun nativeLoadProjector(handle: Long, path: String): Int

    external fun nativeProjectorSupportsVision(handle: Long): Boolean

    /** Frees the projector, keeping the text model loaded. Returns 0 on success. */
    external fun nativeUnloadProjector(handle: Long): Int

    /**
     * Multimodal generation: one RGB image plus a templated prompt containing
     * exactly one `{{IMAGE}}` slot. Pixels are tightly packed RGB888, as
     * produced by VisionImagePreprocessor. Same return codes as
     * [nativeGenerate].
     */
    external fun nativeGenerateVision(
        handle: Long,
        prompt: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
        sampler: DoubleArray,
        maxTokens: Int,
        thinkingBudget: Int,
        stopStrings: Array<String>,
        callback: LlamaEngine.TokenCallback,
    ): Int

    external fun nativeArchitecture(handle: Long): String
    external fun nativeModelDesc(handle: Long): String
    external fun nativeModelGpuLayers(handle: Long): Int
    external fun nativeBackendDetail(handle: Long): String
    external fun nativeModelSizeBytes(handle: Long): Long
    external fun nativeModelFtype(handle: Long): String

    external fun nativeFormatChat(
        handle: Long,
        system: String,
        roles: Array<String>,
        contents: Array<String>,
        thinking: Boolean,
    ): String

    /** Returns 0 finished, 1 stopped, 2 context full, -1 error. */
    external fun nativeGenerate(
        handle: Long,
        prompt: String,
        sampler: DoubleArray,
        maxTokens: Int,
        thinkingBudget: Int,
        stopStrings: Array<String>,
        callback: LlamaEngine.TokenCallback,
    ): Int

    /**
     * Continue sampling from the current KV-cache state without re-processing
     * a prompt. Used to seamlessly finish a speculative pre-warm draft.
     * Same return codes as [nativeGenerate].
     */
    external fun nativeContinueGenerate(
        handle: Long,
        sampler: DoubleArray,
        maxTokens: Int,
        thinkingBudget: Int,
        stopStrings: Array<String>,
        callback: LlamaEngine.TokenCallback,
    ): Int

    external fun nativeMetrics(handle: Long): DoubleArray
    external fun nativeAttachDraft(handle: Long, draft: Long): Boolean
    external fun nativeBenchmarkContext(handle: Long): Long
    external fun nativeReset(handle: Long)
    external fun nativePromptSize(handle: Long, prompt: String): Int
    external fun nativeCountTokens(handle: Long, text: String, parseSpecial: Boolean): Int
    external fun nativeStop(handle: Long)
    external fun nativeSaveKvCache(handle: Long, path: String): Int
    external fun nativeLoadKvCache(handle: Long, path: String): Int
    external fun nativeSetThreads(handle: Long, threads: Int)
    external fun nativeSetThreadPool(handle: Long, decodeThreads: Int, prefillThreads: Int)
    external fun nativeEffectiveConfig(handle: Long): IntArray?
    external fun nativeUnload(handle: Long)
}
