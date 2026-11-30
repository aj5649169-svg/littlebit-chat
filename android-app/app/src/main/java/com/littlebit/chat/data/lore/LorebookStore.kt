package com.littlebit.chat.data.lore

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persistent lorebook storage under `filesDir/lore/`.
 *
 * One JSON document per book (`<id>.json`), written atomically so a crash
 * mid-save leaves the previous book in place. Imports accept a SillyTavern
 * `character_book` document or a bare entry array.
 */
class LorebookStore(context: Context) {

    val books = mutableStateListOf<Lorebook>()

    @Volatile var lastError: String? = null
        private set

    private val root = File(context.applicationContext.filesDir, "lore")

    init {
        if (!root.exists()) root.mkdirs()
    }

    fun load() {
        books.clear()
        lastError = null
        val files = root.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: emptyArray()
        val loaded = ArrayList<Lorebook>(files.size)
        for (file in files) {
            when (val result = LorebookJson.parse(
                json = runCatching { file.readText() }.getOrNull() ?: continue,
                fallbackId = file.nameWithoutExtension,
            )) {
                is LorebookJson.Result.Success -> loaded.add(result.book.copy(id = file.nameWithoutExtension))
                is LorebookJson.Result.Failure ->
                    Log.w("LittleBitLore", "Skipped book ${file.name}: ${result.message}")
            }
        }
        loaded.sortBy { it.name.lowercase() }
        books.addAll(loaded)
    }

    fun has(id: String): Boolean = books.any { it.id == id }

    fun find(id: String): Lorebook? = books.firstOrNull { it.id == id }

    fun upsert(book: Lorebook): Boolean {
        val written = writeFile(book) ?: return false
        commitUpsert(written)
        return true
    }

    /** Writes [book] atomically to disk on an I/O thread; returns the stamped book or null on error. */
    fun writeFile(book: Lorebook): Lorebook? {
        val canonicalId = sanitizeId(book.id)
        val stamped = book.copy(
            id = canonicalId,
            createdAt = if (book.createdAt > 0L) book.createdAt else System.currentTimeMillis(),
        )
        val target = File(root, fileFor(canonicalId))
        return try {
            root.mkdirs()
            val temp = File(root, fileFor(stamped.id) + ".tmp")
            temp.writeText(LorebookJson.write(stamped))
            // Replace the finished file in one move. Deleting the old file
            // first meant a failed write left no book at all.
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                runCatching { temp.delete() }
            }
            lastError = null
            stamped
        } catch (t: Throwable) {
            lastError = "Could not save that lorebook: ${t.message ?: t.javaClass.simpleName}"
            Log.e("LittleBitLore", lastError.orEmpty(), t)
            null
        }
    }

    /** Updates Compose snapshot book list on the main thread after a successful [writeFile]. */
    fun commitUpsert(stamped: Lorebook) {
        val index = books.indexOfFirst { it.id == stamped.id }
        if (index >= 0) books[index] = stamped else books.add(stamped)
        books.sortBy { it.name.lowercase() }
        lastError = null
    }

    fun delete(id: String): Boolean {
        val target = File(root, fileFor(id))
        val removed = !target.exists() || runCatching { target.delete() }.getOrDefault(false)
        if (!removed) {
            lastError = "Could not delete that lorebook."
            Log.e("LittleBitLore", lastError.orEmpty())
            return false
        }
        books.removeAll { it.id == id }
        lastError = null
        return true
    }

    /** Imports a book document or a bare entry array. */
    fun importBytes(bytes: ByteArray, name: String): LorebookJson.Result {
        if (bytes.isEmpty()) return LorebookJson.Result.Failure("That file is empty.")
        val text = String(bytes, Charsets.UTF_8)
        val parsed = LorebookJson.parse(text, fallbackId = fileFor(sanitizeId(name)))
        if (parsed !is LorebookJson.Result.Success) return parsed
        val book = parsed.book
        val stamped = if (book.id.isBlank()) book.copy(id = sanitizeId(name)) else book
        return if (upsert(stamped)) {
            LorebookJson.Result.Success(stamped)
        } else {
            LorebookJson.Result.Failure(lastError ?: "Could not save that lorebook.")
        }
    }

    private fun fileFor(id: String): String = sanitizeId(id) + ".json"

    companion object {
        /** Id safe for a filename: non-alphanumerics collapse to `_`. */
        fun sanitizeId(raw: String): String {
            val cleaned = raw.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
                .joinToString("")
                .trim('_')
                .take(64)
            return cleaned.ifBlank { "book" }
        }
    }
}