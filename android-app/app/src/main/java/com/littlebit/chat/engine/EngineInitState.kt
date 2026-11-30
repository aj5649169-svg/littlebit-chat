package com.littlebit.chat.engine

/**
 * Turns a native-engine startup failure into one short, readable line.
 *
 * `System.loadLibrary` reports a missing or unusable `libllama_jni.so` as
 * `UnsatisfiedLinkError`. When that happens inside a Kotlin object initializer
 * the JVM wraps it in `ExceptionInInitializerError` and every later access to
 * the object reports `NoClassDefFoundError`, so the banner would otherwise show
 * "Could not initialize class com.littlebit.chat.engine.LlamaJni" — or nothing,
 * because the error killed the inference thread before any UI could read it.
 *
 * [describe] follows those wrappers to the throwable that actually failed and
 * returns a single line for the chat error banner. Pure Kotlin (no `android.*`),
 * so it is covered by the JVM tests.
 */
object EngineInitState {

    /** Every native-startup banner starts with this, so it is easy to recognize. */
    const val PREFIX = "Native engine unavailable"

    /** Fallback when the failure carries no message of its own. */
    const val MISSING_LIBRARY = "libllama_jni.so could not be loaded on this device."

    /**
     * REG-06: a Kotlin/`init` failure is not a missing `.so`.
     *
     * `ExceptionInInitializerError` and `NoClassDefFoundError` also wrap a
     * failed `System.loadLibrary`, but only after [unwrap] followed the cause.
     * When there is no cause left, the initializer itself failed and the banner
     * must not send the user looking for a native library that is present.
     */
    const val INITIALIZATION_FAILED = "the native bridge failed to initialize."

    private const val SECURITY = "This build is not allowed to load the native engine."
    private const val MEMORY = "Not enough memory to start the native engine."
    private const val MAX_REASON = 180
    private const val MAX_DEPTH = 8

    /**
     * Follows wrapper causes (`ExceptionInInitializerError` and friends) until a
     * throwable that explains itself. Stops on a self-reference or after
     * [MAX_DEPTH] hops, so a malformed cause chain cannot loop forever.
     *
     * `ExceptionInInitializerError` is read through [ExceptionInInitializerError.getException]
     * because that field is the one every runtime populates; its `cause` is not
     * guaranteed to be set.
     */
    fun unwrap(error: Throwable): Throwable {
        var current = error
        repeat(MAX_DEPTH) {
            val next = when (val c = current) {
                is ExceptionInInitializerError -> c.exception ?: c.cause
                else -> c.cause
            } ?: return current
            if (next === current) return current
            current = next
        }
        return current
    }

    /**
     * `"Native engine unavailable: <reason>"`. Never blank and never just a
     * class name: init/link wrappers use the shared library line, and a plain
     * throwable falls back to its own type.
     */
    fun describe(error: Throwable): String {
        val root = unwrap(error)
        val detail = root.message?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_REASON)
        val reason = when (root) {
            // A genuine loader failure keeps the dlopen text, which names the
            // library and the reason the linker refused it.
            is UnsatisfiedLinkError -> detail ?: MISSING_LIBRARY
            // The wrapper's own message names a class and its cause is gone:
            // the Kotlin side failed to construct the bridge. This is not
            // evidence that the .so is missing.
            is ExceptionInInitializerError, is NoClassDefFoundError -> INITIALIZATION_FAILED
            is LinkageError -> detail ?: INITIALIZATION_FAILED
            is SecurityException -> detail ?: SECURITY
            is OutOfMemoryError -> MEMORY
            else -> detail ?: root.javaClass.name.substringAfterLast('.')
        }
        return "$PREFIX: $reason"
    }

    /**
     * The banner line for [error]. Link/init failures and memory exhaustion get
     * the start-up explanation; everything else keeps its own message, so an
     * ordinary "No model loaded" is not relabelled as a native failure.
     */
    fun readable(error: Throwable): String =
        if (error is LinkageError || error is OutOfMemoryError) describe(error)
        else error.message?.trim()?.takeIf { it.isNotEmpty() } ?: describe(error)
}
