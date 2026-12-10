package com.littlebit.chat.pocket

import android.content.Context
import android.os.Build
import com.littlebit.chat.data.ModelFiles
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * operation runs inside [scope] (a view of the IO pool, because the SDK does
 * blocking socket and native work) and the UI only observes [state]; the two
 * lanes that [scope] provides are defined below.
 *
 * Resource contract: the SDK handle is created (and the native library is
 * touched) only by an explicit user action. [setEnabled]`(false)` calls
 * [PocketStation.close], which stops the worker listener, closes every relay,
 * stops the foreground service and destroys the native session, so a disabled
 * feature owns no socket, thread or native allocation. App start creates
 * nothing at all, even when the saved preference is "on".
 *
 * Concurrency model (explicit, because every `…Locked` name below depends on it):
 *
 * - **Control plane**: [control] is `Dispatchers.IO` limited to one logical
 *   thread, so every command from [PocketStationClient] (except [generate])
 *   runs to completion in a total order. No two transitions can interleave, and
 *   the mutable fields below need no lock: the lane owns them.
 * - **Blocking SDK calls** are hoisted off that lane with [runSdk] while the
 *   caller suspends, so a 180 s model load cannot delay a *disable*, a *stop* or
 *   a *cancel*. Every such call re-checks that its [PocketStation] instance is
 *   still the current one before applying a result, so a teardown that happened
 *   while it was in flight can never resurrect stale state.
 * - **Data plane**: [generate] runs on plain [Dispatchers.IO] and never takes the
 *   control lane, so token streaming cannot block the UI's commands, and a
 *   command can cancel it at any time. Deltas arrive on one collecting coroutine
 *   in emission order (the SDK's `Flow` is sequential and its UTF-8 stream
 *   decoder keeps split code points intact), and `onToken` is called inline, so
 *   the caller's own coalescer is the single backpressure point.
 * - No thread is allocated while the feature is unused: a limited view of the
 *   shared IO pool creates no executor.
 */
internal class PocketStationController(context: Context) : PocketStationClient {

    private val appContext = context.applicationContext
    private val preferences =
        appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /**
     * Serialized control lane: see the class comment. Declared before anything
     * that uses it, so construction order is obvious.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val control: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + control)

    /**
     * True on the ARM64 devices both editions ship for. This deliberately does
     * not load the SDK library: a disabled feature must cost no native memory.
     * A load failure is still reported by [createSdkLocked] with the SDK's own
     * message when the user turns the feature on.
     */
    override val supported: Boolean = Build.SUPPORTED_ABIS.any {
        it.equals("arm64-v8a", ignoreCase = true)
    }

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

    /**
     * Last memory sample, with the wall-clock moment this app read it from the
     * SDK poll. Null until the first poll arrives and again after teardown, so a
     * closed handle can never leave a number on screen. The budget is stored
     * inside the sample so the verdict always compares the reading with the
     * budget that was declared at the same time.
     */
    private var memorySample: PocketMemoryReport? = null
    private var modelLabel: String? = null
    private var modelBytes = 0L
    private var notice: String? = null
    private var workerPairingCode: String? = null
    private var pairingDeadline = 0L

    init {
        loadPreferences()
        publish()
        // A saved "on" preference is honoured by the snapshot alone. Creating
        // the handle here would map 8.6 MB of native code and open the SDK's
        // state machine on every cold start of an app the user may never use
        // for this feature; [ensureSdkLocked] creates it on the first action
        // (enable, start, discover, pair, load) instead.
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
            if (busyLocked() || workerRunningLocked()) {
                // Rebuilding the handle for a new role would silently stop the
                // listener and drop every paired session; make the user do it.
                fail("Stop the worker or the running generation before changing the role.")
                return@launch
            }
            this@PocketStationController.role = role
            preferences.edit().putString(KEY_ROLE, role.name).apply()
            challenge = null
            discoveredWorkers = emptyList()
            // The role is immutable in SdkConfig, so a live handle is rebuilt.
            // A handle that was never created stays uncreated: the new role is
            // picked up by the first explicit action that needs the SDK.
            val hadHandle = sdk != null
            releaseSdkLocked()
            if (enabled && hadHandle) createSdkLocked()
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
            val clamped = context.coerceIn(POCKET_MIN_CONTEXT, POCKET_MAX_CONTEXT)
            contextSize = clamped
            preferences.edit().putInt(KEY_CONTEXT, clamped).apply()
            publish()
        }
    }

    override fun setWorkerBudget(bytes: Long) {
        scope.launch {
            val clamped = bytes.coerceIn(
                maxOf(SdkConfig.MIN_BUDGET, POCKET_MIN_WORKER_BUDGET),
                minOf(SdkConfig.MAX_BUDGET, POCKET_MAX_WORKER_BUDGET),
            )
            workerBudgetBytes = clamped
            preferences.edit().putLong(KEY_BUDGET, clamped).apply()
            // Same reading, new budget: keep the capture time so a sample that
            // is already old stays labelled old instead of looking re-measured.
            memorySample = memorySample?.copy(budgetBytes = clamped)
            applyConfigChangeLocked("budget")
            publish()
        }
    }

    override fun setWorkerThreads(threads: Int) {
        scope.launch {
            val clamped = threads.coerceIn(POCKET_MIN_WORKER_THREADS, POCKET_MAX_WORKER_THREADS)
            workerThreads = clamped
            preferences.edit().putInt(KEY_THREADS, clamped).apply()
            applyConfigChangeLocked("thread count")
            publish()
        }
    }

    override fun refreshModels() {
        scope.launch {
            refreshModelsLocked()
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
            // The diagnostics flow is a StateFlow, so read its current value at
            // decision time instead of trusting the last snapshot the UI got.
            // A budget larger than the memory the SDK reports is the one case
            // where starting is pointless: the worker cannot allocate it.
            val sample = sampleOf(sdk.diagnostics.value)
            memorySample = sample
            if (sample.verdict() == PocketBudgetVerdict.EXCEEDS) {
                fail(
                    "The SDK reports ${pocketBytes(sample.freeBytes)} free memory, but the worker budget " +
                        "is ${pocketBytes(workerBudgetBytes)}. Lower the budget before starting the worker.",
                )
                publish()
                return@launch
            }
            notice = "Starting the worker…"
            publish()
            val started = runSdk { sdk.startWorker() }
            // A disable or role change may have closed this handle while the
            // worker was starting; its result no longer describes our state.
            if (!isCurrent(sdk)) return@launch
            started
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
            if (sdk != null) {
                runSdk { sdk.stopWorker() }.onFailure { fail(it) }
                if (!isCurrent(sdk)) return@launch
            }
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
            runSdk { sdk.openPairingWindow(PAIRING_WINDOW_MS) }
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
            runSdk { sdk.confirmPairingCode(accept) }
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
            runSdk { sdk.discover(DISCOVERY_TIMEOUT_MS) }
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
            runSdk {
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
            runSdk { sdk.confirmPairing(pending, accept) }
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
            val endpoints = pairedWorkers.take(POCKET_MAX_WORKERS).map {
                WorkerEndpoint(it.id, it.name, it.host, it.port)
            }
            runSdk {
                sdk.loadModel(
                    source = ModelSource.Path(path),
                    workers = endpoints,
                    ctx = contextSize,
                    reusePrefix = true,
                )
            }.onSuccess { loaded ->
                // The model load can take minutes; a disable in that window
                // must not leave the UI claiming a loaded model.
                if (isCurrent(sdk)) onLoaded(loaded, file)
            }
                .onFailure { fail(it) }
            publish()
        }
    }

    override fun unloadModel() {
        scope.launch {
            val sdk = sdk
            if (sdk != null) {
                runSdk { sdk.unloadModel() }.onFailure { fail(it) }
                if (!isCurrent(sdk)) return@launch
            }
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
        // Data plane: this coroutine owns the SDK flow and the accumulator for
        // one turn. It never enters the control lane, so a long reply cannot
        // delay a stop, a disable or a settings change.
        val sdk = sdk
            ?: return@withContext failed("Pocket Station is off. Enable it in Settings.")
        // Sizing the accumulator once removes the repeated doubling copies a
        // 4096-token reply would otherwise do on the streaming path. The cap
        // keeps a silly maxTokens from reserving a large buffer.
        val text = StringBuilder((maxTokens.toLong() * 8L).coerceIn(256L, 64L * 1024L).toInt())
        var status = -1
        var error: String? = null
        var metrics: GenerationMetrics? = null
        var cancelSent = false
        try {
            sdk.generate(prompt, maxTokens.coerceIn(1, POCKET_MAX_TOKENS)).collect { event ->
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
    private suspend fun applyConfigChangeLocked(what: String) {
        if (!enabled) return
        // Nothing has created a handle yet, so the persisted value is already
        // the one the next creation will use; do not create one for a slider.
        if (sdk == null) {
            pendingRebuild = false
            return
        }
        if (sdkState != State.IDLE) {
            pendingRebuild = true
            notice = "Saved. The new $what applies the next time the worker or model starts; " +
                "the session that is running keeps its settings."
            return
        }
        pendingRebuild = false
        releaseSdkLocked()
        createSdkLocked()
    }

    private suspend fun applyPendingRebuildLocked() {
        if (!pendingRebuild) return
        pendingRebuild = false
        releaseSdkLocked()
    }

    // `suspend` because PocketStation.cancelGeneration is a suspend function:
    // the abort must complete before close() tears the relay down, and a
    // fire-and-forget launch could order it after the close.
    private suspend fun releaseSdkLocked() {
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
        // No handle means no poll: drop the sample instead of letting the last
        // reading age into a number the user could mistake for a live one.
        memorySample = null
        if (instance != null) {
            // A close under an in-flight generation would tear down the relay
            // socket the decoder is reading from. Cancel first so the SDK ends
            // the session itself (CANCEL_DRAIN_MS bounds the wait) and only then
            // destroy the handle.
            runCatching { instance.cancelGeneration() }
            runCatching { instance.close() }
        }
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
                    memorySample = sampleOf(it)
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

    /**
     * Snapshots the poll's memory fields with the moment they were read.
     *
     * `Diagnostics` reports `0` for a field it has not sampled, and the poll
     * itself ticks every `POLL_TIMEOUT_MS = 250` ms, so the stamp is the moment
     * this app observed the value rather than a claim about the allocation.
     */
    private fun sampleOf(source: Diagnostics): PocketMemoryReport = PocketMemoryReport(
        cacheBytes = source.cacheBytes,
        freeBytes = source.controllerFreeBytes,
        budgetBytes = workerBudgetBytes,
        activeGeneration = source.activeGeneration,
        capturedAtMillis = System.currentTimeMillis(),
    )

    private fun refreshModelsLocked() {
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

    private fun workerRunningLocked(): Boolean =
        sdkState == State.SERVING || sdkState == State.GENERATING

    /** True while [candidate] is still the live handle this controller owns. */
    private fun isCurrent(candidate: PocketStation?): Boolean =
        candidate != null && sdk === candidate

    /**
     * Runs one blocking SDK call on the IO pool while this control-lane
     * coroutine suspends, so the lane stays free for *disable*, *stop* and
     * *cancel*. Cancellation is rethrown: swallowing it would break the scope's
     * structured concurrency.
     */
    private suspend fun <T> runSdk(body: suspend () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.IO) { body() })
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Result.failure(t)
    }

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
        // The diagnostics flow can emit per poll tick (POLL_TIMEOUT_MS = 250 in
        // the SDK), and this mapping allocates a string per placement. Cache it
        // against the diagnostics instance so a streaming turn does not rebuild
        // the same rows, and only map again when the SDK reports new placement.
        val placement = placementRows(diagnostics)
        val now = System.currentTimeMillis()
        // No sample at all still describes "nothing reported", never a zero
        // figure: the report is stamped now, unreported, and therefore not live.
        val memory = (memorySample ?: PocketMemoryReport(
            budgetBytes = workerBudgetBytes,
            capturedAtMillis = now,
        )).describe(now)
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
            memory = memory,
            workerLatencyMs = diagnostics.workerLatencyMs,
            reuseReason = diagnostics.lastMetrics?.reuseReason,
            busy = busy,
            generating = sdkState == State.GENERATING,
            lastError = diagnostics.lastError,
            notice = notice,
        )
    }

    private var placementOwner: Diagnostics? = null
    private var placementCache: List<String> = emptyList()

    private fun placementRows(source: Diagnostics): List<String> {
        if (source === placementOwner) return placementCache
        val rows = source.modelPlacement.map {
            "${it.label}: ${pocketBytes(it.bytes)}" + if (it.layers > 0) " · ${it.layers} layers" else ""
        }
        placementOwner = source
        placementCache = rows
        return rows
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
        contextSize = preferences.getInt(KEY_CONTEXT, 2_048)
            .coerceIn(POCKET_MIN_CONTEXT, POCKET_MAX_CONTEXT)
        workerBudgetBytes = preferences.getLong(KEY_BUDGET, 2L * 1024L * 1024L * 1024L)
            .coerceIn(
                maxOf(SdkConfig.MIN_BUDGET, POCKET_MIN_WORKER_BUDGET),
                minOf(SdkConfig.MAX_BUDGET, POCKET_MAX_WORKER_BUDGET),
            )
        workerThreads = preferences.getInt(KEY_THREADS, 2)
            .coerceIn(POCKET_MIN_WORKER_THREADS, POCKET_MAX_WORKER_THREADS)
        selectedModelPath = preferences.getString(KEY_MODEL, null)
        pairedWorkers = PocketWorkerCodec.decode(preferences.getString(KEY_WORKERS, null))
            .toMutableList()
    }

    private fun persistWorkers() {
        preferences.edit().putString(KEY_WORKERS, PocketWorkerCodec.encode(pairedWorkers)).apply()
    }

    private companion object {
        const val PREFERENCES = "pocket_station_v1"
        const val KEY_ENABLED = "enabled"
        const val KEY_ROLE = "role"
        const val KEY_CONTEXT = "context"
        const val KEY_BUDGET = "budget"
        const val KEY_THREADS = "threads"
        const val KEY_MODEL = "model"
        const val KEY_WORKERS = "workers"

        const val STATUS_STOPPED = 1
        const val DISCOVERY_TIMEOUT_MS = 3_500L
        const val PAIRING_WINDOW_MS = 120_000L
    }
}
