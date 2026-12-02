package com.littlebit.chat.data

import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Phase 03: offline, bounded, privacy-preserving diagnostics for both engines.
 *
 * Crash logs only capture a dead process. This trace keeps the last few hundred
 * named stage transitions in memory and appends them to an app-private file, so
 * a stuck Send or image render still has evidence after the app is force-closed.
 *
 * There is no network code here, no analytics dependency, and callers only pass
 * stage names, counters, sizes and error labels — never prompts, replies,
 * photos, keys or credentials.
 */
object Diagnostics {

    private const val MAX_FILE_BYTES = 128L * 1024L
    private const val RECENT_EVENTS = 256

    private val trace = DiagnosticTrace(RECENT_EVENTS)
    private val sequence = AtomicLong(0L)
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "LittleBit diagnostics").apply { isDaemon = true }
    }

    @Volatile
    private var directory: File? = null

    /** App files root: the previous-exit log lives beside `diagnostics/`. */
    @Volatile
    private var filesDir: File? = null

    @Volatile
    private var deviceLabel: String = "unknown device"

    @Volatile
    private var versionLabel: String = "unknown build"

    /** True once [configure] ran, so tests and previews never touch files. */
    val configured: Boolean get() = directory != null

    /**
     * One-time setup. Safe to call from the ViewModel constructor; a second call
     * is ignored so two activities cannot point the trace at different folders.
     */
    fun configure(filesDir: File, device: String, version: String) {
        if (directory != null) return
        synchronized(this) {
            if (directory != null) return
            deviceLabel = DiagnosticTrace.sanitize(device)
            versionLabel = DiagnosticTrace.sanitize(version)
            this.filesDir = filesDir
            directory = File(filesDir, "diagnostics").apply { mkdirs() }
        }
    }

    /** Starts a named operation and returns its id for every later event. */
    fun startOperation(kind: String): String {
        val id = "$kind-${sequence.incrementAndGet()}"
        record(id, "OPERATION_START", "device=$deviceLabel build=$versionLabel")
        return id
    }

    /** Records one event; must never throw into a generation path. */
    fun record(operation: String, event: String, detail: String = "") {
        val record = try {
            trace.add(
                wallClockMs = System.currentTimeMillis(),
                elapsedMs = SystemClock.elapsedRealtime(),
                operation = operation,
                event = event,
                detail = detail,
            )
        } catch (ignored: Throwable) {
            // A trace append must never propagate into a generation path.
            return
        }
        val root = directory ?: return
        val line = trace.format(listOf(record))
        runCatching {
            writer.execute {
                runCatching { appendBounded(root, line) }
            }
        }
    }

    /**
     * REG-06: a content-free failure label for the trace.
     *
     * Diagnostics may name *what* failed, never the prompt, reply, image path
     * or an arbitrary exception message (a JNI error can carry a private
     * path). This keeps the throwable type chain plus the first frame that
     * belongs to this app, which is enough to locate the failing phase.
     */
    fun describeFailure(error: Throwable): String {
        val chain = ArrayList<Throwable>(4)
        var cursor: Throwable? = error
        while (cursor != null && chain.size < 4) {
            // A val keeps the smart cast valid: the loop variable is captured
            // by the cycle check below and must not be read as nullable.
            val current = cursor
            if (chain.any { it === current }) break
            chain.add(current)
            cursor = current.cause
        }
        val types = chain.joinToString("<-") { it.javaClass.simpleName }
        val frame = chain.asSequence()
            .flatMap { it.stackTrace.asSequence() }
            .firstOrNull { it.className.startsWith("com.littlebit.chat") }
        return if (frame == null) types else "$types at ${frame.fileName ?: "?"}:${frame.lineNumber}"
    }

    /** Recent trace, newest last, for the Settings page. */
    fun recent(limit: Int = 200): String = trace.format(trace.snapshot().takeLast(limit.coerceAtLeast(1)))

    /** Full export block with build/device identity and a privacy note. */
    fun exportText(): String = buildString {
        append("LittleBit Chat — offline diagnostics\n")
        append("Build: ").append(versionLabel).append('\n')
        append("Device: ").append(deviceLabel).append('\n')
        append("Events: ").append(trace.size()).append(" (bounded)\n")
        append("Privacy: stage names, counters and error labels only. No prompts, replies, photos or keys.\n")
        filesDir?.let { root ->
            PreviousExit.stored(root)?.let { line ->
                append("Previous process exit: ").append(line).append('\n')
            }
        }
        append("---\n")
        append(recent(RECENT_EVENTS))
    }

    fun clear() {
        trace.clear()
        filesDir?.let { PreviousExit.clear(it) }
        val root = directory ?: return
        runCatching {
            writer.execute {
                runCatching {
                    File(root, "recent.log").delete()
                    File(root, "recent.1.log").delete()
                }
            }
        }
    }

    /**
     * Appends to a size-bounded file. When the cap is reached the current file
     * becomes `recent.1.log`, so one rotation keeps the previous operation.
     */
    private fun appendBounded(root: File, line: String) {
        val current = File(root, "recent.log")
        if (current.length() + line.toByteArray().size > MAX_FILE_BYTES) {
            val previous = File(root, "recent.1.log")
            previous.delete()
            current.renameTo(previous)
        }
        current.appendText(line)
    }
}
