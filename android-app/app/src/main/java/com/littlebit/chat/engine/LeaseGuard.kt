package com.littlebit.chat.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Runs [body] only while [lease] is held, and always runs [cleanup].
 *
 * The caller claims the lease, so a cancellation can land between the claim and
 * the first suspension point inside [body]. Everything fallible therefore lives
 * inside the `try`, and [cleanup] (thread restore plus lease release) runs even
 * when the coroutine is already cancelled on entry — a pre-warm that lost its
 * thread before touching native code must not keep the engine lease.
 *
 * @return [body]'s result, or null when there is no lease to own.
 */
internal suspend fun <T : Any> withOwnedLease(
    lease: Any?,
    before: () -> Unit,
    cleanup: () -> Unit,
    body: suspend () -> T,
): T? {
    if (lease == null) return null
    try {
        currentCoroutineContext().ensureActive()
        before()
        return body()
    } finally {
        cleanup()
    }
}
