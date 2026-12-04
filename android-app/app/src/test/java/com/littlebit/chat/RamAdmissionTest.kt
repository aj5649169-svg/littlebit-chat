package com.littlebit.chat

import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.data.RamBudgetEstimator.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T45: every heavyweight native role goes through one admission rule, and an
 * unknown RAM reading is never treated as critical.
 */
class RamAdmissionTest {

    private val gb = 1024L * 1024 * 1024
    private val gb8 = 8L * gb
    private val gb12 = 12L * gb

    @Test
    fun `unknown RAM never blocks a role`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.IMAGE,
            extraBytes = 4L * gb,
            totalRamBytes = 0L,
            availRamBytes = 0L,
            lowMemory = false,
        )
        assertTrue(admission.allowed)
    }

    @Test
    fun `low memory blocks every role`() {
        for (role in Role.values()) {
            val admission = RamBudgetEstimator.admit(
                role = role,
                extraBytes = gb,
                totalRamBytes = gb12,
                availRamBytes = 8L * gb,
                lowMemory = true,
            )
            assertFalse("role=$role", admission.allowed)
            assertTrue("role=$role", !admission.reason.isNullOrBlank())
        }
    }

    @Test
    fun `prewarm is allowed while the device has headroom`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.PREWARM,
            extraBytes = 0L,
            totalRamBytes = gb12,
            availRamBytes = 6L * gb,
            lowMemory = false,
            residentBytes = 4L * gb,
        )
        assertTrue(admission.allowed)
        assertEquals(0L, admission.neededBytes)
    }

    @Test
    fun `prewarm is refused when the free floor is gone`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.PREWARM,
            extraBytes = 0L,
            totalRamBytes = gb12,
            availRamBytes = 100L * 1024 * 1024,
            lowMemory = false,
            residentBytes = 11L * gb,
        )
        assertFalse(admission.allowed)
        assertTrue(admission.reason.orEmpty().contains("background"))
    }

    @Test
    fun `benchmark needs actual free headroom even with a model loaded`() {
        val available = 100L * 1024 * 1024
        val admission = RamBudgetEstimator.admit(
            role = Role.BENCHMARK,
            extraBytes = 0L,
            totalRamBytes = gb8,
            availRamBytes = available,
            lowMemory = false,
            currentlyLoadedBytes = 4L * gb,
        )
        assertFalse(admission.allowed)
        assertEquals(available, admission.headroomBytes)
    }

    @Test
    fun `image is refused when the staged bundle cannot fit`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.IMAGE,
            extraBytes = 5L * gb,
            totalRamBytes = gb8,
            availRamBytes = 2L * gb,
            lowMemory = false,
            residentBytes = 5L * gb,
        )
        assertFalse(admission.allowed)
        assertTrue(admission.reason.orEmpty().contains("needs about"))
    }

    @Test
    fun `image credits the chat model it released first`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.IMAGE,
            extraBytes = 4L * gb,
            totalRamBytes = gb8,
            availRamBytes = 1L * gb,
            lowMemory = false,
            residentBytes = gb,
            currentlyLoadedBytes = 4L * gb,
        )
        assertTrue(admission.allowed)
    }

    @Test
    fun `image refuses to push past the role ceiling`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.IMAGE,
            extraBytes = 7L * gb,
            totalRamBytes = gb8,
            availRamBytes = 8L * gb,
            lowMemory = false,
            residentBytes = gb,
        )
        assertFalse(admission.allowed)
        assertTrue(admission.reason.orEmpty().contains("92%"))
    }

    @Test
    fun `vision allows a projector that fits beside the model`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.VISION,
            extraBytes = 600L * 1024 * 1024,
            totalRamBytes = gb12,
            availRamBytes = 4L * gb,
            lowMemory = false,
            residentBytes = 5L * gb,
        )
        assertTrue(admission.allowed)
        assertEquals(600L * 1024 * 1024, admission.neededBytes)
    }

    @Test
    fun `speech bundles carry their own native overhead`() {
        assertTrue(RamBudgetEstimator.roleOverheadBytes(Role.TTS) > 0L)
        assertTrue(RamBudgetEstimator.roleOverheadBytes(Role.ASR) > 0L)
        assertTrue(
            RamBudgetEstimator.roleOverheadBytes(Role.TTS) >
                RamBudgetEstimator.roleOverheadBytes(Role.ASR),
        )
        assertEquals(0L, RamBudgetEstimator.roleOverheadBytes(Role.PREWARM))
    }

    @Test
    fun `speech is refused when its bundle plus overhead cannot fit`() {
        val admission = RamBudgetEstimator.admit(
            role = Role.TTS,
            extraBytes = 500L * 1024 * 1024,
            totalRamBytes = gb8,
            availRamBytes = 200L * 1024 * 1024,
            lowMemory = false,
        )
        assertFalse(admission.allowed)
    }
}
