package com.littlebit.chat

import com.littlebit.chat.engine.BackendCapabilities
import com.littlebit.chat.engine.DeviceFacts
import com.littlebit.chat.engine.EffectiveEngineConfig
import com.littlebit.chat.engine.GpuFamily
import com.littlebit.chat.engine.HardwareFacts
import com.littlebit.chat.engine.InferencePlan
import com.littlebit.chat.engine.InferencePlanner
import com.littlebit.chat.engine.ThermalHysteresis
import java.io.File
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

    @Test
    fun matchesSharedT41PolicyVectors() {
        val fixture = generateSequence(File(System.getProperty("user.dir") ?: ".").absoluteFile) { it.parentFile }
            .take(6)
            .map { File(it, "rust/littlebit-core/tests/fixtures/t41_policy_vectors.csv") }
            .firstOrNull { it.isFile }
        requireNotNull(fixture) { "t41_policy_vectors.csv fixture not found from ${System.getProperty("user.dir")}" }

        var checked = 0
        for (rawLine in fixture.readLines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split(",")
            assertEquals("malformed vector row: $line", 22, cols.size)
            val name = cols[0]
            val facts = DeviceFacts(
                bigCores = cols[1].toInt(),
                littleCores = cols[2].toInt(),
                totalRamMib = cols[3].toLong(),
                availableRamMib = cols[4].toLong(),
                vulkan = cols[5] == "1",
                thermal = cols[6].toInt(),
            )
            val got = InferencePlanner.plan(
                facts = facts,
                requestedThreads = cols[7].toInt(),
                requestedBatch = cols[8].toInt(),
                requestedGpuLayers = cols[9].toInt(),
                flashAttention = cols[10] == "1",
                kvQ8 = cols[11] == "1",
                modelMib = cols[12].toLong(),
            )
            assertEquals("$name threads", cols[13].toInt(), got.threads)
            assertEquals("$name prefillThreads", cols[14].toInt(), got.prefillThreads)
            assertEquals("$name batch", cols[15].toInt(), got.batch)
            assertEquals("$name microBatch", cols[16].toInt(), got.microBatch)
            assertEquals("$name gpuLayers", cols[17].toInt(), got.gpuLayers)
            assertEquals("$name flashAttention", cols[18] == "1", got.flashAttention)
            assertEquals("$name useMmap", cols[19] == "1", got.useMmap)
            assertEquals("$name kvQ8", cols[20] == "1", got.kvQ8)
            assertEquals("$name notes", cols[21].toInt(), got.notes)
            checked++
        }
        assertTrue(checked >= 15)
    }

    @Test
    fun thermalHysteresisEscalatesImmediatelyAndCoolsGradually() {
        val h = ThermalHysteresis(requiredCoolPolls = 2)
        assertEquals(0, h.update(0))
        // Immediate escalation on warm/severe.
        assertEquals(2, h.update(2))
        // First cool poll holds at severe.
        assertEquals(2, h.update(0))
        // Second consecutive cool poll relaxes to cool.
        assertEquals(0, h.update(0))
        assertFalse(InferencePlanner.allowSpeculativePrewarm(pixel().copy(thermal = 1), highMemoryPressure = false))
        assertTrue(InferencePlanner.allowSpeculativePrewarm(pixel(), highMemoryPressure = false))
    }

    @Test
    fun nativeCapabilitiesAndEffectiveConfigDecodeCleanly() {
        val caps = BackendCapabilities.fromNative(intArrayOf(1, 1, 1, 1, 0, 0))
        assertTrue(caps.hasVulkan)
        assertEquals(GpuFamily.MALI, caps.gpuFamily)
        assertTrue(caps.neon && caps.dotprod)

        val eff = EffectiveEngineConfig.fromNative(intArrayOf(4, 7, 512, 128, 99, 1, 1, 2))
        requireNotNull(eff)
        assertEquals(4, eff.decodeThreads)
        assertEquals(7, eff.prefillThreads)
        assertEquals("Q8_0", eff.kvCacheType)
        assertTrue(eff.flashAttention && eff.useMmap)

        assertEquals(8, HardwareFacts.parseCpuPresentCount("0-3,4-7"))
        assertEquals(8, HardwareFacts.parseCpuPresentCount("0-7"))
    }
}
