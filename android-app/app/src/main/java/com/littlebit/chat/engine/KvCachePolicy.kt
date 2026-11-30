package com.littlebit.chat.engine

/**
 * REG-07-01: disk KV persistence is explicit, never automatic.
 *
 * Folder 06 moved the sidecar write off the reply path but still scheduled it
 * 1.5 s after every completed turn. On the Realme P3 Ultra that native write
 * held the engine for 26.2 s and 31.0 s (`KV_SAVE_STARTED` → `KV_SAVE_DONE`),
 * and a Send arriving during it queued behind the inference dispatcher, so the
 * Stop for that turn could not even be processed for 7.1 s / 6.0 s.
 *
 * The sidecar is an optional optimisation. A completed reply must never start
 * it, and the default is off for new installs.
 *
 * Migration: the old preference was `flag("save_kv_cache", true)`. Only an
 * explicit toggle ever wrote that key, so an absent key is the old default-on
 * population and [migrateStored] turns it off. A present key is a real user
 * choice and is preserved; if it is on, saving is now a manual action.
 */
object KvCachePolicy {

    /** New installs and the old default-on population both start here. */
    const val DEFAULT_DISK_PERSISTENCE = false

    /** Absent legacy key = old default-on; explicit value wins. */
    fun migrateStored(stored: Boolean?): Boolean = stored ?: DEFAULT_DISK_PERSISTENCE

    /**
     * No reply may schedule a disk write. Kept as a named policy so a future
     * change cannot quietly reintroduce an automatic save.
     */
    fun automaticSaveAfterTurn(): Boolean = false

    /** Only an idle, loaded engine may take the explicit manual save. */
    fun manualSaveAllowed(enabled: Boolean, modelLoaded: Boolean, idle: Boolean): Boolean =
        enabled && modelLoaded && idle
}

/**
 * Single owner for the one native `saveKvCache` call.
 *
 * Coroutine cancellation cannot interrupt a synchronous JNI write, so the
 * ticket stays claimed until the native call actually returned. A stale ticket
 * cannot release the owner, and a second save cannot start meanwhile.
 */
class KvCacheSaveOwnership {
    private var owner = 0L
    private var sequence = 0L

    /** Claims ownership, or null when a native write is still running. */
    @Synchronized
    fun begin(): Long? {
        if (owner != 0L) return null
        owner = ++sequence
        return owner
    }

    /** Releases only the ticket that still owns the write. */
    @Synchronized
    fun release(ticket: Long): Boolean {
        if (ticket == 0L || owner != ticket) return false
        owner = 0L
        return true
    }

    @Synchronized
    fun owned(): Boolean = owner != 0L
}
