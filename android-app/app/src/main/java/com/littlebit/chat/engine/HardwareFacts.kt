package com.littlebit.chat.engine

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * What the device actually is, as far as the adaptive planner is concerned
 * (Testing 4.0 / T41).
 *
 * Every field is measured or absent; nothing is inferred from a marketing name.
 * `isUsable` gates the whole policy: on a device whose topology or RAM could not
 * be read, [InferencePlanner] leaves the user's requested settings untouched
 * rather than guessing.
 */
enum class GpuFamily(val code: Int, val label: String) {
    NONE(0, "none"),
    MALI(1, "mali"),
    ADRENO(2, "adreno"),
    OTHER(3, "other"),
    ;

    companion object {
        fun fromCode(code: Int): GpuFamily = entries.firstOrNull { it.code == code } ?: NONE
    }
}

/** Native CPU SIMD and Vulkan backend capabilities reported by libllama_jni. */
data class BackendCapabilities(
    val hasVulkan: Boolean = false,
    val gpuFamily: GpuFamily = GpuFamily.NONE,
    val neon: Boolean = false,
    val dotprod: Boolean = false,
    val i8mm: Boolean = false,
    val sve: Boolean = false,
) {
    companion object {
        fun fromNative(values: IntArray?): BackendCapabilities {
            if (values == null || values.size < 6) return BackendCapabilities()
            val hasVulkan = values[0] != 0
            val family = if (hasVulkan) GpuFamily.fromCode(values[1]) else GpuFamily.NONE
            return BackendCapabilities(
                hasVulkan = hasVulkan,
                gpuFamily = family,
                neon = values[2] != 0,
                dotprod = values[3] != 0,
                i8mm = values[4] != 0,
                sve = values[5] != 0,
            )
        }
    }
}

data class DeviceFacts(
    val bigCores: Int = 0,
    val littleCores: Int = 0,
    val totalRamMib: Long = 0,
    val availableRamMib: Long = 0,
    val vulkan: Boolean = false,
    /** 0 = none, 1 = warm, 2 = severe, 3 = critical (Android thermal state). */
    val thermal: Int = 0,
    val gpuFamily: GpuFamily = if (vulkan) GpuFamily.OTHER else GpuFamily.NONE,
) {
    val cores: Int get() = (bigCores + littleCores).coerceAtLeast(1)

    /** True only when the topology and RAM were both read successfully. */
    val isUsable: Boolean get() = cores >= 2 && totalRamMib > 0

    companion object {
        val UNKNOWN = DeviceFacts()
    }
}

/** Reads device facts through supported APIs. Never throws. */
object HardwareFacts {

    /** Cores within this fraction of the fastest clock are "big". */
    private const val BIG_CORE_RATIO = 0.85

    /**
     * Reads complete CPU topology, RAM and thermal measurements.
     * [capabilities] comes from the native GGML backend/CPU probe; when omitted,
     * [vulkanAvailable] sets basic GPU readiness cleanly.
     */
    fun read(
        context: Context,
        vulkanAvailable: Boolean = false,
        capabilities: BackendCapabilities? = null,
    ): DeviceFacts {
        val frequencies = readMaxFrequencies()
        val fallback = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val (big, little) = topology(frequencies, fallback)
        val memory = readMemory(context)
        val hasVulkan = capabilities?.hasVulkan ?: vulkanAvailable
        val family = when {
            capabilities != null -> if (capabilities.hasVulkan) capabilities.gpuFamily else GpuFamily.NONE
            vulkanAvailable -> GpuFamily.OTHER
            else -> GpuFamily.NONE
        }
        return DeviceFacts(
            bigCores = big,
            littleCores = little,
            totalRamMib = memory.first,
            availableRamMib = memory.second,
            vulkan = hasVulkan,
            thermal = readThermalLevel(context),
            gpuFamily = family,
        )
    }

    /**
     * Refreshes only volatile execution-boundary measurements (free RAM and
     * thermal pressure), keeping static CPU topology and probed backend flags.
     */
    fun refreshDynamic(
        context: Context,
        base: DeviceFacts,
        capabilities: BackendCapabilities? = null,
    ): DeviceFacts {
        if (!base.isUsable) {
            return read(context, base.vulkan, capabilities)
        }
        val memory = readMemory(context)
        val hasVulkan = capabilities?.hasVulkan ?: base.vulkan
        val family = when {
            capabilities != null -> if (capabilities.hasVulkan) capabilities.gpuFamily else GpuFamily.NONE
            else -> base.gpuFamily
        }
        return base.copy(
            totalRamMib = if (memory.first > 0L) memory.first else base.totalRamMib,
            availableRamMib = memory.second,
            vulkan = hasVulkan,
            thermal = readThermalLevel(context),
            gpuFamily = family,
        )
    }

    internal fun readThermalLevel(context: Context): Int = runCatching {
        val signal = ThermalGuard.read(context)
        if (signal.thermalStatus >= 4) return@runCatching 3
        when (ThermalGuard.classify(signal.thermalStatus, signal.headroom)) {
            ThermalGuard.Level.SEVERE -> 2
            ThermalGuard.Level.WARM -> 1
            ThermalGuard.Level.NONE -> 0
        }
    }.getOrDefault(0)

    /**
     * Splits [maxFreqsKhz] into performance and efficiency cores.
     *
     * Exposed for tests: a device with no readable cpufreq table falls back to
     * `fallbackCores` performance cores and no efficiency cores, which is the
     * conservative reading (it does not invent slow cores that would lower the
     * thread ceiling).
     */
    internal fun topology(maxFreqsKhz: List<Long>, fallbackCores: Int): Pair<Int, Int> {
        val usable = maxFreqsKhz.filter { it > 0 }
        if (usable.isEmpty()) return fallbackCores.coerceAtLeast(1) to 0
        val fastest = usable.max()
        val threshold = (fastest * BIG_CORE_RATIO).toLong()
        val big = usable.count { it >= threshold }
        val little = usable.size - big
        return big.coerceAtLeast(1) to little
    }

    /** Parses `/sys/devices/system/cpu/present` ranges such as `0-7` or `0-3,4-7`. */
    internal fun parseCpuPresentCount(present: String?): Int {
        val text = present?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        var maxIndex = -1
        for (part in text.split(',')) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val bounds = token.split('-')
            val hi = bounds.last().trim().toIntOrNull() ?: continue
            if (hi > maxIndex) maxIndex = hi
        }
        return if (maxIndex >= 0) (maxIndex + 1).coerceAtMost(32) else 0
    }

    /**
     * Reads `cpuinfo_max_freq` (falling back to `scaling_max_freq`) across all
     * present CPUs without aborting early when an individual core is offline.
     */
    private fun readMaxFrequencies(): List<Long> {
        val present = runCatching {
            File("/sys/devices/system/cpu/present").takeIf { it.isFile }?.readText()
        }.getOrNull()
        val limit = maxOf(
            parseCpuPresentCount(present),
            Runtime.getRuntime().availableProcessors().coerceIn(1, 32),
            16,
        )
        val frequencies = ArrayList<Long>(limit)
        for (cpu in 0 until limit) {
            val infoFile = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq")
            val scalingFile = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_max_freq")
            val value = readLongFile(infoFile) ?: readLongFile(scalingFile)
            if (value != null && value > 0L) frequencies += value
        }
        return frequencies
    }

    private fun readLongFile(file: File): Long? = runCatching {
        file.takeIf { it.isFile }?.readText()?.trim()?.toLong()
    }.getOrNull()

    private fun readMemory(context: Context): Pair<Long, Long> = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java)
            ?: return@runCatching 0L to 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val mib = 1024L * 1024L
        (info.totalMem / mib) to (info.availMem / mib)
    }.getOrDefault(0L to 0L)
}
