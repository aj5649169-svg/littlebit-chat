package com.littlebit.chat

import com.littlebit.chat.ui.SendCoordinator
import com.littlebit.chat.ui.SendStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STAB-00-D regression: a Send is a transaction with one terminal outcome.
 *
 * The device report was a valid "Hi" that produced no bubble, no reply and no
 * error. The old code could fail during prompt preparation before the message
 * was committed. These tests pin the ordering contract the ViewModel now uses:
 * begin once, commit once, finish exactly once, reject stale callbacks.
 */
class SendTransactionTest {

    private fun begin(coordinator: SendCoordinator, text: String = "Hi") = coordinator.begin(
        userMessageId = "user-1",
        sessionId = "session-a",
        text = text,
        replaceFrom = null,
        hadAttachment = false,
    )

    @Test
    fun `begin captures an immutable send snapshot`() {
        val coordinator = SendCoordinator()
        val tx = requireNotNull(begin(coordinator, "make the bat flying")) { "begin() must accept the first send" }
        assertEquals("make the bat flying", tx.text)
        assertEquals("session-a", tx.sessionId)
        assertEquals("user-1", tx.userMessageId)
        assertEquals(SendStage.PENDING, tx.stage)
    }

    @Test
    fun `a second send is refused until the first reaches a terminal state`() {
        val coordinator = SendCoordinator()
        assertNotNull(begin(coordinator))
        assertNull(begin(coordinator, "second"))
        val first = coordinator.active()!!
        assertTrue(coordinator.conclude(first.id, SendStage.FAILED))
        assertNotNull("a retry must be accepted after a failure", begin(coordinator))
    }

    @Test
    fun `every stage advances in order and reaches exactly one terminal outcome`() {
        val coordinator = SendCoordinator()
        val tx = begin(coordinator)!!
        assertTrue(coordinator.advance(tx.id, SendStage.PREPARING))
        assertTrue(coordinator.advance(tx.id, SendStage.WAITING_FOR_ENGINE))
        assertTrue(coordinator.advance(tx.id, SendStage.FORMATTING))
        assertTrue(coordinator.advance(tx.id, SendStage.GENERATING))
        assertTrue(coordinator.conclude(tx.id, SendStage.COMPLETED))
        assertEquals(SendStage.COMPLETED, coordinator.transaction(tx.id)?.stage)
        // A duplicate completion (for example a late native callback) is a no-op.
        assertFalse(coordinator.conclude(tx.id, SendStage.FAILED))
        assertFalse(coordinator.conclude(tx.id, SendStage.CANCELLED))
    }

    @Test
    fun `a completed transaction cannot be advanced again`() {
        val coordinator = SendCoordinator()
        val tx = begin(coordinator)!!
        assertTrue(coordinator.conclude(tx.id, SendStage.COMPLETED))
        assertFalse(coordinator.advance(tx.id, SendStage.GENERATING))
        assertFalse(coordinator.isActive(tx.id))
    }

    @Test
    fun `a late callback from an older turn cannot touch the new one`() {
        val coordinator = SendCoordinator()
        val first = begin(coordinator)!!
        coordinator.conclude(first.id, SendStage.CANCELLED)
        coordinator.consume(first.id)
        val second = begin(coordinator)!!
        // The abandoned turn's final callback arrives late.
        assertFalse(coordinator.advance(first.id, SendStage.COMPLETED))
        assertFalse(coordinator.isActive(first.id))
        assertTrue(coordinator.isFinished(first.id))
        assertTrue(coordinator.isActive(second.id))
        assertEquals(second.id, coordinator.active()?.id)
    }

    @Test
    fun `cancellation is terminal and keeps the transaction consumable`() {
        val coordinator = SendCoordinator()
        val tx = begin(coordinator)!!
        assertTrue(coordinator.conclude(tx.id, SendStage.CANCELLED))
        assertFalse(coordinator.isActive(tx.id))
        assertEquals(SendStage.CANCELLED, coordinator.transaction(tx.id)?.stage)
        assertEquals(tx.id, coordinator.consume(tx.id)?.id)
        assertNull(coordinator.active())
    }

    @Test
    fun `consume refuses a still-running transaction so ownership is not dropped`() {
        val coordinator = SendCoordinator()
        val tx = begin(coordinator)!!
        coordinator.advance(tx.id, SendStage.GENERATING)
        assertNull(coordinator.consume(tx.id))
        assertNotNull(coordinator.active())
    }

    @Test
    fun `finished ids are bounded so a long session does not grow`() {
        val coordinator = SendCoordinator(finishedMemory = 2)
        repeat(4) {
            val tx = begin(coordinator, "turn $it")!!
            coordinator.conclude(tx.id, SendStage.COMPLETED)
            coordinator.consume(tx.id)
        }
        assertEquals(2, coordinator.finishedIds().size)
    }

    @Test
    fun `a waiting send is cancelled on the control path and frees the slot`() {
        val coordinator = SendCoordinator()
        val tx = begin(coordinator)!!
        assertTrue(coordinator.advance(tx.id, SendStage.WAITING_FOR_ENGINE))
        assertTrue(coordinator.cancelWaiting(tx.id))
        assertNull("the waiting turn is consumed immediately", coordinator.active())
        assertFalse(coordinator.isActive(tx.id))
        assertFalse(coordinator.advance(tx.id, SendStage.GENERATING))
        // A new Send is accepted without waiting for the abandoned coroutine.
        val next = begin(coordinator, "next")!!
        assertTrue(coordinator.isActive(next.id))
        // Its late continuation still cannot touch the new turn.
        assertFalse(coordinator.advance(tx.id, SendStage.COMPLETED))
        assertFalse(coordinator.conclude(tx.id, SendStage.COMPLETED))
    }

    @Test
    fun `control-path cancellation never drops a generating or finalizing turn`() {
        val coordinator = SendCoordinator()
        val generating = begin(coordinator)!!
        assertTrue(coordinator.advance(generating.id, SendStage.GENERATING))
        assertFalse(coordinator.cancelWaiting(generating.id))
        assertTrue(coordinator.isActive(generating.id))
        assertTrue(coordinator.conclude(generating.id, SendStage.COMPLETED))
        assertTrue(coordinator.consume(generating.id) != null)

        val finalizing = begin(coordinator, "final")!!
        assertTrue(coordinator.advance(finalizing.id, SendStage.FINALIZING))
        assertFalse(coordinator.cancelWaiting(finalizing.id))
        assertTrue(coordinator.isActive(finalizing.id))
    }
}
