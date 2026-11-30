package com.littlebit.chat.ui

/**
 * Names the exact gate that stops a composer tap from reaching generation.
 *
 * `STAB-00` on the Realme P3 Ultra: tapping **Send** with `Qwen3 8B` loaded at
 * `Context 0 / 512` rippled the button and did nothing at all — no bubble, no
 * reply, no crash log, no banner. The cause was a stack of bare `return`
 * guards (`send()` → `if (busy) return`, `sendFrom()` → `return false`,
 * `benchmark()` → `if (busy || !isLoaded) return`) that reported nothing, so a
 * stuck `busy` flag was indistinguishable from a dead button.
 *
 * This object has no Android or Compose types: the ViewModel feeds it one
 * snapshot and shows [Decision.message] when a tap is refused. Every branch
 * either proceeds or explains itself, so a silent no-op cannot come back.
 */
object SendGuard {

    /** The single reason a send did or did not start. */
    enum class Gate {
        READY,
        /** Nothing is loaded, but a remembered model can be reloaded first. */
        RELOAD,
        EMPTY,
        NO_MODEL,
        LOADING,
        RAM_DIALOG,
        GENERATING,
        SUMMARIZING,
        BENCHMARKING,
        IMAGE_STUDIO,

        /** REG-04: an A/B run owns the shared native engine. */
        PROMPT_LAB,

        /** REG-07-01: an explicit disk KV save owns the engine until it returns. */
        KV_SAVE,
    }

    /**
     * One observation of the composer, the engine and every other owner of the
     * shared native engine. All flags default to the idle value so a caller can
     * describe only what it knows.
     */
    data class Snapshot(
        val hasDraft: Boolean,
        val modelLoaded: Boolean,
        val modelRemembered: Boolean = false,
        val cloudReady: Boolean = false,
        /** `/calc 2+2` works with no model at all. */
        val calculatorOnly: Boolean = false,
        val generating: Boolean = false,
        val summarizing: Boolean = false,
        val benchmarking: Boolean = false,
        val studioBusy: Boolean = false,
        val loading: Boolean = false,
        val ramDialog: Boolean = false,
        /** REG-04: the Prompt Lab holds the engine until its native call returns. */
        val promptLab: Boolean = false,
        /** REG-07-01: a manual sidecar write is in flight. */
        val kvSaving: Boolean = false,
    )

    data class Decision(val gate: Gate, val message: String? = null) {
        /** True when the tap must reach generation (RELOAD loads first). */
        val proceeds: Boolean get() = gate == Gate.READY || gate == Gate.RELOAD
    }

    /**
     * Busy gates are checked before the draft: a disabled-looking composer with
     * text in it is exactly the reported bug, so it must still explain itself.
     */
    fun decide(snapshot: Snapshot): Decision {
        if (snapshot.generating) {
            return Decision(
                Gate.GENERATING,
                "A reply is still streaming. Tap Stop to end it, then send.",
            )
        }
        if (snapshot.summarizing) {
            return Decision(
                Gate.SUMMARIZING,
                "Older turns are folding into memory. Cancel it from the summary row, then send.",
            )
        }
        if (snapshot.benchmarking) {
            return Decision(
                Gate.BENCHMARKING,
                "A benchmark is running. Wait for it to finish, then send.",
            )
        }
        if (snapshot.studioBusy) {
            return Decision(
                Gate.IMAGE_STUDIO,
                "Image Studio is still rendering. Cancel or finish it there, then send.",
            )
        }
        if (snapshot.promptLab) {
            return Decision(
                Gate.PROMPT_LAB,
                "The Prompt Lab is running. Cancel it there, then send.",
            )
        }
        if (snapshot.kvSaving) {
            return Decision(
                Gate.KV_SAVE,
                "Saving the KV cache to disk. Send again when the save finishes.",
            )
        }
        if (snapshot.loading) {
            return Decision(
                Gate.LOADING,
                "A model is still loading. Wait for the loading row to finish, then send.",
            )
        }
        if (snapshot.ramDialog) {
            return Decision(
                Gate.RAM_DIALOG,
                "The RAM warning is open. Choose how to load the model, then send.",
            )
        }
        if (!snapshot.hasDraft) return Decision(Gate.EMPTY)
        if (snapshot.cloudReady || snapshot.modelLoaded || snapshot.calculatorOnly) {
            return Decision(Gate.READY)
        }
        if (snapshot.modelRemembered) return Decision(Gate.RELOAD)
        return Decision(
            Gate.NO_MODEL,
            "No model is loaded. Open Model Hub to load a GGUF, or use /calc for arithmetic.",
        )
    }

    /**
     * Why the **Benchmark…** button cannot run, or null when it can.
     *
     * The benchmark reloads the model on the requested backend and then
     * restores it, so a missing path or a busy engine has to be reported
     * instead of dropped.
     */
    fun benchmarkBlocker(
        hasModel: Boolean,
        hasPath: Boolean,
        generating: Boolean = false,
        summarizing: Boolean = false,
        benchmarking: Boolean = false,
        studioBusy: Boolean = false,
        loading: Boolean = false,
        ramDialog: Boolean = false,
        promptLab: Boolean = false,
        kvSaving: Boolean = false,
    ): String? = when {
        !hasModel -> "Load a model before running a benchmark."
        !hasPath -> "This model has no reusable file path. Reload it from Model Hub, then benchmark."
        generating -> "A reply is still streaming. Tap Stop, then benchmark."
        summarizing -> "Older turns are folding into memory. Cancel it from the summary row, then benchmark."
        benchmarking -> "A benchmark is already running."
        studioBusy -> "Image Studio is still rendering. Finish or cancel it, then benchmark."
        promptLab -> "The Prompt Lab is running. Cancel it there, then benchmark."
        kvSaving -> "The KV cache is saving to disk. Wait for it to finish, then benchmark."
        loading -> "A model is still loading. Wait for it to finish, then benchmark."
        ramDialog -> "The RAM warning is open. Choose how to load the model, then benchmark."
        else -> null
    }
}
