package com.littlebit.chat.data.prompt

import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.PromptBudget
import com.littlebit.chat.data.lore.LoreMatch
import com.littlebit.chat.data.lore.LoreScanner
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.engine.ThinkBlocks

/**
 * Authoritative context planner tying [PromptBudget] (Rust `context.rs` / Kotlin
 * mirror), real model token counts, context notes, [LoreScanner], recent
 * history, and bounded local retrieval together before prompt formatting.
 */
object ContextPlanner {

    private const val FRAMING_OVERHEAD_TOKENS = 24
    private const val PER_TURN_OVERHEAD_TOKENS = 6
    private const val MIN_RECENT_TURNS = 2
    private const val RETRIEVAL_MIN_HISTORY_BUDGET = 192
    private const val RETRIEVAL_MIN_BUDGET = 64
    private const val RETRIEVAL_MAX_BUDGET = 256
    private const val RETRIEVAL_MIN_AVAILABLE = 32
    private const val RETRIEVAL_HEADER_TOKENS = 10

    data class PlannedContext(
        val notes: List<String>,
        val loreMatches: List<LoreMatch>,
        val summary: String?,
        val retrievedTurns: List<RetrievedTurn>,
        val retrievedBlock: String?,
        val history: List<ChatMessage>,
        val allocation: PromptBudget.Allocation,
        val retrievalMode: RetrievalMode,
        val droppedHistoryTurns: Int,
    )

    fun planTurn(
        contextCapacity: Int,
        baseSystemPrompt: String,
        noteLines: List<String>,
        lorebook: Lorebook?,
        loreScanLines: List<String>,
        authorNote: AuthorNote,
        summary: String?,
        history: List<ChatMessage>,
        userText: String,
        countTokens: (String) -> Int,
        retriever: LocalRetriever = LexicalContextRetriever,
        includeRetrieval: Boolean = true,
    ): PlannedContext {
        val safeCount: (String) -> Int = { text ->
            if (text.isEmpty()) 0 else countTokens(text).coerceAtLeast(1)
        }
        val cleanSummary = summary?.trim()?.takeIf { it.isNotEmpty() }

        // Infinite / uninitialized capacity keeps all components untouched.
        if (contextCapacity <= 0) {
            val allLore = lorebook?.takeIf { it.enabled }?.let {
                LoreScanner.scan(it, loreScanLines, tokenBudget = Int.MAX_VALUE / 4, countTokens = safeCount)
            }.orEmpty()
            val alloc = PromptBudget.allocation(
                contextCapacity = contextCapacity,
                promptTokens = safeCount(baseSystemPrompt) + safeCount(userText),
                noteTokens = noteLines.sumOf(safeCount) + allLore.sumOf { safeCount(it.content) },
                historyTokens = history.sumOf { safeCount(it.visibleContent) + PER_TURN_OVERHEAD_TOKENS },
            )
            return PlannedContext(
                notes = noteLines,
                loreMatches = allLore,
                summary = cleanSummary,
                retrievedTurns = emptyList(),
                retrievedBlock = null,
                history = history,
                allocation = alloc,
                retrievalMode = retriever.mode,
                droppedHistoryTurns = 0,
            )
        }

        val corePromptTokens = safeCount(baseSystemPrompt) +
            safeCount(userText) +
            safeCount(authorNote.text) +
            FRAMING_OVERHEAD_TOKENS

        val rawNotesTokens = noteLines.sumOf(safeCount)
        val probeLore = lorebook?.takeIf { it.enabled }?.let {
            LoreScanner.scan(it, loreScanLines, tokenBudget = contextCapacity, countTokens = safeCount)
        }.orEmpty()
        val rawLoreTokens = probeLore.sumOf { safeCount(it.content) }
        val rawCombinedNoteTokens = rawNotesTokens + rawLoreTokens
        val rawHistoryTokens = (cleanSummary?.let(safeCount) ?: 0) +
            history.sumOf { safeCount(ThinkBlocks.strip(it.visibleContent)) + PER_TURN_OVERHEAD_TOKENS }

        val allocation = PromptBudget.allocation(
            contextCapacity = contextCapacity,
            promptTokens = corePromptTokens,
            noteTokens = rawCombinedNoteTokens,
            historyTokens = rawHistoryTokens,
        )

        // Divide allocation.notes cleanly between user context notes and lore matches.
        var notesBudget = allocation.notes
        val keptNotes = ArrayList<String>(noteLines.size)
        if (notesBudget > 0 && noteLines.isNotEmpty()) {
            val reserveForLore = if (probeLore.isNotEmpty()) notesBudget / 2 else 0
            val maxPinnedNotes = (notesBudget - reserveForLore).coerceAtLeast(notesBudget.coerceAtMost(rawNotesTokens))
            var usedByPinned = 0
            for (line in noteLines) {
                val cost = safeCount(line)
                if (usedByPinned + cost <= maxPinnedNotes) {
                    keptNotes += line
                    usedByPinned += cost
                }
            }
            notesBudget = (notesBudget - usedByPinned).coerceAtLeast(0)
        }

        val keptLore = if (notesBudget > 0 && lorebook?.enabled == true) {
            LoreScanner.scan(lorebook, loreScanLines, tokenBudget = notesBudget, countTokens = safeCount)
        } else {
            emptyList()
        }

        // Divide allocation.history cleanly between summary, recent verbatim turns, and lexical retrieval.
        var historyBudget = allocation.history
        var keptSummary: String? = null
        if (cleanSummary != null && historyBudget > 0) {
            val sumCost = safeCount(cleanSummary) + 12
            val maxSummaryBudget = if (history.isEmpty()) historyBudget else (historyBudget / 3).coerceAtLeast(48)
            if (sumCost <= maxSummaryBudget && sumCost <= historyBudget) {
                keptSummary = cleanSummary
                historyBudget -= sumCost
            }
        }

        // Keep newest turns verbatim backwards, reserving a bounded slice for local retrieval
        // whenever older turns overflow the window (never starving retrieval behind recent fill).
        var (keepStart, usedRecent) = selectRecentWindow(history, historyBudget, safeCount)
        var olderCandidates = if (keepStart > 0) history.subList(0, keepStart) else emptyList()

        val canRetrieve = includeRetrieval &&
            olderCandidates.isNotEmpty() &&
            userText.isNotBlank() &&
            historyBudget >= RETRIEVAL_MIN_HISTORY_BUDGET
        var retrievalResult = RetrievalResult(retriever.mode, emptyList(), 0)
        if (canRetrieve) {
            val retrievalCap = (historyBudget / 4).coerceIn(RETRIEVAL_MIN_BUDGET, RETRIEVAL_MAX_BUDGET)
            val recentTarget = (historyBudget - retrievalCap).coerceAtLeast(MIN_RECENT_TURNS * 16)
            if (usedRecent > recentTarget) {
                val shrunk = selectRecentWindow(history, recentTarget, safeCount)
                keepStart = shrunk.first
                usedRecent = shrunk.second
                olderCandidates = if (keepStart > 0) history.subList(0, keepStart) else emptyList()
            }
            val retrievalBudget = (historyBudget - usedRecent - RETRIEVAL_HEADER_TOKENS).coerceAtLeast(0)
            if (olderCandidates.isNotEmpty() && retrievalBudget >= RETRIEVAL_MIN_AVAILABLE) {
                val indexed = olderCandidates.mapIndexed { idx, msg -> IndexedTurn(idx, msg) }
                retrievalResult = retriever.retrieve(userText, indexed, retrievalBudget, safeCount)
            }
            // If retrieval found nothing, restore full historyBudget to recent turns with zero waste.
            if (retrievalResult.selected.isEmpty()) {
                // Only the window start matters from here; `usedRecent` is not
                // read again, so this path does not reassign it.
                keepStart = selectRecentWindow(history, historyBudget, safeCount).first
                olderCandidates = if (keepStart > 0) history.subList(0, keepStart) else emptyList()
            }
        }
        val keptHistory = if (keepStart < history.size) history.subList(keepStart, history.size) else emptyList()
        val retrievedBlock = if (retrievalResult.selected.isEmpty()) {
            null
        } else {
            val modeTag = if (retrievalResult.mode == RetrievalMode.SEMANTIC) "semantic search" else "lexical match"
            buildString {
                append("Relevant earlier turns (").append(modeTag).append("):\n")
                retrievalResult.selected.forEach { hit ->
                    append(LexicalContextRetriever.formatSnippet(hit.turn.message)).append('\n')
                }
            }.trimEnd()
        }

        return PlannedContext(
            notes = keptNotes,
            loreMatches = keptLore,
            summary = keptSummary,
            retrievedTurns = retrievalResult.selected,
            retrievedBlock = retrievedBlock,
            history = keptHistory,
            allocation = allocation,
            retrievalMode = retrievalResult.mode,
            droppedHistoryTurns = (olderCandidates.size - retrievalResult.selected.size).coerceAtLeast(0),
        )
    }

    private fun selectRecentWindow(
        history: List<ChatMessage>,
        budget: Int,
        safeCount: (String) -> Int,
    ): Pair<Int, Int> {
        var usedRecent = 0
        var keepStart = history.size
        for (i in history.indices.reversed()) {
            val cost = safeCount(ThinkBlocks.strip(history[i].visibleContent)) + PER_TURN_OVERHEAD_TOKENS
            if (usedRecent + cost <= budget) {
                usedRecent += cost
                keepStart = i
            } else {
                break
            }
        }
        // Keep user/assistant pairs aligned unless doing so would empty history.
        if (keepStart in 1 until history.size && history[keepStart].role == "assistant") {
            val candidate = keepStart + 1
            if (candidate < history.size) {
                val droppedCost = safeCount(ThinkBlocks.strip(history[keepStart].visibleContent)) + PER_TURN_OVERHEAD_TOKENS
                usedRecent = (usedRecent - droppedCost).coerceAtLeast(0)
                keepStart = candidate
            }
        }
        return keepStart to usedRecent
    }
}
