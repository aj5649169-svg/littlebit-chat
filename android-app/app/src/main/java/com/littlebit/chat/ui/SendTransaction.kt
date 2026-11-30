package com.littlebit.chat.ui

/**
 * STAB-00-D: one accepted Send is one transaction.
 *
 * The reported device bug was not only a missing banner. Prompt formatting,
 * tokenization and the engine wait all ran *before* the user's message was
 * appended, so any failure in those fallible steps made the whole turn vanish.
 * A transaction is created on Main, the user message is committed before the
 * first fallible step, and every accepted transaction ends in exactly one
 * terminal state.
 *
 * Pure Kotlin so the ordering rules are covered by a plain-JVM test.
 */
enum class SendStage {
    IDLE,
    PENDING,
    PREPARING,
    WAITING_FOR_ENGINE,
    FORMATTING,
    GENERATING,
    /** REG-01: the native call returned; commit/store work is still finishing. */
    FINALIZING,
    COMPLETED,
    CANCELLED,
    FAILED;

    val terminal: Boolean
        get() = this == COMPLETED || this == CANCELLED || this == FAILED

    /** Short, user-readable label for the composer error banner. */
    val label: String
        get() = when (this) {
            IDLE -> "Idle"
            PENDING -> "Queued"
            PREPARING -> "Preparing"
            WAITING_FOR_ENGINE -> "Waiting for the engine"
            FORMATTING -> "Assembling the prompt"
            GENERATING -> "Generating"
            FINALIZING -> "Finalizing"
            COMPLETED -> "Completed"
            CANCELLED -> "Cancelled"
            FAILED -> "Failed"
        }
}

/** Immutable snapshot of everything a Send was accepted with. */
data class SendTransaction(
    val id: Long,
    val userMessageId: String,
    val sessionId: String?,
    val text: String,
    val replaceFrom: Int?,
    val hadAttachment: Boolean,
    val stage: SendStage = SendStage.PENDING,
    /** Diagnostics operation id; stable for the whole turn. */
    val operation: String = "chat-$id",
)

/**
 * Owns the single active Send.
 *
 * Thread rules: the ViewModel calls [begin] on Main, the inference coroutine
 * advances stages, and completion callbacks may arrive from either. Every
 * method is synchronized, and an id that is no longer the active transaction is
 * rejected so a late callback can never move a newer turn's state.
 */
class SendCoordinator(private val finishedMemory: Int = 8) {

    private var nextId = 1L
    private var current: SendTransaction? = null
    private val finished = ArrayDeque<Long>()

    /** Starts a transaction, or returns null when one is still active. */
    @Synchronized
    fun begin(
        userMessageId: String,
        sessionId: String?,
        text: String,
        replaceFrom: Int?,
        hadAttachment: Boolean,
    ): SendTransaction? {
        val active = current
        if (active != null && !active.stage.terminal) return null
        val next = SendTransaction(
            id = nextId++,
            userMessageId = userMessageId,
            sessionId = sessionId,
            text = text,
            replaceFrom = replaceFrom,
            hadAttachment = hadAttachment,
        )
        current = next
        return next
    }

    @Synchronized
    fun active(): SendTransaction? = current?.takeIf { !it.stage.terminal }

    @Synchronized
    fun transaction(id: Long): SendTransaction? = current?.takeIf { it.id == id }

    @Synchronized
    fun isActive(id: Long): Boolean = current?.let { it.id == id && !it.stage.terminal } == true

    /** True once [id] finished, so a late callback is known to be stale. */
    @Synchronized
    fun isFinished(id: Long): Boolean = finished.contains(id)

    /**
     * Moves to [stage]. Returns false when [id] is not the active transaction
     * or already reached a terminal state, which makes duplicate completion
     * harmless.
     */
    @Synchronized
    fun advance(id: Long, stage: SendStage): Boolean {
        val transaction = current ?: return false
        if (transaction.id != id || transaction.stage.terminal) return false
        current = transaction.copy(stage = stage)
        if (stage.terminal) remember(id)
        return true
    }

    /** Terminal transition; [stage] must be terminal. */
    @Synchronized
    fun conclude(id: Long, stage: SendStage): Boolean {
        require(stage.terminal) { "conclude() needs a terminal stage, got $stage" }
        return advance(id, stage)
    }

    /**
     * REG-07-02: control-path cancellation for a transaction that has not
     * reached native generation.
     *
     * The caller has already checked that no native call is running. Consuming
     * the transaction here frees the Send slot immediately, so a new Send is not
     * refused while the cancelled coroutine is still queued behind an unrelated
     * native owner. Every later continuation checks its id, so the abandoned
     * turn can never generate or commit a reply.
     */
    @Synchronized
    fun cancelWaiting(id: Long): Boolean {
        val transaction = current ?: return false
        if (transaction.id != id || transaction.stage.terminal) return false
        if (transaction.stage == SendStage.GENERATING || transaction.stage == SendStage.FINALIZING) {
            return false
        }
        if (!advance(id, SendStage.CANCELLED)) return false
        consume(id)
        return true
    }

    /** Clears a terminal transaction after the turn is fully unwound. */
    @Synchronized
    fun consume(id: Long): SendTransaction? {
        val transaction = current ?: return null
        if (transaction.id != id || !transaction.stage.terminal) return null
        current = null
        return transaction
    }

    /** Test/debug view of the finished ids, oldest first. */
    @Synchronized
    fun finishedIds(): List<Long> = finished.toList()

    private fun remember(id: Long) {
        finished.addLast(id)
        while (finished.size > finishedMemory) finished.removeFirst()
    }
}
