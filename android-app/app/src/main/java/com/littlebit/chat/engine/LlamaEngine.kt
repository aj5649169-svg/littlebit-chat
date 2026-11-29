package com.littlebit.chat.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Kotlin wrapper around the native LittleBit engine (libllama_jni.so).
 *
 * The engine runs llama.cpp in-process (patched with LittleBit Q1_0 + Arm
 * KleidiAI, GGML_NATIVE=OFF / GGML_OPENMP=OFF) — the same configuration as
 * the Termux binaries built by scripts/build-android.sh.
 *
 * Threading: [loadModel] and [generate] block the calling thread. Call them
 * from a background dispatcher (e.g. Dispatchers.Default); tokens stream back
 * through [onToken] on that same background thread. Only one of
 * [generate]/[continueGenerate] may run at a time — the ViewModel guards
 * engine access with a Mutex.
 */
class LlamaEngine(diagnosticPath: String? = null) : LlmEngine {

    fun interface ProgressCallback {
        fun onProgress(progress: Float)
    }

    interface TokenCallback {
        fun onPrefill(done: Int, total: Int)
        fun onToken(piece: String)
        fun onComplete(tokens: Int, tokensPerSec: Double)
        fun onError(message: String)
    }

    @Volatile private var handle: Long = 0

    /** FEAT-05: true while an mmproj is bound to [handle]. */
    @Volatile private var mmprojReady = false

    /**
     * Observable loaded flag for the UI layer.
     *
     * [handle] is a plain `@Volatile` field, so Compose never observes it: a
     * screen that had already rendered "load a model" kept showing that state
     * after a successful Qwen3 load until some unrelated state changed. This
     * flow flips inside the same call that publishes or clears [handle], so
     * load, switch and unload each notify the UI exactly once.
     */
    private val _loaded = MutableStateFlow(false)
    val loadedFlow: StateFlow<Boolean> = _loaded

    override val isLoaded: Boolean get() = handle != 0L

    @Volatile
    var isGenerating: Boolean = false
        private set

    /**
     * Null while `libllama_jni.so` and its `nativeInit()` are usable. Otherwise
     * one short line explaining why the engine cannot start.
     *
     * The engine is constructed with the ViewModel, so a library that will not
     * load must not throw here: [com.littlebit.chat.ui.ChatViewModel] shows this
     * line once and refuses new model loads. Native startup is serialized by the
     * JVM, so recording the failure is enough to fail fast afterwards.
     */
    val initError: String?

    init {
        var failure = LlamaJni.load()
        if (failure == null) {
            failure = try {
                LlamaJni.nativeInit()
                diagnosticPath?.let(LlamaJni::nativeSetDiagnosticPath)
                null
            } catch (t: Throwable) {
                EngineInitState.describe(t)
            }
        }
        initError = failure
    }

    /** One readable line instead of `UnsatisfiedLinkError` from a dead engine. */
    private fun requireReady() {
        val error = initError
        if (error != null) throw IllegalStateException(error)
    }

    /**
     * Blocks. Loads a GGUF model (any standard quant or LittleBit Q1_0).
     * [nGpuLayers] is plumbed for Vulkan GPU offload (v0.2); keep it 0 on CPU.
     */
    override fun loadModel(
        path: String,
        contextSize: Int,
        threads: Int,
        nGpuLayers: Int,
        batch: Int,
        flash: Boolean,
        onProgress: ((Float) -> Unit)?,
    ): ModelInfo {
        requireReady()
        check(handle == 0L) { "A model is already loaded. Unload it first." }
        val h = LlamaJni.nativeLoadModel(path, contextSize, threads, batch, nGpuLayers, flash, onProgress?.let { ProgressCallback(it) })
        check(h != 0L) { "nativeLoadModel returned 0" }
        handle = h
        _loaded.value = true
        return ModelInfo(
            description = LlamaJni.nativeModelDesc(h),
            sizeBytes = LlamaJni.nativeModelSizeBytes(h),
            fileType = LlamaJni.nativeModelFtype(h),
            gpuLayers = LlamaJni.nativeModelGpuLayers(h),
            architecture = LlamaJni.nativeArchitecture(h),
        )
    }

    override fun metrics(): DoubleArray {
        requireReady()
        return LlamaJni.nativeMetrics(handle)
    }

    /**
     * Allocates a second context on the same weights for benchmarking.
     *
     * The child engine is constructed (and therefore loads the library) on the
     * inference thread; a startup failure is reported as a readable exception
     * here instead of escaping as `ExceptionInInitializerError`.
     */
    override fun benchmarkContext(): LlmEngine {
        requireReady()
        check(handle != 0L) { "No model loaded" }
        val bench = LlamaEngine()
        bench.initError?.let { throw IllegalStateException(it) }
        bench.handle = LlamaJni.nativeBenchmarkContext(handle)
        bench._loaded.value = true
        check(bench.isLoaded) { "Could not allocate a benchmark context" }
        return bench
    }

    override fun reset() {
        requireReady()
        LlamaJni.nativeReset(handle)
    }

    override fun promptSize(prompt: String): Int {
        requireReady()
        return LlamaJni.nativePromptSize(handle, prompt)
    }

    override fun countTokens(text: String, parseSpecial: Boolean) =
        if (handle == 0L) 0 else LlamaJni.nativeCountTokens(handle, text, parseSpecial)

    override fun setThreads(threads: Int) {
        if (handle != 0L) LlamaJni.nativeSetThreads(handle, threads)
    }

    private var draft: LlamaEngine? = null

    override fun clearDraft() {
        if (handle != 0L) LlamaJni.nativeAttachDraft(handle, 0)
        draft?.unload()
        draft = null
    }

    override fun attachDraft(path: String, threads: Int, progress: (Float) -> Unit) {
        clearDraft()
        requireReady()
        check(handle != 0L) { "No model loaded" }
        val candidate = LlamaEngine()
        try {
            candidate.initError?.let { throw IllegalStateException(it) }
            candidate.loadModel(path, metrics()[3].toInt(), threads, 0, 128, false, progress)
            check(LlamaJni.nativeAttachDraft(handle, candidate.handle)) { "Incompatible vocabulary or attention architecture" }
            draft = candidate
        } finally {
            if (draft == null) candidate.unload()
        }
    }

    override fun saveKvCache(path: String): Int =
        if (handle == 0L) -1 else LlamaJni.nativeSaveKvCache(handle, path)

    override fun loadKvCache(path: String): Int =
        if (handle == 0L) -1 else LlamaJni.nativeLoadKvCache(handle, path)

    @Synchronized override fun unload() {
        val h = handle
        if (h != 0L) {
            clearDraft()
            // nativeUnload frees the projector with the model.
            mmprojReady = false
            LlamaJni.nativeUnload(h)
            handle = 0L
            _loaded.value = false
        }
    }

    // ----------------------------------------------------------------------
    // FEAT-05: vision projector (mmproj)
    // ----------------------------------------------------------------------

    /** True when a projector that matches the loaded model is ready. */
    val visionReady: Boolean get() = handle != 0L && mmprojReady

    /** The marker the projector expects in the prompt text. */
    fun visionMarker(): String = LlamaJni.nativeMediaMarker()

    /**
     * Binds [path] to the loaded text model. Returns null on success, otherwise
     * a readable reason (wrong projector for this model, unsupported vision).
     */
    @Synchronized fun loadVisionProjector(path: String): String? {
        requireReady()
        val h = handle
        check(h != 0L) { "Load a text model before its vision projector." }
        val error = LlamaJni.nativeLoadMmproj(h, path)
        mmprojReady = error == null
        return error
    }

    @Synchronized fun releaseVisionProjector() {
        val h = handle
        if (h != 0L) LlamaJni.nativeFreeMmproj(h)
        mmprojReady = false
    }

    /** Streams a reply with one image attached to [prompt]. */
    fun generateVision(
        prompt: String,
        argb: IntArray,
        width: Int,
        height: Int,
        params: SamplingParams,
        prefill: (Int, Int) -> Unit,
        onToken: (String) -> Unit,
    ): GenerateResult = runGeneration(
        prompt = prompt,
        params = params,
        onToken = onToken,
        prefill = prefill,
        argb = argb,
        imageWidth = width,
        imageHeight = height,
    )

    /** Signal the native loop to stop at the next token. Safe to call anytime. */
    @Synchronized override fun stop() {
        if (handle != 0L) LlamaJni.nativeStop(handle)
    }

    /** Formats the conversation with the model's own GGUF chat template. */
    @Synchronized override fun formatChat(systemPrompt: String, messages: List<Pair<String, String>>, thinking: Boolean): String {
        requireReady()
        val h = handle
        check(h != 0L) { "No model loaded" }
        val roles = messages.map { it.first }.toTypedArray()
        val contents = messages.map { it.second }.toTypedArray()
        return LlamaJni.nativeFormatChat(h, systemPrompt, roles, contents, thinking)
    }

    /** Blocking generation loop. Call from a background thread. */
    override fun generate(
        prompt: String,
        params: SamplingParams,
        prefill: (Int, Int) -> Unit,
        onToken: (String) -> Unit,
    ): GenerateResult = runGeneration(prompt, params, onToken, prefill)

    /**
     * Continue generation from the current KV-cache state (no prompt feeding).
     * Used after flushing a speculative pre-warm draft; falls back to
     * [generate] if the native side reports an error.
     */
    override fun continueGenerate(
        params: SamplingParams,
        onToken: (String) -> Unit,
    ): GenerateResult = runGeneration(null, params, onToken)

    private fun runGeneration(
        prompt: String?,
        params: SamplingParams,
        onToken: (String) -> Unit,
        prefill: (Int, Int) -> Unit = { _, _ -> },
        argb: IntArray? = null,
        imageWidth: Int = 0,
        imageHeight: Int = 0,
    ): GenerateResult {
        requireReady()
        check(handle != 0L) { "No model loaded" }
        isGenerating = true
        return try {
            var error: String? = null
            val output = StringBuilder()
            var tokens = 0
            var tps = 0.0
            val cb = object : TokenCallback {
                override fun onPrefill(done: Int, total: Int) = prefill(done, total)
                override fun onToken(piece: String) {
                    output.append(piece)
                    tokens++
                    onToken(piece)
                }

                override fun onComplete(t: Int, rate: Double) {
                    tokens = t
                    tps = rate
                }

                override fun onError(message: String) {
                    error = message
                }
            }
            val stopArray = params.stopStrings.toTypedArray()
            val sampler = params.sampler.toDoubleArray()
            val status = when {
                prompt == null -> LlamaJni.nativeContinueGenerate(
                    handle, sampler, params.maxTokens, params.thinkingBudget, stopArray, cb,
                )
                argb != null -> LlamaJni.nativeVisionGenerate(
                    handle, prompt, sampler, params.maxTokens, params.thinkingBudget, stopArray, cb,
                    argb, imageWidth, imageHeight,
                )
                else -> LlamaJni.nativeGenerate(
                    handle, prompt, sampler, params.maxTokens, params.thinkingBudget, stopArray, cb,
                )
            }
            val m = metrics()
            val timing = ReplyTiming(m[5].toInt(), m[6], tokens, m[7], m[0], m[2].toInt(), m[3].toInt())
            GenerateResult(status, tokens, tps, output.toString(), error, timing)
        } finally {
            isGenerating = false
        }
    }
}
