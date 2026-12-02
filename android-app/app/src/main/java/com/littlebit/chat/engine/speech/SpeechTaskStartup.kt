package com.littlebit.chat.engine.speech

/** Only an earlier session still draining is expected to succeed on an immediate retry. */
internal class SpeechTaskBusy(message: String) : IllegalStateException(message)

internal fun speechFailure(stage: String, error: Throwable): String {
    val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
    return "$stage. $detail"
}

/** A native task is owned by the caller only after its startup probe succeeds. */
internal inline fun <T : AutoCloseable> prepareSpeechTask(create: () -> T, probe: (T) -> Unit): T {
    val task = create()
    var ready = false
    try {
        probe(task)
        ready = true
        return task
    } finally {
        if (!ready) runCatching { task.close() }
    }
}
