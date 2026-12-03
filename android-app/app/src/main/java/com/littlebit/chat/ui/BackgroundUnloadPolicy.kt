package com.littlebit.chat.ui

/**
 * The background-unload preference, in one place.
 *
 * Engine Settings writes `Off` / `After 1 min` / `Immediately`; the v4 Appearance
 * screen also offers `After 5 min` and `Never`. Every value must map to a real
 * delay, and both "Off" and "Never" must mean the model stays resident.
 */
object BackgroundUnloadPolicy {

    const val OFF = "Off"
    const val IMMEDIATELY = "Immediately"
    const val AFTER_ONE_MINUTE = "After 1 min"
    const val AFTER_FIVE_MINUTES = "After 5 min"
    const val NEVER = "Never"

    /** The options the v4 Appearance screen cycles, matching the engine's too. */
    val APPEARANCE_OPTIONS: List<String> = listOf(IMMEDIATELY, AFTER_ONE_MINUTE, AFTER_FIVE_MINUTES, NEVER)

    /** Delay before an idle unload, or null when the model must stay resident. */
    fun delayMillisFor(policy: String): Long? = when (policy) {
        OFF, NEVER -> null
        AFTER_ONE_MINUTE -> 60_000L
        AFTER_FIVE_MINUTES -> 300_000L
        else -> 0L
    }
}
