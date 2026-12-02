package com.littlebit.chat.studio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream

/**
 * Stages SAF documents (a ZIP or a document tree) into app-private storage once.
 *
 * The MNN engine opens model files with `std::ifstream`, which is blocked for
 * `/proc/self/fd/<N>` on Android 11–16 FUSE providers. A bundle is therefore
 * extracted/copied into `files/image_models/<name>/` and the engine receives a
 * real directory path.
 *
 * Security: ZIP entries are traversal-checked against the canonical target,
 * extension-filtered, and bounded by entry count, single-file size and total
 * uncompressed size. A half-written bundle lives in `<name>.tmp` and is renamed
 * only after [ImageBundleModel.validate] passes.
 */
object ImageModelStaging {

    const val DIR = "image_models"

    private const val MAX_FILES = 2000
    private const val MAX_SINGLE_BYTES = 4L * 1024 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 6L * 1024 * 1024 * 1024

    fun directory(context: Context): File =
        File(context.filesDir, DIR).apply { if (!isDirectory) mkdirs() }

    fun safeName(displayName: String): String {
        val cleaned = displayName
            .replace('/', '_')
            .replace('\\', '_')
            .replace(Regex("[\\p{Cntrl}]"), "_")
            .trim()
            .ifBlank { "model.gguf" }
        return cleaned.take(120)
    }

    fun stagedFile(dir: File, displayName: String): File = File(dir, safeName(displayName))

    fun findStaged(dir: File, displayName: String, bytes: Long): File? =
        stagedFile(dir, displayName).takeIf { bytes > 0 && it.isFile && it.length() == bytes }

    fun bundleDirectory(context: Context, displayName: String): File {
        val base = safeName(displayName).substringBeforeLast('.').ifBlank { "bundle" }
        return File(directory(context), "$base.bundle")
    }

    fun findBundle(context: Context, displayName: String): File? =
        bundleDirectory(context, displayName).takeIf { it.isDirectory }

    /** Legacy single-file staging retained for small assets and tests. */
    fun stage(
        context: Context,
        uri: Uri,
        displayName: String,
        bytes: Long,
        cancelled: () -> Boolean = { false },
        onProgress: (copied: Long, total: Long) -> Unit = { _, _ -> },
    ): File {
        val dir = directory(context)
        val target = stagedFile(dir, displayName)
        findStaged(dir, displayName, bytes)?.let { return it }
        val tmp = File(dir, target.name + ".tmp")
        tmp.delete()
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("The selected model could not be opened.")
            input.use { source ->
                tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    onProgress(0L, bytes)
                    while (true) {
                        if (cancelled()) throw CancellationException("Staging cancelled")
                        val read = source.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - lastReport >= 8L * 1024 * 1024 || (bytes > 0 && copied >= bytes)) {
                            onProgress(copied, bytes)
                            lastReport = copied
                        }
                    }
                    output.flush()
                    onProgress(copied, bytes)
                }
            }
            move(tmp, target)
            return target
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /** Extracts a ZIP bundle and returns the validated staging directory. */
    fun stageZip(
        context: Context,
        uri: Uri,
        displayName: String,
        bytes: Long = 0,
        cancelled: () -> Boolean = { false },
        onProgress: (copied: Long, total: Long) -> Unit = { _, _ -> },
    ): File {
        val target = bundleDirectory(context, displayName)
        val tmp = File(directory(context), target.name + ".tmp")
        deleteRecursively(tmp)
        tmp.mkdirs()
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("The selected ZIP could not be opened.")
            ZipInputStream(BufferedInputStream(input, 128 * 1024)).use { zip ->
                var entries = 0
                var total = 0L
                var lastReport = 0L
                val written = HashSet<String>()
                while (true) {
                    if (cancelled()) throw CancellationException("Staging cancelled")
                    val entry = zip.nextEntry ?: break
                    if (++entries > MAX_FILES) throw IOException("ZIP contains too many files.")
                    if (!entry.isDirectory) {
                        val name = safeEntryName(entry.name)
                        if (ImageBundleModel.allowed(name)) {
                            // Base names are flattened, so two entries named
                            // `unet.mnn` (nested folders, duplicate ZIP entries)
                            // would silently overwrite each other.
                            if (!written.add(name.lowercase())) {
                                throw IOException("ZIP contains two files named $name.")
                            }
                            val out = File(tmp, name)
                            if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                                throw IOException("ZIP entry escapes the bundle directory.")
                            }
                            out.outputStream().buffered().use { sink ->
                                val buffer = ByteArray(1024 * 1024)
                                var fileBytes = 0L
                                while (true) {
                                    if (cancelled()) throw CancellationException("Staging cancelled")
                                    val read = zip.read(buffer)
                                    if (read < 0) break
                                    fileBytes += read
                                    total += read
                                    if (fileBytes > MAX_SINGLE_BYTES) throw IOException("ZIP entry is too large.")
                                    if (total > MAX_TOTAL_BYTES) throw IOException("ZIP expands beyond the bundle size limit.")
                                    sink.write(buffer, 0, read)
                                    if (total - lastReport >= 16L * 1024 * 1024) {
                                        onProgress(total, bytes)
                                        lastReport = total
                                    }
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                }
                onProgress(total, if (bytes > 0) bytes else total)
            }
            ImageBundleModel.validate(tmp)?.let { throw IOException(it) }
            deleteRecursively(target)
            move(tmp, target)
            return target
        } catch (t: Throwable) {
            deleteRecursively(tmp)
            throw t
        }
    }

    /** Copies a SAF document tree (folder import) into a validated bundle. */
    fun stageTree(
        context: Context,
        treeUri: Uri,
        cancelled: () -> Boolean = { false },
        onProgress: (copied: Long, total: Long) -> Unit = { _, _ -> },
    ): File {
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
            .getOrElse { throw IOException("The selected folder could not be read.") }
        val displayName = context.contentResolver.query(
            DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "mnn-bundle"
        val target = bundleDirectory(context, displayName)
        val tmp = File(directory(context), target.name + ".tmp")
        deleteRecursively(tmp)
        tmp.mkdirs()
        try {
            var files = 0
            var total = 0L
            fun copy(parentId: String, depth: Int) {
                if (cancelled()) throw CancellationException("Staging cancelled")
                if (depth > 6) return
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null, null, null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cancelled()) throw CancellationException("Staging cancelled")
                        val childId = cursor.getString(0)
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            copy(childId, depth + 1)
                            continue
                        }
                        if (++files > MAX_FILES) throw IOException("Folder contains too many files.")
                        if (!ImageBundleModel.allowed(name)) continue
                        val safe = safeEntryName(name)
                        val out = File(tmp, safe)
                        if (out.exists()) throw IOException("Folder contains two files named $safe.")
                        val stream = context.contentResolver.openInputStream(
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, childId),
                        ) ?: throw IOException("Could not read $name.")
                        stream.use { source ->
                            out.outputStream().buffered().use { sink ->
                                val buffer = ByteArray(1024 * 1024)
                                var fileBytes = 0L
                                while (true) {
                                    if (cancelled()) throw CancellationException("Staging cancelled")
                                    val read = source.read(buffer)
                                    if (read < 0) break
                                    fileBytes += read
                                    total += read
                                    if (fileBytes > MAX_SINGLE_BYTES) throw IOException("$name is too large.")
                                    if (total > MAX_TOTAL_BYTES) throw IOException("Folder exceeds the bundle size limit.")
                                    sink.write(buffer, 0, read)
                                    onProgress(total, 0L)
                                }
                            }
                        }
                    }
                }
            }
            copy(rootId, 0)
            onProgress(total, total)
            ImageBundleModel.validate(tmp)?.let { throw IOException(it) }
            deleteRecursively(target)
            move(tmp, target)
            return target
        } catch (t: Throwable) {
            deleteRecursively(tmp)
            throw t
        }
    }

    fun delete(file: File): Boolean = !file.exists() || file.delete()

    fun deleteRecursively(file: File): Boolean {
        if (!file.exists()) return true
        if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
        return file.delete()
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1e9)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1_000L -> "%.0f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }

    private fun safeEntryName(raw: String): String {
        val normalized = raw.replace('\\', '/').trimStart('/')
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        if (parts.isEmpty()) throw IOException("ZIP contains an invalid entry.")
        return parts.last().let { safeName(it) }
    }

    private fun move(source: File, target: File) {
        if (target.exists()) deleteRecursively(target)
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            if (!source.renameTo(target)) {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
