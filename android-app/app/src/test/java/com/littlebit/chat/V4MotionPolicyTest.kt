package com.littlebit.chat

import com.littlebit.chat.ui.v4.motion.CinematicMode
import com.littlebit.chat.ui.v4.motion.MotionQuality
import com.littlebit.chat.ui.v4.motion.V4MotionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The motion contract: persisted preference in, effective timing out.
 *
 * These are the facts the presentation layer relies on, and they are pure
 * Kotlin — no Compose clock, no emulator and no engine event is involved.
 */
class V4MotionPolicyTest {

    @Test
    fun balancedScalesMicroDurationsByEightyFivePercent() {
        val policy = V4MotionPolicy(quality = MotionQuality.BALANCED)
        assertEquals(170, policy.duration(200))
        assertEquals(85, policy.duration(100))
    }

    @Test
    fun fullQualityKeepsTheTableDurationExactly() {
        val policy = V4MotionPolicy(quality = MotionQuality.FULL)
        assertEquals(420, policy.duration(420))
        assertEquals(1f, policy.microScale)
    }

    @Test
    fun performanceHalvesDecoration() {
        val policy = V4MotionPolicy(quality = MotionQuality.PERFORMANCE)
        assertEquals(0.5f, policy.microScale)
        assertEquals(180, policy.duration(360))
    }

    @Test
    fun reducedQualityAndSystemSwitchBothForceInstantStateChanges() {
        val byPreference = V4MotionPolicy(quality = MotionQuality.REDUCED)
        val byAppSwitch = V4MotionPolicy(quality = MotionQuality.FULL, appReduceMotion = true)
        val bySystem = V4MotionPolicy(quality = MotionQuality.FULL, systemAnimationsDisabled = true)
        for (policy in listOf(byPreference, byAppSwitch, bySystem)) {
            assertTrue(policy.reduced)
            assertEquals(0, policy.duration(500))
            assertEquals(0, policy.duration(0))
            assertEquals(0, policy.cinematicDuration(5000))
            assertFalse(policy.allowContinuousLoops)
            assertFalse(policy.allowsCinematics)
            assertFalse(policy.allowHaptics)
        }
    }

    @Test
    fun cinematicModesScaleTheFiveSecondReconstruction() {
        assertEquals(5000, V4MotionPolicy(cinematics = CinematicMode.FULL).cinematicDuration(5000))
        assertEquals(1750, V4MotionPolicy(cinematics = CinematicMode.SHORTENED).cinematicDuration(5000))
        assertEquals(0, V4MotionPolicy(cinematics = CinematicMode.DISABLED).cinematicDuration(5000))
        val shortened = V4MotionPolicy(cinematics = CinematicMode.SHORTENED)
        assertTrue(shortened.allowsCinematics)
        assertFalse(V4MotionPolicy(cinematics = CinematicMode.DISABLED).allowsCinematics)
    }

    @Test
    fun heavyLoadStopsLoopsAndSensorsWithoutChangingTheSavedPreference() {
        val policy = V4MotionPolicy(
            quality = MotionQuality.FULL,
            sensorMotionPreference = true,
            heavyLoad = true,
        )
        assertFalse(policy.allowContinuousLoops)
        assertFalse(policy.allowSensorMotion)
        assertEquals(MotionQuality.FULL, policy.quality)
    }

    @Test
    fun inferenceAndImageActivityReduceDecorationWithoutChangingSavedPreference() {
        val inference = V4MotionPolicy(
            quality = MotionQuality.FULL,
            sensorMotionPreference = true,
            inferenceActive = true,
        )
        assertFalse(inference.allowContinuousLoops)
        assertFalse(inference.allowSensorMotion)
        assertEquals(0.5f, inference.microScale)
        assertEquals(1750, inference.cinematicDuration(5000))

        val image = V4MotionPolicy(
            quality = MotionQuality.FULL,
            sensorMotionPreference = true,
            imageActive = true,
        )
        assertFalse(image.allowContinuousLoops)
        assertFalse(image.allowSensorMotion)
    }

    @Test
    fun memoryPressureAndThermalPressureUseShortenedDecoration() {
        val memory = V4MotionPolicy(quality = MotionQuality.FULL, memoryPressure = true)
        val thermal = V4MotionPolicy(quality = MotionQuality.FULL, heavyLoad = true)
        assertEquals(0.5f, memory.microScale)
        assertEquals(1750, memory.cinematicDuration(5000))
        assertFalse(thermal.allowContinuousLoops)
        assertFalse(thermal.allowSensorMotion)
    }

    @Test
    fun sensorsRequireOptInAndCalmDevice() {
        assertFalse(V4MotionPolicy(quality = MotionQuality.FULL).allowSensorMotion)
        assertTrue(
            V4MotionPolicy(quality = MotionQuality.FULL, sensorMotionPreference = true)
                .allowSensorMotion,
        )
        assertFalse(
            V4MotionPolicy(
                quality = MotionQuality.FULL,
                sensorMotionPreference = true,
                systemAnimationsDisabled = true,
            ).allowSensorMotion,
        )
    }

    @Test
    fun hapticsFollowThePreferenceAndTheReducedLevel() {
        assertTrue(V4MotionPolicy(quality = MotionQuality.BALANCED, hapticsEnabled = true).allowHaptics)
        assertFalse(V4MotionPolicy(quality = MotionQuality.BALANCED, hapticsEnabled = false).allowHaptics)
        assertFalse(V4MotionPolicy(quality = MotionQuality.REDUCED, hapticsEnabled = true).allowHaptics)
    }

    @Test
    fun labelsRoundTripAndUnknownValuesFallBackToApprovedDefaults() {
        assertEquals(MotionQuality.PERFORMANCE, MotionQuality.byLabel("Performance"))
        assertEquals(MotionQuality.BALANCED, MotionQuality.byLabel("nonsense"))
        assertEquals(MotionQuality.BALANCED, MotionQuality.byLabel(null))
        assertEquals(CinematicMode.SHORTENED, CinematicMode.byLabel("shortened"))
        assertEquals(CinematicMode.FULL, CinematicMode.byLabel(""))
    }
}
