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

        // Keep newest turns verbatim backwards while budget holds, aligning cut cleanly when possible.
        var usedRecent = 0
        var keepStart = history.size
        for (i in history.indices.reversed()) {
            val msg = history[i]
            val cost = safeCount(ThinkBlocks.strip(msg.visibleContent)) + PER_TURN_OVERHEAD_TOKENS
            val wouldFit = usedRecent + cost <= historyBudget
            val mustKeepMinRecent = (history.size - i) <= MIN_RECENT_TURNS && (usedRecent + cost <= historyBudget)
            if (wouldFit || mustKeepMinRecent) {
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
        val keptHistory = if (keepStart < history.size) history.subList(keepStart, history.size) else emptyList()
        val olderCandidates = if (keepStart > 0) history.subList(0, keepStart) else emptyList()

        // If older turns were dropped AND we still have leftover budget (or enough history headroom),
        // rescue top-ranked relevant older messages using deterministic local retrieval.
        val leftover = (historyBudget - usedRecent).coerceAtLeast(0)
        var retrievalResult = RetrievalResult(retriever.mode, emptyList(), 0)
        if (includeRetrieval && olderCandidates.isNotEmpty() && leftover >= 32) {
            val indexed = olderCandidates.mapIndexed { idx, msg -> IndexedTurn(idx, msg) }
            retrievalResult = retriever.retrieve(userText, indexed, leftover, safeCount)
        }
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
}
