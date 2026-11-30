package com.littlebit.chat.data

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.littlebit.chat.data.db.ChatDao
import com.littlebit.chat.data.db.ChatDb
import com.littlebit.chat.data.db.ChatRecord
import com.littlebit.chat.data.db.ChatSql
import com.littlebit.chat.data.db.JsonToDb
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class ChatSession(
    val id: String,
    title: String,
    updatedAt: Long,
    val messages: MutableList<ChatMessage>,
    pinned: Boolean = false,
    createdAt: Long = updatedAt,
    assistantId: String = "",
    link: String = "",
) {
    var title by mutableStateOf(title)
    var updatedAt by mutableLongStateOf(updatedAt)
    var pinned by mutableStateOf(pinned)
    var createdAt by mutableLongStateOf(createdAt)
    var assistantId by mutableStateOf(assistantId)
    var link by mutableStateOf(link)

    /** Messages dropped from the start of this chat to stay inside [ChatBudget]. */
    var trimmed by mutableIntStateOf(0)

    /** Rolling summary injected into the prompt; null until one is produced. */
    var summaryText by mutableStateOf<String?>(null)

    /** Messages already folded into [summaryText]; -1 when never summarized. */
    var summarizedUntilOrdinal by mutableIntStateOf(ChatSummary.NO_SUMMARY)

    /** Ordinal of the first message currently loaded in [messages]. */
    var oldestOrdinal by mutableIntStateOf(0)

    /** True when an older page exists in SQLite but is not loaded yet. */
    var hasOlderMessages by mutableStateOf(false)

    /** Total number of stored messages, including pages not loaded in memory. */
    var totalMessages by mutableIntStateOf(messages.size)
}

/**
 * SQLite/WAL-backed chat history.
 *
 * The legacy `chats.json` file is migrated once in a single database
 * transaction and then renamed to `chats.json.bak`. New writes only touch the
 * normalized `chats`, `messages` and `sources` tables. The newest page is
 * loaded first; older pages can be prepended without rewriting the whole chat.
 */
class ChatStore(
    context: Context,
    private val file: File,
) {
    val sessions = mutableStateListOf<ChatSession>()
    @Volatile var lastError: String? = null
        private set

    /** True when a legacy history file was refused for size and no database exists yet. */
    @Volatile var oversized: Boolean = false
        private set

    private val parentFile = file.absoluteFile.parentFile ?: File(".")
    private val databaseFile = File(parentFile, ChatSql.DATABASE_NAME)
    private val helper = ChatDb(context, databaseFile)
    private val dao = ChatDao(helper)

    init {
        if (!parentFile.exists()) parentFile.mkdirs()
    }

    @Synchronized
    fun load() {
        sessions.clear()
        oversized = false
        lastError = null
        try {
            migrateLegacyIfNeeded()
            val records = dao.listChats()
            for (record in records) {
                val page = dao.page(record.id, beforeOrdinal = null, limit = PAGE_SIZE)
                val total = dao.countMessages(record.id)
                if (!DraftChatPolicy.shouldPersist(total, record.title, record.pinned)) {
                    dao.deleteChat(record.id)
                    continue
                }
                val messages = mutableStateListOf<ChatMessage>()
                page.forEach { messages.add(ChatSql.toChatMessage(it)) }
                sessions.add(
                    ChatSession(
                        id = record.id,
                        title = record.title,
                        updatedAt = record.updatedAt,
                        messages = messages,
                        pinned = record.pinned,
                        createdAt = record.createdAt,
                        assistantId = record.assistantId,
                        link = record.link,
                    ).also {
                        it.trimmed = record.trimmed
                        it.summaryText = record.summaryText
                        it.summarizedUntilOrdinal = record.summarizedUntilOrdinal
                        it.oldestOrdinal = page.firstOrNull()?.ordinal ?: 0
                        it.hasOlderMessages = dao.countMessagesBefore(record.id, it.oldestOrdinal) > 0
                        it.totalMessages = total
                    },
                )
            }
            sessions.sortByDescending { it.updatedAt }
        } catch (t: Throwable) {
            lastError = "Could not read chat history: ${t.message ?: t.javaClass.simpleName}"
            Log.e("LittleBitChatStore", lastError.orEmpty(), t)
        }
    }

    /** Persists chat metadata. Message rows are updated by [replaceMessages]. */
    @Synchronized
    fun save(): Boolean {
        if (oversized) {
            lastError = ChatBudget.overLimitMessage(file.length())
            return false
        }
        return try {
            sessions.forEach { dao.upsertChat(recordOf(it)) }
            lastError = null
            true
        } catch (t: Throwable) {
            lastError = "Could not save chat history: ${t.message ?: t.javaClass.simpleName}"
            Log.e("LittleBitChatStore", lastError!!, t)
            false
        }
    }

    /**
     * Folds a produced summary into the stored one.
     *
     * [foldedCount] counts the turns the summary now covers. A blank
     * [produced] leaves the previous notes untouched so a refused generation
     * never erases usable history context.
     *
     * Returns false when the chat was deleted while the summary was being
     * generated. In that case nothing is written: upserting would resurrect the
     * deleted chat, and touching [session] would leave a detached session that
     * disagrees with SQLite. On success the in-memory session and the row are
     * updated together.
     */
    @Synchronized
    fun setSummary(session: ChatSession, produced: String, foldedCount: Int): Boolean {
        if (sessions.none { it.id == session.id } || !dao.hasChat(session.id)) return false
        val merged = ChatSummary.mergeSummary(session.summaryText.orEmpty(), produced).trim()
        val stored = merged.ifBlank { null }
        val until = if (merged.isBlank()) ChatSummary.NO_SUMMARY else foldedCount.coerceAtLeast(0)
        dao.upsertChat(recordOf(session).copy(summaryText = stored, summarizedUntilOrdinal = until))
        session.summaryText = stored
        session.summarizedUntilOrdinal = until
        return true
    }

    /** Stores a recoverable streaming draft for the currently loaded message range. */
    @Synchronized
    fun persistDraft(session: ChatSession, visible: List<ChatMessage>, partial: String) {
        val draft = buildList {
            addAll(visible)
            if (partial.isNotEmpty()) add(ChatMessage("assistant", partial, cutOff = true))
        }
        session.updatedAt = System.currentTimeMillis()
        replaceMessages(session, draft)
    }

    /** Creates an in-memory blank draft without inserting a ghost row into SQLite. */
    fun newDraftSession(): ChatSession {
        val now = System.currentTimeMillis()
        return ChatSession(
            id = UUID.randomUUID().toString(),
            title = DraftChatPolicy.DEFAULT_DRAFT_TITLE,
            updatedAt = now,
            messages = mutableStateListOf(),
            createdAt = now,
        )
    }

    fun isPersisted(id: String): Boolean = sessions.any { it.id == id }

    /** Persists [session] in SQLite and history list once it holds content or custom metadata. */
    @Synchronized
    fun ensurePersisted(session: ChatSession, messageCountHint: Int = session.messages.size): Boolean {
        if (isPersisted(session.id)) return true
        if (!DraftChatPolicy.shouldPersist(messageCountHint, session.title, session.pinned)) return false
        dao.upsertChat(recordOf(session))
        sessions.add(0, session)
        sessions.sortByDescending { it.updatedAt }
        return true
    }

    @Synchronized
    fun create(): ChatSession {
        val session = newDraftSession()
        dao.upsertChat(recordOf(session))
        sessions.add(0, session)
        return session
    }

    @Synchronized
    fun delete(id: String) {
        sessions.removeAll { it.id == id }
        dao.deleteChat(id)
    }

    @Synchronized
    fun touch(session: ChatSession) {
        if (session.title == DraftChatPolicy.DEFAULT_DRAFT_TITLE) {
            val first = session.messages.firstOrNull { it.role == "user" }?.content
            if (!first.isNullOrBlank()) {
                session.title = first.trim().split(Regex("\\s+"), limit = 7).take(6).joinToString(" ").take(80)
            }
        }
        if (!DraftChatPolicy.shouldPersist(session.messages.size, session.title, session.pinned)) return
        session.updatedAt = System.currentTimeMillis()
        if (!isPersisted(session.id)) sessions.add(0, session)
        sessions.sortByDescending { it.updatedAt }
        dao.upsertChat(recordOf(session))
    }

    /**
     * Replaces the loaded suffix while preserving older SQLite pages.
     *
     * Returns the retained loaded range after the global message budget is
     * applied. The caller keeps its observable list in sync with this result.
     */
    @Synchronized
    fun replaceMessages(session: ChatSession, messages: List<ChatMessage>): List<ChatMessage> {
        if (!isPersisted(session.id) &&
            !DraftChatPolicy.shouldPersist(messages.size, session.title, session.pinned)
        ) {
            return emptyList()
        }
        ensurePersisted(session, messageCountHint = messages.size)
        val now = System.currentTimeMillis()
        val stamped = messages.map { message ->
            if (message.createdAt > 0L) message else message.copy(createdAt = now)
        }
        val result = dao.replaceMessages(session.id, session.oldestOrdinal, stamped)
        session.messages.clear()
        session.messages.addAll(result.messages)
        session.oldestOrdinal = result.plan.retainedIncomingStart
        session.trimmed += result.plan.dropped
        dao.upsertChat(recordOf(session))
        session.totalMessages = dao.countMessages(session.id)
        session.hasOlderMessages = dao.countMessagesBefore(session.id, session.oldestOrdinal) > 0
        return result.messages
    }

    /** Prepends one older page to [ChatSession.messages]. */
    @Synchronized
    fun loadEarlier(session: ChatSession, limit: Int = PAGE_SIZE): List<ChatMessage> {
        if (!session.hasOlderMessages) return emptyList()
        val before = session.oldestOrdinal.toLong()
        val rows = dao.page(session.id, before, limit)
        if (rows.isEmpty()) {
            session.hasOlderMessages = false
            return emptyList()
        }
        val older = rows.map { ChatSql.toChatMessage(it) }
        session.messages.addAll(0, older)
        session.oldestOrdinal = rows.first().ordinal
        session.hasOlderMessages = dao.countMessagesBefore(session.id, session.oldestOrdinal) > 0
        session.totalMessages = dao.countMessages(session.id)
        return older
    }

    /** Explicit paginated access for callers that do not use [ChatSession]. */
    fun page(chatId: String, beforeOrdinal: Long?, limit: Int = PAGE_SIZE): List<ChatMessage> =
        dao.page(chatId, beforeOrdinal, limit).map { ChatSql.toChatMessage(it) }

    /** Every stored message, used to build a complete model context without loading old UI pages. */
    fun allMessages(chatId: String): List<ChatMessage> =
        dao.allMessages(chatId).map { ChatSql.toChatMessage(it) }

    /** Stored messages strictly before [ordinal]. */
    fun messagesBefore(chatId: String, ordinal: Int): List<ChatMessage> =
        dao.messagesBefore(chatId, ordinal).map { ChatSql.toChatMessage(it) }

    /** Stored messages through [ordinal], inclusive. */
    fun messagesThrough(chatId: String, ordinal: Int): List<ChatMessage> =
        dao.messagesThrough(chatId, ordinal).map { ChatSql.toChatMessage(it) }

    /** Chat ids whose complete stored history contains [query]. */
    fun searchChatIds(query: String): Set<String> = dao.searchChatIds(query)

    fun containsMessage(chatId: String, query: String): Boolean = dao.chatContainsText(chatId, query)

    fun close() {
        helper.close()
    }

    /** Legacy-compatible JSON export containing every stored chat and message. */
    @Synchronized
    fun exportJson(): String {
        val encoded = dao.listChats().map { chat ->
            ChatJson.EncodedSession(
                id = chat.id,
                title = chat.title,
                updatedAt = chat.updatedAt,
                pinned = chat.pinned,
                trimmed = chat.trimmed,
                messages = dao.allMessages(chat.id).map { ChatSql.toChatMessage(it) },
            )
        }
        return ChatJson.encode(encoded)
    }

    private fun migrateLegacyIfNeeded() {
        if (!file.exists()) return
        if (ChatBudget.isOversized(file.length())) {
            if (dao.listChats().isEmpty()) {
                oversized = true
                lastError = ChatBudget.overLimitMessage(file.length())
                Log.e("LittleBitChatStore", lastError.orEmpty())
            }
            return
        }

        val result = dao.migrateLegacy(file.readText())
        if (result is JsonToDb.Result.Failure) {
            throw IllegalStateException(result.message)
        }
        archiveLegacyFile()
    }

    /** Renames only after the migration transaction has committed successfully. */
    private fun archiveLegacyFile() {
        val backup = File(parentFile, file.name + ".bak")
        try {
            try {
                Files.move(
                    file.toPath(),
                    backup.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            // The database is already committed and remains authoritative. A
            // later load retries the idempotent migration before trying again.
            Log.e("LittleBitChatStore", "Could not archive migrated chat history.", t)
        }
    }

    private fun recordOf(session: ChatSession): ChatRecord = ChatSql.fromChatSession(session)

    companion object {
        const val PAGE_SIZE = 50
    }
}
