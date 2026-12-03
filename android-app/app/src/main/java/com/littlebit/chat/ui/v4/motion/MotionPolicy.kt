package com.littlebit.chat.ui.v4.motion

import kotlin.math.roundToInt

/**
 * Microinteraction quality, persisted separately from the cinematic preference.
 *
 * This is the saved *preference*. [V4MotionPolicy.reduced] is the effective
 * value after the OS switch, power saver and live load are considered.
 */
enum class MotionQuality(val label: String) {
    FULL("Full"),
    BALANCED("Balanced"),
    PERFORMANCE("Performance"),
    REDUCED("Reduced"),
    ;

    companion object {
        fun byLabel(raw: String?): MotionQuality =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw, true) }
                ?: BALANCED
    }
}

/** Cinematic choreography length. Independent of engine execution time. */
enum class CinematicMode(val label: String) {
    FULL("Full"),
    SHORTENED("Shortened"),
    DISABLED("Disabled"),
    ;

    companion object {
        fun byLabel(raw: String?): CinematicMode =
            entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) || it.name.equals(raw, true) }
                ?: FULL
    }
}

/**
 * The one place motion timing is decided.
 *
 * Pure Kotlin on purpose: the timing contract is unit-tested on a plain JVM,
 * and the composable layer only reads the result. No engine callback, token
 * count or download event is allowed to influence it beyond the coarse
 * [heavyLoad] flag, which the UI sets from real load signals.
 */
data class V4MotionPolicy(
    val quality: MotionQuality = MotionQuality.BALANCED,
    val cinematics: CinematicMode = CinematicMode.FULL,
    val sensorMotionPreference: Boolean = false,
    val hapticsEnabled: Boolean = true,
    /** Explicit in-app "Reduce motion" switch (`SettingsStore.reduceMotion`). */
    val appReduceMotion: Boolean = false,
    /** OS "remove animations" / animator duration scale == 0. */
    val systemAnimationsDisabled: Boolean = false,
    /** Real device pressure: inference, diffusion, power save or thermal. */
    val heavyLoad: Boolean = false,
    val inferenceActive: Boolean = false,
    val imageActive: Boolean = false,
    val memoryPressure: Boolean = false,
) {
    /** Effective reduced motion: OS switch, app Reduce Motion switch, or Reduced quality all win. */
    val reduced: Boolean get() = systemAnimationsDisabled || appReduceMotion || quality == MotionQuality.REDUCED

    /** 1.0 full, 0.85 balanced, 0.5 performance, 0 reduced. */
    val microScale: Float
        get() = when {
            reduced -> 0f
            heavyLoad || inferenceActive || imageActive || memoryPressure -> 0.5f
            quality == MotionQuality.FULL -> 1f
            quality == MotionQuality.BALANCED -> 0.85f
            quality == MotionQuality.PERFORMANCE -> 0.5f
            else -> 0f
        }

    /**
     * Scales a table duration. Never returns a positive sub-frame duration: a
     * zero-scale policy returns 0 so callers take the instant path instead of
     * animating for 1 ms.
     */
    fun duration(fullMs: Int): Int {
        if (reduced || fullMs <= 0) return 0
        return (fullMs * microScale).roundToInt().coerceAtLeast(1)
    }

    /**
     * Scales a cinematic's full length: 100 % / ~35 % / 0 ms.
     *
     * The result is a visual target only. It never gates an operation, and a
     * disabled cinematic still applies the final functional state immediately.
     */
    fun cinematicDuration(fullMs: Int): Int {
        if (reduced || cinematics == CinematicMode.DISABLED) return 0
        val shortenForLoad = heavyLoad || inferenceActive || imageActive || memoryPressure
        val base = if (cinematics == CinematicMode.SHORTENED || shortenForLoad)
            (fullMs * 0.35f).roundToInt()
        else fullMs
        return base.coerceAtLeast(0)
    }

    /** Whether a decorative indeterminate loop may run at all. */
    val allowContinuousLoops: Boolean
        get() = !reduced && quality != MotionQuality.PERFORMANCE &&
            !heavyLoad && !inferenceActive && !imageActive && !memoryPressure

    /** Whether sensor parallax may run: opt-in, calm device, no heavy execution. */
    val allowSensorMotion: Boolean
        get() = sensorMotionPreference && !reduced && !heavyLoad &&
            !inferenceActive && !imageActive && !memoryPressure &&
            quality != MotionQuality.PERFORMANCE

    /**
     * Haptics need the user preference, a non-reduced effective policy (including
     * the system animator scale) and a haptic-capable device.
     */
    val allowHaptics: Boolean get() = hapticsEnabled && !reduced && quality != MotionQuality.REDUCED

    /** true when a cinematic can actually be shown (not reduced, not disabled). */
    val allowsCinematics: Boolean get() = cinematicDuration(1000) > 0
}
