package com.littlebit.chat.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * FEAT-04: in-app, resumable GGUF download for the `standard` flavor.
 *
 * The Model Hub used to hand the file to Chrome, so a dropped connection meant
 * starting a multi-gigabyte download again. This writes `<name>.part` with
 * `java.net.HttpURLConnection` and a `Range: bytes=<n>-` header, so Pause keeps
 * the bytes already on disk and Resume continues from them. The finished file
 * is renamed into `filesDir/models`, where [ModelFiles.listLocalModels] picks
 * it up like any other private copy.
 *
 * Zero new Gradle dependencies: `HttpURLConnection` and coroutines only. The
 * `offline` flavor ships an identical-signature stub with no networking code.
 */
class ResumableModelDownloader(private val modelsDir: File) {

    enum class State { IDLE, RUNNING, PAUSED, COMPLETE, FAILED, CANCELLED }

    data class Progress(
        val modelId: String,
        val fileName: String,
        val bytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long,
        val state: State,
        val message: String? = null,
    ) {
        /** 0f..1f, or null while the server has not announced a size. */
        val fraction: Float?
            get() = if (totalBytes > 0L) (bytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    }

    private data class Target(val modelId: String, val url: String, val fileName: String)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Volatile private var target: Target? = null
    @Volatile private var pauseRequested = false
    @Volatile private var cancelRequested = false

    /** Starts (or continues) the download of [url] into `modelsDir`. */
    fun download(modelId: String, url: String, fileName: String) {
        val name = fileName.substringAfterLast('/').ifBlank { url.substringAfterLast('/') }
        if (!name.endsWith(".gguf", ignoreCase = true)) {
            _progress.value = Progress(modelId, name, 0L, 0L, 0L, State.FAILED, "Only .gguf downloads are supported.")
            return
        }
        if (job?.isActive == true) {
            val running = target
            if (running?.modelId == modelId && pauseRequested) {
                resume()
            } else {
                _progress.value = _progress.value?.copy(message = "Another download is already running.")
            }
            return
        }
        val next = Target(modelId, url, name)
        target = next
        pauseRequested = false
        cancelRequested = false
        _progress.value = Progress(modelId, name, 0L, 0L, 0L, State.RUNNING)
        job = scope.launch { run(next) }
    }

    /** Stops reading but keeps `.part`, so [resume] continues with a Range request. */
    fun pause() {
        if (job?.isActive != true) return
        pauseRequested = true
        _progress.value = _progress.value?.copy(state = State.PAUSED, bytesPerSecond = 0L)
    }

    fun resume() {
        val current = target ?: return
        if (job?.isActive == true) {
            pauseRequested = false
            _progress.value = _progress.value?.copy(state = State.RUNNING, message = null)
            return
        }
        pauseRequested = false
        cancelRequested = false
        _progress.value = _progress.value?.copy(state = State.RUNNING, message = null)
        job = scope.launch { run(current) }
    }

    /** Drops the partial file: a cancelled download does not reserve disk space. */
    fun cancel() {
        cancelRequested = true
        pauseRequested = false
        job?.cancel()
        job = null
        target?.let { File(modelsDir, "${it.fileName}.part").delete() }
        _progress.value = _progress.value?.copy(
            state = State.CANCELLED,
            bytesPerSecond = 0L,
            message = "Download cancelled.",
        )
    }

    fun shutdown() {
        cancelRequested = true
        job?.cancel()
        job = null
        scope.cancel()
    }

    private suspend fun run(target: Target) {
        val part = File(modelsDir, "${target.fileName}.part")
        val destination = File(modelsDir, target.fileName)
        try {
            modelsDir.mkdirs()
            if (destination.isFile && destination.length() > 0L) {
                publish(target, destination.length(), destination.length(), 0L, State.COMPLETE, "Ready")
                return
            }
            var retries = 0
            while (true) {
                if (cancelRequested) return
                val existing = if (part.isFile) part.length() else 0L
                var totalBytes = 0L
                val connection = open(target.url, existing)
                try {
                    val code = connection.responseCode
                    if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                        throw IOException("Download failed (HTTP $code).")
                    }
                    // A server that ignores Range replies 200 with the whole
                    // body, so the partial file is restarted rather than appended.
                    val resumeFrom = if (code == HttpURLConnection.HTTP_PARTIAL) existing else 0L
                    if (resumeFrom == 0L && part.isFile) part.delete()
                    val announced = connection.contentLengthLong
                    totalBytes = if (announced > 0L) resumeFrom + announced else 0L
                    RandomAccessFile(part, "rw").use { file ->
                        file.seek(resumeFrom)
                        var written = resumeFrom
                        var windowStart = System.currentTimeMillis()
                        var windowBytes = 0L
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(BUFFER_BYTES)
                            while (!pauseRequested && !cancelRequested) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                file.write(buffer, 0, read)
                                written += read
                                windowBytes += read
                                val now = System.currentTimeMillis()
                                if (now - windowStart >= PROGRESS_INTERVAL_MS) {
                                    val rate = windowBytes * 1000L / (now - windowStart).coerceAtLeast(1L)
                                    publish(target, written, totalBytes, rate, State.RUNNING, null)
                                    windowStart = now
                                    windowBytes = 0L
                                }
                            }
                        }
                        publish(
                            target,
                            written,
                            totalBytes,
                            0L,
                            if (pauseRequested) State.PAUSED else State.RUNNING,
                            null,
                        )
                    }
                } finally {
                    connection.disconnect()
                }
                if (cancelRequested) return
                if (pauseRequested) return
                val onDisk = if (part.isFile) part.length() else 0L
                if (totalBytes > 0L && onDisk < totalBytes) {
                    // The server closed early: continue from what is on disk,
                    // but never loop forever on a server that keeps truncating.
                    retries++
                    if (retries > MAX_RETRIES) {
                        throw IOException("Download kept ending early; giving up after $MAX_RETRIES retries.")
                    }
                    continue
                }
                if (!part.renameTo(destination)) {
                    throw IOException("Could not finalize ${target.fileName}.")
                }
                publish(target, destination.length(), destination.length(), 0L, State.COMPLETE, "Ready")
                return
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            publish(
                target,
                if (part.isFile) part.length() else 0L,
                0L,
                0L,
                State.FAILED,
                e.message ?: "Download failed.",
            )
        }
    }

    private fun open(url: String, resumeFrom: Long): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            // Byte ranges are meaningless on a compressed response.
            setRequestProperty("Accept-Encoding", "identity")
            if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
        }

    private fun publish(
        target: Target,
        bytes: Long,
        totalBytes: Long,
        bytesPerSecond: Long,
        state: State,
        message: String?,
    ) {
        _progress.value = Progress(
            modelId = target.modelId,
            fileName = target.fileName,
            bytes = bytes,
            totalBytes = totalBytes,
            bytesPerSecond = bytesPerSecond,
            state = state,
            message = message,
        )
    }

    private companion object {
        const val BUFFER_BYTES = 128 * 1024
        const val PROGRESS_INTERVAL_MS = 500L
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_RETRIES = 3
    }
}
