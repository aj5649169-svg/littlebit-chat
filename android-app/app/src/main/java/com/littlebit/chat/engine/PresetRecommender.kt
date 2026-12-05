package com.littlebit.chat.engine

import com.littlebit.chat.data.RamBudgetEstimator.FitTier

/**
 * Runtime candidate presets (Testing 4.0 / T48). Each one is a set of caps the
 * [InferencePlanner] can only lower, never raise, so a preset cannot override
 * the RAM and thermal back-off the planner already applies.
 */
enum class CandidatePreset(val id: String, val threadCap: Int, val batchCap: Int, val gpuAllowed: Boolean) {
    LOW_POWER("low_power", 2, 128, false),
    BALANCED("balanced", 4, 256, true),
    THROUGHPUT("throughput", 8, 512, true);

    companion object {
        fun fromId(id: String?): CandidatePreset? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Pure preset selection from measured facts. No Android types, so it is unit
 * tested on the JVM.
 */
object PresetRecommender {

    /** Thermal status at or above this value (coarse Android "severe") forces the low-power preset. */
    private const val THERMAL_SEVERE = 2

    /** Minimum core count before the throughput preset is considered. */
    private const val THROUGHPUT_MIN_CORES = 6

    /**
     * Returns the preset for these facts, or null when the facts are not usable
     * (topology or RAM unread). Null means "leave the user's settings untouched",
     * matching [InferencePlanner]'s fail-closed policy.
     */
    fun recommend(facts: DeviceFacts, fit: FitTier): CandidatePreset? {
        if (!facts.isUsable) return null
        return when {
            facts.thermal >= THERMAL_SEVERE -> CandidatePreset.LOW_POWER
            fit == FitTier.HIGH_STUTTER -> CandidatePreset.LOW_POWER
            fit == FitTier.NEAR_SWAP || facts.thermal > 0 -> CandidatePreset.BALANCED
            facts.cores >= THROUGHPUT_MIN_CORES -> CandidatePreset.THROUGHPUT
            else -> CandidatePreset.BALANCED
        }
    }

    /**
     * Identity of the hardware a profile was measured on. A change in cores,
     * RAM class or GPU availability produces a different key and invalidates
     * stored profiles. RAM is bucketed to 512 MiB so normal free-memory noise
     * does not churn the key (only total RAM is used).
     */
    fun hardwareKey(facts: DeviceFacts): String =
        "b${facts.bigCores}l${facts.littleCores}r${facts.totalRamMib / RAM_BUCKET_MIB}v${if (facts.vulkan) 1 else 0}"

    /**
     * Full invalidation identity combining hardware topology/GPU family,
     * requested backend/offload configuration and engine version so stale
     * persisted tuning profiles never carry across updates or setting changes.
     */
    fun profileHardwareKey(
        facts: DeviceFacts,
        backendTag: String,
        configTag: String,
        engineVersion: String,
    ): String = "${hardwareKey(facts)}g${facts.gpuFamily.code}|$backendTag|$configTag|$engineVersion"

    /**
     * Ensures a persisted profile can never raise execution caps above live
     * thermal or RAM safety limits.
     */
    fun clampToSafety(stored: CandidatePreset?, liveSafety: CandidatePreset?): CandidatePreset? = when {
        stored == null -> liveSafety
        liveSafety == null -> stored
        else -> CandidatePreset.entries[minOf(stored.ordinal, liveSafety.ordinal)]
    }

    /** Applies the active preset's GPU gate without discarding user preferences on healthy tiers. */
    fun applyGpuGate(requestedGpuLayers: Int, preset: CandidatePreset?): Int =
        if (preset?.gpuAllowed == false) 0 else requestedGpuLayers

    /** Identity of a model file: its name and exact size. */
    fun modelKey(fileName: String, fileBytes: Long): String = "$fileName|$fileBytes"

    private const val RAM_BUCKET_MIB = 512L
}
