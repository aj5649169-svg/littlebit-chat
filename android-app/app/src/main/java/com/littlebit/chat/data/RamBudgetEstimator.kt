package com.littlebit.chat.data

import java.util.Locale

/**
 * Pre-load memory estimate for a local GGUF.
 *
 * A Pixel 6a (6 GB) loading `Gemma 4 E2B Q4` at 4K peaked at 3.61 GB RSS and
 * pushed the kernel into `kswapd0` thrashing (84k major page faults), freezing
 * `system_server`. The weights are mapped and repacked, the KV cache is fully
 * reserved when the context is created, and Vulkan adds driver buffers — so the
 * decision has to be made *before* `llama_model_load_*` runs.
 *
 * v1.3.1 recalibration: the first guard compared the estimate against
 * `availMem`, which excludes reclaimable page cache. A healthy 12 GB phone with
 * 5.4 GB free (a 5.9 GB estimate, ~52 % of total RAM) was therefore declared
 * "Not enough free RAM" even though the same load ran at 16K in v1.3.0. The
 * primary gate is now `totalMem`; `availMem` only escalates a warning on
 * small devices or when the shortfall is severe *and* the model is large.
 *
 * Pure Kotlin: no Android imports, fully unit-testable.
 */
object RamBudgetEstimator {

    enum class Risk { SAFE, TIGHT, DANGER }

    /** Honest device-fit tiers for the Crisp Obsidian-Amber RAM card. */
    enum class FitTier(val label: String) {
        SMOOTH("Smooth on this device"),
        NEAR_SWAP("Near swap limit"),
        HIGH_STUTTER("High stutter risk"),
    }

    /** Safe headroom is a little under half of physical RAM (45–50%). */
    const val SAFE_HEADROOM_FRACTION = 0.47
    const val SMOOTH_MAX = 0.40
    const val NEAR_SWAP_MAX = 0.55

    /** Weights grow ~15 % once llama.cpp repacks tensors into anonymous memory. */
    const val WEIGHT_OVERHEAD = 1.15

    /** Vulkan driver + command buffers + staging for a fully offloaded model. */
    const val VULKAN_OVERHEAD_BYTES = 320L * 1024 * 1024

    /** F16 KV cache cost per token for a small GQA model (roughly 128 KiB). */
    const val KV_BYTES_PER_TOKEN = 128L * 1024

    /** Q8_0 KV cache is about half of F16 (scales + 8-bit data). */
    const val KV_BYTES_PER_TOKEN_Q8 = 68L * 1024

    /** TIGHT once the estimate passes 62 % of *total* RAM. */
    const val TIGHT_TOTAL = 0.62

    /** DANGER once the estimate passes 75 % of *total* RAM. */
    const val DANGER_TOTAL = 0.75

    /**
     * A low `availMem` reading is only a warning when the model is also large
     * (> 55 % of total RAM) and the reclaimable headroom is short by 40 %.
     * Android page cache means a raw "free" figure understates what is usable,
     * so it must never block a 12 GB phone at ~52 % of total RAM.
     */
    const val AVAIL_SECONDARY_TOTAL = 0.55
    const val AVAIL_SECONDARY_FRACTION = 0.60

    /** On 6.5 GB-or-smaller phones, 55 % of total RAM already warrants a warning. */
    const val SMALL_DEVICE_TOTAL = 0.55

    /** Phones at or below this much RAM get a 2K default context. */
    const val SMALL_DEVICE_BYTES = (6.5 * 1024 * 1024 * 1024).toLong()

    data class Budget(
        val estimateBytes: Long,
        val totalBytes: Long,
        val availBytes: Long,
        val risk: Risk,
        val kvCacheBytes: Long,
        /** RAM the outgoing model releases, credited back before the risk check. */
        val creditedBytes: Long = 0L,
    ) {
        /** "3.6 GB" style text for the dialog. */
        fun estimateText(): String = gb(estimateBytes)
        fun totalText(): String = gb(totalBytes)
        fun availText(): String = gb(availBytes)

        /** Estimate after the outgoing model is unloaded. */
        fun effectiveBytes(): Long = (estimateBytes - creditedBytes).coerceAtLeast(0L)

        /** `Estimated ~3.6 GB vs 2.1 GB free (5.6 GB total RAM)` */
        fun summary(): String =
            "Estimated ~${estimateText()} vs ${availText()} free (${totalText()} total RAM)"
    }

    fun gb(bytes: Long): String =
        String.format(Locale.ROOT, "%.1f GB", bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))

    /** Total RAM the app may use without pushing the kernel toward swap. */
    fun safeHeadroomBytes(totalBytes: Long): Long =
        (totalBytes.coerceAtLeast(0L) * SAFE_HEADROOM_FRACTION).toLong()

    /** Classifies an estimate as a fraction of physical RAM. */
    fun fitTier(estimateBytes: Long, totalBytes: Long): FitTier {
        val total = totalBytes.coerceAtLeast(1L)
        val fraction = estimateBytes.coerceAtLeast(0L).toDouble() / total
        return when {
            fraction < SMOOTH_MAX -> FitTier.SMOOTH
            fraction <= NEAR_SWAP_MAX -> FitTier.NEAR_SWAP
            else -> FitTier.HIGH_STUTTER
        }
    }

    data class DeviceFit(
        val tier: FitTier,
        val estimateBytes: Long,
        val totalBytes: Long,
        val safeHeadroomBytes: Long,
    ) {
        val fractionOfTotal: Float
            get() = (estimateBytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)

        val fractionOfHeadroom: Float
            get() = (estimateBytes.toFloat() / safeHeadroomBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)

        val readout: String
            get() = "${gb(estimateBytes)} / ${gb(safeHeadroomBytes)} safe headroom"
    }

    fun deviceFit(estimateBytes: Long, totalBytes: Long): DeviceFit = DeviceFit(
        tier = fitTier(estimateBytes, totalBytes),
        estimateBytes = estimateBytes.coerceAtLeast(0L),
        totalBytes = totalBytes.coerceAtLeast(0L),
        safeHeadroomBytes = safeHeadroomBytes(totalBytes),
    )

    fun kvCacheBytes(nCtx: Int, q8Kv: Boolean = false): Long =
        nCtx.coerceAtLeast(0).toLong() * if (q8Kv) KV_BYTES_PER_TOKEN_Q8 else KV_BYTES_PER_TOKEN

    fun estimate(
        modelFileBytes: Long,
        nCtx: Int,
        useVulkan: Boolean,
        totalRamBytes: Long,
        availRamBytes: Long,
        lowMemory: Boolean = false,
        q8Kv: Boolean = false,
        currentlyLoadedModelBytes: Long = 0L,
    ): Budget {
        val kv = kvCacheBytes(nCtx, q8Kv)
        val weights = (modelFileBytes.coerceAtLeast(0) * WEIGHT_OVERHEAD).toLong()
        val vulkan = if (useVulkan) VULKAN_OVERHEAD_BYTES else 0L
        val estimate = weights + kv + vulkan
        val total = totalRamBytes.coerceAtLeast(1L)
        val avail = availRamBytes.coerceAtLeast(1L)
        // Loading a replacement unloads the current model first, so its resident
        // bytes are available again. Never credit more than the new estimate.
        val credited = currentlyLoadedModelBytes.coerceIn(0L, estimate)
        val effective = estimate - credited
        val ofTotal = effective.toDouble() / total
        val smallDevice = totalRamBytes in 1..SMALL_DEVICE_BYTES
        val availAfterReclaim = avail + credited
        // Secondary signal only: see AVAIL_SECONDARY_* above.
        val availRisk =
            (smallDevice && (ofTotal > SMALL_DEVICE_TOTAL || effective > availAfterReclaim)) ||
                (ofTotal > AVAIL_SECONDARY_TOTAL &&
                    availAfterReclaim < (effective * AVAIL_SECONDARY_FRACTION).toLong())
        val risk = when {
            lowMemory -> Risk.DANGER
            ofTotal > DANGER_TOTAL -> Risk.DANGER
            ofTotal > TIGHT_TOTAL -> Risk.TIGHT
            availRisk -> Risk.TIGHT
            else -> Risk.SAFE
        }
        return Budget(estimate, totalRamBytes, availRamBytes, risk, kv, credited)
    }

    /**
     * Three-way pre-load gate (`STAB-02`).
     *
     * The dialog only asked "is this SAFE?", so the worst case — an estimate at
     * or above the device's physical RAM — reached `llama_model_load_*` and let
     * the kernel's low-memory killer end the process with no explanation.
     * [BLOCK_CRITICAL_OOM] is refused before any allocation; [WARN_NEAR_LIMIT]
     * keeps the existing dialog with its "Load anyway" escape hatch.
     */
    enum class LoadGate { SAFE, WARN_NEAR_LIMIT, BLOCK_CRITICAL_OOM }

    data class LoadDecision(
        val gate: LoadGate,
        val budget: Budget,
        /** Why it was refused or flagged, plus what the user can do; null when SAFE. */
        val message: String?,
    ) {
        val mayLoad: Boolean get() = gate != LoadGate.BLOCK_CRITICAL_OOM
    }

    /**
     * Classifies [budget] for a load.
     *
     * Unknown RAM (`totalBytes <= 0`, a stripped test image) is never treated as
     * critical: refusing every load because the number is missing would be
     * worse than the risk it guards.
     */
    fun loadGate(budget: Budget): LoadDecision {
        if (budget.totalBytes <= 0L) return LoadDecision(LoadGate.SAFE, budget, null)
        val needed = budget.effectiveBytes()
        if (needed >= budget.totalBytes) {
            return LoadDecision(
                LoadGate.BLOCK_CRITICAL_OOM,
                budget,
                "This load needs ~${budget.estimateText()} but the device has " +
                    "${budget.totalText()} total RAM, so Android would kill the app mid-load. " +
                    "Pick a smaller quantization, load at 1K context, or turn Vulkan off.",
            )
        }
        if (budget.risk == Risk.SAFE) return LoadDecision(LoadGate.SAFE, budget, null)
        return LoadDecision(
            LoadGate.WARN_NEAR_LIMIT,
            budget,
            "Close other apps before loading, or load at a smaller context / on CPU.",
        )
    }

    /** First launch on a 6 GB-class phone: keep the safe 2K context. */
    fun isSmallDevice(totalRamBytes: Long): Boolean = totalRamBytes in 1..SMALL_DEVICE_BYTES

    /** Context the dialog recommends when the estimate is TIGHT or DANGER. */
    fun safeContext(current: Int): Int = minOf(current, 2048)

    /**
     * Largest power-of-two context at or below [requested] whose estimate fits
     * the device's safe headroom. The floor is 512 tokens: a model that cannot
     * fit even there is rejected by the RAM dialog rather than silently OOMing.
     *
     * On a 5 GB phone a 4.7 GB Qwen3 8B file still needs the guard, but a 2K
     * default context can now be reduced before `llama_context` reserves the KV
     * cache. Explicit user context choices are never passed through this helper.
     */
    fun safeLoadContext(
        modelFileBytes: Long,
        requested: Int,
        useVulkan: Boolean,
        totalRamBytes: Long,
        availRamBytes: Long,
        lowMemory: Boolean = false,
        q8Kv: Boolean = false,
    ): Int {
        val fallback = requested.coerceIn(512, 32_768)
        // ActivityManager can be unavailable in a stripped test/emulator image.
        // Never cap every load just because RAM could not be measured.
        if (totalRamBytes <= 0L) return fallback
        val target = safeHeadroomBytes(totalRamBytes)
        var candidate = fallback
        while (candidate > 512) {
            val estimate = estimate(
                modelFileBytes = modelFileBytes,
                nCtx = candidate,
                useVulkan = useVulkan,
                totalRamBytes = totalRamBytes,
                availRamBytes = availRamBytes,
                lowMemory = lowMemory,
                q8Kv = q8Kv,
            ).estimateBytes
            if (estimate <= target) return candidate
            candidate = (candidate / 2).coerceAtLeast(512)
        }
        return candidate
    }

    // ------------------------------------------------------------- T45 roles

    /** Every native role that can allocate beside the chat model. */
    enum class Role { TEXT, PREWARM, BENCHMARK, VISION, IMAGE, TTS, ASR }

    /** Fixed native overhead per role, on top of the model or bundle file. */
    fun roleOverheadBytes(role: Role): Long = when (role) {
        Role.IMAGE -> 512L * 1024 * 1024
        Role.TTS -> 384L * 1024 * 1024
        Role.ASR -> 320L * 1024 * 1024
        else -> 0L
    }

    data class Admission(
        val allowed: Boolean,
        val reason: String?,
        val neededBytes: Long,
        val headroomBytes: Long,
    )

    /** Idle work (pre-warm/benchmark) needs a small free-RAM floor. */
    const val IDLE_HEADROOM_FRACTION = 0.06

    /** A single allocation may not push the process past this share of RAM. */
    const val ROLE_CEILING_FRACTION = 0.92

    /**
     * T45: whether [role] may allocate [extraBytes] right now.
     *
     * Unknown RAM is never treated as critical (same rule as [loadGate]). A
     * role that reuses the loaded context ([Role.PREWARM], [Role.BENCHMARK])
     * passes `extraBytes = 0` and is only refused when Android reports low
     * memory or the free-RAM floor is gone. A role that maps a new model passes
     * its file size and is refused when it cannot fit in the reclaimable
     * headroom. [currentlyLoadedBytes] is credited when the caller has already
     * unloaded, or is about to unload, the chat model.
     */
    fun admit(
        role: Role,
        extraBytes: Long,
        totalRamBytes: Long,
        availRamBytes: Long,
        lowMemory: Boolean,
        residentBytes: Long = 0L,
        currentlyLoadedBytes: Long = 0L,
    ): Admission {
        val total = totalRamBytes.coerceAtLeast(0L)
        val avail = availRamBytes.coerceAtLeast(0L)
        val needed = extraBytes.coerceAtLeast(0L) + roleOverheadBytes(role)
        if (total <= 0L) return Admission(true, null, needed, avail)
        if (lowMemory) {
            return Admission(
                false,
                "Android is low on memory. Close other apps, then try again.",
                needed,
                avail,
            )
        }
        if (needed == 0L) {
            val floor = (total * IDLE_HEADROOM_FRACTION).toLong()
            val free = avail + currentlyLoadedBytes.coerceAtLeast(0L)
            return if (free < floor) {
                Admission(false, "Not enough free RAM for background work right now.", needed, free)
            } else {
                Admission(true, null, needed, free)
            }
        }
        val reclaimable = avail + currentlyLoadedBytes.coerceAtLeast(0L)
        // The outgoing model is already inside `residentBytes`; credit it once,
        // not twice, when projecting the post-allocation footprint.
        val projected = (residentBytes.coerceAtLeast(0L) - currentlyLoadedBytes.coerceAtLeast(0L))
            .coerceAtLeast(0L) + needed
        return when {
            needed > reclaimable -> Admission(
                false,
                "This needs about ${gb(needed)} but only ${gb(reclaimable)} is available. " +
                    "Close other apps or pick a smaller model.",
                needed,
                reclaimable,
            )
            projected > (total * ROLE_CEILING_FRACTION).toLong() -> Admission(
                false,
                "This would push the app past ${(ROLE_CEILING_FRACTION * 100).toInt()}% of the " +
                    "device's RAM. Close other apps or pick a smaller model.",
                needed,
                reclaimable,
            )
            else -> Admission(true, null, needed, reclaimable)
        }
    }
}
