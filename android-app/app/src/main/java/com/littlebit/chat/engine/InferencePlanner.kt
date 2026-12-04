package com.littlebit.chat.engine

/**
 * Effective native-engine settings for one load (Testing 4.0 / T41).
 *
 * One canonical owner: [InferencePlanner]. When the Rust core is present it
 * makes the decision (see `rust/littlebit-core/src/device.rs`); otherwise the
 * Kotlin fallback below produces the same values, so a build without a Rust
 * toolchain behaves identically. Both paths are pure and unit-tested.
 */
data class InferencePlan(
    val threads: Int,
    val prefillThreads: Int,
    val batch: Int,
    val microBatch: Int,
    val gpuLayers: Int,
    val notes: Int,
    val flashAttention: Boolean,
    val useMmap: Boolean,
    val kvQ8: Boolean,
) {
    /** True when the plan matches what the user asked for. */
    val isUnchanged: Boolean get() = notes == 0

    /** One line for the offline diagnostics panel; no paths, no prompts. */
    fun describe(requested: RequestedEngineConfig? = null, effective: EffectiveEngineConfig? = null): String = buildString {
        append("plan: ").append(threads).append(" decode ").append(prefillThreads)
        append(" prefill · batch ").append(batch).append(" u").append(microBatch)
        append(" · ").append(gpuLayers).append(" GPU layers")
        if (notes != 0) append(" · adjusted")
        if (requested != null) {
            append(" | req: ").append(requested.threads).append(" thr · ").append(requested.gpuLayers).append(" GPU")
        }
        if (effective != null) {
            append(" | eff: ").append(effective.decodeThreads).append(" decode ")
            append(effective.prefillThreads).append(" prefill · ").append(effective.kvCacheType)
            if (effective.flashAttention) append(" · FA")
        }
    }

    companion object {
        const val NOTE_THREADS_CLAMPED = 1 shl 0
        const val NOTE_BATCH_CLAMPED = 1 shl 1
        const val NOTE_LOW_RAM_BACKOFF = 1 shl 2
        const val NOTE_THERMAL_BACKOFF = 1 shl 3
        const val NOTE_GPU_DISABLED_NO_VULKAN = 1 shl 4
        const val NOTE_GPU_REDUCED_FOR_RAM = 1 shl 5
        const val NOTE_MMAP_DISABLED_LOW_RAM = 1 shl 6

        const val FLAG_FLASH_ATTENTION = 1 shl 0
        const val FLAG_MMAP = 1 shl 1
        const val FLAG_KV_Q8 = 1 shl 2

        internal fun fromNative(values: IntArray): InferencePlan? {
            if (values.size != 7) return null
            val flags = values[6]
            return InferencePlan(
                threads = values[0].coerceAtLeast(1),
                prefillThreads = values[1].coerceAtLeast(1),
                batch = values[2].coerceAtLeast(1),
                microBatch = values[3].coerceAtLeast(1),
                gpuLayers = values[4],
                notes = values[5],
                flashAttention = flags and FLAG_FLASH_ATTENTION != 0,
                useMmap = flags and FLAG_MMAP != 0,
                kvQ8 = flags and FLAG_KV_Q8 != 0,
            )
        }
    }
}

object InferencePlanner {

    const val MAX_THREADS = 8
    const val MIN_BATCH = 64
    const val MAX_BATCH = 1024
    const val MAX_MICRO_BATCH = 128
    const val LOW_RAM_MIB = 3_072L
    const val LOW_AVAIL_RAM_MIB = 1_536L
    const val DEFAULT_BATCH = 512

    /**
     * Computes the plan used for a model load.
     *
     * An unusable [DeviceFacts] (topology or RAM unreadable) means "do not
     * override the user": the request is returned unchanged so behaviour on an
     * unknown device is exactly what it was before T41.
     */
    fun plan(
        facts: DeviceFacts,
        requestedThreads: Int,
        requestedBatch: Int,
        requestedGpuLayers: Int,
        flashAttention: Boolean,
        kvQ8: Boolean,
        modelMib: Long,
    ): InferencePlan {
        if (facts.isUsable) {
            RustCore.plan(
                bigCores = facts.bigCores,
                littleCores = facts.littleCores,
                totalRamMib = facts.totalRamMib,
                availableRamMib = facts.availableRamMib,
                vulkan = facts.vulkan,
                thermal = facts.thermal,
                requestedThreads = requestedThreads,
                requestedBatch = requestedBatch,
                requestedGpuLayers = requestedGpuLayers,
                flashAttention = flashAttention,
                kvQ8 = kvQ8,
                modelMib = modelMib,
            )?.let { native -> InferencePlan.fromNative(native)?.let { return it } }
        }
        return fallback(
            facts, requestedThreads, requestedBatch, requestedGpuLayers,
            flashAttention, kvQ8, modelMib,
        )
    }

    /** True when the device is cool and has enough headroom for speculative prewarm. */
    fun allowSpeculativePrewarm(facts: DeviceFacts, highMemoryPressure: Boolean): Boolean =
        !highMemoryPressure &&
            facts.thermal == 0 &&
            (facts.availableRamMib == 0L || facts.availableRamMib >= LOW_AVAIL_RAM_MIB)

    /**
     * Kotlin mirror of `device::plan` in the Rust core.
     *
     * Kept byte-for-byte equivalent in behaviour; `InferencePlannerTest` and the
     * shared `t41_policy_vectors.csv` fixture pin the numbers so any drift fails CI.
     */
    internal fun fallback(
        facts: DeviceFacts,
        requestedThreads: Int,
        requestedBatch: Int,
        requestedGpuLayers: Int,
        flashAttention: Boolean,
        kvQ8: Boolean,
        modelMib: Long,
    ): InferencePlan {
        if (!facts.isUsable) {
            val threads = if (requestedThreads > 0) requestedThreads else 4
            val batch = if (requestedBatch > 0) requestedBatch else DEFAULT_BATCH
            return InferencePlan(
                threads = threads,
                prefillThreads = threads,
                batch = batch,
                microBatch = minOf(batch, MAX_MICRO_BATCH),
                gpuLayers = requestedGpuLayers,
                notes = 0,
                flashAttention = flashAttention,
                useMmap = true,
                kvQ8 = kvQ8,
            )
        }

        var notes = 0
        val cores = facts.cores
        val usable = if (cores >= 4) cores - 1 else cores
        val ceiling = usable.coerceIn(1, MAX_THREADS)

        val autoDecode = if (facts.bigCores >= 2 && facts.littleCores > 0) {
            minOf(facts.bigCores, ceiling)
        } else {
            ceiling
        }
        val wantedThreads = if (requestedThreads == 0) autoDecode else requestedThreads
        var threads = wantedThreads.coerceIn(1, ceiling)
        if (threads != wantedThreads) notes = notes or InferencePlan.NOTE_THREADS_CLAMPED

        val wantedBatch = if (requestedBatch == 0) DEFAULT_BATCH else requestedBatch
        var batch = wantedBatch.coerceIn(MIN_BATCH, MAX_BATCH)
        if (batch != wantedBatch) notes = notes or InferencePlan.NOTE_BATCH_CLAMPED

        val lowTotalRam = facts.totalRamMib in 1 until LOW_RAM_MIB
        val memoryPressured = lowTotalRam || (facts.availableRamMib in 1 until LOW_AVAIL_RAM_MIB)
        if (memoryPressured) {
            notes = notes or InferencePlan.NOTE_LOW_RAM_BACKOFF
            batch = maxOf(batch / 2, MIN_BATCH)
        }

        var microBatch = minOf(batch, if (memoryPressured) 64 else MAX_MICRO_BATCH)
        var prefillThreads = if (facts.thermal == 0 && !memoryPressured) {
            maxOf(ceiling, threads)
        } else {
            threads
        }

        when {
            facts.thermal == 1 -> {
                notes = notes or InferencePlan.NOTE_THERMAL_BACKOFF
                val warmCap = facts.bigCores.coerceIn(2, 4)
                if (threads > warmCap) threads = warmCap
                prefillThreads = threads
                batch = minOf(batch, 256)
                microBatch = minOf(microBatch, 64, batch)
            }
            facts.thermal >= 2 -> {
                notes = notes or InferencePlan.NOTE_THERMAL_BACKOFF
                if (threads > 2) threads = maxOf(threads / 2, 2)
                if (facts.thermal >= 3) threads = minOf(threads, 2)
                prefillThreads = threads
                batch = minOf(batch, if (facts.thermal >= 3) MIN_BATCH else 128)
                microBatch = minOf(microBatch, 64, batch)
            }
        }

        val gpuLayers = when {
            !facts.vulkan || requestedGpuLayers <= 0 -> {
                if (!facts.vulkan && requestedGpuLayers > 0) notes = notes or InferencePlan.NOTE_GPU_DISABLED_NO_VULKAN
                0
            }
            facts.thermal >= 3 -> 0
            wouldExhaustMemory(facts, modelMib) -> {
                notes = notes or InferencePlan.NOTE_GPU_REDUCED_FOR_RAM
                0
            }
            else -> requestedGpuLayers
        }

        val useMmap = !(lowTotalRam && modelMib > facts.totalRamMib * 2)
        if (!useMmap) notes = notes or InferencePlan.NOTE_MMAP_DISABLED_LOW_RAM

        return InferencePlan(
            threads = threads,
            prefillThreads = prefillThreads,
            batch = batch,
            microBatch = microBatch,
            gpuLayers = gpuLayers,
            notes = notes,
            flashAttention = flashAttention && facts.thermal < 2,
            useMmap = useMmap,
            kvQ8 = kvQ8 || memoryPressured,
        )
    }

    private fun wouldExhaustMemory(facts: DeviceFacts, modelMib: Long): Boolean {
        val available = if (facts.availableRamMib > 0) facts.availableRamMib else facts.totalRamMib
        if (available == 0L) return false
        val needed = modelMib * 115 / 100 + 320
        return needed > available * 3 / 4
    }
}

/**
 * Thermal hysteresis gate: escalation to higher thermal states happens
 * immediately, whereas relaxation waits for consecutive cool polls.
 */
class ThermalHysteresis(
    private val requiredCoolPolls: Int = REQUIRED_COOL_POLLS,
) {
    var effectiveThermal: Int = 0
        private set
    private var coolStreak: Int = 0

    fun update(rawThermal: Int): Int {
        val clamped = rawThermal.coerceAtLeast(0)
        if (clamped >= effectiveThermal) {
            effectiveThermal = clamped
            coolStreak = 0
        } else {
            coolStreak++
            if (coolStreak >= requiredCoolPolls) {
                effectiveThermal = clamped
                coolStreak = 0
            }
        }
        return effectiveThermal
    }

    fun reset() {
        effectiveThermal = 0
        coolStreak = 0
    }

    companion object {
        const val REQUIRED_COOL_POLLS = 2
    }
}
