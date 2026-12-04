package com.littlebit.chat.data.db

import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ReplyVariant
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.engine.ReplyTiming
import com.littlebit.chat.net.JsonScan
import java.util.UUID

/**
 * SQLite schema and pure row mappings for chat history.
 *
 * Nothing in this file touches the Android framework, so the schema contract and
 * message round trip stay testable on a plain JVM. [ChatDao] is the only place
 * that binds these statements to a real cursor.
 */
object ChatSql {

    const val DATABASE_VERSION = 4
    const val DATABASE_NAME = "chats.db"

    const val PRAGMA_FOREIGN_KEYS = "PRAGMA foreign_keys=ON"
    const val PRAGMA_SYNCHRONOUS_NORMAL = "PRAGMA synchronous=NORMAL"
    const val PRAGMA_JOURNAL_MODE_WAL = "PRAGMA journal_mode=WAL"

    object Chats {
        const val TABLE = "chats"
        const val ID = "id"
        const val TITLE = "title"
        const val CREATED_AT = "created_at"
        const val UPDATED_AT = "updated_at"
        const val PINNED = "pinned"
        const val TRIMMED = "trimmed"
        const val ASSISTANT_ID = "assistant_id"
        const val LINK = "link"
        const val SUMMARY_TEXT = "summary_text"
        const val SUMMARIZED_UNTIL = "summarized_until_ordinal"
    }

    object Variants {
        const val TABLE = "variants"
        const val ID = "id"
        const val MESSAGE_ID = "message_id"
        const val ORDINAL = "ordinal"
        const val CONTENT = "content"
        const val TIMING_JSON = "timing_json"
        const val CREATED_AT = "created_at"
    }

    object Messages {
        const val TABLE = "messages"
        const val ID = "id"
        const val CHAT_ID = "chat_id"
        const val ORDINAL = "ordinal"
        const val ROLE = "role"
        const val CONTENT = "content"
        const val FAST = "fast"
        const val CUT_OFF = "cut_off"
        const val BACKEND = "backend"
        const val SEARCH_QUERY = "search_query"
        const val TIMING_JSON = "timing_json"
        const val CREATED_AT = "created_at"
        const val ACTIVE_VARIANT = "active_variant"
        /** Attachment file name relative to the app-private `attachments/` dir. */
        const val IMAGE_PATH = "image_path"
    }

    object Sources {
        const val TABLE = "sources"
        const val MESSAGE_ID = "message_id"
        const val URL = "url"
        const val TITLE = "title"
    }

    val CREATE_CHATS = """
        CREATE TABLE IF NOT EXISTS chats (
            id TEXT PRIMARY KEY NOT NULL,
            title TEXT NOT NULL DEFAULT 'New chat',
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0,
            pinned INTEGER NOT NULL DEFAULT 0,
            trimmed INTEGER NOT NULL DEFAULT 0,
            assistant_id TEXT NOT NULL DEFAULT '',
            link TEXT NOT NULL DEFAULT '',
            summary_text TEXT,
            summarized_until_ordinal INTEGER NOT NULL DEFAULT -1
        )
    """.trimIndent()

    val CREATE_MESSAGES = """
        CREATE TABLE IF NOT EXISTS messages (
            id TEXT PRIMARY KEY NOT NULL,
            chat_id TEXT NOT NULL,
            ordinal INTEGER NOT NULL,
            role TEXT NOT NULL,
            content TEXT NOT NULL,
            fast INTEGER NOT NULL DEFAULT 0,
            cut_off INTEGER NOT NULL DEFAULT 0,
            backend TEXT NOT NULL DEFAULT '',
            search_query TEXT NOT NULL DEFAULT '',
            timing_json TEXT,
            created_at INTEGER NOT NULL DEFAULT 0,
            active_variant INTEGER NOT NULL DEFAULT 0,
            image_path TEXT,
            FOREIGN KEY (chat_id) REFERENCES chats(id) ON DELETE CASCADE
        )
    """.trimIndent()

    val CREATE_SOURCES = """
        CREATE TABLE IF NOT EXISTS sources (
            message_id TEXT NOT NULL,
            url TEXT NOT NULL,
            title TEXT,
            PRIMARY KEY (message_id, url),
            FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
        )
    """.trimIndent()

    val CREATE_MESSAGES_INDEX =
        "CREATE INDEX IF NOT EXISTS idx_messages_chat_ordinal ON messages(chat_id, ordinal)"

    val CREATE_VARIANTS = """
        CREATE TABLE IF NOT EXISTS variants (
            id TEXT PRIMARY KEY NOT NULL,
            message_id TEXT NOT NULL,
            ordinal INTEGER NOT NULL,
            content TEXT NOT NULL,
            timing_json TEXT,
            created_at INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
        )
    """.trimIndent()

    val CREATE_VARIANTS_INDEX =
        "CREATE INDEX IF NOT EXISTS idx_variants_message_ordinal ON variants(message_id, ordinal)"

    /**
     * Fresh-install schema: the complete v2 shape, byte for byte what a v1
     * database reaches through [V2_STEPS]. `onCreate` previously installed only
     * the v1 tables, so every fresh v1.3.7/v1.3.9 install was missing the summary
     * columns, `active_variant` and the `variants` table.
     */
    val CREATE_STATEMENTS: List<String> = listOf(
        CREATE_CHATS,
        CREATE_MESSAGES,
        CREATE_SOURCES,
        CREATE_MESSAGES_INDEX,
        CREATE_VARIANTS,
        CREATE_VARIANTS_INDEX,
    )

    /** One v1 -> v2 upgrade step. */
    sealed interface Step {
        /** `ALTER TABLE ... ADD COLUMN`; skipped when the column already exists. */
        data class AddColumn(val table: String, val column: String, val sql: String) : Step
        /** DDL that is already idempotent (`CREATE ... IF NOT EXISTS`). */
        data class Raw(val sql: String) : Step
    }

    /**
     * v1 -> v2, applied in [ChatDb.onUpgrade]. Every step is additive, so an
     * existing history is never dropped or rewritten. Column steps are guarded
     * by a `PRAGMA table_info` check, so replaying a partially applied upgrade
     * cannot fail with a duplicate column.
     */
    val V2_STEPS: List<Step> = listOf(
        Step.AddColumn(
            table = Chats.TABLE,
            column = Chats.SUMMARY_TEXT,
            sql = "ALTER TABLE ${Chats.TABLE} ADD COLUMN ${Chats.SUMMARY_TEXT} TEXT",
        ),
        // -1 mirrors [com.littlebit.chat.data.ChatSummary.NO_SUMMARY]; the schema file
        // stays free of data-layer imports.
        Step.AddColumn(
            table = Chats.TABLE,
            column = Chats.SUMMARIZED_UNTIL,
            sql = "ALTER TABLE ${Chats.TABLE} ADD COLUMN ${Chats.SUMMARIZED_UNTIL} INTEGER NOT NULL DEFAULT -1",
        ),
        Step.AddColumn(
            table = Messages.TABLE,
            column = Messages.ACTIVE_VARIANT,
            sql = "ALTER TABLE ${Messages.TABLE} ADD COLUMN ${Messages.ACTIVE_VARIANT} INTEGER NOT NULL DEFAULT 0",
        ),
        Step.Raw(CREATE_VARIANTS),
        Step.Raw(CREATE_VARIANTS_INDEX),
    )

    /** Flat view of [V2_STEPS] for tests and migration tooling. */
    val UPGRADE_STATEMENTS: List<String> = V2_STEPS.map { step ->
        when (step) {
            is Step.AddColumn -> step.sql
            is Step.Raw -> step.sql
        }
    }

    /**
     * v2 -> v3: one nullable column remembers the image attached to a user
     * turn. Additive only, so existing chats keep every row and every swipe.
     */
    val V3_STEPS: List<Step> = listOf(
        Step.AddColumn(
            table = Messages.TABLE,
            column = Messages.IMAGE_PATH,
            sql = "ALTER TABLE ${Messages.TABLE} ADD COLUMN ${Messages.IMAGE_PATH} TEXT",
        ),
    )

    /** Flat view of [V3_STEPS] for tests and migration tooling. */
    val UPGRADE_STATEMENTS_V3: List<String> = V3_STEPS.map { step ->
        when (step) {
            is Step.AddColumn -> step.sql
            is Step.Raw -> step.sql
        }
    }

    val ADD_SOURCE_TITLE = "ALTER TABLE ${Sources.TABLE} ADD COLUMN ${Sources.TITLE} TEXT"

    val SELECT_CHATS = """
        SELECT id, title, created_at, updated_at, pinned, trimmed, assistant_id, link,
               summary_text, summarized_until_ordinal
        FROM chats
        ORDER BY pinned DESC, updated_at DESC
    """.trimIndent()

    val SELECT_VARIANTS = """
        SELECT id, message_id, ordinal, content, timing_json, created_at
        FROM variants
    """.trimIndent()

    val SELECT_MESSAGES = """
        SELECT id, chat_id, ordinal, role, content, fast, cut_off, backend,
               search_query, timing_json, created_at, image_path
        FROM messages
    """.trimIndent()

    /** SQL for one page. [beforeOrdinal] is exclusive and rows are newest first. */
    fun pageQuery(beforeOrdinal: Long?): String = buildString {
        append(SELECT_MESSAGES)
        append(" WHERE chat_id = ?")
        if (beforeOrdinal != null) append(" AND ordinal < ?")
        append(" ORDER BY ordinal DESC LIMIT ?")
    }

    /**
     * Plan for replacing one loaded suffix while preserving older pages.
     *
     * The global [ChatBudget.MAX_MESSAGES_PER_CHAT] limit is applied oldest
     * first: unloaded rows are removed before any row from the incoming loaded
     * range. When every older row is removed, the retained incoming range is
     * rebased to [olderFirstOrdinal] so stored ordinals remain contiguous and
     * list indexes can still be mapped to ordinals safely.
     */
    fun planReplacement(
        olderFirstOrdinal: Int?,
        olderCount: Int,
        startOrdinal: Int,
        incomingCount: Int,
    ): ReplacementPlan {
        val older = olderCount.coerceAtLeast(0)
        val incoming = incomingCount.coerceAtLeast(0)
        val excess = (older + incoming - ChatBudget.MAX_MESSAGES_PER_CHAT).coerceAtLeast(0)
        val removeOlder = minOf(older, excess)
        val removeIncoming = (excess - removeOlder).coerceAtMost(incoming)
        val retainedCount = incoming - removeIncoming
        val retainedStart = if (
            older > 0 && removeOlder == older && olderFirstOrdinal != null
        ) {
            olderFirstOrdinal.coerceAtLeast(0)
        } else {
            startOrdinal.coerceAtLeast(0)
        }
        return ReplacementPlan(
            removeOlder = removeOlder,
            removeIncoming = removeIncoming,
            retainedIncomingStart = retainedStart,
            retainedIncomingCount = retainedCount,
            dropped = removeOlder + removeIncoming,
        )
    }

    fun messageId(chatId: String, ordinal: Int): String = "$chatId#$ordinal"

    /**
     * Stored id for a message row.
     *
     * A message's own UUID is kept unless it is already taken. `messages.id` is
     * a global primary key, so forking a chat or importing the same document
     * twice must give the copy a fresh identity instead of colliding.
     */
    fun storedMessageId(
        preferredId: String,
        takenIds: Set<String>,
        fresh: () -> String = { UUID.randomUUID().toString() },
    ): String = if (preferredId.isNotBlank() && preferredId !in takenIds) preferredId else fresh()

    fun timingJson(timing: ReplyTiming?): String? {
        if (timing == null) return null
        return buildString {
            append("{\"promptTokens\":").append(timing.promptTokens)
            append(",\"promptMs\":").append(timing.promptMs)
            append(",\"tokens\":").append(timing.tokens)
            append(",\"genMs\":").append(timing.genMs)
            append(",\"firstMs\":").append(timing.firstMs)
            append(",\"used\":").append(timing.used)
            append(",\"capacity\":").append(timing.capacity)
            if (timing.thinkingMs > 0.0) append(",\"thinkingMs\":").append(timing.thinkingMs)
            append('}')
        }
    }

    fun timingFromJson(json: String?): ReplyTiming? {
        if (json.isNullOrBlank()) return null
        val promptTokens = JsonScan.intField(json, "promptTokens") ?: return null
        val promptMs = JsonScan.numberField(json, "promptMs") ?: return null
        val tokens = JsonScan.intField(json, "tokens") ?: return null
        val genMs = JsonScan.numberField(json, "genMs") ?: return null
        val firstMs = JsonScan.numberField(json, "firstMs") ?: return null
        val used = JsonScan.intField(json, "used") ?: return null
        val capacity = JsonScan.intField(json, "capacity") ?: return null
        val thinkingMs = JsonScan.numberField(json, "thinkingMs") ?: 0.0
        return ReplyTiming(promptTokens, promptMs, tokens, genMs, firstMs, used, capacity, thinkingMs = thinkingMs)
    }

    fun toChatMessage(row: MessageRecord): ChatMessage = ChatMessage(
        role = row.role,
        content = row.content,
        fast = row.fast,
        cutOff = row.cutOff,
        timing = timingFromJson(row.timingJson),
        backend = row.backend,
        sources = row.sources,
        sourceTitles = row.sourceTitles,
        searchQuery = row.searchQuery,
        createdAt = row.createdAt,
        id = row.id,
        imagePath = row.imagePath,
        variants = row.variants.map { variant ->
            ReplyVariant(
                id = variant.id,
                content = variant.content,
                timingJson = variant.timingJson,
                createdAt = variant.createdAt,
            )
        },
        activeVariant = row.activeVariant.coerceIn(0, (row.variants.size - 1).coerceAtLeast(0)),
    )

    fun toMessageRecord(
        message: ChatMessage,
        chatId: String,
        ordinal: Int,
        id: String = message.id.ifBlank { messageId(chatId, ordinal) },
        createdAt: Long = message.createdAt,
    ): MessageRecord = MessageRecord(
        id = id,
        chatId = chatId,
        ordinal = ordinal,
        role = message.role,
        content = message.content,
        fast = message.fast,
        cutOff = message.cutOff,
        backend = message.backend,
        searchQuery = message.searchQuery,
        timingJson = timingJson(message.timing),
        createdAt = createdAt,
        imagePath = message.imagePath,
        sources = message.sources,
        sourceTitles = message.sourceTitles,
        variants = toVariantRecords(message, messageId = id),
        activeVariant = message.activeVariant.coerceIn(0, (message.variants.size - 1).coerceAtLeast(0)),
    )

    /** Swipe rows for one message, re-keyed to the stored message id. */
    fun toVariantRecords(message: ChatMessage, messageId: String): List<VariantRecord> =
        message.variants.mapIndexed { index, variant ->
            VariantRecord(
                id = variant.id.ifBlank { "$messageId#$index" },
                messageId = messageId,
                ordinal = index,
                content = variant.content,
                timingJson = variant.timingJson,
                createdAt = variant.createdAt,
            )
        }

    /**
     * Every persisted chat column, including the v2 summary pair.
     *
     * [ChatDao.upsertChat] writes exactly these values, so a summary stored by
     * [com.littlebit.chat.data.ChatStore.setSummary] survives a restart. Null
     * means SQL NULL.
     */
    fun chatColumns(chat: ChatRecord): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>(
        Chats.ID to chat.id,
        Chats.TITLE to chat.title,
        Chats.CREATED_AT to chat.createdAt,
        Chats.UPDATED_AT to chat.updatedAt,
        Chats.PINNED to chat.pinned,
        Chats.TRIMMED to chat.trimmed,
        Chats.ASSISTANT_ID to chat.assistantId,
        Chats.LINK to chat.link,
        Chats.SUMMARY_TEXT to chat.summaryText?.takeIf { it.isNotBlank() },
        Chats.SUMMARIZED_UNTIL to chat.summarizedUntilOrdinal,
    )

    fun fromChatSession(session: ChatSession): ChatRecord = ChatRecord(
        id = session.id,
        title = session.title,
        createdAt = session.createdAt,
        updatedAt = session.updatedAt,
        pinned = session.pinned,
        trimmed = session.trimmed,
        assistantId = session.assistantId,
        link = session.link,
        summaryText = session.summaryText,
        summarizedUntilOrdinal = session.summarizedUntilOrdinal,
    )

    fun toChatSession(chat: ChatRecord, messages: List<ChatMessage>): ChatSession =
        ChatSession(
            id = chat.id,
            title = chat.title,
            updatedAt = chat.updatedAt,
            messages = messages.toMutableList(),
            pinned = chat.pinned,
            createdAt = chat.createdAt,
            assistantId = chat.assistantId,
            link = chat.link,
        ).also {
            it.trimmed = chat.trimmed
            it.summaryText = chat.summaryText
            it.summarizedUntilOrdinal = chat.summarizedUntilOrdinal
        }
}

/** Result of planning a loaded-range replacement. */
data class ReplacementPlan(
    val removeOlder: Int,
    val removeIncoming: Int,
    val retainedIncomingStart: Int,
    val retainedIncomingCount: Int,
    val dropped: Int,
)

/** One persisted chat row. */
data class ChatRecord(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pinned: Boolean,
    val trimmed: Int,
    val assistantId: String = "",
    val link: String = "",
    /** Rolling summary text injected into the prompt; null until one exists. */
    val summaryText: String? = null,
    /** Messages already folded into [summaryText]; -1 when never summarized. */
    val summarizedUntilOrdinal: Int = -1,
)

/** One persisted message row plus its ordered source links and swipe variants. */
data class MessageRecord(
    val id: String,
    val chatId: String,
    val ordinal: Int,
    val role: String,
    val content: String,
    val fast: Boolean = false,
    val cutOff: Boolean = false,
    val backend: String = "",
    val searchQuery: String = "",
    val timingJson: String? = null,
    val createdAt: Long = 0L,
    /** App-private attachment file name for a user image turn; null if none. */
    val imagePath: String? = null,
    val sources: List<String> = emptyList(),
    /** Swipes, in ordinal order. Empty for a reply that was never regenerated. */
    val variants: List<VariantRecord> = emptyList(),
    /** Index into [variants] of the visible swipe. */
    val activeVariant: Int = 0,
    val sourceTitles: Map<String, String> = emptyMap(),
)

/** One persisted swipe row. */
data class VariantRecord(
    val id: String,
    val messageId: String,
    val ordinal: Int,
    val content: String,
    val timingJson: String? = null,
    val createdAt: Long = 0L,
)
