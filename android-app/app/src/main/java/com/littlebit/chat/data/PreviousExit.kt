package com.littlebit.chat.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.File

/**
 * Recovers why the *previous* process ended, from `ActivityManager`.
 *
 * A SIGSEGV inside a native library (the MNN image render on this device) kills
 * the process without running Kotlin `catch` blocks or an uncaught handler, so
 * the only trustworthy evidence is what the platform recorded. Android 11+
 * exposes it through `getHistoricalProcessExitReasons`; the reason, the native
 * library/description, the importance and the age are reduced to one
 * content-free line and kept in `filesDir/diagnostics/previous-exit.log`.
 *
 * The formatting is pure Kotlin so it is covered by the JVM tests; only
 * [readPrevious] touches the framework.
 */
object PreviousExit {

    const val FILE_NAME = "previous-exit.log"

    /**
     * `ApplicationExitInfo` reason codes (API 30+). Kept as literals so the
     * mapping is unit-testable without the Android framework stubs.
     */
    private val REASONS = mapOf(
        0 to "UNKNOWN",
        1 to "EXIT_SELF",
        2 to "SIGNALED",
        3 to "LOW_MEMORY",
        4 to "CRASH",
        5 to "CRASH_NATIVE",
        6 to "ANR",
        7 to "INITIALIZATION_FAILURE",
        8 to "PERMISSION_CHANGE",
        9 to "EXCESSIVE_RESOURCE_USAGE",
        10 to "USER_REQUESTED",
        11 to "USER_STOPPED",
        12 to "DEPENDENCY_DIED",
        13 to "OTHER",
        14 to "FREEZER",
        15 to "PACKAGE_STATE_CHANGE",
        16 to "PACKAGE_UPDATED",
    )

    /** One previous-process death, already reduced to content-free fields. */
    data class Record(
        val reasonCode: Int,
        val description: String,
        val importance: Int,
        val pssKb: Long,
        val timestampMs: Long,
    )

    fun reasonLabel(code: Int): String = REASONS[code] ?: "UNKNOWN($code)"

    /** A native crash is the case [Diagnostics] must never lose. */
    fun isNativeCrash(record: Record): Boolean = record.reasonCode == REASON_CRASH_NATIVE

    /**
     * Deaths the user should hear about. A swipe-away or a package update is a
     * normal end; a crash, a native crash or an ANR is not, and the previous
     * process could not say so itself.
     */
    fun isFatal(record: Record): Boolean = record.reasonCode in FATAL_REASONS

    /**
     * One line for the diagnostics trace and the exit log, e.g.
     * `reason=CRASH_NATIVE code=5 importance=100 detail=libsd_jni.so pssMb=1820 age=3m`.
     */
    fun format(record: Record, processStartWallMs: Long): String = buildString {
        append("reason=").append(reasonLabel(record.reasonCode))
        append(" code=").append(record.reasonCode)
        if (record.importance != 0) append(" importance=").append(record.importance)
        val detail = DiagnosticTrace.sanitize(record.description)
        if (detail.isNotBlank()) append(" detail=").append(detail)
        if (record.pssKb > 0L) append(" pssMb=").append(record.pssKb / 1024L)
        if (record.timestampMs in 1 until processStartWallMs) {
            append(" age=").append(ageLabel(processStartWallMs - record.timestampMs))
        }
    }

    /** Compact age so the line stays one screen wide. */
    fun ageLabel(deltaMs: Long): String = when {
        deltaMs < 0L -> "unknown"
        deltaMs < 60_000L -> "${deltaMs / 1000L}s"
        deltaMs < 3_600_000L -> "${deltaMs / 60_000L}m"
        deltaMs < 86_400_000L -> "${deltaMs / 3_600_000L}h"
        else -> "${deltaMs / 86_400_000L}d"
    }

    /**
     * Reads the newest exit reason that predates this process, writes the
     * formatted line to [FILE_NAME] and returns it. Null when the platform has
     * no record (first launch after install, Android 10, or a permission
     * refusal) — never throws.
     */
    fun recover(context: Context): String? = recoverAll(context)?.line

    /** [recover] plus the record it was built from, so a caller can classify it. */
    fun recoverAll(context: Context): Recovery? {
        val record = readPrevious(context) ?: return null
        val line = format(record, processStartWallMs())
        persist(context.filesDir, line)
        return Recovery(line, record)
    }

    /** The formatted line with the record behind it. */
    data class Recovery(val line: String, val record: Record)

    private fun readPrevious(context: Context): Record? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val manager = runCatching { context.getSystemService(ActivityManager::class.java) }.getOrNull()
            ?: return null
        val startWall = processStartWallMs()
        val exits = runCatching {
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 4)
        }.getOrNull().orEmpty()
        val exit = exits.firstOrNull { it.timestamp in 1 until startWall } ?: return null
        return Record(
            reasonCode = exit.reason,
            description = runCatching { exit.description }.getOrNull().orEmpty(),
            importance = runCatching { exit.importance }.getOrDefault(0),
            pssKb = runCatching { exit.pss.toLong() }.getOrDefault(0L),
            timestampMs = exit.timestamp,
        )
    }

    /** Wall-clock instant this process started, derived from the monotonic clock. */
    private fun processStartWallMs(): Long =
        System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartUptimeMillis())

    fun file(filesDir: File): File = File(File(filesDir, "diagnostics"), FILE_NAME)

    /** Overwrites the stored line: only the latest previous exit matters. */
    fun persist(filesDir: File, line: String) {
        runCatching {
            val target = file(filesDir)
            target.parentFile?.mkdirs()
            target.writeText(line + "\n")
        }
    }

    /** Stored line from an earlier launch, or null. */
    fun stored(filesDir: File): String? =
        runCatching { file(filesDir).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    fun clear(filesDir: File) {
        runCatching { file(filesDir).delete() }
    }

    /** Matches `ApplicationExitInfo.REASON_CRASH_NATIVE`. */
    private const val REASON_CRASH_NATIVE = 5

    /** `REASON_CRASH` (4), `REASON_CRASH_NATIVE` (5), `REASON_ANR` (6). */
    private val FATAL_REASONS = setOf(4, 5, 6)
}
