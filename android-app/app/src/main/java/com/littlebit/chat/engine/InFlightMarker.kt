package com.littlebit.chat.engine

import java.io.File
import java.io.FileOutputStream

/**
 * Persistent "a native call was in flight" breadcrumb.
 *
 * Some native paths can terminate the process instead of returning an error:
 * a Mali Vulkan driver ([VulkanCrashGuard]) and, on the MNN Stable Diffusion
 * path, an unchecked `_Split` in the CFG batch. A Kotlin `catch` never runs for
 * those, so the only evidence left behind is a fsynced marker file. It is armed
 * before the native call and removed after the call returns, so a marker found
 * by the next process means *that* call killed the previous one.
 *
 * Pure file operations, so the decision is JVM-testable.
 */
object InFlightMarker {

    /** Marker for the MNN image render, which has its own recovery notice. */
    const val IMAGE_RENDER = "image-render-inflight.marker"

    fun file(directory: File, name: String): File = File(directory, name)

    /** Atomically writes and fsyncs the in-flight marker. */
    fun arm(directory: File, name: String, detail: String) {
        runCatching {
            directory.mkdirs()
            val target = file(directory, name)
            val temp = File(directory, "$name.tmp")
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
    fun clear(directory: File, name: String) {
        runCatching { file(directory, name).delete() }
    }

    /**
     * Returns the previous marker text and removes it. Null means the last
     * process did not have this call in flight.
     *
     * An empty marker file is still a marker: the process died after arming and
     * before it could write a description, so the caller gets [fallback] rather
     * than a silently ignored blank.
     */
    fun consume(
        directory: File,
        name: String,
        fallback: String = "native call did not return",
    ): String? {
        val marker = file(directory, name)
        if (!marker.isFile) return null
        val detail = runCatching { marker.readText() }.getOrNull()
        marker.delete()
        return detail?.takeIf { it.isNotBlank() } ?: fallback
    }
}
