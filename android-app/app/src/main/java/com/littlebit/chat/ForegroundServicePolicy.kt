package com.littlebit.chat

import android.os.Build

/**
 * Pure decisions for [InferenceForegroundService], kept separate so the
 * Android 14-16 foreground-service rules can be unit tested off-device.
 */
internal object ForegroundServicePolicy {
    const val ACTION_STOP = "com.littlebit.chat.action.STOP_INFERENCE"

    /**
     * Android 13+ hides foreground notifications without POST_NOTIFICATIONS.
     * Starting the service anyway would leave an invisible ongoing notification,
     * so the notification simply stays optional.
     */
    fun shouldStartForegroundService(sdkInt: Int, notificationsGranted: Boolean): Boolean =
        sdkInt < 33 || notificationsGranted

    fun isStopAction(action: String?): Boolean = action == ACTION_STOP

    fun shouldCancelOperation(action: String?, versionMatches: Boolean): Boolean =
        isStopAction(action) && versionMatches

    /**
     * A stop intent may only end the service for the revision that requested it
     * and only when the service has already been promoted to the foreground (the
     * caller promotes before consulting this). A stale stop from an earlier
     * start→stop→start burst must not kill the newer notification, and a stop
     * must never arrive before `startForeground()` completed.
     */
    fun shouldStopSelf(action: String?, operationPending: Boolean, versionMatches: Boolean): Boolean =
        isStopAction(action) && versionMatches && !operationPending

    /**
     * ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34). Declared here as
     * a compile-time constant so this pure policy object references no
     * API-34-gated symbol and stays unit-testable, while still returning the
     * exact value the platform expects. Must match
     * android:foregroundServiceType="specialUse" in the manifest.
     */
    const val FGS_TYPE_SPECIAL_USE = 0x40000000

    fun foregroundServiceType(sdkInt: Int): Int =
        if (sdkInt >= 34) FGS_TYPE_SPECIAL_USE else 0
}
