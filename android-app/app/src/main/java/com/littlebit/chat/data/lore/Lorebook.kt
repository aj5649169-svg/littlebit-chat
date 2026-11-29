package com.littlebit.chat.data.lore

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.character.MiniJson
import com.littlebit.chat.character.toJson

/**
 * SillyTavern World Info entries and books.
 *
 * The field layout follows the `character_book` v1 shape so an exported book
 * drops straight in. Everything is pure Kotlin and pure value data: the scanner
 * and the prompt assembler never see an Android type, which keeps lore
 * behaviour unit-testable on a plain JVM.
 */
data class LoreEntry(
    val id: String,
    val keys: List<String> = emptyList(),
    val secondaryKeys: List<String> = emptyList(),
    val content: String = "",
    val comment: String = "",
    val enabled: Boolean = true,
    /** Always injected, keyword matching is skipped. */
    val constant: Boolean = false,
    /** When true every secondary key must also match. */
    val selective: Boolean = false,
    val caseSensitive: Boolean = false,
    /** Lower values are injected first, so a book reads top to bottom. */
    val insertionOrder: Int = 100,
    val position: LorePosition = LorePosition.BEFORE_CHAR,
    /** Only used by [LorePosition.AT_DEPTH]. */
    val depth: Int = 4,
    /** Higher wins when two entries share an insertion order. */
    val priority: Int = 0,
    /** How many recent messages the scan looks at; 0 means all history. */
    val scanDepth: Int = 4,
) {
    val isBlank: Boolean get() = content.isBlank() && keys.isEmpty() && secondaryKeys.isEmpty()

    /** True when this entry can fire from keywords at all. */
    val keywordTriggered: Boolean get() = !constant && (keys.isNotEmpty() || secondaryKeys.isNotEmpty())
}

/** Where an entry is injected relative to character definitions. */
enum class LorePosition(val id: String) {
    BEFORE_CHAR("before_char"),
    AFTER_CHAR("after_char"),
    AT_DEPTH("at_depth"),
    ;

    companion object {
        fun byId(raw: String?): LorePosition =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BEFORE_CHAR
    }
}

data class Lorebook(
    val id: String,
    val name: String,
    val entries: List<LoreEntry> = emptyList(),
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
) {
    val isEmpty: Boolean get() = entries.none { !it.isBlank }
    val entryCount: Int get() = entries.count { !it.isBlank }
    val label: String get() = name.ifBlank { "Unnamed book" }

    companion object {
        fun blank(): Lorebook = Lorebook(
            id = "",
            name = "",
            createdAt = System.currentTimeMillis(),
        )
    }
}

/** One entry selected by the scanner, in final injection order. */
data class LoreMatch(
    val entry: LoreEntry,
    /** Depth from the bottom of history for [LorePosition.AT_DEPTH] entries. */
    val depth: Int = 0,
) {
    val content: String get() = entry.content
}

/** Pure JSON read/write for lorebooks. No Android types. */
object LorebookJson {

    /** Refuse documents above the chat history budget. */
    const val MAX_DOC_CHARS: Long = ChatBudget.MAX_FILE_BYTES

    private const val MAX_CONTENT_CHARS = 64 * 1024

    sealed interface Result {
        data class Success(val book: Lorebook) : Result
        data class Failure(val message: String) : Result
    }

    /**
     * Parses a SillyTavern book (`{"entries":[...]}`) or a bare entry list.
     * [fallbackId] names the book when the document has no id of its own.
     */
    fun parse(json: String, fallbackId: String = ""): Result {
        if (json.isBlank()) return Result.Failure("That lorebook is empty.")
        if (json.length > MAX_DOC_CHARS) {
            return Result.Failure(ChatBudget.overLimitMessage(json.length.toLong()))
        }
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *>
            ?: return Result.Failure("Not a lorebook document.")
        val container = root["entries"]
        // `entries` is a list, one entry object, or a keyed map of entries. The
        // keyed form used to be wrapped as a single entry, so every value was
        // dropped and the import still reported success.
        val singleEntry = container is Map<*, *> &&
            (container.containsKey("keys") || container.containsKey("key") ||
                container.containsKey("content"))
        val keyedEntries = container is Map<*, *> && !singleEntry
        val sources: List<Pair<String?, Map<*, *>>> = when {
            container is List<*> -> container.mapNotNull { raw -> (raw as? Map<*, *>)?.let { null to it } }
            singleEntry -> listOf(null to (container as Map<*, *>))
            keyedEntries -> (container as Map<*, *>).entries.mapNotNull { (key, value) ->
                (value as? Map<*, *>)?.let { (key as? String) to it }
            }
            container == null -> if (root.containsKey("keys")) listOf(null to root) else emptyList()
            else -> emptyList()
        }
        val entries = ArrayList<LoreEntry>(sources.size)
        for ((key, raw) in sources) {
            // Keyed documents use "0", "1", … as entry ids unless the entry has
            // one of its own.
            readEntry(raw, fallbackId = key)?.let { entries.add(it) }
        }
        if (keyedEntries && sources.isNotEmpty() && entries.isEmpty()) {
            return Result.Failure("That lorebook has no readable entries.")
        }
        val book = Lorebook(
            id = ((root["id"] as? String)?.takeIf { it.isNotBlank() } ?: fallbackId).ifBlank { "book" },
            name = (root["name"] as? String)?.takeIf { it.isNotBlank() } ?: "Imported book",
            entries = entries,
            enabled = root["enabled"] as? Boolean ?: true,
        )
        return Result.Success(book)
    }

    private fun readEntry(raw: Map<*, *>, fallbackId: String? = null): LoreEntry? {
        val keys = MiniJson.stringList(raw["keys"]).map(String::trim).filter { it.isNotEmpty() }
        val secondary = MiniJson.stringList(raw["secondary_keys"])
            .ifEmpty { MiniJson.stringList(raw["keysecondary"]) }
            .map(String::trim).filter { it.isNotEmpty() }
        val content = MiniJson.stringOrEmpty(raw["content"]).take(MAX_CONTENT_CHARS)
        if (content.isBlank() && keys.isEmpty()) return null
        return LoreEntry(
            id = (raw["id"] as? String)?.takeIf { it.isNotBlank() }
                ?: fallbackId?.takeIf { it.isNotBlank() }
                ?: "entry-${keys.hashCode()}",
            keys = keys,
            secondaryKeys = secondary,
            content = content,
            comment = MiniJson.stringOrEmpty(raw["comment"]),
            enabled = raw["enabled"] as? Boolean ?: true,
            constant = raw["constant"] as? Boolean ?: false,
            selective = raw["selective"] as? Boolean ?: false,
            caseSensitive = raw["case_sensitive"] as? Boolean
                ?: raw["caseSensitive"] as? Boolean
                ?: false,
            insertionOrder = (raw["insertion_order"] as? Number)?.toInt()
                ?: (raw["insertionOrder"] as? Number)?.toInt()
                ?: 100,
            position = LorePosition.byId(raw["position"] as? String),
            depth = (raw["depth"] as? Number)?.toInt() ?: 4,
            priority = (raw["priority"] as? Number)?.toInt() ?: 0,
            scanDepth = (raw["scan_depth"] as? Number)?.toInt() ?: 4,
        )
    }

    /** Serializes a book in the documented v1 field order. */
    fun write(book: Lorebook): String {
        val root = LinkedHashMap<String, Any?>()
        root["id"] = book.id
        root["name"] = book.name
        root["enabled"] = book.enabled
        root["entries"] = book.entries.map { entry ->
            LinkedHashMap<String, Any?>().apply {
                put("id", entry.id)
                put("keys", entry.keys)
                put("secondary_keys", entry.secondaryKeys)
                put("content", entry.content)
                put("comment", entry.comment)
                put("enabled", entry.enabled)
                put("constant", entry.constant)
                put("selective", entry.selective)
                put("case_sensitive", entry.caseSensitive)
                put("insertion_order", entry.insertionOrder)
                put("position", entry.position.id)
                put("depth", entry.depth)
                put("priority", entry.priority)
                put("scan_depth", entry.scanDepth)
            }
        }
        return toJson(root)
    }
}