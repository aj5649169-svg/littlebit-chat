package com.littlebit.chat.studio

/**
 * IMG-00-G: the image JNI library is loaded through one guarded path.
 *
 * The old `init { System.loadLibrary("sd_jni") }` ran on first touch and let a
 * raw `UnsatisfiedLinkError` / `ExceptionInInitializerError` escape — the same
 * class of crash the LLM bridge already fixed. It also left a failed load
 * permanently poisoned with no readable reason. This keeps the external
 * declarations private, so every caller gets either a loaded library or an
 * actionable [IllegalStateException].
 */
internal object SdNative {

    @Volatile
    private var state = State.UNLOADED

    @Volatile
    private var failure: String? = null

    private enum class State { UNLOADED, LOADED, FAILED }

    private fun ensureLoaded() {
        if (state == State.LOADED) return
        synchronized(this) {
            when (state) {
                State.LOADED -> return
                State.FAILED -> throw IllegalStateException(failure ?: "Image engine unavailable.")
                State.UNLOADED -> {
                    try {
                        System.loadLibrary("sd_jni")
                        state = State.LOADED
                    } catch (t: Throwable) {
                        val message = buildString {
                            append("Image engine unavailable: ")
                            append(t.javaClass.simpleName)
                            t.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
                        }
                        failure = message
                        state = State.FAILED
                        throw IllegalStateException(message, t)
                    }
                }
            }
        }
    }

    /** True once the library loaded successfully; never throws. */
    val available: Boolean
        get() = runCatching { ensureLoaded(); true }.getOrDefault(false)

    /** Readable load failure, when there is one. */
    fun loadFailure(): String? = failure

    fun prepare() {
        ensureLoaded()
        nativePrepare()
    }

    fun status(): String {
        ensureLoaded()
        return nativeStatus()
    }

    /** phase, step, total, requested, attempt, samplingStarted — see [ImageProgress]. */
    fun progress(): IntArray {
        ensureLoaded()
        return nativeProgress()
    }

    fun cancel() {
        if (state != State.LOADED) return
        nativeCancel()
    }

    /** Last native MNN error message, or an empty string. */
    fun lastError(): String {
        if (state != State.LOADED) return failure.orEmpty()
        return nativeLastError()
    }

    /** Cancels active work and releases the cached native context. */
    fun unload() {
        if (state != State.LOADED) return
        nativeUnload()
    }

    /** True while a native render still owns an `native image session`. */
    fun rendering(): Boolean {
        if (state != State.LOADED) return false
        return nativeRendering()
    }

    /** Backend resolved for the current/last attempt ("CPU" or "GPU"). */
    fun backend(): String {
        if (state != State.LOADED) return "unknown"
        return nativeBackend()
    }

    /** Truthful backend plan for this device, before a context is created. */
    fun backendPlan(): String {
        if (state != State.LOADED) return "unknown"
        return runCatching { nativeBackendPlan() }.getOrDefault("unknown")
    }

    /** "resident" or "disk-lowram": the RAM-validated parameter profile. */
    fun profile(): String {
        if (state != State.LOADED) return "unknown"
        return runCatching { nativeProfile() }.getOrDefault("unknown")
    }

    /** Backend selection: "auto", "cpu" or "gpu". */
    fun setBackend(value: String) {
        ensureLoaded()
        nativeSetBackend(value)
    }

    fun render(
        files: Array<String>,
        prompt: String,
        negative: String,
        width: Int,
        height: Int,
        steps: Int,
        strength: Float,
        seed: Long,
        turbo: Boolean,
        photo: ByteArray?,
        mask: ByteArray?,
    ): ByteArray {
        ensureLoaded()
        val pixels = nativeRender(
            files, prompt, negative, width, height, steps, strength, seed, turbo,
            photo, mask,
        )
        check(pixels.size == width * height * 3) {
            "Image engine returned ${pixels.size} bytes for ${width}x${height}."
        }
        return pixels
    }

    private external fun nativePrepare()
    private external fun nativeStatus(): String
    private external fun nativeProgress(): IntArray
    private external fun nativeCancel()
    private external fun nativeLastError(): String
    private external fun nativeUnload()
    private external fun nativeRendering(): Boolean
    private external fun nativeBackend(): String
    private external fun nativeBackendPlan(): String
    private external fun nativeProfile(): String
    private external fun nativeSetBackend(value: String)
    private external fun nativeRender(
        files: Array<String>,
        prompt: String,
        negative: String,
        width: Int,
        height: Int,
        steps: Int,
        strength: Float,
        seed: Long,
        turbo: Boolean,
        photo: ByteArray?,
        mask: ByteArray?,
    ): ByteArray
}
