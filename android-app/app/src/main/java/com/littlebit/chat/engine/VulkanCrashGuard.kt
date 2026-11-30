package com.littlebit.chat.engine

import java.io.File
import java.io.FileOutputStream

/**
 * Last-resort guard for a Vulkan driver that terminates the process instead of
 * returning an error.
 *
 * A marker is written and fsynced before native model load / prefill / decode,
 * then removed after the native call returns cleanly. If the driver kills the
 * process the marker survives; the next launch consumes it, forces the CPU
 * backend for this app process, and shows a non-fatal notice.
 *
 * Pure file operations so the recovery decision is JVM-testable.
 */
object VulkanCrashGuard {

    const val FILE_NAME = "vulkan-inflight.marker"

    fun marker(directory: File): File = File(directory, FILE_NAME)

    /** Atomically writes and fsyncs the in-flight marker. */
    fun arm(directory: File, detail: String) {
        runCatching {
            directory.mkdirs()
            val target = marker(directory)
            val temp = File(directory, "$FILE_NAME.tmp")
            FileOutputStream(temp).use { out ->
                out.write(detail.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    /** Removes the marker after a clean native return. */
    fun clear(directory: File) {
        runCatching { marker(directory).delete() }
    }

    /**
     * Returns the previous marker text and removes it. Null means the last
     * process did not leave a Vulkan call in flight.
     */
    fun consume(directory: File): String? {
        val file = marker(directory)
        if (!file.isFile) return null
        val detail = runCatching { file.readText() }.getOrNull()
        file.delete()
        return detail?.takeIf { it.isNotBlank() } ?: "Vulkan call did not return"
    }
}
