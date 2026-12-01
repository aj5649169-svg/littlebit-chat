package com.littlebit.chat.engine

import java.io.File

/**
 * Last-resort guard for a Vulkan driver that terminates the process instead of
 * returning an error.
 *
 * A marker is written and fsynced before native model load / prefill / decode,
 * then removed after the native call returns cleanly. If the driver kills the
 * process the marker survives; the next launch consumes it, forces the CPU
 * backend for this app process, and shows a non-fatal notice.
 *
 * The marker mechanics live in [InFlightMarker]; this object only names the
 * Vulkan marker so the existing call sites and tests stay unchanged.
 */
object VulkanCrashGuard {

    const val FILE_NAME = "vulkan-inflight.marker"

    fun marker(directory: File): File = InFlightMarker.file(directory, FILE_NAME)

    /** Atomically writes and fsyncs the in-flight marker. */
    fun arm(directory: File, detail: String) = InFlightMarker.arm(directory, FILE_NAME, detail)

    /** Removes the marker after a clean native return. */
    fun clear(directory: File) = InFlightMarker.clear(directory, FILE_NAME)

    /**
     * Returns the previous marker text and removes it. Null means the last
     * process did not leave a Vulkan call in flight.
     */
    fun consume(directory: File): String? =
        InFlightMarker.consume(directory, FILE_NAME, "Vulkan call did not return")
}
