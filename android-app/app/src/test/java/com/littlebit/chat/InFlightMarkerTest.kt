package com.littlebit.chat

import com.littlebit.chat.engine.InFlightMarker
import com.littlebit.chat.engine.VulkanCrashGuard
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A killed native call must leave exactly one recoverable breadcrumb. */
class InFlightMarkerTest {

    @Test
    fun `armed marker is consumed once with its detail`() {
        val dir = Files.createTempDirectory("inflight").toFile()
        InFlightMarker.arm(dir, InFlightMarker.IMAGE_RENDER, "run=3 size=512x512 steps=15")
        assertEquals("run=3 size=512x512 steps=15", InFlightMarker.consume(dir, InFlightMarker.IMAGE_RENDER))
        assertNull(InFlightMarker.consume(dir, InFlightMarker.IMAGE_RENDER))
    }

    @Test
    fun `a clean return clears the marker`() {
        val dir = Files.createTempDirectory("inflight").toFile()
        InFlightMarker.arm(dir, InFlightMarker.IMAGE_RENDER, "run=4")
        InFlightMarker.clear(dir, InFlightMarker.IMAGE_RENDER)
        assertNull(InFlightMarker.consume(dir, InFlightMarker.IMAGE_RENDER))
        assertTrue("no temp file is left behind", dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `image and vulkan markers never overwrite each other`() {
        val dir = Files.createTempDirectory("inflight").toFile()
        InFlightMarker.arm(dir, InFlightMarker.IMAGE_RENDER, "image")
        VulkanCrashGuard.arm(dir, "generate:model")
        assertEquals("generate:model", VulkanCrashGuard.consume(dir))
        assertEquals("image", InFlightMarker.consume(dir, InFlightMarker.IMAGE_RENDER))
    }

    @Test
    fun `an empty marker still reports that the call did not return`() {
        val dir = Files.createTempDirectory("inflight").toFile()
        File(dir, InFlightMarker.IMAGE_RENDER).writeText("  ")
        assertEquals("native call did not return", InFlightMarker.consume(dir, InFlightMarker.IMAGE_RENDER))
    }
}
