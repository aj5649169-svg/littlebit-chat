package com.littlebit.chat.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.littlebit.chat.data.ChatBudget
import com.littlebit.chat.data.ChatMessage

/** Result of a transactional loaded-range replacement. */
data class ReplacementResult(
    val plan: ReplacementPlan,
    val messages: List<ChatMessage>,
)

private data class OlderRange(val firstOrdinal: Int?, val count: Int)

/** Android SQLite gateway. All SQL remains in [ChatSql] and all row values in pure records. */
class ChatDao(private val helper: ChatDb) {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    fun listChats(): List<ChatRecord> = db.query(
        ChatSql.Chats.TABLE,
        arrayOf(
            ChatSql.Chats.ID,
            ChatSql.Chats.TITLE,
            ChatSql.Chats.CREATED_AT,
            ChatSql.Chats.UPDATED_AT,
            ChatSql.Chats.PINNED,
            ChatSql.Chats.TRIMMED,
            ChatSql.Chats.ASSISTANT_ID,
            ChatSql.Chats.LINK,
            ChatSql.Chats.SUMMARY_TEXT,
            ChatSql.Chats.SUMMARIZED_UNTIL,
        ),
        null,
        null,
        null,
        null,
        "${ChatSql.Chats.PINNED} DESC, ${ChatSql.Chats.UPDATED_AT} DESC",
    ).use { cursor ->
        val chats = ArrayList<ChatRecord>(cursor.count)
        while (cursor.moveToNext()) {
            chats.add(
                ChatRecord(
                    id = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Chats.ID)),
                    title = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Chats.TITLE)),
                    createdAt = cursor.getLong(cursor.getColumnIndexOrThrow(ChatSql.Chats.CREATED_AT)),
                    updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow(ChatSql.Chats.UPDATED_AT)),
                    pinned = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Chats.PINNED)) != 0,
                    trimmed = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Chats.TRIMMED)),
                    assistantId = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Chats.ASSISTANT_ID)),
                    link = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Chats.LINK)),
                    summaryText = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Chats.SUMMARY_TEXT)),
                    summarizedUntilOrdinal =
                        cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Chats.SUMMARIZED_UNTIL)),
                ),
            )
        }
        chats
    }

    /** One page in ascending display order; [beforeOrdinal] is exclusive. */
    fun page(chatId: String, beforeOrdinal: Long?, limit: Int = 50): List<MessageRecord> {
        val bounded = limit.coerceIn(1, ChatBudget.MAX_MESSAGES_PER_CHAT)
        val selection = if (beforeOrdinal == null) {
            "${ChatSql.Messages.CHAT_ID} = ?"
        } else {
            "${ChatSql.Messages.CHAT_ID} = ? AND ${ChatSql.Messages.ORDINAL} < ?"
        }
        val args = if (beforeOrdinal == null) {
            arrayOf(chatId)
        } else {
            arrayOf(chatId, beforeOrdinal.toString())
        }
        val rows = db.query(
            ChatSql.Messages.TABLE,
            messageColumns(),
            selection,
            args,
            null,
            null,
            "${ChatSql.Messages.ORDINAL} DESC",
            bounded.toString(),
        ).use { cursor -> readMessages(cursor) }
        return attachSources(rows).asReversed()
    }

    fun allMessages(chatId: String, limit: Int = ChatBudget.MAX_MESSAGES_PER_CHAT): List<MessageRecord> {
        val bounded = limit.coerceIn(1, ChatBudget.MAX_MESSAGES_PER_CHAT)
        val rows = db.query(
            ChatSql.Messages.TABLE,
            messageColumns(),
            "${ChatSql.Messages.CHAT_ID} = ?",
            arrayOf(chatId),
            null,
            null,
            "${ChatSql.Messages.ORDINAL} ASC",
            bounded.toString(),
        ).use { cursor -> readMessages(cursor) }
        return attachSources(rows)
    }

    /** Stored messages strictly before [ordinal], in display order. */
    fun messagesBefore(chatId: String, ordinal: Int): List<MessageRecord> = messagesInRange(
        chatId = chatId,
        comparison = "<",
        ordinal = ordinal,
    )

    /** Stored messages through [ordinal], in display order. */
    fun messagesThrough(chatId: String, ordinal: Int): List<MessageRecord> = messagesInRange(
        chatId = chatId,
        comparison = "<=",
        ordinal = ordinal,
    )

    private fun messagesInRange(
        chatId: String,
        comparison: String,
        ordinal: Int,
    ): List<MessageRecord> {
        val rows = db.query(
            ChatSql.Messages.TABLE,
            messageColumns(),
            "${ChatSql.Messages.CHAT_ID} = ? AND ${ChatSql.Messages.ORDINAL} $comparison ?",
            arrayOf(chatId, ordinal.toString()),
            null,
            null,
            "${ChatSql.Messages.ORDINAL} ASC",
            ChatBudget.MAX_MESSAGES_PER_CHAT.toString(),
        ).use { cursor -> readMessages(cursor) }
        return attachSources(rows)
    }

    /** Chat ids containing [query] in any stored page. */
    fun searchChatIds(query: String): Set<String> {
        if (query.isBlank()) return emptySet()
        return db.rawQuery(
            "SELECT DISTINCT ${ChatSql.Messages.CHAT_ID} FROM ${ChatSql.Messages.TABLE} " +
                "WHERE instr(lower(${ChatSql.Messages.CONTENT}), lower(?)) > 0",
            arrayOf(query),
        ).use { cursor ->
            val ids = linkedSetOf<String>()
            while (cursor.moveToNext()) ids.add(cursor.getString(0))
            ids
        }
    }

    fun countMessages(chatId: String): Int = db.rawQuery(
        "SELECT COUNT(*) FROM ${ChatSql.Messages.TABLE} WHERE ${ChatSql.Messages.CHAT_ID} = ?",
        arrayOf(chatId),
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getInt(0) else 0
    }

    fun chatContainsText(chatId: String, query: String): Boolean = db.rawQuery(
        "SELECT 1 FROM ${ChatSql.Messages.TABLE} " +
            "WHERE ${ChatSql.Messages.CHAT_ID} = ? AND instr(lower(${ChatSql.Messages.CONTENT}), lower(?)) > 0 LIMIT 1",
        arrayOf(chatId, query),
    ).use { cursor -> cursor.moveToFirst() }

    fun countMessagesBefore(chatId: String, ordinal: Int): Int = db.rawQuery(
        "SELECT COUNT(*) FROM ${ChatSql.Messages.TABLE} " +
            "WHERE ${ChatSql.Messages.CHAT_ID} = ? AND ${ChatSql.Messages.ORDINAL} < ?",
        arrayOf(chatId, ordinal.toString()),
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getInt(0) else 0
    }

    fun hasChat(id: String): Boolean = db.query(
        ChatSql.Chats.TABLE,
        arrayOf(ChatSql.Chats.ID),
        "${ChatSql.Chats.ID} = ?",
        arrayOf(id),
        null,
        null,
        null,
        "1",
    ).use { cursor -> cursor.moveToFirst() }

    fun upsertChat(chat: ChatRecord) {
        val values = chatValues(chat)
        val updated = db.update(
            ChatSql.Chats.TABLE,
            values,
            "${ChatSql.Chats.ID} = ?",
            arrayOf(chat.id),
        )
        if (updated == 0) db.insertOrThrow(ChatSql.Chats.TABLE, null, values)
    }

    fun deleteChat(id: String) {
        db.delete(ChatSql.Chats.TABLE, "${ChatSql.Chats.ID} = ?", arrayOf(id))
    }

    /**
     * Replaces the loaded suffix of one chat in a transaction.
     *
     * Rows before [startOrdinal] are older pages that are not currently in memory
     * and are preserved until the global message budget requires trimming. The
     * oldest rows are removed first so loaded ordinals remain contiguous.
     */
    fun replaceMessages(
        chatId: String,
        startOrdinal: Int,
        messages: List<ChatMessage>,
    ): ReplacementResult {
        val boundedStart = startOrdinal.coerceAtLeast(0)

        db.beginTransaction()
        try {
            val older = db.rawQuery(
                "SELECT MIN(${ChatSql.Messages.ORDINAL}), COUNT(*) FROM ${ChatSql.Messages.TABLE} " +
                    "WHERE ${ChatSql.Messages.CHAT_ID} = ? AND ${ChatSql.Messages.ORDINAL} < ?",
                arrayOf(chatId, boundedStart.toString()),
            ).use { cursor ->
                if (!cursor.moveToFirst()) OlderRange(null, 0)
                else OlderRange(
                    firstOrdinal = if (cursor.isNull(0)) null else cursor.getInt(0),
                    count = cursor.getInt(1),
                )
            }
            val plan = ChatSql.planReplacement(
                olderFirstOrdinal = older.firstOrdinal,
                olderCount = older.count,
                startOrdinal = boundedStart,
                incomingCount = messages.size,
            )

            db.delete(
                ChatSql.Messages.TABLE,
                "${ChatSql.Messages.CHAT_ID} = ? AND ${ChatSql.Messages.ORDINAL} >= ?",
                arrayOf(chatId, boundedStart.toString()),
            )
            if (plan.removeOlder > 0) {
                db.execSQL(
                    "DELETE FROM ${ChatSql.Messages.TABLE} WHERE id IN (" +
                        "SELECT id FROM ${ChatSql.Messages.TABLE} WHERE ${ChatSql.Messages.CHAT_ID} = ? " +
                        "AND ${ChatSql.Messages.ORDINAL} < ? ORDER BY ${ChatSql.Messages.ORDINAL} ASC LIMIT ?)",
                    arrayOf(chatId, boundedStart.toString(), plan.removeOlder.toString()),
                )
            }

            val retained = messages.drop(plan.removeIncoming)
            // `messages.id` is a global primary key. Rows still stored belong to
            // other chats or to older pages, so their ids are off limits; the
            // rows just deleted above are gone and may be reused.
            val takenIds = existingMessageIds(retained.map { it.id }).toMutableSet()
            // Return the rows as stored, so a caller whose message got a fresh id
            // (fork, re-import) keeps memory and SQLite in agreement.
            val written = ArrayList<ChatMessage>(retained.size)
            retained.forEachIndexed { index, message ->
                val ordinal = plan.retainedIncomingStart + index
                // The message's own UUID is its stored identity. Deriving it from
                // `chatId#ordinal` changed a message's id on every reload and on
                // every reorder, which broke UI keys and swipe linkage.
                val id = ChatSql.storedMessageId(message.id, takenIds)
                takenIds.add(id)
                val createdAt = message.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                val record = ChatSql.toMessageRecord(
                    message = message,
                    chatId = chatId,
                    ordinal = ordinal,
                    id = id,
                    createdAt = createdAt,
                )
                db.insertOrThrow(ChatSql.Messages.TABLE, null, messageValues(record))
                record.variants.forEach { variant ->
                    db.insertOrThrow(ChatSql.Variants.TABLE, null, variantValues(variant))
                }
                record.sources.forEach { source ->
                    db.insertWithOnConflict(
                        ChatSql.Sources.TABLE,
                        null,
                        sourceValues(record.id, source, record.sourceTitles[source]),
                        SQLiteDatabase.CONFLICT_IGNORE,
                    )
                }
                written.add(ChatSql.toChatMessage(record))
            }
            db.setTransactionSuccessful()
            return ReplacementResult(plan, written)
        } finally {
            db.endTransaction()
        }
    }

    /** Ids from [ids] that already exist in the messages table. */
    private fun existingMessageIds(ids: List<String>): Set<String> {
        val distinct = ids.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return emptySet()
        val found = HashSet<String>()
        // Stay well under SQLite's bound-variable limit.
        distinct.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT ${ChatSql.Messages.ID} FROM ${ChatSql.Messages.TABLE} " +
                    "WHERE ${ChatSql.Messages.ID} IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) found.add(cursor.getString(0))
            }
        }
        return found
    }

    /** Parses and inserts a legacy document in one SQLite transaction. */
    fun migrateLegacy(json: String): JsonToDb.Result {
        var result: JsonToDb.Result
        db.beginTransaction()
        try {
            result = JsonToDb.migrate(json, DaoSink(db))
            if (result is JsonToDb.Result.Success) db.setTransactionSuccessful()
        } catch (t: Throwable) {
            result = JsonToDb.Result.Failure(
                "Could not migrate chat history: ${t.message ?: t.javaClass.simpleName}",
            )
        } finally {
            db.endTransaction()
        }
        return result
    }

    private fun readMessages(cursor: android.database.Cursor): List<MessageRecord> {
        val rows = ArrayList<MessageRecord>(cursor.count)
        while (cursor.moveToNext()) {
            rows.add(
                MessageRecord(
                    id = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.ID)),
                    chatId = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.CHAT_ID)),
                    ordinal = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Messages.ORDINAL)),
                    role = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.ROLE)),
                    content = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.CONTENT)),
                    fast = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Messages.FAST)) != 0,
                    cutOff = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Messages.CUT_OFF)) != 0,
                    backend = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.BACKEND)),
                    searchQuery = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.SEARCH_QUERY)),
                    timingJson = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.TIMING_JSON)),
                    createdAt = cursor.getLong(cursor.getColumnIndexOrThrow(ChatSql.Messages.CREATED_AT)),
                    imagePath = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Messages.IMAGE_PATH)),
                    activeVariant = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Messages.ACTIVE_VARIANT)),
                ),
            )
        }
        return rows
    }

    private fun attachSources(rows: List<MessageRecord>): List<MessageRecord> {
        if (rows.isEmpty()) return rows
        val byMessage = linkedMapOf<String, MutableList<String>>()
        val titlesByMessage = mutableMapOf<String, MutableMap<String, String>>()
        val placeholders = rows.joinToString(",") { "?" }
        db.rawQuery(
            "SELECT ${ChatSql.Sources.MESSAGE_ID}, ${ChatSql.Sources.URL}, ${ChatSql.Sources.TITLE} " +
                "FROM ${ChatSql.Sources.TABLE} WHERE ${ChatSql.Sources.MESSAGE_ID} IN ($placeholders) ORDER BY rowid ASC",
            rows.map { it.id }.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val messageId = cursor.getString(0)
                val url = cursor.getString(1)
                byMessage.getOrPut(messageId) { mutableListOf() }.add(url)
                val title = cursor.getString(2)
                if (!title.isNullOrBlank()) titlesByMessage.getOrPut(messageId) { mutableMapOf() }[url] = title
            }
        }
        return attachVariants(rows.map { row ->
            row.copy(sources = byMessage[row.id].orEmpty(), sourceTitles = titlesByMessage[row.id].orEmpty())
        })
    }

    /** Loads swipes for [rows] in one query, ordered by swipe ordinal. */
    private fun attachVariants(rows: List<MessageRecord>): List<MessageRecord> {
        if (rows.isEmpty()) return rows
        val placeholders = rows.joinToString(",") { "?" }
        val byMessage = linkedMapOf<String, MutableList<VariantRecord>>()
        db.rawQuery(
            "${ChatSql.SELECT_VARIANTS} WHERE ${ChatSql.Variants.MESSAGE_ID} IN ($placeholders) " +
                "ORDER BY ${ChatSql.Variants.MESSAGE_ID} ASC, ${ChatSql.Variants.ORDINAL} ASC",
            rows.map { it.id }.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val row = VariantRecord(
                    id = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Variants.ID)),
                    messageId = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Variants.MESSAGE_ID)),
                    ordinal = cursor.getInt(cursor.getColumnIndexOrThrow(ChatSql.Variants.ORDINAL)),
                    content = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Variants.CONTENT)),
                    timingJson = cursor.getString(cursor.getColumnIndexOrThrow(ChatSql.Variants.TIMING_JSON)),
                    createdAt = cursor.getLong(cursor.getColumnIndexOrThrow(ChatSql.Variants.CREATED_AT)),
                )
                byMessage.getOrPut(row.messageId) { mutableListOf() }.add(row)
            }
        }
        if (byMessage.isEmpty()) return rows
        return rows.map { row ->
            val stored = byMessage[row.id]
            if (stored == null) row else row.copy(
                variants = stored,
                activeVariant = row.activeVariant.coerceIn(0, (stored.size - 1).coerceAtLeast(0)),
            )
        }
    }

    private fun messageColumns(): Array<String> = arrayOf(
        ChatSql.Messages.ID,
        ChatSql.Messages.CHAT_ID,
        ChatSql.Messages.ORDINAL,
        ChatSql.Messages.ROLE,
        ChatSql.Messages.CONTENT,
        ChatSql.Messages.FAST,
        ChatSql.Messages.CUT_OFF,
        ChatSql.Messages.BACKEND,
        ChatSql.Messages.SEARCH_QUERY,
        ChatSql.Messages.TIMING_JSON,
        ChatSql.Messages.CREATED_AT,
        ChatSql.Messages.ACTIVE_VARIANT,
        ChatSql.Messages.IMAGE_PATH,
    )

    /**
     * Maps every chat column, summary pair included.
     *
     * Omitting `summary_text`/`summarized_until_ordinal` here silently dropped
     * every summary written by [com.littlebit.chat.data.ChatStore.setSummary]
     * on the next metadata save.
     */
    private fun chatValues(chat: ChatRecord): ContentValues {
        val values = ContentValues()
        ChatSql.chatColumns(chat).forEach { (column, value) ->
            when (value) {
                null -> values.putNull(column)
                is String -> values.put(column, value)
                is Boolean -> values.put(column, if (value) 1 else 0)
                is Int -> values.put(column, value)
                is Long -> values.put(column, value)
                else -> values.put(column, value.toString())
            }
        }
        return values
    }

    private fun messageValues(message: MessageRecord): ContentValues = ContentValues().apply {
        put(ChatSql.Messages.ID, message.id)
        put(ChatSql.Messages.CHAT_ID, message.chatId)
        put(ChatSql.Messages.ORDINAL, message.ordinal)
        put(ChatSql.Messages.ROLE, message.role)
        put(ChatSql.Messages.CONTENT, message.content)
        put(ChatSql.Messages.FAST, if (message.fast) 1 else 0)
        put(ChatSql.Messages.CUT_OFF, if (message.cutOff) 1 else 0)
        put(ChatSql.Messages.BACKEND, message.backend)
        put(ChatSql.Messages.SEARCH_QUERY, message.searchQuery)
        if (message.timingJson == null) putNull(ChatSql.Messages.TIMING_JSON)
        else put(ChatSql.Messages.TIMING_JSON, message.timingJson)
        put(ChatSql.Messages.CREATED_AT, message.createdAt)
        put(ChatSql.Messages.ACTIVE_VARIANT, message.activeVariant.coerceAtLeast(0))
        if (message.imagePath.isNullOrBlank()) putNull(ChatSql.Messages.IMAGE_PATH)
        else put(ChatSql.Messages.IMAGE_PATH, message.imagePath)
    }

    private fun variantValues(variant: VariantRecord): ContentValues = ContentValues().apply {
        put(ChatSql.Variants.ID, variant.id)
        put(ChatSql.Variants.MESSAGE_ID, variant.messageId)
        put(ChatSql.Variants.ORDINAL, variant.ordinal)
        put(ChatSql.Variants.CONTENT, variant.content)
        if (variant.timingJson == null) putNull(ChatSql.Variants.TIMING_JSON)
        else put(ChatSql.Variants.TIMING_JSON, variant.timingJson)
        put(ChatSql.Variants.CREATED_AT, variant.createdAt)
    }

    /** Stores the rolling summary in its own transaction-free upsert. */
    fun upsertSummary(chatId: String, summaryText: String?, summarizedUntilOrdinal: Int) {
        val values = ContentValues().apply {
            put(ChatSql.Chats.SUMMARY_TEXT, summaryText?.takeIf { it.isNotBlank() })
            put(ChatSql.Chats.SUMMARIZED_UNTIL, summarizedUntilOrdinal)
        }
        db.update(
            ChatSql.Chats.TABLE,
            values,
            "${ChatSql.Chats.ID} = ?",
            arrayOf(chatId),
        )
    }

    private fun sourceValues(messageId: String, url: String, title: String?): ContentValues = ContentValues().apply {
        put(ChatSql.Sources.MESSAGE_ID, messageId)
        put(ChatSql.Sources.URL, url)
        put(ChatSql.Sources.TITLE, title)
    }

    private class DaoSink(private val db: SQLiteDatabase) : JsonToDb.Sink {
        override fun hasChat(id: String): Boolean = db.query(
            ChatSql.Chats.TABLE,
            arrayOf(ChatSql.Chats.ID),
            "${ChatSql.Chats.ID} = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor -> cursor.moveToFirst() }

        override fun insertChat(chat: ChatRecord) {
            val values = ContentValues().apply {
                put(ChatSql.Chats.ID, chat.id)
                put(ChatSql.Chats.TITLE, chat.title)
                put(ChatSql.Chats.CREATED_AT, chat.createdAt)
                put(ChatSql.Chats.UPDATED_AT, chat.updatedAt)
                put(ChatSql.Chats.PINNED, if (chat.pinned) 1 else 0)
                put(ChatSql.Chats.TRIMMED, chat.trimmed)
                put(ChatSql.Chats.ASSISTANT_ID, chat.assistantId)
                put(ChatSql.Chats.LINK, chat.link)
            }
            db.insertOrThrow(ChatSql.Chats.TABLE, null, values)
        }

        override fun insertMessage(message: MessageRecord) {
            val values = ContentValues().apply {
                put(ChatSql.Messages.ID, message.id)
                put(ChatSql.Messages.CHAT_ID, message.chatId)
                put(ChatSql.Messages.ORDINAL, message.ordinal)
                put(ChatSql.Messages.ROLE, message.role)
                put(ChatSql.Messages.CONTENT, message.content)
                put(ChatSql.Messages.FAST, if (message.fast) 1 else 0)
                put(ChatSql.Messages.CUT_OFF, if (message.cutOff) 1 else 0)
                put(ChatSql.Messages.BACKEND, message.backend)
                put(ChatSql.Messages.SEARCH_QUERY, message.searchQuery)
                if (message.timingJson == null) putNull(ChatSql.Messages.TIMING_JSON)
                else put(ChatSql.Messages.TIMING_JSON, message.timingJson)
                put(ChatSql.Messages.CREATED_AT, message.createdAt)
                if (message.imagePath.isNullOrBlank()) putNull(ChatSql.Messages.IMAGE_PATH)
                else put(ChatSql.Messages.IMAGE_PATH, message.imagePath)
            }
            db.insertOrThrow(ChatSql.Messages.TABLE, null, values)
        }

        override fun insertSource(messageId: String, url: String) {
            val values = ContentValues().apply {
                put(ChatSql.Sources.MESSAGE_ID, messageId)
                put(ChatSql.Sources.URL, url)
            }
            db.insertWithOnConflict(
                ChatSql.Sources.TABLE,
                null,
                values,
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        }
    }
}
