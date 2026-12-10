package com.littlebit.chat.pocket

import android.content.Context

/**
 * Offline edition: Pocket Station is not part of this build.
 *
 * The SDK artifact is a `standardImplementation` dependency, so its manifest
 * permissions and native library are never merged here. Returning the no-op
 * client keeps the shared Settings/chat code compiling without adding a single
 * socket, permission or network class to the zero-network edition.
 */
object PocketStationFactory {
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): PocketStationClient =
        PocketStationClient.Unsupported
}
