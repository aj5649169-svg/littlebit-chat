package com.littlebit.chat.engine

/**
 * CHAT-04: counts blocking native calls so native memory is never freed while a
 * worker is still inside one.
 *
 * The engine mutex already serializes most chat work, but the projector and the
 * memory-pressure paths run on other threads. A free request that arrives while
 * a use is open is remembered (`pendingFree`) instead of dropping the ownership
 * claim: the last [exit] reports that it is now safe to free, and no caller has
 * to guess with a timeout.
 *
 * Pure Kotlin, no Android imports, so the rules are unit-tested on the JVM.
 */
class NativeUseGuard {

    private var uses = 0
    private var pendingFree = false
    private var freeing = false

    /**
     * Opens a use. False while a free is pending or running: no native work may
     * start, and the handle must not be read once it is being released.
     */
    @Synchronized
    fun enter(): Boolean {
        if (pendingFree || freeing) return false
        uses += 1
        return true
    }

    /**
     * Closes a use. Returns true when this was the last use and a free request
     * arrived meanwhile, so the caller must free the native resources now and
     * then report [freeFinished]. Until it does, [enter] keeps refusing work.
     */
    @Synchronized
    fun exit(): Boolean {
        if (uses > 0) uses -= 1
        if (uses > 0 || !pendingFree) return false
        pendingFree = false
        freeing = true
        return true
    }

    /**
     * True when nothing is running and the caller may free immediately. The
     * guard stays closed until [freeFinished], so a worker on another thread
     * cannot enter between the check and the actual free.
     */
    @Synchronized
    fun requestFree(): Boolean {
        if (uses > 0) {
            pendingFree = true
            return false
        }
        freeing = true
        return true
    }

    /** Reopens the guard once the deferred or immediate free has completed. */
    @Synchronized
    fun freeFinished() {
        freeing = false
        pendingFree = false
    }

    /** Drops a free request that could not be honoured (e.g. a reload replaced it). */
    @Synchronized
    fun cancelFree() {
        pendingFree = false
        freeing = false
    }

    @Synchronized
    fun inUse(): Boolean = uses > 0

    @Synchronized
    fun freePending(): Boolean = pendingFree
}
