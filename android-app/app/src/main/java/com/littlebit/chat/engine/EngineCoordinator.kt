package com.littlebit.chat.engine

/**
 * Single owner of every heavyweight native engine in the process.
 *
 * llama.cpp (Vulkan or CPU), the mtmd vision projector, MNN image generation
 * and the MediaPipe speech models all allocate hundreds of megabytes and some
 * drive the same Mali GPU. Android gives no useful arbitration between them, so
 * the app arbitrates: one owner at a time, a lease token to prove who owns it,
 * and a use counter so native memory is never released underneath an inference
 * that is still running.
 *
 * ## One authority, chosen once
 *
 * The rules exist in exactly one place at runtime. When the Rust core is present
 * the [Native] implementation forwards every decision to it and this class
 * keeps no ownership state of its own; without the core the [Mirror]
 * mirror is used. The choice is made when the process starts, never per call, so
 * the two implementations can never disagree about who holds an engine.
 *
 * Pure Kotlin (no Android imports, native access goes through [RustCore]) so the
 * fallback rules stay unit-testable on the JVM.
 */
class EngineCoordinator internal constructor(private val backend: Backend) {

    constructor() : this(defaultBackend())

    enum class Engine { LLM, VISION, IMAGE, TTS, ASR }

    enum class Denial { BUSY, IN_USE }

    data class Lease(val engine: Engine, val token: String)

    sealed interface Result {
        data class Granted(val lease: Lease) : Result
        data class Denied(val holder: Engine, val token: String, val reason: Denial) : Result
    }

    /**
     * Everything the caller can observe about the current ownership.
     *
     * [readable] is false when the authority could not answer at all. That is
     * *unknown*, which is not the same as "free": callers that must not free
     * memory under a running inference treat an unreadable snapshot as busy.
     */
    data class Snapshot(
        val holder: Engine?,
        val token: String?,
        val uses: Int,
        val lastDenied: Engine?,
        val readable: Boolean = true,
    )

    /** The ownership rules; exactly one implementation is live per process. */
    internal interface Backend {
        fun acquire(engine: Engine, token: String): Result
        fun release(lease: Lease): Boolean
        fun beginUse(lease: Lease): Boolean
        fun endUse(lease: Lease): Boolean
        fun owns(lease: Lease): Boolean
        fun isBusyFor(engine: Engine, token: String): Boolean
        fun snapshot(): Snapshot
        fun reset()
    }

    @Synchronized
    fun acquire(engine: Engine, token: String): Result = backend.acquire(engine, token)

    @Synchronized
    fun release(lease: Lease): Boolean = backend.release(lease)

    /**
     * Marks native work in progress. The owner cannot be evicted or released
     * while a use is open: a cancellation timeout is not permission to free
     * memory another thread is still reading.
     */
    @Synchronized
    fun beginUse(lease: Lease): Boolean = backend.beginUse(lease)

    @Synchronized
    fun endUse(lease: Lease): Boolean = backend.endUse(lease)

    @Synchronized
    fun owns(lease: Lease): Boolean = backend.owns(lease)

    @Synchronized
    fun current(): Engine? = backend.snapshot().holder

    @Synchronized
    fun currentToken(): String? = backend.snapshot().token

    @Synchronized
    fun inUse(): Boolean {
        val snapshot = backend.snapshot()
        // Fail closed: if the authority cannot answer, an unload must not assume
        // nothing is running and free memory a live inference may be reading.
        return !snapshot.readable || snapshot.uses > 0
    }

    /** True when the given engine may not start right now. */
    @Synchronized
    fun isBusyFor(engine: Engine, token: String): Boolean = backend.isBusyFor(engine, token)

    @Synchronized
    fun lastDeniedEngine(): Engine? = backend.snapshot().lastDenied

    @Synchronized
    fun reset() = backend.reset()

    /** True when this process arbitrates inside the Rust core. */
    val usesNativeAuthority: Boolean get() = backend is Native

    companion object {
        /** Process-wide coordinator; one instance by construction. */
        val shared = EngineCoordinator()

        private fun engineOf(ordinal: Int): Engine =
            Engine.entries.getOrNull(ordinal) ?: Engine.LLM

        private fun defaultBackend(): Backend {
            val handle = RustCore.ownerOpen()
            return if (handle != 0L) Native(handle) else Mirror()
        }
    }

    /**
     * The single authority when the Rust core is part of the build.
     *
     * Holds no ownership fields: every answer comes from `scheduler::Ownership`,
     * so there is nothing here that can drift out of step with it.
     */
    internal class Native(private val handle: Long) : Backend {

        override fun acquire(engine: Engine, token: String): Result =
            when (RustCore.ownerAcquire(handle, engine.ordinal, token)) {
                RustCore.OWNER_GRANTED -> Result.Granted(Lease(engine, token))
                RustCore.OWNER_BUSY -> {
                    val state = snapshot()
                    Result.Denied(state.holder ?: engine, state.token.orEmpty(), Denial.BUSY)
                }
                // Fail closed: an unreadable authority must never hand out an
                // engine that another caller may still be using.
                else -> Result.Denied(engine, token, Denial.BUSY)
            }

        override fun release(lease: Lease): Boolean =
            RustCore.ownerRelease(handle, lease.engine.ordinal, lease.token)

        override fun beginUse(lease: Lease): Boolean =
            RustCore.ownerBeginUse(handle, lease.engine.ordinal, lease.token)

        override fun endUse(lease: Lease): Boolean =
            RustCore.ownerEndUse(handle, lease.engine.ordinal, lease.token)

        override fun owns(lease: Lease): Boolean =
            RustCore.ownerOwns(handle, lease.engine.ordinal, lease.token)

        override fun isBusyFor(engine: Engine, token: String): Boolean {
            val state = snapshot()
            // Fail closed: an unreadable authority is "held by someone we cannot
            // name", never "idle". Answering idle here would let a second engine
            // start on top of a lease this process may still be using.
            if (!state.readable) return true
            val holder = state.holder ?: return false
            return !(holder == engine && state.token == token)
        }

        override fun snapshot(): Snapshot {
            // The bridge answers four values; a shorter array means this build and
            // the packaged native code disagree about the contract, which is
            // unreadable state, not "free".
            val values = RustCore.ownerState(handle)?.takeIf { it.size >= 4 }
                ?: return Snapshot(null, null, 0, null, readable = false)
            val hasHolder = values[0] != 0
            return Snapshot(
                holder = if (hasHolder) engineOf(values[1]) else null,
                token = RustCore.ownerToken(handle),
                uses = values[2],
                lastDenied = Engine.entries.getOrNull(values[3]),
            )
        }

        override fun reset() = RustCore.ownerReset(handle)
    }

    /**
     * The fallback used when the build has no Rust core, with exactly the rules
     * the native authority implements (`scheduler::Ownership`), pinned by tests.
     */
    internal class Mirror : Backend {

        private var holder: Lease? = null
        private var uses = 0
        private var lastDenied: Engine? = null

        override fun acquire(engine: Engine, token: String): Result {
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

        override fun release(lease: Lease): Boolean {
            val current = holder ?: return false
            if (current.engine != lease.engine || current.token != lease.token) return false
            if (uses > 0) return false
            holder = null
            return true
        }

        override fun beginUse(lease: Lease): Boolean {
            if (!owns(lease)) return false
            uses += 1
            return true
        }

        override fun endUse(lease: Lease): Boolean {
            if (!owns(lease)) return false
            if (uses > 0) uses -= 1
            return true
        }

        override fun owns(lease: Lease): Boolean {
            val current = holder ?: return false
            return current.engine == lease.engine && current.token == lease.token
        }

        override fun isBusyFor(engine: Engine, token: String): Boolean {
            val current = holder ?: return false
            return !(current.engine == engine && current.token == token)
        }

        override fun snapshot(): Snapshot =
            Snapshot(holder?.engine, holder?.token, uses, lastDenied)

        override fun reset() {
            holder = null
            uses = 0
            lastDenied = null
        }
    }
}
