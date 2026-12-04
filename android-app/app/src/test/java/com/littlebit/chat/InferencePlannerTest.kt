package com.littlebit.chat

import com.littlebit.chat.engine.DeviceFacts
import com.littlebit.chat.engine.HardwareFacts
import com.littlebit.chat.engine.InferencePlan
import com.littlebit.chat.engine.InferencePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T41 regression: the planner must leave an unreadable device untouched, clamp
 * to real hardware on a readable one, and match the Rust core's policy numbers.
 *
 * The Rust crate has its own equivalent tests; if only one side is changed these
 * assertions fail on the Kotlin side.
 */
class InferencePlannerTest {

    private fun pixel() = DeviceFacts(
        bigCores = 4,
        littleCores = 4,
        totalRamMib = 12_288,
        availableRamMib = 6_000,
        vulkan = true,
        thermal = 0,
    )

    @Test
    fun unknownDeviceKeepsTheRequestedSettings() {
        val plan = InferencePlanner.plan(
            facts = DeviceFacts.UNKNOWN,
            requestedThreads = 6,
            requestedBatch = 512,
            requestedGpuLayers = 99,
            flashAttention = true,
            kvQ8 = false,
            modelMib = 4_000,
        )
        assertEquals(6, plan.threads)
        assertEquals(512, plan.batch)
        assertEquals(99, plan.gpuLayers)
        assertTrue(plan.flashAttention)
        assertTrue(plan.isUnchanged)
    }

    @Test
    fun threadsAreClampedToCoresMinusOne() {
        val facts = pixel().copy(bigCores = 2, littleCores = 2, vulkan = false)
        val plan = InferencePlanner.plan(facts, 8, 512, 0, false, false, 0)
        assertEquals(3, plan.threads)
        assertTrue(plan.notes and InferencePlan.NOTE_THREADS_CLAMPED != 0)
    }

    @Test
    fun lowRamHalvesTheBatchAndForcesQ8Kv() {
        val facts = DeviceFacts(
            bigCores = 4, littleCores = 4, totalRamMib = 2_048, availableRamMib = 900,
        )
        val plan = InferencePlanner.plan(facts, 4, 512, 0, true, false, 1_500)
        assertEquals(256, plan.batch)
        assertTrue(plan.kvQ8)
        assertTrue(plan.notes and InferencePlan.NOTE_LOW_RAM_BACKOFF != 0)
    }

    @Test
    fun thermalBackoffReducesWorkAndDisablesFlashAttention() {
        val plan = InferencePlanner.plan(pixel().copy(thermal = 2), 8, 512, 99, true, false, 1_000)
        assertTrue(plan.threads <= 4)
        assertTrue(plan.batch <= 128)
        assertFalse(plan.flashAttention)
        assertTrue(plan.notes and InferencePlan.NOTE_THERMAL_BACKOFF != 0)
    }

    @Test
    fun gpuIsDroppedWhenOffloadWouldExhaustMemory() {
        val facts = DeviceFacts(
            bigCores = 4, littleCores = 4, totalRamMib = 6_000, availableRamMib = 2_000, vulkan = true,
        )
        val plan = InferencePlanner.plan(facts, 4, 512, 99, false, false, 4_500)
        assertEquals(0, plan.gpuLayers)
        assertTrue(plan.notes and InferencePlan.NOTE_GPU_REDUCED_FOR_RAM != 0)
    }

    @Test
    fun healthyDeviceKeepsItsGpuLayers() {
        val plan = InferencePlanner.plan(pixel(), 6, 512, 99, false, false, 1_200)
        assertEquals(99, plan.gpuLayers)
        assertEquals(6, plan.threads)
    }

    @Test
    fun topologySeparatesBigAndLittleCores() {
        // 4x2.8GHz + 4x1.8GHz
        val (big, little) = HardwareFacts.topology(
            listOf(2_803_200, 2_803_200, 2_803_200, 2_803_200, 1_804_800, 1_804_800, 1_804_800, 1_804_800),
            fallbackCores = 8,
        )
        assertEquals(4, big)
        assertEquals(4, little)
    }

    @Test
    fun unreadableTopologyFallsBackToTheReportedCoreCount() {
        assertEquals(8 to 0, HardwareFacts.topology(emptyList(), fallbackCores = 8))
        // A zero-frequency table is not evidence of slow cores.
        assertEquals(3 to 0, HardwareFacts.topology(listOf(0L, 0L, 0L), fallbackCores = 3))
    }

    @Test
    fun planDescriptionNeverCarriesAPathOrPrompt() {
        val text = InferencePlanner.plan(pixel(), 4, 512, 99, true, false, 1_000).describe()
        assertTrue(text.startsWith("plan: "))
        assertFalse(text.contains("/"))
    }
}
