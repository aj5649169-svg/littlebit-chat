package com.littlebit.chat.pocket

import kotlinx.coroutines.flow.StateFlow

/**
 * Shared, network-free contract for the optional Pocket Station feature.
 *
 * `src/main` compiles for both editions, so nothing here may reference
 * `org.pocketstation.sdk` or a socket. The Standard edition supplies the real
 * client through [PocketStationFactory]; the Offline edition returns
 * [PocketStationClient.Unsupported], whose [PocketStationClient.supported] is
 * false and whose settings page/feature surface is therefore never shown.
 */
enum class PocketRole {
    /** This phone plans, loads and streams; the workers only hold layers. */
    MAIN,

    /** This phone contributes memory and compute to another phone's session. */
    WORKER,
}

/**
 * Settings bands for the distributed session.
 *
 * These are deliberately conservative and must stay inside the SDK's own limits
 * (`SdkConfig.MIN_BUDGET`/`MAX_BUDGET`, `PocketStation.MAX_CONTEXT`/
 * `MAX_TOKENS`/`MAX_WORKERS`). `PocketStationSdkBandTest` in the Standard test
 * source set fails the build if an SDK upgrade ever narrows them, instead of the
 * UI silently offering a value the SDK rejects at load time.
 *
 * They live here, not in the Standard controller, because the Settings screen
 * (shared) needs the same numbers the clamps use.
 */
const val POCKET_MIN_CONTEXT = 512
const val POCKET_MAX_CONTEXT = 16_384
const val POCKET_MAX_TOKENS = 4_096
const val POCKET_MAX_WORKERS = 4
const val POCKET_MIN_WORKER_BUDGET = 512L * 1024L * 1024L
const val POCKET_MAX_WORKER_BUDGET = 8L * 1024L * 1024L * 1024L
const val POCKET_MIN_WORKER_THREADS = 1
const val POCKET_MAX_WORKER_THREADS = 8

enum class PocketPhase {
    DISABLED,
    IDLE,
    SERVING,
    LOADING,
    READY,
    GENERATING,
    FAILED,
}

/** One LAN or manually addressed worker, as shown in Settings. */
data class PocketWorker(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val paired: Boolean = false,
)

/** One app-private GGUF the controller can distribute. */
data class PocketModelFile(
    val path: String,
    val name: String,
    val bytes: Long,
)

/**
 * Immutable observation of the SDK. [phase] is the machine state; [status] is
 * the one-line human summary the settings panel renders.
 */
data class PocketSnapshot(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val role: PocketRole = PocketRole.MAIN,
    val phase: PocketPhase = PocketPhase.DISABLED,
    val status: String = "Off",
    val workerServing: Boolean = false,
    val workerEndpoint: String? = null,
    val connectedWorkers: Int = 0,
    val pairingCode: String? = null,
    val pairingWindowOpen: Boolean = false,
    val discovered: List<PocketWorker> = emptyList(),
    val paired: List<PocketWorker> = emptyList(),
    val models: List<PocketModelFile> = emptyList(),
    val selectedModelPath: String? = null,
    val modelLoaded: Boolean = false,
    val modelName: String? = null,
    val modelBytes: Long = 0L,
    val contextSize: Int = 2_048,
    val workerBudgetBytes: Long = 2L * 1024L * 1024L * 1024L,
    val workerThreads: Int = 2,
    val placement: List<String> = emptyList(),
    val workerLatencyMs: Long? = null,
    val reuseReason: String? = null,
    val busy: Boolean = false,
    val generating: Boolean = false,
    val lastError: String? = null,
    val notice: String? = null,
) {
    /**
     * True only when a chat turn can be served by the controller. GENERATING
     * stays ready: the UI must not disable the composer's model status while a
     * distributed reply is still streaming.
     */
    val chatReady: Boolean
        get() = supported && enabled && role == PocketRole.MAIN && modelLoaded &&
            (phase == PocketPhase.READY || phase == PocketPhase.GENERATING)
}

/** Terminal outcome of one distributed generation. */
data class PocketGeneration(
    val status: Int,
    val tokens: Int,
    val tokensPerSec: Double,
    val text: String,
    val promptTokens: Int = 0,
    val ttftMs: Double = 0.0,
    val prefillMs: Double = 0.0,
    val totalMs: Double = 0.0,
    val reuseReason: String = "",
    val error: String? = null,
    val stopped: Boolean = false,
)

/**
 * Everything the chat ViewModel and Settings screen need from Pocket Station.
 * Methods return immediately and run their work on the client's own dispatcher;
 * progress is published through [state].
 */
interface PocketStationClient {
    val supported: Boolean
    val state: StateFlow<PocketSnapshot>

    fun setEnabled(enabled: Boolean)
    fun setRole(role: PocketRole)
    fun setContextSize(context: Int)
    fun setWorkerBudget(bytes: Long)
    fun setWorkerThreads(threads: Int)
    fun refreshModels()
    fun selectModel(path: String?)

    fun startWorker()
    fun stopWorker()
    fun allowPairing()
    fun confirmWorkerPairing(accept: Boolean)

    fun discover()
    fun pair(workerId: String)
    fun confirmPairing(accept: Boolean)
    fun forgetWorker(workerId: String)

    fun loadModel()
    fun unloadModel()

    suspend fun generate(
        prompt: String,
        maxTokens: Int,
        onToken: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): PocketGeneration

    suspend fun cancelGeneration()
    fun clearNotice()
    fun shutdown()

    /** Offline/no-SDK implementation: every action is a reported no-op. */
    object Unsupported : PocketStationClient {
        override val supported: Boolean = false
        override val state: StateFlow<PocketSnapshot> =
            kotlinx.coroutines.flow.MutableStateFlow(PocketSnapshot(supported = false))

        override fun setEnabled(enabled: Boolean) = Unit
        override fun setRole(role: PocketRole) = Unit
        override fun setContextSize(context: Int) = Unit
        override fun setWorkerBudget(bytes: Long) = Unit
        override fun setWorkerThreads(threads: Int) = Unit
        override fun refreshModels() = Unit
        override fun selectModel(path: String?) = Unit
        override fun startWorker() = Unit
        override fun stopWorker() = Unit
        override fun allowPairing() = Unit
        override fun confirmWorkerPairing(accept: Boolean) = Unit
        override fun discover() = Unit
        override fun pair(workerId: String) = Unit
        override fun confirmPairing(accept: Boolean) = Unit
        override fun forgetWorker(workerId: String) = Unit
        override fun loadModel() = Unit
        override fun unloadModel() = Unit
        override suspend fun generate(
            prompt: String,
            maxTokens: Int,
            onToken: (String) -> Unit,
            isCancelled: () -> Boolean,
        ): PocketGeneration = PocketGeneration(
            status = -1,
            tokens = 0,
            tokensPerSec = 0.0,
            text = "",
            error = "Pocket Station is not part of the Offline edition.",
        )

        override suspend fun cancelGeneration() = Unit
        override fun clearNotice() = Unit
        override fun shutdown() = Unit
    }
}

/**
 * Persisted wire format of the paired-worker list.
 *
 * One worker per line, four Base64 fields separated by `|`. Base64 never emits
 * `|`, so a device name, a user label or a bracketed IPv6 host cannot break the
 * split; a line that fails to decode, or that carries an impossible port, is
 * dropped instead of invalidating the whole list. This is shared and pure so it
 * can be unit-tested without Android, which is what pins the round trip a
 * restart depends on.
 */
object PocketWorkerCodec {
    fun encode(workers: List<PocketWorker>): String = workers.joinToString("\n") { worker ->
        listOf(worker.id, worker.name, worker.host, worker.port.toString()).joinToString("|") { field ->
            java.util.Base64.getEncoder().encodeToString(field.toByteArray(Charsets.UTF_8))
        }
    }

    fun decode(raw: String?): List<PocketWorker> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull(::decodeLine).toList()
    }

    private fun decodeLine(line: String): PocketWorker? = runCatching {
        // An empty field is meaningful (a blank device name), so an empty line
        // and a line with too few fields are rejected before decoding.
        if (line.isBlank()) return@runCatching null
        val parts = line.split('|').map { String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8) }
        if (parts.size != 4) return@runCatching null
        val port = parts[3].toInt()
        if (parts[0].isBlank() || parts[2].isBlank()) return@runCatching null
        if (port !in 1..65_535) return@runCatching null
        PocketWorker(id = parts[0], name = parts[1], host = parts[2], port = port, paired = true)
    }.getOrNull()
}

/** Formats a byte count for the settings rows. */
fun pocketBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "$bytes ${units[unit]}"
    else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}
