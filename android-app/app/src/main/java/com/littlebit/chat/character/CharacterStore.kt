package com.littlebit.chat.character

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Persistent character card storage.
 *
 * Cards live next to the chat database in `filesDir/characters/` as one JSON
 * document per card (`<id>.json`). Imports accept `.json` documents and PNGs
 * carrying a `chara` text chunk; a rejected import never loses the already
 * loaded cards.
 */
class CharacterStore(context: Context) {

    val cards = mutableStateListOf<CharacterCard>()

    @Volatile var lastError: String? = null
        private set

    private val root = File(context.applicationContext.filesDir, "characters")

    init {
        if (!root.exists()) root.mkdirs()
    }

    /** Reloads every stored card from disk, sorted by name. */
    fun load() {
        cards.clear()
        lastError = null
        val files = root.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: emptyArray()
        val loaded = ArrayList<CharacterCard>(files.size)
        for (file in files) {
            // The same 2 MB ceiling as an import: a corrupt or replaced file
            // must not be read into the heap just because it sits in filesDir.
            if (file.length() > CharacterJson.MAX_DECODED_CHARS) {
                Log.w("LittleBitCharacters", "Skipped oversized card ${file.name}")
                continue
            }
            val text = runCatching { file.readText() }.getOrNull() ?: continue
            when (val result = CharacterJson.parse(text, fallbackId = file.nameWithoutExtension)) {
                is CharacterJson.Result.Success -> {
                    if (!result.card.isBlank) loaded.add(result.card.copy(id = file.nameWithoutExtension))
                }
                is CharacterJson.Result.Failure -> {
                    Log.w("LittleBitCharacters", "Skipped card ${file.name}: ${result.message}")
                }
            }
        }
        loaded.sortBy { it.name.lowercase() }
        cards.addAll(loaded)
    }

    fun has(id: String): Boolean = cards.any { it.id == id }

    fun find(id: String): CharacterCard? = cards.firstOrNull { it.id == id }

    /** Creates or updates one card, writing it atomically. */
    fun upsert(card: CharacterCard): Boolean {
        val stamped = if (card.createdAt > 0L) card else card.copy(createdAt = System.currentTimeMillis())
        val target = File(root, fileFor(stamped.id))
        return try {
            root.mkdirs()
            val temp = File(root, fileFor(stamped.id) + ".tmp")
            temp.writeText(CharacterJson.write(stamped))
            // Replace the finished file in one move: deleting the old card first
            // left no card at all when the write failed.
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
            val index = cards.indexOfFirst { it.id == stamped.id }
            if (index >= 0) cards[index] = stamped else cards.add(stamped)
            cards.sortBy { it.name.lowercase() }
            lastError = null
            true
        } catch (t: Throwable) {
            val message = "Could not save that card: ${t.message ?: t.javaClass.simpleName}"
            lastError = message
            Log.e("LittleBitCharacters", message, t)
            false
        }
    }

    fun delete(id: String) {
        cards.removeAll { it.id == id }
        runCatching { File(root, fileFor(id)).delete() }
    }

    /**
     * Imports card bytes from a `.json` document or a PNG carrying a `chara`
     * text chunk. [name] suggests the stored id when the document carries none.
     *
     * A document id that already belongs to a card is replaced by a fresh UUID:
     * silently overwriting would also rewrite the instructions of every
     * assistant linked to that card.
     */
    fun importBytes(bytes: ByteArray, name: String): CharacterJson.Result {
        if (bytes.isEmpty()) return CharacterJson.Result.Failure("That file is empty.")
        if (bytes.size > CharacterJson.MAX_DECODED_CHARS) {
            return CharacterJson.Result.Failure(
                "Card file is ${formatMegabytes(bytes.size.toLong())}, above the 2 MB limit.",
            )
        }
        val text = if (PngTextChunk.isPng(bytes)) {
            val embedded = PngTextChunk.readText(bytes)
            if (embedded.isNullOrBlank()) {
                return CharacterJson.Result.Failure("No character card found in that PNG.")
            }
            embedded
        } else {
            String(bytes, Charsets.UTF_8)
        }
        if (text.isBlank()) return CharacterJson.Result.Failure("That file is empty.")
        // A PNG's text chunk or a UTF-8 document can decode to far more
        // characters than its byte size suggested; bound the decoded string
        // before MiniJson builds the full object graph.
        if (text.length > CharacterJson.MAX_DECODED_CHARS) {
            return CharacterJson.Result.Failure(
                "Card text is ${formatMegabytes(text.length.toLong())}, above the 2 MB limit.",
            )
        }
        // A partial parse is refused, so a truncated import can never overwrite a
        // stored card with missing fields.
        val parsed = runCatching { CharacterJson.parse(text) }
            .getOrElse { CharacterJson.Result.Failure("Could not read that card: ${it.message}") }
        if (parsed !is CharacterJson.Result.Success) return parsed
        val card = parsed.card
        val id = CharacterImport.importId(
            documentId = card.id,
            name = name,
            taken = cards.map { it.id }.toSet(),
        )
        val merged = card.copy(id = id, createdAt = card.createdAt.takeIf { it > 0L } ?: 0L)
        return if (upsert(merged)) {
            CharacterJson.Result.Success(merged)
        } else {
            CharacterJson.Result.Failure(lastError ?: "Could not save that card.")
        }
    }

    private fun fileFor(id: String): String = sanitizeId(id) + ".json"

    private fun formatMegabytes(size: Long): String =
        String.format(java.util.Locale.US, "%.1f MB", size / (1024.0 * 1024.0))

    companion object {
        /** Id safe for a filename: non-alphanumerics collapse to `_`. */
        fun sanitizeId(raw: String): String = CharacterImport.sanitizeId(raw)
    }
}

/**
 * Import identity policy.
 *
 * Pure Kotlin (no Android types) so the collision rule is unit-testable on the
 * JVM: a document-supplied id is only reused when no card owns it yet.
 */
internal object CharacterImport {

    /**
     * Stored id for an imported card.
     *
     * A document that carries an id already used by another card gets a fresh
     * UUID. Reusing the id would overwrite the stored card, and with it the
     * instructions of every assistant linked to that card.
     */
    fun importId(
        documentId: String,
        name: String,
        taken: Set<String>,
        fresh: () -> String = { UUID.randomUUID().toString() },
    ): String {
        val wanted = sanitizeId(documentId.takeIf { it.isNotBlank() } ?: name)
        return if (wanted in taken) fresh() else wanted
    }

    /** Id safe for a filename: non-alphanumerics collapse to `_`. */
    fun sanitizeId(raw: String): String {
        val cleaned = raw.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")
            .trim('_')
            .take(64)
        return cleaned.ifBlank { "card" }
    }
}