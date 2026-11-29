package com.littlebit.chat

import com.littlebit.chat.engine.VulkanCrashGuard
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class VulkanCrashGuardTest {

    private val dir = Files.createTempDirectory("vulkan-guard").toFile()

    @After fun cleanup() {
        dir.deleteRecursively()
    }

    @Test fun `marker survives a process death and is consumed once`() {
        VulkanCrashGuard.arm(dir, "generate:qwen3-8b")
        assertEquals("generate:qwen3-8b", VulkanCrashGuard.consume(dir))
        assertNull("the marker is cleared after recovery", VulkanCrashGuard.consume(dir))
    }

    @Test fun `clean native return removes the marker`() {
        VulkanCrashGuard.arm(dir, "load:model.gguf")
        VulkanCrashGuard.clear(dir)
        assertNull(VulkanCrashGuard.consume(dir))
    }

    @Test fun `a new armed call replaces the previous marker`() {
        VulkanCrashGuard.arm(dir, "first")
        VulkanCrashGuard.arm(dir, "second")
        assertEquals("second", VulkanCrashGuard.consume(dir))
    }

    @Test fun `an empty marker still forces CPU instead of being ignored`() {
        VulkanCrashGuard.arm(dir, "")
        assertEquals("Vulkan call did not return", VulkanCrashGuard.consume(dir))
    }

    @Test fun `clear with no marker is harmless`() {
        VulkanCrashGuard.clear(dir)
        assertNull(VulkanCrashGuard.consume(dir))
        assertFalse(VulkanCrashGuard.marker(dir).exists())
    }
}
