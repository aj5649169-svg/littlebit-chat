package com.littlebit.chat.engine

/**
 * T44 structural + compatibility report, mirrored from `LbGgufReport` in
 * `ffi.rs`. `fileType` is `-1` when the header does not declare one.
 */
internal data class GgufReport(
    val status: Int,
    val flags: Int,
    val compat: Int,
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val tensorBytes: Long,
    val alignment: Int,
    val blockCount: Int,
    val contextLength: Int,
    val headCount: Int,
    val headCountKv: Int,
    val embeddingLength: Int,
    val fileType: Int,
    val tensorTypeCount: Int,
)

/**
 * Thin, null-safe bridge to the optional Rust policy core.
 *
 * The native library is the same `libllama_jni.so` the text engine already
 * loads; `rust_bridge.cpp` provides these symbols unconditionally, so no
 * `UnsatisfiedLinkError` can occur. When the Rust static library was not built
 * (a checkout without a Rust toolchain), every call returns `null`/`0` and
 * [isAvailable] is false — callers then use their Kotlin implementation.
 *
 * No state crosses this boundary: inputs are primitives, outputs are arrays.
 * Nothing here may throw except `OutOfMemoryError` from allocating the result.
 */
internal object RustCore {

    /** ABI this Kotlin build understands; must match `ffi::ABI_VERSION`. */
    const val ABI_VERSION = 0x0004_0200

    /**
     * True only when the library loaded and reports the exact ABI this build was
     * compiled against. A mismatch is treated as "unavailable" rather than
     * silently reading a different struct layout.
     */
    val isAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("llama_jni")
            nativeAbiVersion() == ABI_VERSION
        }.getOrDefault(false)
    }

    /** Human-readable state for diagnostics; never includes a path. */
    val status: String by lazy {
        if (isAvailable) "rust-core 4.2.0" else "rust-core unavailable (kotlin policy)"
    }

    /**
     * Ask the Rust planner for an effective plan.
     *
     * @return `{threads, prefillThreads, batch, microBatch, gpuLayers, notes, flags}`
     * or null when the core is unavailable. Zero `requested*` values mean "auto".
     */
    fun plan(
        bigCores: Int,
        littleCores: Int,
        totalRamMib: Long,
        availableRamMib: Long,
        vulkan: Boolean,
        thermal: Int,
        requestedThreads: Int,
        requestedBatch: Int,
        requestedGpuLayers: Int,
        flashAttention: Boolean,
        kvQ8: Boolean,
        modelMib: Long,
    ): IntArray? {
        if (!isAvailable) return null
        return runCatching {
            nativePlan(
                bigCores, littleCores, totalRamMib, availableRamMib, vulkan, thermal,
                requestedThreads, requestedBatch, requestedGpuLayers,
                flashAttention, kvQ8, modelMib,
            )
        }.getOrNull()
    }

    /** `{weights, kv, scratch, total}` bytes, or null when unavailable. */
    fun memoryEstimate(
        modelBytes: Long,
        layers: Int,
        kvHeads: Int,
        headDim: Int,
        context: Int,
        q8: Boolean,
        vulkan: Boolean,
    ): LongArray? {
        if (!isAvailable) return null
        return runCatching {
            nativeMemoryEstimate(modelBytes, layers, kvHeads, headDim, context, q8, vulkan)
        }.getOrNull()
    }

    /**
     * 0 for a structurally valid GGUF header window, a negative error code
     * otherwise. Returns 0 when the core is absent: a check that did not run
     * must never reject a model.
     */
    fun ggufStatus(headerBytes: ByteArray): Int {
        if (!isAvailable) return 0
        return runCatching { nativeGgufStatus(headerBytes) }.getOrDefault(0)
    }

    /**
     * T44: full structural and compatibility report for a header window.
     *
     * [fileSize] is the real file length, so a prefix that ends before the
     * metadata does is reported as `-7` (incomplete, inconclusive) rather than
     * `-2` (the file itself is truncated). Returns null when the core is absent.
     */
    fun ggufInspect(headerBytes: ByteArray, fileSize: Long, projector: Boolean): GgufReport? {
        if (!isAvailable) return null
        val raw = runCatching { nativeGgufInspect(headerBytes, fileSize, projector) }
            .getOrNull() ?: return null
        if (raw.size < 15) return null
        return GgufReport(
            status = raw[0].toInt(),
            flags = raw[1].toInt(),
            compat = raw[2].toInt(),
            version = raw[3].toInt(),
            tensorCount = raw[4],
            kvCount = raw[5],
            tensorBytes = raw[6],
            alignment = raw[7].toInt(),
            blockCount = raw[8].toInt(),
            contextLength = raw[9].toInt(),
            headCount = raw[10].toInt(),
            headCountKv = raw[11].toInt(),
            embeddingLength = raw[12].toInt(),
            fileType = raw[13].toInt(),
            tensorTypeCount = raw[14].toInt(),
        )
    }

    fun kvBytes(layers: Int, kvHeads: Int, headDim: Int, context: Int, q8: Boolean): Long {
        if (!isAvailable) return 0L
        return runCatching { nativeKvBytes(layers, kvHeads, headDim, context, q8) }.getOrDefault(0L)
    }

    /** `{prompt, notes, history, output, overflow, used}` or null. */
    fun windowPlan(
        window: Int,
        prompt: Int,
        notes: Int,
        reserve: Int,
        history: Int,
    ): IntArray? {
        if (!isAvailable) return null
        return runCatching { nativeWindowPlan(window, prompt, notes, reserve, history) }.getOrNull()
    }

    /**
     * Opens a native streaming splitter. Returns 0 when the core is absent, so a
     * caller keeps its own parser instead of reconstructing the algorithm here.
     */
    fun streamOpen(): Long {
        if (!isAvailable) return 0L
        return runCatching { nativeStreamNew() }.getOrDefault(0L)
    }

    fun streamClose(handle: Long) {
        if (handle == 0L) return
        runCatching { nativeStreamFree(handle) }
    }

    /**
     * Feeds one delta, returning `answer`, `reasoning` and the splitter state, or
     * null when the core is absent.
     */
    fun streamFeed(handle: Long, delta: String, streaming: Boolean): StreamChunk? {
        if (handle == 0L || (delta.isEmpty() && streaming)) return null
        val packed = runCatching { nativeStreamFeed(handle, delta.toByteArray(Charsets.UTF_8), streaming) }
            .getOrNull() ?: return null
        if (packed.size < 12) return null
        fun intAt(index: Int): Int =
            ((packed[index].toInt() and 0xFF) shl 24) or
                ((packed[index + 1].toInt() and 0xFF) shl 16) or
                ((packed[index + 2].toInt() and 0xFF) shl 8) or
                (packed[index + 3].toInt() and 0xFF)
        val answerLength = intAt(0)
        val reasoningLength = intAt(4)
        if (answerLength < 0 || reasoningLength < 0) return null
        if (12 + answerLength + reasoningLength > packed.size) return null
        val flags = packed[8].toInt()
        return StreamChunk(
            answer = String(packed, 12, answerLength, Charsets.UTF_8),
            reasoning = String(packed, 12 + answerLength, reasoningLength, Charsets.UTF_8),
            inReasoning = (flags and 1) != 0,
            reasoningClosed = (flags and 2) != 0,
            reasoningOpened = (flags and 4) != 0,
        )
    }

    /** One segment of a streamed reply, split into visible answer and reasoning. */
    data class StreamChunk(
        val answer: String,
        val reasoning: String,
        val inReasoning: Boolean,
        val reasoningClosed: Boolean,
        val reasoningOpened: Boolean,
    )

    // ---------------------------------------------------------------- ownership

    /** Rust replied "granted" to an ownership request. */
    const val OWNER_GRANTED = 0

    /** Rust replied "another lease owns the engine". */
    const val OWNER_BUSY = 1

    /** `null` engine ordinal reported by the core (no holder). */
    const val OWNER_NO_ENGINE = 0xFFFF

    /** Opens the process-wide ownership state, or 0 when the core is absent. */
    fun ownerOpen(): Long {
        if (!isAvailable) return 0L
        return runCatching { nativeOwnerNew() }.getOrDefault(0L)
    }

    fun ownerClose(handle: Long) {
        if (handle == 0L) return
        runCatching { nativeOwnerFree(handle) }
    }

    /** [OWNER_GRANTED], [OWNER_BUSY], or -1 when the bridge is unavailable. */
    fun ownerAcquire(handle: Long, engine: Int, token: String): Int =
        ownerCall(handle, engine, token) { h, e, t -> nativeOwnerAcquire(h, e, t) }

    /**
     * Native owner calls answer `1` for success and `0` for a refusal; `-1` means
     * the bridge could not be reached at all (no handle, or a JNI error).
     *
     * Only an exact `1` is success. Testing `!= 0` would read that `-1` error as
     * success, so a caller whose lease was never granted could believe it may
     * release the engine — the one mistake this class exists to prevent.
     */
    internal fun ownerFlag(code: Int): Boolean = code == 1

    fun ownerRelease(handle: Long, engine: Int, token: String): Boolean =
        ownerFlag(ownerCall(handle, engine, token) { h, e, t -> nativeOwnerRelease(h, e, t) })

    fun ownerBeginUse(handle: Long, engine: Int, token: String): Boolean =
        ownerFlag(ownerCall(handle, engine, token) { h, e, t -> nativeOwnerBeginUse(h, e, t) })

    fun ownerEndUse(handle: Long, engine: Int, token: String): Boolean =
        ownerFlag(ownerCall(handle, engine, token) { h, e, t -> nativeOwnerEndUse(h, e, t) })

    fun ownerOwns(handle: Long, engine: Int, token: String): Boolean =
        ownerFlag(ownerCall(handle, engine, token) { h, e, t -> nativeOwnerOwns(h, e, t) })

    private inline fun ownerCall(
        handle: Long,
        engine: Int,
        token: String,
        call: (Long, Int, ByteArray) -> Int,
    ): Int {
        if (handle == 0L) return -1
        return runCatching { call(handle, engine, token.toByteArray(Charsets.UTF_8)) }.getOrDefault(-1)
    }

    /** `{hasHolder, holderEngine, uses, lastDenied}`, or null when unavailable. */
    fun ownerState(handle: Long): IntArray? {
        if (handle == 0L) return null
        return runCatching { nativeOwnerState(handle) }.getOrNull()
    }

    /** The current lease token, or null when the engine is free. */
    fun ownerToken(handle: Long): String? {
        if (handle == 0L) return null
        val bytes = runCatching { nativeOwnerToken(handle) }.getOrNull() ?: return null
        return if (bytes.isEmpty()) null else String(bytes, Charsets.UTF_8)
    }

    fun ownerReset(handle: Long) {
        if (handle == 0L) return
        runCatching { nativeOwnerReset(handle) }
    }

    private external fun nativeOwnerNew(): Long

    private external fun nativeOwnerFree(handle: Long)

    private external fun nativeOwnerAcquire(handle: Long, engine: Int, token: ByteArray): Int

    private external fun nativeOwnerRelease(handle: Long, engine: Int, token: ByteArray): Int

    private external fun nativeOwnerBeginUse(handle: Long, engine: Int, token: ByteArray): Int

    private external fun nativeOwnerEndUse(handle: Long, engine: Int, token: ByteArray): Int

    private external fun nativeOwnerOwns(handle: Long, engine: Int, token: ByteArray): Int

    private external fun nativeOwnerState(handle: Long): IntArray?

    private external fun nativeOwnerToken(handle: Long): ByteArray?

    private external fun nativeOwnerReset(handle: Long)

    private external fun nativeStreamNew(): Long

    private external fun nativeStreamFree(handle: Long)

    private external fun nativeStreamFeed(handle: Long, delta: ByteArray, streaming: Boolean): ByteArray?

    private external fun nativeAbiVersion(): Int

    private external fun nativePlan(
        bigCores: Int,
        littleCores: Int,
        totalRamMib: Long,
        availableRamMib: Long,
        vulkan: Boolean,
        thermal: Int,
        requestedThreads: Int,
        requestedBatch: Int,
        requestedGpuLayers: Int,
        flashAttention: Boolean,
        kvQ8: Boolean,
        modelMib: Long,
    ): IntArray?

    private external fun nativeMemoryEstimate(
        modelBytes: Long,
        layers: Int,
        kvHeads: Int,
        headDim: Int,
        context: Int,
        q8: Boolean,
        vulkan: Boolean,
    ): LongArray?

    private external fun nativeGgufStatus(bytes: ByteArray): Int

    private external fun nativeGgufInspect(
        bytes: ByteArray,
        fileSize: Long,
        projector: Boolean,
    ): LongArray?

    private external fun nativeKvBytes(
        layers: Int,
        kvHeads: Int,
        headDim: Int,
        context: Int,
        q8: Boolean,
    ): Long

    private external fun nativeWindowPlan(
        window: Int,
        prompt: Int,
        notes: Int,
        reserve: Int,
        history: Int,
    ): IntArray?
}
