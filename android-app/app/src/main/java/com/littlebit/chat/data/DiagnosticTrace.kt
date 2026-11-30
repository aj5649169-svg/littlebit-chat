package com.littlebit.chat.data

/** One offline diagnostic event. Never contains prompt or conversation text. */
data class DiagnosticEvent(
    val sequence: Long,
    val wallClockMs: Long,
    val elapsedMs: Long,
    val operation: String,
    val event: String,
    val detail: String,
)

/**
 * Bounded in-memory trace used by the Settings → Diagnostics page.
 *
 * Pure Kotlin (no Android, no files) so ordering, capacity and redaction are
 * covered by a plain-JVM test. [Diagnostics] adds persistence.
 */
class DiagnosticTrace(private val capacity: Int = 256) {

    private val events = ArrayDeque<DiagnosticEvent>()
    private var sequence = 0L

    @Synchronized
    fun add(
        wallClockMs: Long,
        elapsedMs: Long,
        operation: String,
        event: String,
        detail: String = "",
    ): DiagnosticEvent {
        val record = DiagnosticEvent(
            sequence = ++sequence,
            wallClockMs = wallClockMs,
            elapsedMs = elapsedMs,
            operation = sanitize(operation),
            event = sanitize(event).uppercase(),
            detail = sanitize(detail),
        )
        events.addLast(record)
        while (events.size > capacity.coerceAtLeast(1)) events.removeFirst()
        return record
    }

    @Synchronized
    fun snapshot(): List<DiagnosticEvent> = events.toList()

    @Synchronized
    fun size(): Int = events.size

    @Synchronized
    fun clear() {
        events.clear()
        sequence = 0L
    }

    /** Formats a readable, one-event-per-line block. */
    fun format(records: List<DiagnosticEvent> = snapshot()): String = buildString {
        records.forEach { record ->
            append('[').append(formatElapsed(record.elapsedMs)).append("] ")
            append(record.operation).append(' ').append(record.event)
            if (record.detail.isNotEmpty()) append(" · ").append(record.detail)
            append('\n')
        }
    }

    companion object {
        /** Keeps user content and newlines out of the trace. */
        fun sanitize(value: String): String =
            value.replace(Regex("\\s+"), " ").trim().take(MAX_DETAIL)

        fun formatElapsed(elapsedMs: Long): String {
            val seconds = elapsedMs / 1000.0
            return "%8.3fs".format(seconds)
        }

        private const val MAX_DETAIL = 240
    }
}
