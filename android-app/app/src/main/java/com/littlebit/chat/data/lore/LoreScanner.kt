package com.littlebit.chat.data.lore

/**
 * Lore matching over recent chat text.
 *
 * Pure Kotlin: the scanner only needs "does this text contain that keyword", so
 * the whole thing is unit-testable and injectable into the prompt assembler
 * without an engine or a context.
 */
object LoreScanner {

    /** Recursive expansion never goes deeper than this. */
    const val MAX_RECURSION_DEPTH = 3

    /** Default token budget for injected lore per prompt. */
    const val DEFAULT_TOKEN_BUDGET = 512

    /**
     * Entries that fire for [history], in final injection order.
     *
     * Rules, in order:
     * - constant entries always fire, and never contribute their keyword match;
     * - a keyword must appear in the recent [LoreEntry.scanDepth] messages;
     * - `selective` entries need every secondary key to match too;
     * - recursive entries are expanded depth-first with a visited-set guard, so
     *   a cycle in the book degrades to a single pass instead of hanging;
     * - the result is sorted by `insertionOrder` then `priority`, then the token
     *   budget is applied from the top of that list.
     *
     * [countTokens] is injected so the budget can use a real engine token count
     * in the app and a character estimate in tests.
     */
    fun scan(
        book: Lorebook,
        history: List<String>,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET,
        countTokens: (String) -> Int = ::estimateTokens,
    ): List<LoreMatch> {
        if (book.isEmpty || !book.enabled) return emptyList()
        val fired = LinkedHashMap<String, LoreEntry>()
        // Seeded with the constant entries, which are unconditional.
        for (entry in book.entries) {
            if (!entry.enabled || entry.isBlank) continue
            if (entry.constant) fired[entry.id] = entry
        }
        for (entry in book.entries) {
            if (!entry.enabled || entry.isBlank || entry.constant) continue
            if (!matches(entry, history)) continue
            expand(book, entry, fired, depth = 1)
        }
        return bounded(fired.values.sortedWith(order()), tokenBudget, countTokens)
    }

    /** The recent messages an entry is allowed to match against. */
    fun windowFor(entry: LoreEntry, history: List<String>): List<String> =
        if (entry.scanDepth <= 0) history else history.takeLast(entry.scanDepth)

    /** True when [entry] fires inside its own scan window of [history]. */
    fun matches(entry: LoreEntry, history: List<String>): Boolean {
        if (entry.constant) return true
        if (!entry.keywordTriggered) return false
        val text = windowFor(entry, history).joinToString("\n")
        if (entry.keys.isNotEmpty()) {
            val any = entry.keys.any { contains(text, it, entry.caseSensitive) }
            if (!any) return false
        }
        if (entry.selective) {
            val all = entry.secondaryKeys.isNotEmpty() &&
                entry.secondaryKeys.all { contains(text, it, entry.caseSensitive) }
            if (!all) return false
        }
        return true
    }

    private fun contains(text: String, needle: String, caseSensitive: Boolean): Boolean {
        if (needle.isEmpty()) return false
        return if (caseSensitive) text.contains(needle) else {
            val haystack = text.lowercase()
            val key = needle.lowercase()
            var from = 0
            while (true) {
                val at = haystack.indexOf(key, from)
                if (at < 0) return false
                // Only whole-token hits, so "art" does not fire inside "start".
                if (isBoundary(haystack, at, key.length)) return true
                from = at + 1
            }
        }
    }

    private fun isBoundary(text: String, at: Int, length: Int): Boolean {
        val before = at == 0 || !text[at - 1].isLetterOrDigit()
        val after = at + length >= text.length || !text[at + length].isLetterOrDigit()
        return before && after
    }

    private fun expand(
        book: Lorebook,
        entry: LoreEntry,
        fired: MutableMap<String, LoreEntry>,
        depth: Int,
    ) {
        if (fired.put(entry.id, entry) != null) return
        if (depth >= MAX_RECURSION_DEPTH) return
        val children = book.entries.filter { it.id != entry.id && matches(it, listOf(entry.content)) }
        for (child in children) expand(book, child, fired, depth + 1)
    }

    private fun order(): Comparator<LoreEntry> =
        compareBy({ it.insertionOrder }, { -it.priority }, { it.id })

    private fun bounded(
        entries: List<LoreEntry>,
        tokenBudget: Int,
        countTokens: (String) -> Int,
    ): List<LoreMatch> {
        if (tokenBudget <= 0) return emptyList()
        var used = 0
        val out = ArrayList<LoreMatch>(entries.size)
        for (entry in entries) {
            val cost = countTokens(entry.content)
            if (out.isNotEmpty() && used + cost > tokenBudget) continue
            used += cost
            out.add(LoreMatch(entry))
        }
        return out
    }

    /** Rough token estimate, used when no engine count is available. */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var words = 0
        var chars = 0
        for (c in text) {
            chars++
            if (c.isWhitespace() || c == '\n') words++
        }
        // ~4 chars per token for Latin text, plus one token per word.
        return (chars / 4).coerceAtLeast(words)
    }
}