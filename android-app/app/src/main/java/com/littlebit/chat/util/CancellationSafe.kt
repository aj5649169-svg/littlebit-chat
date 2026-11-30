package com.littlebit.chat.util

import kotlinx.coroutines.CancellationException

/**
 * `runCatching` for suspend work.
 *
 * `runCatching` catches `Throwable`, including the [CancellationException] the
 * coroutine machinery throws when its scope is cancelled. Swallowing it makes a
 * cancelled render or copy look like an ordinary failure and lets the work
 * continue after its owner is gone. This wrapper rethrows cancellation and
 * records only real failures.
 */
internal suspend fun <T> catchingCancellation(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }
