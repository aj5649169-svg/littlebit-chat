package com.littlebit.chat.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Kotlin wrapper around the native LittleBit engine (libllama_jni.so).
 *
 * The engine runs llama.cpp in-process (patched with LittleBit Q1_0 + Arm
 * KleidiAI, GGML_NATIVE=OFF / GGML_OPENMP=OFF) — the same configuration as
 * the Termux binaries built by scripts/build-android.sh.
 *
 * Threading: [loadModel] and [generate] block the calling thread. Call them
 * from a background dispatcher (e.g. Dispatchers.Default); tokens stream back
 * through `onToken` on that same background thread. Only one of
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

    /**
     * Hardware facts for the adaptive plan (T41). Set once by the ViewModel.
     * [DeviceFacts.UNKNOWN] keeps every requested setting untouched, so an
     * unreadable device behaves exactly as before the planner existed.
     */
    @Volatile
    var deviceFacts: DeviceFacts = DeviceFacts.UNKNOWN

    /** The requested settings from the last [loadModel]; diagnostics only. */
    @Volatile
    var lastRequestedConfig: RequestedEngineConfig? = null
        private set

    /** The plan the last [loadModel] actually used; diagnostics only. */
    @Volatile
    var lastPlan: InferencePlan? = null
        private set

    /** The effective parameters confirmed by `llama_jni` after load/thread updates. */
    @Volatile
    var lastEffectiveConfig: EffectiveEngineConfig? = null
        private set

    @Volatile
    private var cachedCapabilities: BackendCapabilities? = null

    /** VIS-10: published only by [loadProjector]/[unloadProjector]/[unload]. */
    @Volatile private var projectorVision = false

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

    /** CHAT-04: true while a blocking native inference is inside the JNI call. */
    private val nativeUses = NativeUseGuard()

    override val hasActiveNativeCall: Boolean get() = nativeUses.inUse()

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
        // One canonical planner decides the effective settings (T41). It never
        // overrides anything without measured device facts, and the Rust core
        // and the Kotlin fallback return the same values.
        val requested = RequestedEngineConfig(
            contextSize = contextSize,
            threads = threads,
            gpuLayers = nGpuLayers,
            batch = batch,
            flashAttention = flash,
            kvQ8 = false,
        )
        lastRequestedConfig = requested
        val plan = InferencePlanner.plan(
            facts = deviceFacts,
            requestedThreads = threads,
            requestedBatch = batch,
            requestedGpuLayers = nGpuLayers,
            flashAttention = flash,
            kvQ8 = false,
            modelMib = runCatching { File(path).length() / (1024L * 1024L) }.getOrDefault(0L),
        )
        lastPlan = plan
        val h = LlamaJni.nativeLoadModel(
            path,
            contextSize,
            plan.threads,
            plan.batch,
            plan.gpuLayers,
            plan.flashAttention,
            plan.useMmap,
            plan.kvQ8,
            plan.microBatch,
            plan.prefillThreads,
            onProgress?.let { ProgressCallback(it) },
        )
        check(h != 0L) { "nativeLoadModel returned 0" }
        handle = h
        _loaded.value = true
        val effective = EffectiveEngineConfig.fromNative(LlamaJni.nativeEffectiveConfig(h))
        lastEffectiveConfig = effective
        return ModelInfo(
            description = LlamaJni.nativeModelDesc(h),
            sizeBytes = LlamaJni.nativeModelSizeBytes(h),
            fileType = LlamaJni.nativeModelFtype(h),
            gpuLayers = effective?.gpuLayers ?: LlamaJni.nativeModelGpuLayers(h),
            architecture = LlamaJni.nativeArchitecture(h),
            effectiveConfig = effective,
        )
    }

    override fun metrics(): DoubleArray {
        requireReady()
        return LlamaJni.nativeMetrics(handle)
    }

    /**
     * Effective backend, requested/effective GPU layers, quantization and the
     * Vulkan fallback reason for the offline diagnostics. Empty when no model
     * is loaded. Never contains a model path or prompt text.
     */
    fun backendDetail(): String = if (handle == 0L) "" else LlamaJni.nativeBackendDetail(handle)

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
        // nativeReset dereferences the handle. A distributed (Pocket Station)
        // turn formats its prompt with no local model loaded, so reset() must
        // be a no-op instead of a null-pointer crash in llama_jni.
        if (handle == 0L) return
        LlamaJni.nativeReset(handle)
    }

    override fun promptSize(prompt: String): Int {
        requireReady()
        return LlamaJni.nativePromptSize(handle, prompt)
    }

    override fun countTokens(text: String, parseSpecial: Boolean) =
        if (handle == 0L) 0 else LlamaJni.nativeCountTokens(handle, text, parseSpecial)

    override fun setThreads(threads: Int) {
        val h = handle
        if (h != 0L) {
            LlamaJni.nativeSetThreads(h, threads)
            lastEffectiveConfig = EffectiveEngineConfig.fromNative(LlamaJni.nativeEffectiveConfig(h))
        }
    }

    override fun setThreadPool(decodeThreads: Int, prefillThreads: Int) {
        val h = handle
        if (h != 0L) {
            LlamaJni.nativeSetThreadPool(h, decodeThreads, prefillThreads)
            lastEffectiveConfig = EffectiveEngineConfig.fromNative(LlamaJni.nativeEffectiveConfig(h))
        }
    }

    override fun effectiveConfig(): EffectiveEngineConfig? {
        val h = handle
        if (h == 0L) return null
        return EffectiveEngineConfig.fromNative(LlamaJni.nativeEffectiveConfig(h))
            ?.also { lastEffectiveConfig = it }
    }

    override fun capabilities(): BackendCapabilities {
        cachedCapabilities?.let { return it }
        if (initError != null) return BackendCapabilities()
        return runCatching {
            BackendCapabilities.fromNative(LlamaJni.nativeProbeCapabilities())
        }.getOrDefault(BackendCapabilities()).also { cachedCapabilities = it }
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

    /**
     * Frees the model, or defers the free to the last native use.
     *
     * CHAT-04: `llama_free` while a worker is still decoding is a use-after-free.
     * A free request during a use is remembered by [nativeUses] and executed
     * when that call returns, never under it.
     */
    @Synchronized override fun unload() {
        projectorVision = false
        if (!nativeUses.requestFree()) return
        try {
            freeNow()
        } finally {
            nativeUses.freeFinished()
        }
    }

    @Synchronized
    private fun freeNow() {
        val h = handle
        if (h == 0L) return
        clearDraft()
        LlamaJni.nativeUnload(h)
        handle = 0L
        lastEffectiveConfig = null
        _loaded.value = false
    }

    private inline fun <T> underNativeUse(block: () -> T): T {
        check(nativeUses.enter()) { "The model is being unloaded" }
        try {
            return block()
        } finally {
            if (nativeUses.exit()) {
                try {
                    freeNow()
                } finally {
                    nativeUses.freeFinished()
                }
            }
        }
    }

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
    ): GenerateResult = streamResult(params, onToken, prefill) { sampler, cb ->
        val stopArray = params.stopStrings.toTypedArray()
        if (prompt == null) {
            LlamaJni.nativeContinueGenerate(
                handle, sampler, params.maxTokens, params.thinkingBudget, stopArray, cb,
            )
        } else {
            LlamaJni.nativeGenerate(
                handle, prompt, sampler, params.maxTokens, params.thinkingBudget, stopArray, cb,
            )
        }
    }

    override fun loadProjector(path: String) {
        requireReady()
        val h = handle
        check(h != 0L) { "No model loaded" }
        // The native loader frees the previous projector before opening the new
        // one, so vision must read as unavailable until this load succeeds.
        projectorVision = false
        LlamaJni.nativeLoadProjector(h, path)
        projectorVision = LlamaJni.nativeProjectorSupportsVision(h)
    }

    /**
     * VIS-06: frees the projector without touching the text model.
     *
     * Runs under the ViewModel's engine mutex, which also serializes
     * [generateVision], so the native context cannot be freed mid-inference.
     */
    @Synchronized override fun unloadProjector() {
        projectorVision = false
        val h = handle
        if (h != 0L) LlamaJni.nativeUnloadProjector(h)
    }

    /**
     * VIS-10: answered from a cached flag instead of the native handle.
     *
     * Callers ask from Main while the inference thread may be replacing or
     * freeing the projector; reading `e->mtmd` natively from another thread was
     * a use-after-free. The flag is only published after a successful load and
     * cleared before a load, a removal or an unload.
     */
    override fun supportsVision(): Boolean = handle != 0L && projectorVision

    override fun generateVision(
        prompt: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
        params: SamplingParams,
        prefill: (Int, Int) -> Unit,
        onToken: (String) -> Unit,
    ): GenerateResult {
        requireReady()
        check(handle != 0L) { "No model loaded" }
        check(LlamaJni.nativeProjectorSupportsVision(handle)) {
            "No vision projector is loaded for this model"
        }
        return streamResult(params, onToken, prefill) { sampler, cb ->
            val stopArray = params.stopStrings.toTypedArray()
            LlamaJni.nativeGenerateVision(
                handle, prompt, rgb, width, height, sampler, params.maxTokens,
                params.thinkingBudget, stopArray, cb,
            )
        }
    }

    /**
     * Shared token-stream bookkeeping for text and image turns: collects the
     * generated text, records the timing snapshot and marks the engine busy for
     * the whole call so the coordinator never frees native state mid-inference.
     */
    private fun streamResult(
        params: SamplingParams,
        onToken: (String) -> Unit,
        prefill: (Int, Int) -> Unit,
        call: (DoubleArray, TokenCallback) -> Int,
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
            // Bracket the whole JNI generation: prompt eval, decode and the
            // metric read all touch native state that unload() must not free.
            val status = underNativeUse { call(params.sampler.toDoubleArray(), cb) }
            val m = underNativeUse { metrics() }
            val timing = ReplyTiming(m[5].toInt(), m[6], tokens, m[7], m[0], m[2].toInt(), m[3].toInt())
            GenerateResult(status, tokens, tps, output.toString(), error, timing)
        } finally {
            isGenerating = false
        }
    }
}
