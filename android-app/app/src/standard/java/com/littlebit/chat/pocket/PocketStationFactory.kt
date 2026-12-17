package com.littlebit.chat.pocket

import android.content.Context

/**
 * Standard edition: the real SDK-backed client.
 *
 * A single instance is shared for the process so that role changes, pairing
 * state and the native session have one owner. Nothing is created until the
 * first caller asks for it, which happens when the chat ViewModel observes the
 * feature — the client itself still starts no socket or native work while the
 * feature is disabled.
 */
object PocketStationFactory {
    @Volatile
    private var cached: PocketStationClient? = null

    fun create(context: Context): PocketStationClient =
        cached ?: synchronized(this) {
            cached ?: PocketStationController(context.applicationContext).also { cached = it }
        }
}
