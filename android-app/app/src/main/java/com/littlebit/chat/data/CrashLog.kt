package com.littlebit.chat.data

/**
 * Formats the uncaught-exception breadcrumb shown under Settings.
 *
 * The header must contain real newlines: an escaped `\n` written from a Kotlin
 * string shows up literally in the Settings card, which made the log unreadable.
 *
 * v2.0.0 crash triage (`STAB-04`) also needs to know *which* build crashed and
 * *why*, so the header carries the app version, flavor, device, Android level
 * and the cause chain. A release build with R8 used to report only
 * `ExceptionInInitializerError` with no build identity and no library name.
 */
object CrashLog {
    fun format(
        threadName: String,
        timestampMillis: Long,
        trace: String,
        /** Ordered label/value pairs written under `Time:`; blank values are skipped. */
        metadata: Map<String, String> = emptyMap(),
        /** [causeChain] output, or blank when the throwable has no causes. */
        causeChain: String = "",
    ): String {
        val header = buildString {
            append("Thread: ").append(threadName).append('\n')
            append("Time: ").append(timestampMillis).append('\n')
            metadata.forEach { (label, value) ->
                if (value.isNotBlank()) append(label).append(": ").append(value).append('\n')
            }
            if (causeChain.isNotBlank()) append("Cause chain: ").append(causeChain).append('\n')
            append('\n')
        }
        return header + normalize(trace).trimEnd('\n') + '\n'
    }

    /**
     * `A -> B -> C` for every cause hop.
     *
     * `ExceptionInInitializerError` carries the throwable that actually failed
     * in [ExceptionInInitializerError.getException], which is not always wired
     * as `cause`, so that field is preferred — this is the line that names
     * `UnsatisfiedLinkError` and the missing `libllama_jni.so` on a release
     * build. Cycles and over-long chains terminate.
     */
    fun causeChain(error: Throwable): String {
        val names = ArrayList<String>()
        var current: Throwable? = error
        var hops = 0
        while (current != null && hops < MAX_CHAIN) {
            val throwable = current
            names.add(label(throwable))
            val next = when (throwable) {
                is ExceptionInInitializerError -> throwable.exception ?: throwable.cause
                else -> throwable.cause
            }
            if (next === throwable) break
            current = next
            hops++
        }
        return names.joinToString(SEPARATOR)
    }

    /**
     * Build/device identity for the header.
     *
     * Pure Kotlin on purpose: `android.os.Build` values are passed in, so the
     * formatting is covered by the JVM tests.
     */
    fun deviceMetadata(
        versionName: String,
        versionCode: Int,
        flavor: String,
        manufacturer: String,
        model: String,
        release: String,
        sdk: Int,
    ): Map<String, String> = linkedMapOf(
        "Version" to "$versionName ($versionCode)",
        "Flavor" to flavor,
        "Device" to listOf(manufacturer.trim(), model.trim()).filter { it.isNotEmpty() }.joinToString(" "),
        "Android" to "$release (API $sdk)",
    )

    private fun label(throwable: Throwable): String {
        val name = throwable.javaClass.simpleName.ifBlank { throwable.javaClass.name }
        val message = throwable.message?.trim()?.replace('\n', ' ')?.take(MAX_LABEL_MESSAGE)
        return if (message.isNullOrEmpty()) name else "$name: $message"
    }

    /**
     * v1.2.0 wrote escaped `\n` / `\r\n` / `\t` sequences next to real
     * newlines, which showed up literally in the Settings card. Normalize both
     * forms so old and new logs read the same, then drop trailing spaces and
     * long blank runs without touching genuine stack-trace indentation.
     */
    fun normalize(raw: String): String = raw
        .replace("\r\n", "\n")
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace(Regex("[ \t]+\n"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")

    private const val SEPARATOR = " -> "
    private const val MAX_CHAIN = 8
    private const val MAX_LABEL_MESSAGE = 160
}
