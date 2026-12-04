package com.littlebit.chat.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.littlebit.chat.data.RamBudgetEstimator

/**
 * T45: one place that reads Android's live memory state for a native role.
 *
 * The decision itself stays pure in [RamBudgetEstimator.admit]; this object
 * only supplies measured numbers, so the policy remains unit-testable.
 */
internal object MemoryPressure {

    data class Snapshot(val totalBytes: Long, val availBytes: Long, val lowMemory: Boolean)

    fun read(context: Context): Snapshot {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return Snapshot(0L, 0L, false)
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return Snapshot(info.totalMem, info.availMem, info.lowMemory)
    }

    fun admit(
        context: Context,
        role: RamBudgetEstimator.Role,
        extraBytes: Long,
    ): RamBudgetEstimator.Admission {
        val snapshot = read(context)
        // The speech bundles map beside the chat model, so the projected
        // footprint must include what the process already holds.
        val resident = runCatching {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss.toLong() * 1024L
        }.getOrDefault(0L)
        return RamBudgetEstimator.admit(
            role = role,
            extraBytes = extraBytes,
            totalRamBytes = snapshot.totalBytes,
            availRamBytes = snapshot.availBytes,
            lowMemory = snapshot.lowMemory,
            residentBytes = resident,
        )
    }
}
