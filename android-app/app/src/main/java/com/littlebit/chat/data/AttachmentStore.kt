package com.littlebit.chat.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.littlebit.chat.engine.vision.VisionImagePreprocessor
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * App-private storage for chat image attachments.
 *
 * Files live under `filesDir/attachments/<chatId>/<uuid>.jpg`, never in shared
 * storage, and the database only stores that relative name. A pending pick is
 * written under `attachments/pending/` and moved into the chat directory only
 * when the turn is accepted, so an abandoned composer leaves no orphan in a
 * chat folder. Deleting a chat deletes its directory.
 */
object AttachmentStore {

    const val ROOT = "attachments"
    private const val PENDING = "pending"
    private const val JPEG_QUALITY = 88
    private const val MAX_IMPORT_BYTES = 32L * 1024 * 1024

    fun root(context: Context): File = File(context.filesDir, ROOT)

    /** Resolves a stored relative name, refusing anything outside [root]. */
    fun file(context: Context, name: String?): File? {
        if (name.isNullOrBlank()) return null
        val base = root(context).canonicalFile
        val target = File(base, name).canonicalFile
        if (!target.path.startsWith(base.path + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    /**
     * Bounded copy of [uri] -> bounded decode -> EXIF fix -> bounded JPEG.
     * Returns the pending relative name, e.g. `pending/<uuid>.jpg`.
     */
    fun importFromUri(
        context: Context,
        uri: Uri,
        maxEdge: Int = VisionImagePreprocessor.DEFAULT_MAX_EDGE,
    ): String {
        val temp = File(context.cacheDir, "import-${UUID.randomUUID()}.img")
        try {
            val resolver = context.contentResolver
            val input = resolver.openInputStream(uri)
                ?: throw IllegalStateException("The picked image could not be opened.")
            input.use { source ->
                FileOutputStream(temp).use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_IMPORT_BYTES) {
                            throw IllegalStateException("Image is larger than ${MAX_IMPORT_BYTES / (1024 * 1024)} MB.")
                        }
                        sink.write(buffer, 0, read)
                    }
                }
            }
            val bitmap = VisionImagePreprocessor.decode(temp, maxEdge)
            return try {
                writeJpeg(context, bitmap, PENDING)
            } finally {
                bitmap.recycle()
            }
        } finally {
            temp.delete()
        }
    }

    /** Writes [bitmap] as a JPEG under `attachments/<chatId>/` and returns its relative name. */
    fun writeJpeg(context: Context, bitmap: Bitmap, chatId: String): String {
        val dir = File(root(context), sanitize(chatId))
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Could not create the attachment folder.")
        val name = "${sanitize(chatId)}/${UUID.randomUUID()}.jpg"
        val target = File(root(context), name)
        FileOutputStream(target).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                target.delete()
                throw IllegalStateException("Could not encode the image.")
            }
        }
        return name
    }

    /** Moves a pending pick into the accepted chat and returns its new relative name. */
    fun moveToChat(context: Context, pendingName: String, chatId: String): String {
        val source = file(context, pendingName)
            ?: throw IllegalStateException("The attached image is no longer available.")
        val dir = File(root(context), sanitize(chatId))
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Could not create the attachment folder.")
        val target = File(dir, source.name)
        if (source.renameTo(target)) return "${sanitize(chatId)}/${target.name}"
        // Different mount points are impossible under filesDir, but a copy keeps
        // the turn alive if rename is refused.
        source.copyTo(target, overwrite = true)
        source.delete()
        return "${sanitize(chatId)}/${target.name}"
    }

    /**
     * VIS-05: copies an attachment into [chatId]'s own folder and returns its
     * new relative name.
     *
     * A forked conversation duplicates message rows, so both chats would point
     * at the same file and deleting the original chat would erase the fork's
     * images. Each fork gets its own bounded JPEG copy instead of a shared path
     * or a reference count that would have to survive database edits.
     *
     * Returns null when the source is missing or the copy failed. The caller
     * then drops the reference rather than leaving the fork pointing at another
     * chat's file.
     */
    fun copyToChat(context: Context, name: String?, chatId: String): String? {
        val source = file(context, name) ?: return null
        val dir = File(root(context), sanitize(chatId))
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, "${UUID.randomUUID()}.jpg")
        return try {
            source.copyTo(target, overwrite = false)
            "${sanitize(chatId)}/${target.name}"
        } catch (ignored: java.io.IOException) {
            // A half-written copy is deleted; the caller drops the reference
            // instead of leaving the fork sharing the source chat's file.
            target.delete()
            null
        }
    }

    fun delete(context: Context, name: String?) {
        file(context, name)?.delete()
    }

    fun deleteChat(context: Context, chatId: String) {
        File(root(context), sanitize(chatId)).deleteRecursively()
    }

    /** Removes picks from composers that were never sent. */
    fun clearPending(context: Context) {
        File(root(context), PENDING).deleteRecursively()
    }

    fun relativeName(file: File): String = file.name

    private fun sanitize(id: String): String {
        val cleaned = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return cleaned.ifBlank { "chat" }
    }
}
