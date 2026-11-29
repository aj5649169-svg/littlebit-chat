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
    external fun nativeSetDiagnosticPath(path: String)

    external fun nativeLoadModel(
        path: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        nGpuLayers: Int,
        flash: Boolean,
        progress: LlamaEngine.ProgressCallback?,
    ): Long

    external fun nativeArchitecture(handle: Long): String
    external fun nativeModelDesc(handle: Long): String
    external fun nativeModelGpuLayers(handle: Long): Int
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
    external fun nativeUnload(handle: Long)

    // ----------------------------------------------------------------------
    // FEAT-05: vision projector (mmproj) through libmtmd.
    // ----------------------------------------------------------------------

    /** Null when the projector is bound to the loaded model, else the reason. */
    external fun nativeLoadMmproj(handle: Long, path: String): String?

    external fun nativeFreeMmproj(handle: Long)

    /** The marker the projector expects in the prompt text ("<__media__>"). */
    external fun nativeMediaMarker(): String

    /**
     * Streams a reply with one image. `argb` is `width * height` packed
     * 0xAARRGGBB pixels, the layout `Bitmap.getPixels()` returns.
     */
    external fun nativeVisionGenerate(
        handle: Long,
        prompt: String,
        sampler: DoubleArray,
        maxTokens: Int,
        thinkingBudget: Int,
        stopStrings: Array<String>,
        callback: LlamaEngine.TokenCallback,
        argb: IntArray,
        width: Int,
        height: Int,
    ): Int
}
