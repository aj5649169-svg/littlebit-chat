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
data class DeviceFacts(
    val bigCores: Int = 0,
    val littleCores: Int = 0,
    val totalRamMib: Long = 0,
    val availableRamMib: Long = 0,
    val vulkan: Boolean = false,
    /** 0 = none, 1 = warm, 2 = severe (coarse Android thermal status). */
    val thermal: Int = 0,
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
     * @param vulkanAvailable the result of the app's existing backend probe;
     *        this object never claims a GPU capability on its own.
     */
    fun read(context: Context, vulkanAvailable: Boolean): DeviceFacts {
        val frequencies = readMaxFrequencies()
        val fallback = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val (big, little) = topology(frequencies, fallback)
        val memory = readMemory(context)
        val thermal = runCatching {
            when (ThermalGuard.read(context).thermalStatus) {
                in 4..Int.MAX_VALUE -> 2
                3 -> 2
                2 -> 1
                else -> 0
            }
        }.getOrDefault(0)
        return DeviceFacts(
            bigCores = big,
            littleCores = little,
            totalRamMib = memory.first,
            availableRamMib = memory.second,
            vulkan = vulkanAvailable,
            thermal = thermal,
        )
    }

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

    /** Reads `cpuinfo_max_freq` for cpu0..cpuN until a core has no entry. */
    private fun readMaxFrequencies(): List<Long> {
        val frequencies = ArrayList<Long>(8)
        for (cpu in 0 until 16) {
            val file = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq")
            val value = runCatching { file.takeIf { it.isFile }?.readText()?.trim()?.toLong() }.getOrNull()
            if (value == null) break
            frequencies += value
        }
        return frequencies
    }

    private fun readMemory(context: Context): Pair<Long, Long> = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java)
            ?: return@runCatching 0L to 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val mib = 1024L * 1024L
        (info.totalMem / mib) to (info.availMem / mib)
    }.getOrDefault(0L to 0L)
}
