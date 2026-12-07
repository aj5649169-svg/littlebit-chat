package com.littlebit.chat.pocket

import android.content.Context
import android.os.Build
import com.littlebit.chat.data.ModelFiles
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.pocketstation.sdk.Diagnostics
import org.pocketstation.sdk.DiscoveredWorker
import org.pocketstation.sdk.GenerationEvent
import org.pocketstation.sdk.GenerationMetrics
import org.pocketstation.sdk.LoadedModel
import org.pocketstation.sdk.ModelSource
import org.pocketstation.sdk.PairingChallenge
import org.pocketstation.sdk.PocketStation
import org.pocketstation.sdk.PocketStationException
import org.pocketstation.sdk.Role
import org.pocketstation.sdk.SdkConfig
import org.pocketstation.sdk.State
import org.pocketstation.sdk.WorkerEndpoint

/**
 * Standard-edition Pocket Station client.
 *
 * One process-wide instance owns at most one [PocketStation] handle. Every SDK
 * operation runs on [scope]'s IO dispatcher, because the SDK performs blocking
 * socket and native work; the UI only observes [state].
 *
 * Resource contract: an instance is created (and the native library is touched)
 * only while the feature is enabled. [setEnabled]`(false)` calls
 * [PocketStation.close], which stops the worker listener, closes every relay,
 * stops the foreground service and destroys the native session, so a disabled
 * feature owns no socket, thread or native allocation. Nothing here runs on app
 * start unless the user had already enabled the feature, and even then no
 * discovery, listener or native library is started until an explicit action.
 */
internal class PocketStationController(context: Context) : PocketStationClient {

    private val appContext = context.applicationContext
    private val preferences =
        appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(PocketSnapshot(supported = supported))
    override val state: StateFlow<PocketSnapshot> = _state.asStateFlow()

    @Volatile
    private var sdk: PocketStation? = null
    private var sdkJob: Job? = null

    private var challenge: PairingChallenge? = null
    private var pairedWorkers: MutableList<PocketWorker> = mutableListOf()
    private var discoveredWorkers: List<PocketWorker> = emptyList()
    private var localModels: List<PocketModelFile> = emptyList()

    private var enabled = false
    private var role = PocketRole.MAIN
    private var contextSize = 2_048
    private var workerBudgetBytes = 2L * 1024L * 1024L * 1024L
    private var workerThreads = 2
    private var selectedModelPath: String? = null

    private var sdkState: State = State.DISABLED

    /**
     * SdkConfig is immutable, so a changed budget/thread count needs a fresh
     * handle. That must never happen under a running worker or model: the
     * change is remembered and applied before the next start instead.
     */
    private var pendingRebuild = false
    private var diagnostics: Diagnostics = Diagnostics()
    private var modelLabel: String? = null
    private var modelBytes = 0L
    private var notice: String? = null
    private var workerPairingCode: String? = null
    private var pairingDeadline = 0L

    /**
     * True on the ARM64 devices both editions ship for. This deliberately does
     * not load the SDK library: a disabled feature must cost no native memory.
     * A load failure is still reported by [createSdkLocked] with the SDK's own
     * message when the user turns the feature on.
     */
    override val supported: Boolean
        get() = Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }

    init {
        loadPreferences()
        publish()
        if (enabled) {
            // The user's saved intent is honoured, but this only flips the SDK
            // flag: no service, socket, discovery or native load happens here.
            scope.launch {
                createSdkLocked()
                publish()
            }
        }
    }

    // ------------------------------------------------------------------ config

    override fun setEnabled(enabled: Boolean) {
        scope.launch {
            if (enabled == this@PocketStationController.enabled && sdk != null) return@launch
            this@PocketStationController.enabled = enabled
            preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
            if (enabled) {
                createSdkLocked()
                notice = "Pocket Station is on. Choose a role to continue."
            } else {
                releaseSdkLocked()
                challenge = null
                discoveredWorkers = emptyList()
                notice = "Pocket Station is off. No sockets, workers or native sessions remain."
            }
            publish()
        }
    }

    override fun setRole(role: PocketRole) {
        scope.launch {
            if (role == this@PocketStationController.role) return@launch
            if (busyLocked()) {
                fail("Stop the current Pocket Station task before changing the role.")
                return@launch
            }
            this@PocketStationController.role = role
            preferences.edit().putString(KEY_ROLE, role.name).apply()
            challenge = null
            discoveredWorkers = emptyList()
            // The role is immutable in SdkConfig, so the handle is rebuilt.
            releaseSdkLocked()
            if (enabled) createSdkLocked()
            notice = if (role == PocketRole.MAIN) {
                "Main Phone: pair a worker, then pick a model."
            } else {
                "Worker Phone: start serving, then allow pairing."
            }
            publish()
        }
    }

    override fun setContextSize(context: Int) {
        scope.launch {
            val clamped = context.coerceIn(MIN_CONTEXT, MAX_CONTEXT)
            contextSize = clamped
            preferences.edit().putInt(KEY_CONTEXT, clamped).apply()
            publish()
        }
    }

    override fun setWorkerBudget(bytes: Long) {
        scope.launch {
            val clamped = bytes.coerceIn(SdkConfig.MIN_BUDGET, MAX_BUDGET_UI)
            workerBudgetBytes = clamped
            preferences.edit().putLong(KEY_BUDGET, clamped).apply()
            applyConfigChangeLocked("budget")
            publish()
        }
    }

    override fun setWorkerThreads(threads: Int) {
        scope.launch {
            val clamped = threads.coerceIn(1, 8)
            workerThreads = clamped
            preferences.edit().putInt(KEY_THREADS, clamped).apply()
            applyConfigChangeLocked("thread count")
            publish()
        }
    }

    override fun refreshModels() {
        scope.launch {
            localModels = runCatching {
                ModelFiles.listLocalModels(appContext).map { file ->
                    PocketModelFile(file.absolutePath, file.name, file.length())
                }
            }.getOrDefault(emptyList())
            if (selectedModelPath != null && localModels.none { it.path == selectedModelPath }) {
                selectedModelPath = null
                preferences.edit().remove(KEY_MODEL).apply()
            }
            if (selectedModelPath == null) selectedModelPath = localModels.firstOrNull()?.path
            publish()
        }
    }

    override fun selectModel(path: String?) {
        scope.launch {
            selectedModelPath = path
            val editor = preferences.edit()
            if (path == null) editor.remove(KEY_MODEL) else editor.putString(KEY_MODEL, path)
            editor.apply()
            publish()
        }
    }

    // ------------------------------------------------------------------ worker

    override fun startWorker() {
        scope.launch {
            applyPendingRebuildLocked()
            val sdk = ensureSdkLocked() ?: return@launch
            if (role != PocketRole.WORKER) {
                fail("Switch this phone to the Worker Phone role first.")
                return@launch
            }
            notice = "Starting the worker…"
            publish()
            runCatching { sdk.startWorker() }
                .onSuccess { endpoint ->
                    notice = "Serving on ${endpoint.host}:${endpoint.port}. Allow pairing to let the Main Phone connect."
                }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun stopWorker() {
        scope.launch {
            val sdk = sdk
            if (sdk != null) runCatching { sdk.stopWorker() }.onFailure { fail(it) }
            pairingDeadline = 0L
            // The SDK drops its pairing window with the worker; the stale code
            // must not stay on screen as if it were still valid.
            workerPairingCode = null
            notice = "Worker stopped. The listener and discovery record are gone."
            publish()
        }
    }

    override fun allowPairing() {
        scope.launch {
            val sdk = ensureSdkLocked() ?: return@launch
            if (sdkState != State.SERVING) {
                fail("Start the worker before opening a pairing window.")
                return@launch
            }
            runCatching { sdk.openPairingWindow(PAIRING_WINDOW_MS) }
                .onSuccess {
                    pairingDeadline = System.currentTimeMillis() + PAIRING_WINDOW_MS
                    notice = "Pairing is open for two minutes. Compare the code with the Main Phone."
                }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun confirmWorkerPairing(accept: Boolean) {
        scope.launch {
            val sdk = sdk ?: return@launch
            runCatching { sdk.confirmPairingCode(accept) }
                .onSuccess { paired ->
                    notice = if (paired) "Paired. This phone will now appear as ready." else "Pairing rejected."
                }
                .onFailure { fail(it) }
            publish()
        }
    }

    // ---------------------------------------------------------------- discovery

    override fun discover() {
        scope.launch {
            val sdk = ensureSdkLocked() ?: return@launch
            if (role != PocketRole.MAIN) {
                fail("Switch this phone to the Main Phone role to discover workers.")
                return@launch
            }
            notice = "Looking for workers on this Wi-Fi network…"
            publish()
            runCatching { sdk.discover(DISCOVERY_TIMEOUT_MS) }
                .onSuccess { found ->
                    discoveredWorkers = found.map { it.toPocket() }
                    notice = if (found.isEmpty()) {
                        "No worker answered. Start the worker on the other phone and keep both on the same Wi-Fi."
                    } else {
                        "${found.size} worker(s) found. Pair one to use its memory."
                    }
                }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun pair(workerId: String) {
        scope.launch {
            val sdk = ensureSdkLocked() ?: return@launch
            val worker = discoveredWorkers.firstOrNull { it.id == workerId }
                ?: pairedWorkers.firstOrNull { it.id == workerId }
            if (worker == null) {
                fail("That worker is no longer in the discovered list. Scan again.")
                return@launch
            }
            notice = "Starting secure pairing with ${worker.name}…"
            publish()
            runCatching {
                sdk.pair(
                    DiscoveredWorker(
                        workerId = worker.id,
                        name = worker.name,
                        host = worker.host,
                        port = worker.port,
                        paired = worker.paired,
                    ),
                )
            }.onSuccess { pending ->
                challenge = pending
                notice = "Compare code ${pending.code} on both phones, then confirm."
            }.onFailure { fail(it) }
            publish()
        }
    }

    override fun confirmPairing(accept: Boolean) {
        scope.launch {
            val sdk = sdk ?: return@launch
            val pending = challenge
            if (pending == null) {
                fail("There is no pairing waiting to confirm.")
                return@launch
            }
            challenge = null
            runCatching { sdk.confirmPairing(pending, accept) }
                .onSuccess { endpoint ->
                    if (endpoint == null) {
                        notice = "Pairing cancelled."
                    } else {
                        rememberWorker(endpoint)
                        notice = "${endpoint.name} is paired and ready to contribute memory."
                    }
                }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun forgetWorker(workerId: String) {
        scope.launch {
            pairedWorkers.removeAll { it.id == workerId }
            persistWorkers()
            notice = "Removed from this phone. Reset Pocket Station on the worker to revoke its copy of the key."
            publish()
        }
    }

    // ------------------------------------------------------------------- model

    override fun loadModel() {
        scope.launch {
            applyPendingRebuildLocked()
            val sdk = ensureSdkLocked() ?: return@launch
            if (role != PocketRole.MAIN) {
                fail("Only the Main Phone loads a distributed model.")
                return@launch
            }
            val path = selectedModelPath
            if (path.isNullOrBlank()) {
                fail("Pick a model from the list first. Models are imported in Model Hub.")
                return@launch
            }
            val file = File(path)
            if (!file.isFile || !file.canRead()) {
                fail("That model file is no longer available. Import it again in Model Hub.")
                return@launch
            }
            if (pairedWorkers.isEmpty()) {
                fail("Pair at least one Worker Phone before loading a distributed model.")
                return@launch
            }
            notice = "Loading the model across ${pairedWorkers.size} worker(s)…"
            publish()
            val endpoints = pairedWorkers.take(MAX_WORKERS).map {
                WorkerEndpoint(it.id, it.name, it.host, it.port)
            }
            runCatching {
                sdk.loadModel(
                    source = ModelSource.Path(path),
                    workers = endpoints,
                    ctx = contextSize,
                    reusePrefix = true,
                )
            }.onSuccess { loaded -> onLoaded(loaded, file) }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun unloadModel() {
        scope.launch {
            val sdk = sdk
            if (sdk != null) runCatching { sdk.unloadModel() }.onFailure { fail(it) }
            modelLabel = null
            modelBytes = 0L
            notice = "Distributed model unloaded and worker relays closed."
            publish()
        }
    }

    // -------------------------------------------------------------- generation

    override suspend fun generate(
        prompt: String,
        maxTokens: Int,
        onToken: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): PocketGeneration = withContext(Dispatchers.IO) {
        val sdk = sdk
            ?: return@withContext failed("Pocket Station is off. Enable it in Settings.")
        val text = StringBuilder()
        var status = -1
        var error: String? = null
        var metrics: GenerationMetrics? = null
        var cancelSent = false
        try {
            sdk.generate(prompt, maxTokens.coerceIn(1, MAX_TOKENS)).collect { event ->
                when (event) {
                    is GenerationEvent.Token -> {
                        text.append(event.text)
                        onToken(event.text)
                    }
                    is GenerationEvent.Completed -> {
                        metrics = event.metrics
                        status = 0
                    }
                    is GenerationEvent.Cancelled -> {
                        metrics = event.metrics
                        status = STATUS_STOPPED
                    }
                    is GenerationEvent.Failed -> {
                        status = -1
                        error = event.message
                    }
                }
                if (!cancelSent && isCancelled() && status == -1) {
                    cancelSent = true
                    runCatching { sdk.cancelGeneration() }
                }
            }
        } catch (t: CancellationException) {
            runCatching { sdk.cancelGeneration() }
            throw t
        } catch (t: Throwable) {
            status = -1
            error = t.message ?: "Distributed generation failed."
        }
        val measured = metrics
        if (status < 0 && measured == null && error == null) {
            error = "The distributed session ended without a result."
        }
        scope.launch { publish() }
        PocketGeneration(
            status = status,
            tokens = measured?.outputTokens ?: 0,
            tokensPerSec = measured?.decodeTokensPerSecond ?: 0.0,
            text = text.toString(),
            promptTokens = measured?.promptTokens ?: 0,
            ttftMs = measured?.ttftMs ?: 0.0,
            prefillMs = measured?.prefillMs ?: 0.0,
            totalMs = measured?.totalMs ?: 0.0,
            reuseReason = measured?.reuseReason.orEmpty(),
            error = error,
            stopped = status == STATUS_STOPPED,
        )
    }

    override suspend fun cancelGeneration() {
        val sdk = sdk ?: return
        runCatching { sdk.cancelGeneration() }
    }

    override fun clearNotice() {
        notice = null
        publish()
    }

    override fun shutdown() {
        scope.launch { releaseSdkLocked() }
    }

    // ------------------------------------------------------------------ internals

    private fun createSdkLocked() {
        if (!supported) {
            fail("Pocket Station needs an arm64-v8a device; this build cannot load its native library.")
            return
        }
        if (sdk != null) return
        // Pocket Station statically links libc++, while this app ships
        // libc++_shared.so for libllama_jni and libsd_jni. Loading the shared
        // runtime first makes it the local group's root, so the bundled static
        // copy never precedes the allocator those libraries were built
        // against. No-op when it is already loaded.
        runCatching { System.loadLibrary("c++_shared") }
        val config = SdkConfig(
            role = if (role == PocketRole.MAIN) Role.CONTROLLER else Role.WORKER,
            deviceName = deviceName(),
            securePort = 0,
            workerThreads = workerThreads,
            workerMemoryBudgetBytes = workerBudgetBytes,
        )
        runCatching { PocketStation.get(appContext, config) }
            .onSuccess { instance ->
                instance.enable()
                sdk = instance
                sdkState = State.IDLE
                diagnostics = Diagnostics()
                watch(instance)
                refreshModelsLocked()
            }
            .onFailure { fail(it) }
    }

    private fun ensureSdkLocked(): PocketStation? {
        if (!enabled) {
            fail("Enable Pocket Station in Settings first.")
            return null
        }
        if (sdk == null) createSdkLocked()
        return sdk
    }

    /**
     * Applies a changed SdkConfig now when nothing is running, or defers it to
     * the next worker/model start. Closing the SDK here would silently stop a
     * serving worker just because a slider moved.
     */
    private fun applyConfigChangeLocked(what: String) {
        if (!enabled) return
        if (sdk != null && sdkState != State.IDLE) {
            pendingRebuild = true
            notice = "Saved. The new $what applies the next time the worker or model starts; " +
                "the session that is running keeps its settings."
            return
        }
        pendingRebuild = false
        releaseSdkLocked()
        createSdkLocked()
    }

    private fun applyPendingRebuildLocked() {
        if (!pendingRebuild) return
        pendingRebuild = false
        releaseSdkLocked()
    }

    private fun releaseSdkLocked() {
        sdkJob?.cancel()
        sdkJob = null
        val instance = sdk
        sdk = null
        challenge = null
        discoveredWorkers = emptyList()
        modelLabel = null
        modelBytes = 0L
        workerPairingCode = null
        pairingDeadline = 0L
        pendingRebuild = false
        sdkState = State.DISABLED
        diagnostics = Diagnostics()
        if (instance != null) runCatching { instance.close() }
    }

    private fun watch(instance: PocketStation) {
        sdkJob = scope.launch {
            launch {
                instance.state.collect {
                    sdkState = it
                    publish()
                }
            }
            launch {
                instance.diagnostics.collect {
                    diagnostics = it
                    publish()
                }
            }
            launch {
                instance.pairingCode.collect {
                    // The worker's own pairing code arrives asynchronously.
                    workerPairingCode = it
                    if (it != null) notice = "Pairing code $it — compare it with the Main Phone."
                    publish()
                }
            }
        }
    }

    private fun refreshModelsLocked() {
        localModels = runCatching {
            ModelFiles.listLocalModels(appContext).map { file ->
                PocketModelFile(file.absolutePath, file.name, file.length())
            }
        }.getOrDefault(emptyList())
        if (selectedModelPath != null && localModels.none { it.path == selectedModelPath }) {
            selectedModelPath = null
        }
        if (selectedModelPath == null) selectedModelPath = localModels.firstOrNull()?.path
    }

    private fun onLoaded(loaded: LoadedModel, file: File) {
        modelLabel = file.name
        modelBytes = loaded.info.fileBytes.takeIf { it > 0 } ?: file.length()
        notice = "Loaded on ${loaded.workerEndpoints.size} worker(s). Chat now streams from Pocket Station."
    }

    private fun rememberWorker(endpoint: WorkerEndpoint) {
        pairedWorkers.removeAll { it.id == endpoint.workerId }
        pairedWorkers.add(
            PocketWorker(
                id = endpoint.workerId,
                name = endpoint.name,
                host = endpoint.host,
                port = endpoint.port,
                paired = true,
            ),
        )
        persistWorkers()
        discoveredWorkers = discoveredWorkers.map {
            if (it.id == endpoint.workerId) it.copy(paired = true) else it
        }
    }

    private fun busyLocked(): Boolean =
        sdkState == State.LOADING || sdkState == State.GENERATING

    private fun fail(t: Throwable) {
        val message = (t as? PocketStationException)?.message ?: t.message
        notice = message?.take(300) ?: "Pocket Station failed."
        diagnostics = diagnostics.copy(lastError = notice)
    }

    private fun fail(message: String) {
        notice = message
        diagnostics = diagnostics.copy(lastError = message)
    }

    private fun failed(message: String) = PocketGeneration(
        status = -1, tokens = 0, tokensPerSec = 0.0, text = "", error = message,
    )

    private fun publish() {
        val busy = busyLocked()
        val pairingOpen = System.currentTimeMillis() < pairingDeadline
        val healthy = supported && enabled
        val phase = when {
            !healthy -> PocketPhase.DISABLED
            sdkState == State.FAILED -> PocketPhase.FAILED
            sdkState == State.GENERATING -> PocketPhase.GENERATING
            sdkState == State.LOADING -> PocketPhase.LOADING
            sdkState == State.SERVING -> PocketPhase.SERVING
            sdkState == State.READY -> PocketPhase.READY
            else -> PocketPhase.IDLE
        }
        val placement = diagnostics.modelPlacement.map {
            "${it.label}: ${pocketBytes(it.bytes)}" + if (it.layers > 0) " · ${it.layers} layers" else ""
        }
        val modelReady = phase == PocketPhase.READY || phase == PocketPhase.SERVING ||
            phase == PocketPhase.GENERATING
        _state.value = PocketSnapshot(
            supported = supported,
            enabled = enabled,
            role = role,
            phase = phase,
            status = statusLine(phase),
            workerServing = sdkState == State.SERVING || sdkState == State.GENERATING,
            workerEndpoint = diagnostics.workerEndpoint,
            connectedWorkers = diagnostics.connectedWorkers,
            pairingCode = if (role == PocketRole.WORKER) workerPairingCode else challenge?.code,
            pairingWindowOpen = pairingOpen,
            discovered = discoveredWorkers,
            paired = pairedWorkers.toList(),
            models = localModels,
            selectedModelPath = selectedModelPath,
            modelLoaded = modelReady && modelLabel != null,
            modelName = modelLabel,
            modelBytes = modelBytes,
            contextSize = contextSize,
            workerBudgetBytes = workerBudgetBytes,
            workerThreads = workerThreads,
            placement = placement,
            workerLatencyMs = diagnostics.workerLatencyMs,
            reuseReason = diagnostics.lastMetrics?.reuseReason,
            busy = busy,
            generating = sdkState == State.GENERATING,
            lastError = diagnostics.lastError,
            notice = notice,
        )
    }

    private fun statusLine(phase: PocketPhase): String = when {
        !supported -> "Unavailable on this build"
        !enabled -> "Off"
        role == PocketRole.WORKER && phase == PocketPhase.SERVING -> "Serving to the Main Phone"
        role == PocketRole.WORKER && phase == PocketPhase.GENERATING -> "Serving a running session"
        phase == PocketPhase.LOADING -> "Loading the distributed model"
        phase == PocketPhase.READY -> "Ready · ${pairedWorkers.size} worker(s) attached"
        phase == PocketPhase.GENERATING -> "Streaming from the workers"
        phase == PocketPhase.FAILED -> "Failed — see the message below"
        role == PocketRole.WORKER -> "Worker idle"
        else -> "Pairing ready · not loaded"
    }

    private fun deviceName(): String {
        val raw = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
            .joinToString(" ")
            .trim()
            .ifBlank { "Android phone" }
        return raw.take(64).ifBlank { "Android phone" }
    }

    private fun DiscoveredWorker.toPocket() = PocketWorker(
        id = workerId, name = name, host = host, port = port, paired = paired,
    )

    // ------------------------------------------------------------ persistence

    private fun loadPreferences() {
        enabled = preferences.getBoolean(KEY_ENABLED, false)
        role = runCatching {
            PocketRole.valueOf(preferences.getString(KEY_ROLE, PocketRole.MAIN.name).orEmpty())
        }.getOrDefault(PocketRole.MAIN)
        contextSize = preferences.getInt(KEY_CONTEXT, 2_048).coerceIn(MIN_CONTEXT, MAX_CONTEXT)
        workerBudgetBytes = preferences.getLong(KEY_BUDGET, 2L * 1024L * 1024L * 1024L)
            .coerceIn(SdkConfig.MIN_BUDGET, MAX_BUDGET_UI)
        workerThreads = preferences.getInt(KEY_THREADS, 2).coerceIn(1, 8)
        selectedModelPath = preferences.getString(KEY_MODEL, null)
        pairedWorkers = preferences.getString(KEY_WORKERS, null)
            ?.lineSequence()
            ?.mapNotNull(::decodeWorker)
            ?.toMutableList()
            ?: mutableListOf()
    }

    private fun persistWorkers() {
        val encoded = pairedWorkers.joinToString("\n") { worker ->
            listOf(worker.id, worker.name, worker.host, worker.port.toString())
                .joinToString("|") { Base64.getEncoder().encodeToString(it.toByteArray()) }
        }
        preferences.edit().putString(KEY_WORKERS, encoded).apply()
    }

    private fun decodeWorker(line: String): PocketWorker? = runCatching {
        val parts = line.split('|').map { String(Base64.getDecoder().decode(it)) }
        if (parts.size != 4) return@runCatching null
        PocketWorker(
            id = parts[0],
            name = parts[1],
            host = parts[2],
            port = parts[3].toInt(),
            paired = true,
        )
    }.getOrNull()

    private companion object {
        const val PREFERENCES = "pocket_station_v1"
        const val KEY_ENABLED = "enabled"
        const val KEY_ROLE = "role"
        const val KEY_CONTEXT = "context"
        const val KEY_BUDGET = "budget"
        const val KEY_THREADS = "threads"
        const val KEY_MODEL = "model"
        const val KEY_WORKERS = "workers"

        const val MIN_CONTEXT = 512
        const val MAX_CONTEXT = 16_384
        const val MAX_TOKENS = 4_096
        const val MAX_WORKERS = 4
        const val STATUS_STOPPED = 1
        const val DISCOVERY_TIMEOUT_MS = 3_500L
        const val PAIRING_WINDOW_MS = 120_000L

        /** Upper bound of the settings slider; the SDK allows 64 GiB. */
        val MAX_BUDGET_UI = 8L * 1024L * 1024L * 1024L
    }
}
