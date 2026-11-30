package com.littlebit.chat.ui

/**
 * Maps Android manifest permission identifiers into concise, human-readable
 * privacy chip labels so Settings never displays raw wrapping strings like
 * `FOREGROUND_SERVICE_DATA_SYNC`.
 *
 * Pure Kotlin so chip mapping is unit-tested on the JVM.
 */
internal object PermissionLabels {

    private val KNOWN = mapOf(
        "android.permission.POST_NOTIFICATIONS" to "Notifications",
        "android.permission.FOREGROUND_SERVICE" to "Background service",
        "android.permission.FOREGROUND_SERVICE_DATA_SYNC" to "Generation progress",
        "android.permission.WAKE_LOCK" to "Keep CPU awake",
        "android.permission.INTERNET" to "Internet access",
        "android.permission.ACCESS_NETWORK_STATE" to "Network status",
        "android.permission.READ_EXTERNAL_STORAGE" to "Storage read",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "Storage write",
        "android.permission.READ_MEDIA_IMAGES" to "Photo picker",
        "android.permission.RECORD_AUDIO" to "Microphone (dictation)",
    )

    fun labelFor(permission: String): String {
        KNOWN[permission]?.let { return it }
        val suffix = permission.substringAfterLast('.')
            .lowercase()
            .replace('_', ' ')
            .trim()
        if (suffix.isEmpty()) return "Permission"
        return suffix.replaceFirstChar { it.uppercase() }
    }

    fun labelsFor(permissions: List<String>): List<String> =
        permissions.map(::labelFor).distinct()
}
