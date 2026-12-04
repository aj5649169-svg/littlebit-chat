package com.littlebit.chat

import com.littlebit.chat.data.RamBudgetEstimator.FitTier
import com.littlebit.chat.engine.CandidatePreset
import com.littlebit.chat.engine.DeviceFacts
import com.littlebit.chat.engine.PresetProfile
import com.littlebit.chat.engine.PresetProfileCodec
import com.littlebit.chat.engine.PresetRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T48 regression: preset selection is a pure function of measured facts, fails
 * closed on unusable facts, and profile identity changes when hardware or the
 * model file changes so stale tuning is never reused.
 */
class PresetRecommenderTest {

    private fun facts(
        big: Int = 4,
        little: Int = 4,
        ramMib: Long = 12_288,
        vulkan: Boolean = true,
        thermal: Int = 0,
    ) = DeviceFacts(
        bigCores = big,
        littleCores = little,
        totalRamMib = ramMib,
        availableRamMib = ramMib / 2,
        vulkan = vulkan,
        thermal = thermal,
    )

    @Test
    fun unusableFactsLeaveSettingsUntouched() {
        assertNull(PresetRecommender.recommend(DeviceFacts.UNKNOWN, FitTier.SMOOTH))
    }

    @Test
    fun severeThermalAlwaysSelectsLowPower() {
        assertEquals(
            CandidatePreset.LOW_POWER,
            PresetRecommender.recommend(facts(big = 8, little = 0, thermal = 2), FitTier.SMOOTH),
        )
    }

    @Test
    fun highStutterSelectsLowPowerEvenOnStrongCores() {
        assertEquals(
            CandidatePreset.LOW_POWER,
            PresetRecommender.recommend(facts(big = 4, little = 4), FitTier.HIGH_STUTTER),
        )
    }

    @Test
    fun nearSwapOrWarmDeviceSelectsBalanced() {
        assertEquals(
            CandidatePreset.BALANCED,
            PresetRecommender.recommend(facts(big = 4, little = 4), FitTier.NEAR_SWAP),
        )
        assertEquals(
            CandidatePreset.BALANCED,
            PresetRecommender.recommend(facts(big = 4, little = 4, thermal = 1), FitTier.SMOOTH),
        )
    }

    @Test
    fun coolSmoothEightCoreDeviceSelectsThroughput() {
        assertEquals(
            CandidatePreset.THROUGHPUT,
            PresetRecommender.recommend(facts(big = 4, little = 4), FitTier.SMOOTH),
        )
    }

    @Test
    fun smallCoolDeviceSelectsBalancedNotThroughput() {
        assertEquals(
            CandidatePreset.BALANCED,
            PresetRecommender.recommend(facts(big = 2, little = 2), FitTier.SMOOTH),
        )
    }

    @Test
    fun presetCapsAreOrderedAndGpuOnlyWhereAllowed() {
        assertTrue(CandidatePreset.LOW_POWER.threadCap < CandidatePreset.BALANCED.threadCap)
        assertTrue(CandidatePreset.BALANCED.threadCap < CandidatePreset.THROUGHPUT.threadCap)
        assertTrue(CandidatePreset.LOW_POWER.batchCap < CandidatePreset.THROUGHPUT.batchCap)
        assertFalse(CandidatePreset.LOW_POWER.gpuAllowed)
    }

    @Test
    fun hardwareKeyChangesWhenTopologyOrGpuChanges() {
        val base = PresetRecommender.hardwareKey(facts())
        assertNotEquals(base, PresetRecommender.hardwareKey(facts(big = 2, little = 2)))
        assertNotEquals(base, PresetRecommender.hardwareKey(facts(vulkan = false)))
    }

    @Test
    fun hardwareKeyIgnoresRamWithinABucketAndChangesAcrossBuckets() {
        val a = PresetRecommender.hardwareKey(facts(ramMib = 12_288))
        assertEquals(a, PresetRecommender.hardwareKey(facts(ramMib = 12_300)))
        assertNotEquals(a, PresetRecommender.hardwareKey(facts(ramMib = 6_144)))
    }

    @Test
    fun modelKeyChangesWithFileNameOrSize() {
        val k = PresetRecommender.modelKey("model.gguf", 1_000L)
        assertNotEquals(k, PresetRecommender.modelKey("model.gguf", 1_001L))
        assertNotEquals(k, PresetRecommender.modelKey("other.gguf", 1_000L))
    }

    @Test
    fun profileCodecRoundTripsEvenWithSeparatorsInTheModelName() {
        val profile = PresetProfile(
            version = PresetProfileCodec.VERSION,
            hardwareKey = PresetRecommender.hardwareKey(facts()),
            modelKey = PresetRecommender.modelKey("odd|name with spaces.gguf", 42L),
            preset = CandidatePreset.BALANCED,
        )
        assertEquals(profile, PresetProfileCodec.decode(PresetProfileCodec.encode(profile)))
    }

    @Test
    fun profileCodecRejectsMalformedRecords() {
        val good = PresetProfileCodec.encode(
            PresetProfile(PresetProfileCodec.VERSION, "b4l4r24v1", "m|1", CandidatePreset.THROUGHPUT),
        )
        assertNull(PresetProfileCodec.decode(null))
        assertNull(PresetProfileCodec.decode(""))
        assertNull(PresetProfileCodec.decode("1|only|three"))
        assertNull(PresetProfileCodec.decode(good.replaceFirst("${PresetProfileCodec.VERSION}|", "99|")))
        assertNull(PresetProfileCodec.decode(good.replace("throughput", "turbo")))
        assertNull(PresetProfileCodec.decode("1|!!!|bQ|balanced"))
    }

    @Test
    fun profileIdentityInvalidatesOnBackendConfigOrEngineChangeAndClampsToSafety() {
        val f = facts()
        val base = PresetRecommender.profileHardwareKey(f, "vk_adreno", "c2048_g99_f1", "10_1")
        assertNotEquals(base, PresetRecommender.profileHardwareKey(f, "cpu", "c2048_g99_f1", "10_1"))
        assertNotEquals(base, PresetRecommender.profileHardwareKey(f, "vk_adreno", "c4096_g99_f1", "10_1"))
        assertNotEquals(base, PresetRecommender.profileHardwareKey(f, "vk_adreno", "c2048_g99_f1", "11_1"))
        assertEquals(
            CandidatePreset.LOW_POWER,
            PresetRecommender.clampToSafety(CandidatePreset.THROUGHPUT, CandidatePreset.LOW_POWER),
        )
        assertEquals(
            CandidatePreset.BALANCED,
            PresetRecommender.clampToSafety(CandidatePreset.BALANCED, CandidatePreset.THROUGHPUT),
        )
        assertEquals(0, PresetRecommender.applyGpuGate(99, CandidatePreset.LOW_POWER))
        assertEquals(99, PresetRecommender.applyGpuGate(99, CandidatePreset.BALANCED))
    }
}
