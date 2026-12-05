package com.littlebit.chat.data.prompt

import com.littlebit.chat.data.ChatMessage
import kotlin.math.ln

/** Honest classification of how older context was retrieved. */
enum class RetrievalMode {
    /** Deterministic local keyword/BM25 lexical scoring (not vector embeddings). */
    LEXICAL,
    /** Vector similarity from a verified local pooled embedding model. */
    SEMANTIC,
}

/** One older turn candidate for retrieval, with its original index in chat history. */
data class IndexedTurn(
    val index: Int,
    val message: ChatMessage,
)

/** One scored match returned by a [LocalRetriever]. */
data class RetrievedTurn(
    val turn: IndexedTurn,
    val score: Double,
)

/** Bounded set of relevant older turns plus explicit retrieval provenance. */
data class RetrievalResult(
    val mode: RetrievalMode,
    val selected: List<RetrievedTurn>,
    val usedTokens: Int,
)

/** Extension contract for plugging in a real local embedding retriever cleanly later. */
interface LocalEmbeddingProvider {
    fun isReady(): Boolean
    fun embed(text: String): FloatArray?
}

interface LocalRetriever {
    val mode: RetrievalMode

    fun retrieve(
        query: String,
        candidates: List<IndexedTurn>,
        tokenBudget: Int,
        countTokens: (String) -> Int,
    ): RetrievalResult
}

/**
 * Deterministic, bounded local lexical retriever (BM25 + recency bias + phrase match).
 *
 * Completely offline, operates over at most [MAX_CANDIDATES] older turns so
 * latency stays bounded on long histories, and is always tagged [RetrievalMode.LEXICAL].
 */
object LexicalContextRetriever : LocalRetriever {

    override val mode: RetrievalMode = RetrievalMode.LEXICAL

    const val MAX_CANDIDATES = 160
    const val MAX_RESULTS = 4
    private const val BM25_K1 = 1.2
    private const val BM25_B = 0.75

    private val STOPWORDS = setOf(
        "the", "and", "for", "that", "this", "with", "you", "your", "are", "was",
        "were", "have", "has", "had", "not", "but", "what", "when", "where", "how",
        "why", "can", "could", "would", "should", "from", "into", "about", "just",
        "like", "they", "them", "their", "then", "than", "also", "been", "being",
    )

    override fun retrieve(
        query: String,
        candidates: List<IndexedTurn>,
        tokenBudget: Int,
        countTokens: (String) -> Int,
    ): RetrievalResult {
        if (query.isBlank() || candidates.isEmpty() || tokenBudget <= 0) {
            return RetrievalResult(mode, emptyList(), 0)
        }
        val queryTokens = tokenize(query)
        if (queryTokens.isEmpty()) return RetrievalResult(mode, emptyList(), 0)
        val normalizedQuery = query.trim().lowercase()

        // Bound scan work deterministically on massive histories.
        val pool = if (candidates.size > MAX_CANDIDATES) candidates.takeLast(MAX_CANDIDATES) else candidates
        val docs = pool.map { it to tokenize(it.message.visibleContent) }
        val nonEmptyDocs = docs.filter { it.second.isNotEmpty() }
        if (nonEmptyDocs.isEmpty()) return RetrievalResult(mode, emptyList(), 0)

        val avgLen = nonEmptyDocs.sumOf { it.second.size }.toDouble() / nonEmptyDocs.size.toDouble()
        val nDocs = nonEmptyDocs.size.toDouble()
        val df = HashMap<String, Int>(queryTokens.size * 2)
        val uniqueQueryTerms = queryTokens.toSet()
        for (term in uniqueQueryTerms) df[term] = 0
        for ((_, docTerms) in nonEmptyDocs) {
            val docSet = docTerms.toHashSet()
            for (term in uniqueQueryTerms) {
                if (term in docSet) df[term] = (df[term] ?: 0) + 1
            }
        }

        val maxIndex = (pool.maxOfOrNull { it.index } ?: 1).coerceAtLeast(1).toDouble()
        val scored = ArrayList<RetrievedTurn>(nonEmptyDocs.size)
        for ((turn, docTerms) in nonEmptyDocs) {
            val tf = HashMap<String, Int>()
            for (t in docTerms) tf[t] = (tf[t] ?: 0) + 1
            val docLen = docTerms.size.toDouble()
            var bm25 = 0.0
            for (term in uniqueQueryTerms) {
                val freq = (tf[term] ?: 0).toDouble()
                if (freq <= 0.0) continue
                val docFreq = (df[term] ?: 0).toDouble()
                val idf = ln(((nDocs - docFreq + 0.5) / (docFreq + 0.5)) + 1.0)
                val denom = freq + BM25_K1 * (1.0 - BM25_B + BM25_B * (docLen / avgLen))
                bm25 += idf * ((freq * (BM25_K1 + 1.0)) / denom)
            }
            if (bm25 <= 0.0) continue

            // Small bonus for phrase overlap and newer position (never dominates lexical match).
            val bodyLower = turn.message.visibleContent.lowercase()
            val phraseBonus = if (normalizedQuery.length >= 6 && bodyLower.contains(normalizedQuery)) 0.35 else 0.0
            val recencyBonus = 0.05 * (turn.index.toDouble() / maxIndex)
            scored += RetrievedTurn(turn = turn, score = bm25 + phraseBonus + recencyBonus)
        }

        if (scored.isEmpty()) return RetrievalResult(mode, emptyList(), 0)

        scored.sortWith(compareByDescending<RetrievedTurn> { it.score }.thenByDescending { it.turn.index })
        val picked = ArrayList<RetrievedTurn>(MAX_RESULTS)
        var used = 0
        for (hit in scored) {
            if (picked.size >= MAX_RESULTS) break
            val line = formatSnippet(hit.turn.message)
            val cost = countTokens(line).coerceAtLeast(1)
            if (used + cost > tokenBudget) continue
            used += cost
            picked += hit
        }
        // Return in chronological chat order for coherent prompt readability.
        picked.sortBy { it.turn.index }
        return RetrievalResult(mode = mode, selected = picked, usedTokens = used)
    }

    internal fun formatSnippet(message: ChatMessage): String {
        val label = if (message.role == "user") "User" else "Assistant"
        val clean = message.visibleContent.trim().replace(Regex("\\s+"), " ").take(600)
        return "- $label: $clean"
    }

    internal fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val tokens = ArrayList<String>()
        val word = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            val charCount = Character.charCount(cp)
            val isWordChar = Character.isLetterOrDigit(cp)
            val isCjk = Character.UnicodeScript.of(cp) in setOf(
                Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA,
                Character.UnicodeScript.HANGUL,
            )
            if (isCjk) {
                if (word.isNotEmpty()) {
                    emitWord(word.toString(), tokens)
                    word.setLength(0)
                }
                tokens += String(Character.toChars(cp))
            } else if (isWordChar) {
                word.appendCodePoint(Character.toLowerCase(cp))
            } else if (word.isNotEmpty()) {
                emitWord(word.toString(), tokens)
                word.setLength(0)
            }
            i += charCount
        }
        if (word.isNotEmpty()) emitWord(word.toString(), tokens)
        return tokens
    }

    private fun emitWord(w: String, out: MutableList<String>) {
        if (w.length >= 2 && w !in STOPWORDS) out += w
    }
}
