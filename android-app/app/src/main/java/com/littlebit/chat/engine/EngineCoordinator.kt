package com.littlebit.chat.engine

/**
 * Single owner of every heavyweight native engine in the process.
 *
 * llama.cpp (Vulkan or CPU), the mtmd vision projector, MNN image generation
 * and the MediaPipe speech models all allocate hundreds of megabytes and some
 * of them drive the same Mali GPU. Android gives no useful arbitration between
 * them, so the app arbitrates: one owner at a time, a lease token to prove who
 * owns it, and a use counter so native memory is never released underneath an
 * inference that is still running.
 *
 * The class is pure Kotlin (no Android imports) so the ownership rules are
 * unit-tested on the JVM. All methods are synchronized.
 */
class EngineCoordinator {

    enum class Engine { LLM, VISION, IMAGE, TTS, ASR }

    enum class Denial { BUSY, IN_USE }

    data class Lease(val engine: Engine, val token: String)

    sealed interface Result {
        data class Granted(val lease: Lease) : Result
        data class Denied(val holder: Engine, val token: String, val reason: Denial) : Result
    }

    private var holder: Lease? = null
    private var uses = 0
    private var lastDenied: Engine? = null

    @Synchronized
    fun acquire(engine: Engine, token: String): Result {
        val current = holder
        if (current != null) {
            if (current.engine == engine && current.token == token) {
                return Result.Granted(current)
            }
            lastDenied = engine
            return Result.Denied(current.engine, current.token, Denial.BUSY)
        }
        val lease = Lease(engine, token)
        holder = lease
        uses = 0
        return Result.Granted(lease)
    }

    @Synchronized
    fun release(lease: Lease): Boolean {
        val current = holder ?: return false
        if (current.engine != lease.engine || current.token != lease.token) return false
        if (uses > 0) return false
        holder = null
        return true
    }

    /**
     * Marks native work in progress. The owner cannot be evicted or released
     * while a use is open: a cancellation timeout is not permission to free
     * memory another thread is still reading.
     */
    @Synchronized
    fun beginUse(lease: Lease): Boolean {
        if (!owns(lease)) return false
        uses += 1
        return true
    }

    @Synchronized
    fun endUse(lease: Lease): Boolean {
        if (!owns(lease)) return false
        if (uses > 0) uses -= 1
        return true
    }

    @Synchronized
    fun owns(lease: Lease): Boolean {
        val current = holder ?: return false
        return current.engine == lease.engine && current.token == lease.token
    }

    @Synchronized
    fun current(): Engine? = holder?.engine

    @Synchronized
    fun currentToken(): String? = holder?.token

    @Synchronized
    fun inUse(): Boolean = uses > 0

    /** True when the given engine may not start right now. */
    @Synchronized
    fun isBusyFor(engine: Engine, token: String): Boolean {
        val current = holder ?: return false
        return !(current.engine == engine && current.token == token)
    }

    @Synchronized
    fun lastDeniedEngine(): Engine? = lastDenied

    @Synchronized
    fun reset() {
        holder = null
        uses = 0
        lastDenied = null
    }

    companion object {
        /** Process-wide coordinator; one instance by construction. */
        val shared = EngineCoordinator()
    }
}
