package com.littlebit.chat.data

/**
 * Auto-summarization planning. Pure Kotlin, no Android types, so the thresholds
 * and turn selection are unit-testable on a plain JVM.
 *
 * The chat keeps every raw message in SQLite. Summarization only ever decides
 * *which* turns to fold into the rolling summary block and *when* the fold is
 * worth a generation, so a failed or refused summary leaves the raw history
 * exactly as it was.
 */
object ChatSummary {

    /** Context fraction at which a summary is requested. */
    const val DEFAULT_THRESHOLD = 0.8f

    /** Newest turns always sent verbatim so the model keeps its footing. */
    const val DEFAULT_KEEP_RECENT = 6

    /** Hard cap on turns handed to the summarizer in one call. */
    const val MAX_TURNS_PER_SUMMARY = 120

    /** Hard cap on the stored summary, mirroring [ChatBudget.MAX_FILE_BYTES]. */
    const val MAX_SUMMARY_CHARS = 64 * 1024

    /**
     * Share of the context window the summarizer may consume (CTX-02).
     *
     * Feeding every selected turn in at once made the summary request itself
     * overflow at the 0.8 threshold — a 512-token window could not hold the
     * transcript plus a 512-token answer — and the fold was dropped without a
     * word. 70 % leaves the remaining 30 % for the notes it writes back.
     */
    const val SUMMARY_INPUT_FRACTION = 0.7f

    /** Below this an input budget is too small for notes worth storing. */
    const val MIN_SUMMARY_INPUT_TOKENS = 64

    /** Appended when a single turn is cut down to fit the summary budget. */
    const val TRUNCATION_MARKER = "\n[...truncated to fit context window]"

    /** CTX-03: manual compaction with nothing loaded explains itself. */
    const val NO_MODEL_MESSAGE = "Load a model first to summarize this chat."

    const val ALREADY_RUNNING_MESSAGE = "A summary is already running."

    const val ENGINE_BUSY_MESSAGE = "Finish the current task before compacting."

    /**
     * Why a fold cannot start, or null when it can.
     *
     * Kept pure so the refusal table is JVM-testable without an engine, and so
     * the ViewModel cannot drift back into a silent `return`.
     */
    fun compactionBlocker(
        loaded: Boolean,
        summarizing: Boolean = false,
        engineBusy: Boolean = false,
    ): String? = when {
        summarizing -> ALREADY_RUNNING_MESSAGE
        !loaded -> NO_MODEL_MESSAGE
        engineBusy -> ENGINE_BUSY_MESSAGE
        else -> null
    }

    /** Tokens a summary request may use for [contextCapacity]; 0 when unknown. */
    fun inputBudget(contextCapacity: Int): Int {
        if (contextCapacity <= 0) return 0
        return (contextCapacity * SUMMARY_INPUT_FRACTION).toInt()
            .coerceAtLeast(MIN_SUMMARY_INPUT_TOKENS)
    }

    /**
     * Newest-first greedy selection of [turns] whose rendered prompt fits
     * [budget]. Older turns are added while there is room, so a tight window
     * still folds the most recent history instead of failing.
     *
     * [turns] must be oldest-first. When even the newest turn is over budget it
     * is cut down to its longest fitting prefix plus [TRUNCATION_MARKER] rather
     * than dropped.
     */
    fun fitTurnsToBudget(
        turns: List<ChatMessage>,
        budget: Int,
        promptFor: (List<ChatMessage>) -> String,
        tokenSize: (String) -> Int,
    ): List<ChatMessage> {
        if (turns.isEmpty() || budget <= 0) return emptyList()
        val selected = ArrayList<ChatMessage>()
        for (index in turns.indices.reversed()) {
            selected.add(0, turns[index])
            if (tokenSize(promptFor(selected)) > budget) {
                // Every further turn only adds tokens, so the first overflow is
                // the end of the selection.
                selected.removeAt(0)
                break
            }
        }
        if (selected.isNotEmpty()) return selected
        val newest = turns.last()
        var text = newest.content
        while (text.isNotEmpty()) {
            val candidate = newest.copy(content = text + TRUNCATION_MARKER)
            if (tokenSize(promptFor(listOf(candidate))) <= budget) return listOf(candidate)
            text = text.dropLast((text.length / 4).coerceAtLeast(1))
        }
        return emptyList()
    }

    /**
     * True when [usedTokens] has reached [threshold] of [contextCapacity].
     *
     * A non-positive capacity means "unknown", which never triggers a summary:
     * guessing here would spend a generation for no benefit.
     */
    fun shouldSummarize(
        usedTokens: Int,
        contextCapacity: Int,
        threshold: Float = DEFAULT_THRESHOLD,
    ): Boolean {
        if (contextCapacity <= 0) return false
        if (usedTokens <= 0) return false
        val ratio = threshold.coerceIn(0.05f, 0.99f)
        // Float domain on purpose: `1000f * 0.8f` lands exactly on `800f`, so
        // an 80%-full context fires and one token less does not. Converting to
        // Double first would keep the 0.8f representation error and miss the
        // boundary by 1e-8.
        return usedTokens.toFloat() + TOLERANCE >= contextCapacity.toFloat() * ratio
    }

    /**
     * Turns folded into the summary, oldest first: everything except the newest
     * [keepRecentCount] messages. The cut is only allowed on a user turn so a
     * summary never orphaned a reply from its question.
     */
    fun selectTurnsToSummarize(
        messages: List<ChatMessage>,
        keepRecentCount: Int = DEFAULT_KEEP_RECENT,
    ): List<ChatMessage> {
        if (messages.isEmpty()) return emptyList()
        val keep = keepRecentCount.coerceAtLeast(0)
        if (messages.size <= keep) return emptyList()
        val boundary = (messages.size - keep).coerceIn(0, messages.size)
        var cut = boundary
        while (cut < messages.size && messages[cut].role != "user") cut++
        if (cut >= messages.size) return emptyList()
        val turns = messages.subList(0, cut)
            .filter { it.role != "system" || !ChatBudget.isTrimmedNotice(it.content) }
        return if (turns.size > MAX_TURNS_PER_SUMMARY) turns.takeLast(MAX_TURNS_PER_SUMMARY) else turns
    }

    /** Incremental selection starting strictly after [alreadyFoldedCount] previously compacted messages. */
    data class IncrementalSelection(
        val turns: List<ChatMessage>,
        val nextFoldedCount: Int,
    )

    fun selectIncrementalFold(
        messages: List<ChatMessage>,
        alreadyFoldedCount: Int,
        keepRecentCount: Int = DEFAULT_KEEP_RECENT,
    ): IncrementalSelection {
        if (messages.isEmpty()) return IncrementalSelection(emptyList(), 0)
        val keep = keepRecentCount.coerceAtLeast(0)
        if (messages.size <= keep) return IncrementalSelection(emptyList(), alreadyFoldedCount.coerceAtLeast(0))
        val start = alreadyFoldedCount.coerceIn(0, messages.size)
        val boundary = (messages.size - keep).coerceIn(0, messages.size)
        var cut = boundary
        while (cut < messages.size && messages[cut].role != "user") cut++
        if (cut >= messages.size || cut <= start) {
            return IncrementalSelection(emptyList(), alreadyFoldedCount.coerceAtLeast(0))
        }
        val slice = messages.subList(start, cut)
            .filter { it.role != "system" || !ChatBudget.isTrimmedNotice(it.content) }
        val bounded = if (slice.size > MAX_TURNS_PER_SUMMARY) slice.takeLast(MAX_TURNS_PER_SUMMARY) else slice
        return IncrementalSelection(turns = bounded, nextFoldedCount = cut)
    }

    /**
     * Instruction block handed to the model when producing or extending the
     * rolling summary. [turns] are rendered as plain `role: content` lines so
     * the request is small and template-independent.
     */
    fun buildSummaryPrompt(existingSummary: String, turns: List<ChatMessage>): String {
        if (turns.isEmpty()) return ""
        val transcript = turns.joinToString("\n") { message ->
            "${message.role}: ${message.content.trim().take(MAX_TURN_CHARS)}"
        }
        return buildString {
            append("Summarize the earlier part of this conversation as compact notes.\n")
            append("Keep decisions, constraints, names, numbers, and unfinished tasks. Drop greetings and filler.\n")
            append("Write plain notes, at most 150 words, no preamble.\n")
            if (existingSummary.isNotBlank()) {
                append("\nExisting notes to extend (keep anything still relevant):\n")
                append(existingSummary.take(MAX_SUMMARY_CHARS).trim()).append('\n')
            }
            append("\nConversation to fold in:\n").append(transcript).append('\n')
        }
    }

    /** Prompt used when the user asks for a summary by hand. */
    fun manualSummaryPrompt(existingSummary: String, turns: List<ChatMessage>): String =
        buildSummaryPrompt(existingSummary, turns)

    /**
     * Folds a produced summary into the stored one. A blank result keeps the
     * previous notes, and the merged text is capped so a runaway generation can
     * not grow without bound.
     */
    fun mergeSummary(existingSummary: String, produced: String): String {
        val trimmed = produced.trim()
        if (trimmed.isBlank()) return existingSummary.take(MAX_SUMMARY_CHARS)
        val existing = existingSummary.trim()
        if (existing.isBlank()) return trimmed.take(MAX_SUMMARY_CHARS)
        if (trimmed == existing) return existing.take(MAX_SUMMARY_CHARS)
        val merged = if (existing.endsWith(trimmed)) existing else "$existing\n$trimmed"
        return merged.take(MAX_SUMMARY_CHARS)
    }

    /** Sentinel stored when no summary has ever been produced. */
    const val NO_SUMMARY = -1

    /**
     * Compact system block carrying the stored notes. The label tells the
     * model this is a digest of turns it already saw, so it does not answer
     * from the summary alone.
     */
    fun promptBlock(summary: String): String {
        if (summary.isBlank()) return ""
        return "\n\nSummary of earlier turns, already discussed with the user:\n" +
            summary.trim().take(MAX_SUMMARY_CHARS)
    }

    private const val MAX_TURN_CHARS = 4_000

    /** Absorbs the last float rounding step at an exact threshold boundary. */
    private const val TOLERANCE = 1e-4f
}