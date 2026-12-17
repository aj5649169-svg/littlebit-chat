package com.littlebit.chat.ui

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.AssistantStore
import com.littlebit.chat.data.AttachmentStore
import com.littlebit.chat.data.Assistants
import com.littlebit.chat.data.ChatExport
import com.littlebit.chat.data.ChatImport
import com.littlebit.chat.data.ChatImportResult
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.data.ChatStore
import com.littlebit.chat.data.ContextNote
import com.littlebit.chat.data.DiffusionModelGuard
import com.littlebit.chat.data.Diagnostics
import com.littlebit.chat.data.ModelFiles
import com.littlebit.chat.data.ModelValidation
import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.CharacterJson
import com.littlebit.chat.character.CharacterStore
import com.littlebit.chat.data.import.ChatImporter
import com.littlebit.chat.data.import.OpenAiConversations
import com.littlebit.chat.data.import.SillyTavernJsonl
import com.littlebit.chat.data.Notes
import com.littlebit.chat.data.PreviousExit
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.data.RamDialogPlan
import com.littlebit.chat.data.NotesStore
import com.littlebit.chat.data.ChatSummary
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.data.lore.LoreMatch
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.data.lore.LorebookJson
import com.littlebit.chat.data.lore.LorebookStore
import com.littlebit.chat.data.lore.LoreScanner
import com.littlebit.chat.data.prompt.AssembledPrompt
import com.littlebit.chat.data.prompt.AuthorNote
import com.littlebit.chat.data.prompt.PromptAssembler
import com.littlebit.chat.data.SharedIntents
import com.littlebit.chat.engine.*
import com.littlebit.chat.engine.vision.VisionImagePreprocessor
import com.littlebit.chat.studio.ImageProgress
import com.littlebit.chat.studio.ImageStallWatchdog
import com.littlebit.chat.studio.StudioState
import com.littlebit.chat.net.CloudClient
import com.littlebit.chat.net.CloudEndpointValidator
import com.littlebit.chat.net.CloudHttpException
import com.littlebit.chat.net.CloudPreset
import com.littlebit.chat.net.CloudRequest
import com.littlebit.chat.web.Search
import com.littlebit.chat.web.SearchResult
import com.littlebit.chat.web.SearchPrompts
import com.littlebit.chat.web.SearchQueryBuilder
import kotlin.time.Duration.Companion.milliseconds
import com.littlebit.chat.plugins.LocalToolTurn
import com.littlebit.chat.plugins.ToolProtocol
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import com.littlebit.chat.studio.StudioHandoff

/**
 * Shared state holder for the chat UI, model hub and settings screens.
 *
 * Owns the [LlamaEngine] (all native calls are serialized through
 * [engineMutex] — only one generate/continue may touch llama.cpp at a time),
 * chat-history persistence, sampling settings, Fast/Think handling and the
 * speculative background pre-warm.
 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {

    // A Throwable that escapes a runnable on this thread reaches the process
    // default handler and kills the app — the release `ExceptionInInitializerError`
    // crash. Wrap the runnable so a native startup failure becomes a banner.
    private val inference = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(
            null,
            {
                try {
                    task.run()
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    // A133: a throwable that escapes the inference runnable is a
                    // dispatcher-level failure: the engine cannot be assumed alive.
                    ui {
                        val described = EngineInitState.describe(t)
                        engineFailure = described
                        chatError = described
                    }
                }
            },
            "LittleBit inference",
            8L * 1024 * 1024,
        )
    }.asCoroutineDispatcher()

    /**
     * Image Studio's own single thread (IMG-00).
     *
     * The render used to run on [inference] and hold [engineMutex], so a
     * the MNN image engine step that never returned also silenced Send, model
     * loads and unloads — the same "nothing happens" class of bug STAB-00
     * removed. llama.cpp and the MNN image engine share no native state, so the
     * two engines run on separate threads. One render is in flight at a time
     * (`studioBusy` plus `studioStuck`), so the SD engine is never entered twice.
     */
    private val imageThread = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "LittleBit image")
    }.asCoroutineDispatcher()
    val diagnosticFile = File(app.filesDir, "inference-stage.txt")
    private val thermalHysteresis = ThermalHysteresis()
    @Volatile
    private var activePreset: CandidatePreset? = null

    /** Identity of the loaded model for preset/measurement records (T48). */
    private var activePresetModel: String? = null

    private val engine: LlamaEngine = LlamaEngine(diagnosticFile.path).also { engine ->
        // T41: probe native CPU/Vulkan capabilities and initial topology/RAM/thermal;
        // dynamic RAM and thermal measurements are refreshed at execution boundaries.
        val caps = engine.capabilities()
        engine.deviceFacts = HardwareFacts.read(app, capabilities = caps).also {
            thermalHysteresis.update(it.thermal)
        }
    }

    private fun refreshedFacts(): DeviceFacts {
        val raw = HardwareFacts.refreshDynamic(getApplication(), engine.deviceFacts, engine.capabilities())
        val effectiveThermal = thermalHysteresis.update(raw.thermal)
        return raw.copy(thermal = effectiveThermal).also { engine.deviceFacts = it }
    }

    private fun adaptedRuntimePool(): Pair<Int, Int> {
        val facts = refreshedFacts()
        val liveSafety = PresetRecommender.recommend(facts, RamBudgetEstimator.FitTier.SMOOTH)
        val effectivePreset = PresetRecommender.clampToSafety(activePreset, liveSafety)
        val reqThreads = effectivePreset?.let { minOf(settings.threads, it.threadCap) } ?: settings.threads
        val reqBatch = effectivePreset?.let { minOf(settings.batch, it.batchCap) } ?: settings.batch
        val reqGpu = PresetRecommender.applyGpuGate(requestedGpuLayers(), effectivePreset)
        val modelMib = (modelInfo?.sizeBytes ?: 0L) / (1024L * 1024L)
        val plan = InferencePlanner.plan(
            facts = facts,
            requestedThreads = reqThreads,
            requestedBatch = reqBatch,
            requestedGpuLayers = reqGpu,
            flashAttention = settings.flash,
            kvQ8 = false,
            modelMib = modelMib,
        )
        return plan.threads to plan.prefillThreads
    }
    val settings = SettingsStore(app)
    private val store = ChatStore(app, File(app.filesDir, "chats/chats.json"))

    // ---------------------------------------------------- immutable UI contract
    // Derived state, not a parallel store: the snapshot values below are read
    // from the same snapshot state the screens already render, so behaviour is
    // unchanged while every screen gains a stable, complete contract.
    val uiState: StateFlow<ChatUiState> = combine(
        currentMessagesFlow(),
        inputFlow(),
        busyFlow(),
        sessionFlow(),
        liveFlow(),
    ) { messages, input, busy, session, _ -> snapshotOf(messages, input, busy, session) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            // A static default snapshot: the previous `snapshotOf(...)` call read
            // `streamActive` and other `by mutableStateOf` delegates before they
            // were initialized, which crashed the app on every launch.
            initialValue = ChatUiState.Initial,
        )

    /** Routes one [ChatAction] to the existing behaviour. */
    fun dispatch(action: ChatAction) {
        when (action) {
            ChatAction.OpenChat -> Unit
            ChatAction.OpenHistory -> Unit
            ChatAction.OpenModelHub -> Unit
            ChatAction.OpenSettings -> Unit
            ChatAction.OpenImageStudio -> Unit
            ChatAction.OpenAssistants -> Unit
            ChatAction.OpenLorebooks -> Unit
            ChatAction.OpenPromptInspector -> Unit
            is ChatAction.UpdateInput -> input = action.text
            ChatAction.Send -> send()
            ChatAction.StopGeneration -> stopGeneration()
            is ChatAction.Regenerate -> regenerate(action.index)
            is ChatAction.ContinueReply -> continueReply(action.index)
            is ChatAction.PreviousVariant -> prevVariant(action.index)
            is ChatAction.NextVariant -> nextVariant(action.index)
            is ChatAction.SelectVariant -> selectVariant(action.index, action.variant)
            is ChatAction.EditMessage -> editMessage(action.index, action.content)
            is ChatAction.RemoveMessage -> removeMessage(action.index)
            ChatAction.DismissError -> chatError = null
            ChatAction.NewChat -> createChat()
            is ChatAction.OpenSession -> openSessionById(action.id)
            ChatAction.LoadOlderMessages -> loadEarlierMessages()
            ChatAction.SummarizeChat -> summarizeChat(force = true)
            ChatAction.UnloadModel -> unloadModel()
            ChatAction.ReloadLastModel -> reloadLastModel()
            is ChatAction.QuickSwitchModel -> loadModelFromUri(action.uri.toUri())
            ChatAction.DismissUnloadBanner -> dismissUnloadBanner()
            is ChatAction.ImportSharedText -> acceptSharedText(action.text)
            is ChatAction.ImportChatJson -> importChat(action.text)
            is ChatAction.ImportSillyTavern -> importSillyTavern(action.text)
            is ChatAction.ImportOpenAi -> importOpenAiConversations(action.text)
            is ChatAction.ImportCharacter -> importCharacter(action.bytes, action.name)
            is ChatAction.LinkCharacter -> linkCharacter(action.assistantId, action.characterId)
            is ChatAction.DeleteCharacter -> deleteCharacter(action.id)
            is ChatAction.ImportLorebook -> importLorebook(action.bytes, action.name)
            is ChatAction.SelectLorebook -> selectLorebook(action.id)
            is ChatAction.SetAuthorNote -> setAuthorNote(action.text, action.depth)
            is ChatAction.SelectAssistant -> selectAssistant(action.id)
            is ChatAction.SelectTemplate -> settings.chatTemplate = action.id
        }
    }

    private fun snapshotOf(
        messages: List<ChatMessage>,
        inputValue: String,
        busy: Boolean,
        session: ChatSession?,
    ) = ChatUiState(
        messages = messages,
        input = inputValue,
        busy = busy,
        streaming = streamActive,
        stream = rawStream,
        streamReasoning = streamReasoning,
        streamAnswer = streamAnswer,
        streamHasSplit = streamHasSplit,
        isPrefilling = isPrefilling,
        promptProgress = promptProgress,
        promptDecoded = promptDecoded,
        chatError = chatError,
        sessions = store.sessions.toList(),
        activeSessionId = session?.id,
        activeSessionTitle = session?.title.orEmpty(),
        activeSummary = session?.summaryText,
        summarizedUntil = session?.summarizedUntilOrdinal ?: -1,
        assistants = assistants,
        activeAssistantId = activeAssistantId,
        characters = characters,
        activeCharacterId = activeCharacter()?.id,
        lorebooks = lorebooks,
        activeLorebookId = settings.activeLorebookId.takeIf { it.isNotBlank() },
        modelLoaded = isLoaded,
        modelName = modelInfo?.description,
        usedTokens = used,
        contextCapacity = capacity,
        lastTps = lastTps,
        lastTokens = lastTokens,
        fastMode = fastMode,
        cloudMode = settings.cloudMode,
        searchQuery = searchQuery,
        sources = listOfNotNull(session?.messages?.lastOrNull()?.sources?.takeIf { it.isNotEmpty() }).flatten(),
        notes = notes,
        systemPrompt = settings.systemPrompt,
        persona = settings.persona,
        attachments = (if (attachment != null) 1 else 0) + (if (imageAttachment != null) 1 else 0),
        unloadBannerVisible = unloadBannerReason != null,
        // A remembered model can be reloaded and the draft replayed, so Send must
        // stay available after an idle unload instead of requiring isLoaded.
        canReloadModel = settings.lastModelPath != null,
    )

    private fun currentMessagesFlow(): Flow<List<ChatMessage>> =
        snapshotFlow { currentMessages.toList() }.distinctUntilChanged()

    /** Opens one stored chat, replacing the currently loaded message list. */
    fun openSessionById(id: String) {
        val session = store.sessions.firstOrNull { it.id == id } ?: return
        if (currentSession?.id != id) clearStagedImage()
        activate(session)
    }

    private fun inputFlow(): Flow<String> = snapshotFlow { input }.distinctUntilChanged()

    private fun busyFlow(): Flow<Boolean> =
        snapshotFlow { busy || isGenerating || streamActive }.distinctUntilChanged()

    private fun sessionFlow(): Flow<ChatSession?> =
        snapshotFlow { currentSession }.distinctUntilChanged()

    /**
     * Every independently changing field [snapshotOf] reads from Compose state.
     *
     * The stream text, prefill progress, attachments and errors had no observed
     * upstream flow: once `busyFlow()` emitted `true`, a chunk, a prefill update
     * or an attachment could not trigger another emission, so the streaming row
     * stayed on its waiting state until the reply committed. Reading all of them
     * in one `snapshotFlow` makes each change produce a new snapshot.
     */
    private fun liveFlow(): Flow<List<Any?>> = snapshotFlow {
        listOf<Any?>(
            rawStream,
            streamReasoning,
            streamAnswer,
            streamHasSplit,
            streamActive,
            isPrefilling,
            promptProgress,
            promptDecoded,
            chatError,
            isLoaded,
            modelInfo,
            used,
            capacity,
            lastTps,
            lastTokens,
            fastMode,
            settings.cloudMode,
            searchQuery,
            notes,
            attachment,
            imageAttachment,
            unloadBannerReason,
            settings.activeLorebookId,
            lorebookStore.books.size,
            assistants,
            activeAssistantId,
            characters,
            lorebooks,
            settings.systemPrompt,
            settings.persona,
            settings.lastModelPath,
        )
    }.distinctUntilChanged()

    // ------------------------------------------------ assistants & context notes
    private val assistantStore = AssistantStore(app)
    private val characterStore = CharacterStore(app)
    private val lorebookStore = LorebookStore(app)
    private val notesStore = NotesStore(app)
    var assistants by mutableStateOf<List<Assistant>>(emptyList())
        private set
    var activeAssistantId by mutableStateOf<String?>(null)
        private set
    var notes by mutableStateOf<List<ContextNote>>(emptyList())
        private set
    private var assistantTemperature: Double? = null
    private var assistantMaxTokens: Int? = null
    private var ttsController: OfflineTtsController? = null
    val tts: OfflineTtsController
        get() = ttsController ?: OfflineTtsController(getApplication<Application>()).also { ttsController = it }

    // --------------------------------------------------------- model downloads
    private var modelDownloader: com.littlebit.chat.data.ResumableModelDownloader? = null

    /** FEAT-04: in-app resumable downloads (standard) or a refusal (offline). */
    private val downloader: com.littlebit.chat.data.ResumableModelDownloader
        get() = modelDownloader ?: com.littlebit.chat.data.ResumableModelDownloader(
            File(getApplication<Application>().filesDir, "models"),
        ).also { modelDownloader = it }

    /** Live download progress for the Model Hub card. */
    var modelDownload by mutableStateOf<com.littlebit.chat.data.ResumableModelDownloader.Progress?>(null)
        private set

    fun startModelDownload(entry: com.littlebit.chat.data.ModelEntry) {
        downloader.download(entry.id, entry.url, entry.url.substringAfterLast('/'))
    }

    fun pauseModelDownload() = downloader.pause()

    fun resumeModelDownload() = downloader.resume()

    fun cancelModelDownload() = downloader.cancel()

    // --------------------------------------------------------------- dictation
    private var asrController: OfflineAsrController? = null

    /** FEAT-01: platform on-device dictation, created on first use. */
    val asr: OfflineAsrController
        get() = asrController ?: OfflineAsrController(getApplication<Application>()).also { controller ->
            controller.onTranscript = { transcript ->
                appendDictationToDraft(input, transcript)?.let(::onInputChange)
            }
            asrController = controller
        }

    /** True while the mic is armed; drives the listening pulse. */
    var dictating by mutableStateOf(false)
        private set

    /** Readable dictation problem: missing pack, permission, or no speech. */
    var dictationNotice by mutableStateOf<String?>(null)
        private set

    fun dismissDictationNotice() {
        dictationNotice = null
        asrController?.dismissMessage()
    }

    fun startDictation() {
        // The microphone must not pick up a reply the app is reading aloud.
        ttsController?.stop()
        asr.start()
    }

    fun stopDictation() = asr.stop()

    fun cancelDictation() = asr.cancel()

    // ------------------------------------------------------------- KV cache
    var kvCacheBytes by mutableLongStateOf(0L)

    /** True only while an explicit [saveKvCacheNow] native write is running. */
    var kvSaving by mutableStateOf(false)
        private set

    /** Truthful outcome of the last explicit save; null before the first one. */
    var kvSaveStatus by mutableStateOf<String?>(null)
        private set

    /** One native writer at a time, released only after the JNI call returned. */
    private val kvSaveOwnership = KvCacheSaveOwnership()

    /** Wall-clock restore time of the last KV cache hit, or -1 when none. */
    var kvResumeMillis by mutableLongStateOf(-1L)
        private set
    private val kvCacheDir: File get() = File(getApplication<Application>().cacheDir, "kv_cache")

    // ------------------------------------------------- standard-edition cloud API
    private val cloudClient: CloudClient by lazy { com.littlebit.chat.net.CloudFactory.create(getApplication()) }
    val cloudSupported: Boolean get() = cloudClient.supported

    // ------------------------------------- standard-edition Pocket Station
    /**
     * Distributed inference bridge. Standard returns the SDK-backed client;
     * Offline returns a no-op, so no networking type, permission or native
     * library reaches the zero-network edition from this shared file.
     */
    private val pocketClient: com.littlebit.chat.pocket.PocketStationClient =
        com.littlebit.chat.pocket.PocketStationFactory.create(getApplication())
    val pocketSupported: Boolean get() = pocketClient.supported
    var pocket by mutableStateOf(
        com.littlebit.chat.pocket.PocketSnapshot(supported = pocketClient.supported),
    )
        private set

    /** True while the current reply is served by the distributed controller. */
    @Volatile private var pocketTurnActive = false

    /** True once a distributed context replaced an idle local engine's capacity. */
    private var pocketCapacityApplied = false

    /** A distributed model may serve this turn; cloud mode keeps priority. */
    private fun pocketReady(): Boolean =
        pocketSupported && pocket.chatReady && !(cloudMode && cloudSupported)

    fun setPocketEnabled(enabled: Boolean) {
        if (!enabled) {
            pocketTurnActive = false
            if (pocketCapacityApplied && !engine.isLoaded) {
                capacity = 0
                pocketCapacityApplied = false
            }
        }
        pocketClient.setEnabled(enabled)
    }

    fun setPocketRole(role: com.littlebit.chat.pocket.PocketRole) = pocketClient.setRole(role)
    fun setPocketContextSize(tokens: Int) = pocketClient.setContextSize(tokens)
    fun setPocketWorkerBudget(bytes: Long) = pocketClient.setWorkerBudget(bytes)
    fun setPocketWorkerThreads(threads: Int) = pocketClient.setWorkerThreads(threads)
    fun refreshPocketModels() = pocketClient.refreshModels()
    fun selectPocketModel(path: String?) = pocketClient.selectModel(path)
    fun startPocketWorker() = pocketClient.startWorker()
    fun stopPocketWorker() = pocketClient.stopWorker()
    fun allowPocketPairing() = pocketClient.allowPairing()
    fun confirmPocketWorkerPairing(accept: Boolean) = pocketClient.confirmWorkerPairing(accept)
    fun discoverPocketWorkers() = pocketClient.discover()
    fun pairPocketWorker(id: String) = pocketClient.pair(id)
    fun confirmPocketPairing(accept: Boolean) = pocketClient.confirmPairing(accept)
    fun forgetPocketWorker(id: String) = pocketClient.forgetWorker(id)
    fun loadPocketModel() = pocketClient.loadModel()
    fun unloadPocketModel() = pocketClient.unloadModel()
    var cloudMode by mutableStateOf(false)
        private set
    var cloudModels by mutableStateOf<List<String>>(emptyList())
        private set

    /** Outcome of the current model-list request; null until that request fails. */
    var cloudFetchError by mutableStateOf<String?>(null)
        private set
    var cloudBusy by mutableStateOf(false)
        private set
    private var cloudJob: Job? = null

    /** A68: the last handshake was rejected with 401/403 by the provider. */
    var cloudAuthFailed by mutableStateOf(false)
        private set

    /** A67: real `Retry-After` seconds counted down on Main; 0 means no 429. */
    var cloudRetryIn by mutableStateOf(0)
        private set
    private var cloudRetryJob: Job? = null

    /** A134: shape check run before a handshake; null when the endpoint is usable. */
    fun cloudEndpointProblem(raw: String = settings.cloudEndpoint): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "The base endpoint is empty."
        val parsed = runCatching { trimmed.toUri() }.getOrNull() ?: return "The endpoint is not a URI."
        // The transport validator already allows cleartext only for loopback and
        // private LAN hosts, so a LAN Ollama endpoint accepted by Engine Settings
        // must not be rejected here.
        val tls = parsed.scheme.equals("https", true)
        val lanHttp = parsed.scheme.equals("http", true) &&
            CloudEndpointValidator.isPrivateHost(parsed.host.orEmpty())
        if (!tls && !lanHttp) {
            return "Use an https endpoint, or http for a private LAN or loopback host."
        }
        if (parsed.host.isNullOrBlank()) return "The endpoint has no host."
        return null
    }

    /** Filename of a rejected image model, shown by Model Hub instead of a load error. */
    var diffusionModel by mutableStateOf<String?>(null)
        private set

    // ------------------------------------------------------------------ model
    var modelInfo by mutableStateOf<ModelInfo?>(null)
        private set
    var modelName by mutableStateOf<String?>(null)
        private set
    var loadProgress by mutableFloatStateOf(-1f)
        private set
    var loadStatus by mutableStateOf<String?>(null)
        private set
    var localModels by mutableStateOf<List<File>>(emptyList())
        private set

    /** Imported mmproj GGUF projectors, listed apart from the chat models. */
    var localProjectors by mutableStateOf<List<File>>(emptyList())
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var isCopyingModel by mutableStateOf(false)
        private set
    var copyTotalBytes by mutableLongStateOf(-1L)
        private set
    var modelLoadSuccessVersion by mutableIntStateOf(0)
        private set
    var attachment by mutableStateOf<Attachment?>(null)
        private set
    private var attachmentRequest = 0
    /** Image picked for the *next* turn; cleared by send, remove, or a chat switch. */
    var imageAttachment by mutableStateOf<PendingImage?>(null)
        private set
    private var imageRequest = 0
    var ttft by mutableDoubleStateOf(0.0)
    var prefill by mutableDoubleStateOf(0.0)
    var used by mutableIntStateOf(0)
    var capacity by mutableIntStateOf(0)
    var benchmarking by mutableStateOf(false)
    var studioBusy by mutableStateOf(false)
        private set
    var studioResult by mutableStateOf<android.graphics.Bitmap?>(null)
        private set
    var studioError by mutableStateOf<String?>(null)
        private set

    /** Clears the Image Studio error module from the owning screen. */
    fun clearStudioError() {
        studioError = null
    }
    /** Brief status line shown by Image Studio (RAM freed, cancelling, done). */
    var studioNote by mutableStateOf<String?>(null)
        private set

    /**
     * True while a cancelled render's native call has still not returned.
     *
     * IMG-00: after the bounded watchdog releases the UI the blocking native call
     * may still be inside `native image session`. A new render is refused while this is set so
     * two the MNN image engine operations can never overlap; the flag clears when
     * the abandoned call finally exits.
     */
    var studioStuck by mutableStateOf(false)
        private set

    /** Bumped when a render is abandoned, so a late bitmap cannot overwrite a newer one. */
    private var imageRun = 0

    /** IMG-00-E: when Cancel/stall recovery was requested, and when native answered. */
    @Volatile private var imageCancelRequestedAt = 0L
    @Volatile private var imageCancelAckAt = 0L
    @Volatile private var imageOperation = "image"

    /** True after libsd_jni has been loaded by an Image Studio render. */
    var studioNativeLoaded by mutableStateOf(false)
        private set

    /** The active Image Studio render, so a chat load can cancel and join it. */
    private var studioJob: Job? = null

    /** Bounded release for a Cancel the native engine never acknowledges (IMG-00). */
    private var cancelWatchdog: Job? = null

    /**
     * True while a rolling summary is generated.
     *
     * It is part of [busy], so the chat cannot be deleted or replaced under a
     * summary that is about to be persisted. Declared before `init` runs.
     */
    private var summarizing by mutableStateOf(false)

    /**
     * REG-04: true while a Prompt Lab A/B run owns the native engine.
     *
     * Declared above `init` on purpose: [busy] reads it, and `busy` is read by
     * `createChat()` during construction. A delegate declared below `init`
     * would not exist yet at that point.
     */
    var labRunning by mutableStateOf(false)
        private set

    /** True while a fold runs; read by the chat screen's compaction row (CTX-04). */
    val isSummarizing: Boolean get() = summarizing

    /** The running fold, so Cancel can stop it instead of only the native call. */
    private var summaryJob: Job? = null

    /** Sessions whose auto-compaction was deferred because no model was loaded. */
    private val needsCompaction = mutableStateListOf<String>()

    /** True when the open chat still needs a fold that was deferred (CTX-03). */
    val compactionDeferred: Boolean
        get() = currentSession?.id?.let { needsCompaction.contains(it) } == true

    /** Persisted Image Studio state: navigating back never wipes the prompt or kills an active run. */
    val studioState = StudioState()

    /**
     * Cancels an in-flight image generation. The native render is a blocking
     * call, so cancellation is signalled through the MNN image engine's abort
     * flag (`SdNative.cancel()`) instead of coroutine cancellation.
     */
    fun cancelImage() {
        if (!studioBusy) return
        studioNote = "Cancelling…"
        studioState.cancelling = true
        imageCancelRequestedAt = android.os.SystemClock.elapsedRealtime()
        Diagnostics.record(imageOperation, "CANCEL_REQUESTED", "label=${studioState.progress}")
        // The native call is blocking: this flag makes it return, and its exit
        // path frees the cached `native image session` and releases the shared engine lock.
        // `studioBusy` clears in renderImage's finally, so Model Hub is never
        // left looking at a chat that is still "busy".
        runCatching { com.littlebit.chat.studio.SdNative.cancel() }
        // IMG-00: a hung Mali/Vulkan step can ignore the cancel flag, which is
        // how the UI got stuck on "Stopping…" with a 40% badge for good. Release
        // the UI after a bounded grace period; the stalled native call still owns
        // the engine mutex, so a retry queues behind it instead of overlapping.
        cancelWatchdog?.cancel()
        cancelWatchdog = viewModelScope.launch {
            delay(CANCEL_RELEASE_TIMEOUT_MS.milliseconds)
            if (!studioBusy) return@launch
            Diagnostics.record(
                imageOperation,
                "CANCEL_ACK_TIMEOUT",
                "afterMs=$CANCEL_RELEASE_TIMEOUT_MS label=${studioState.progress}",
            )
            studioState.cancelling = false
            studioState.progress = ""
            studioState.progressFraction = 0f
            studioBusy = false
            // The native call never answered: refuse a second render instead of
            // overlapping two `native image session` operations, and drop whatever it returns.
            studioStuck = true
            imageRun++
            studioNote = "The image engine did not answer Cancel. Chat still works; " +
                "wait for the stuck step to exit before generating again."
            viewModelScope.launch(Dispatchers.IO) {
                // `unload` only signals and defers the free, so this never blocks.
                runCatching { com.littlebit.chat.studio.SdNative.unload() }
            }
        }
    }

    /**
     * Busy state that blocks starting a GGUF load.
     *
     * An Image Studio job is deliberately not part of this: a GGUF load cancels
     * and releases the image engine instead of refusing to start.
     */
    private val busyForLlmLoad: Boolean
        get() = summarizing || isGenerating || benchmarking || labRunning ||
            loadProgress >= 0f || ramWarning != null

    /**
     * Cancels a running/stalled Image Studio render and frees the cached native
     * `native image session` before the chat engine needs the RAM.
     *
     * A native render is a blocking call that owns the shared engine lock, so
     * the join is bounded: once it returns, both the lock and its context are
     * released. Staged image weights on disk are never deleted.
     */
    private suspend fun stopStudioForLlmLoad() {
        val job = studioJob
        if (job != null) {
            if (studioBusy) {
                imageCancelRequestedAt = android.os.SystemClock.elapsedRealtime()
                Diagnostics.record(imageOperation, "CHAT_HANDOFF_CANCEL", "stuck=$studioStuck")
                runCatching { com.littlebit.chat.studio.SdNative.cancel() }
            }
            job.cancel()
            val released = withTimeoutOrNull(STUDIO_RELEASE_TIMEOUT_MS.milliseconds) { job.join() } != null
            if (!released) {
                // The native call still owns the context. Never free it and never
                // start a second heavy allocation beside it.
                uiNow {
                    studioStuck = true
                    studioBusy = false
                    studioState.cancelling = false
                    studioState.progress = ""
                    imageRun++
                }
                Diagnostics.record(imageOperation, "CHAT_HANDOFF_TIMEOUT", "ms=$STUDIO_RELEASE_TIMEOUT_MS")
            }
            if (studioJob === job) studioJob = null
        }
        freeImageEngine()
    }

    /**
     * Frees the cached the MNN image engine context immediately when no render
     * owns it, and signals cancel when one does. No staged file is touched.
     */
    private fun freeImageEngine() {
        if (!studioNativeLoaded) return
        StudioHandoff.releaseImageEngine(
            stagedFiles = studioState.stagedFiles(),
            cancelRender = { if (studioBusy) runCatching { com.littlebit.chat.studio.SdNative.cancel() } },
            unloadImageEngine = { runCatching { com.littlebit.chat.studio.SdNative.unload() } },
        )
        // Never report the engine released while a native render still owns it.
        val stillRendering = runCatching { com.littlebit.chat.studio.SdNative.rendering() }
            .getOrDefault(studioBusy)
        if (!stillRendering) ui { studioNativeLoaded = false }
    }

    fun renderImage(notice: String? = null, render: () -> android.graphics.Bitmap) {
        if (busy) {
            studioError = "Finish the current chat or image task before starting another render."
            return
        }
        if (studioStuck) {
            studioError = "The previous render is still stopping inside the native engine. " +
                "Wait for it to exit, then generate again — chat is unaffected."
            return
        }
        val operation = Diagnostics.startOperation("image")
        imageOperation = operation
        // T45: capture the bytes this render will map and the chat model it is
        // about to release, before either field is cleared.
        val stagedBytes = studioState.stagedFiles().sumOf { it.length() }
        val freedChatBytes = if (engine.isLoaded) modelInfo?.sizeBytes ?: 0L else 0L
        Diagnostics.record(operation, "IMAGE_GENERATE_TAP", "")
        Diagnostics.record(
            operation,
            "INPUT_VALIDATION",
            "photo=${studioState.hasPhoto} mask=${studioState.hasMask} steps=${studioState.steps} " +
                "size=${studioState.shape.first}x${studioState.shape.second}",
        )
        Diagnostics.record(operation, "MEMORY_HEADROOM", "appUsedMb=${residentBytes() / (1024L * 1024L)}")
        studioBusy = true
        studioError = null
        studioState.backend = ""
        studioState.profile = ""
        imageCancelRequestedAt = 0L
        imageCancelAckAt = 0L
        // the MNN image engine and llama.cpp cannot share the device's RAM on a
        // phone, so the chat model is unloaded first. `settings.lastModelPath`
        // is deliberately left intact for a one-tap reload when Chat reopens.
        val ramNote = if (engine.isLoaded) "Freed chat model RAM — generating…" else null
        val notes = listOfNotNull(ramNote, notice).joinToString(" ")
        studioNote = if (notes.isBlank()) null else notes
        try {
            Diagnostics.record(operation, "NATIVE_LIBRARY_INIT", "")
            com.littlebit.chat.studio.SdNative.prepare()
            Diagnostics.record(
                operation,
                "BACKEND_DISCOVERY",
                runCatching { com.littlebit.chat.studio.SdNative.backendPlan() }
                    .getOrDefault("unknown"),
            )
            studioNativeLoaded = true
        } catch (t: Throwable) {
            Diagnostics.record(operation, "NATIVE_LIBRARY_FAILED", EngineInitState.readable(t))
            studioBusy = false
            studioNote = null
            studioError = com.littlebit.chat.studio.SdNative.loadFailure() ?: EngineInitState.readable(t)
            return
        }
        val run = ++imageRun
        val job = viewModelScope.launch(imageThread) {
            val tracker = ImageProgress.Tracker()
            tracker.reset()
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val watchdog = ImageStallWatchdog()
            watchdog.reset(startedAt)
            val progressPoll = launch(Dispatchers.Main) {
                studioState.progress = "Preparing…"
                studioState.progressFraction = 0.02f
                studioState.elapsedSeconds = 0
                studioState.stalledSeconds = 0
                var cancelSentAt = 0L
                var backendReported = false
                var loadStartedReported = false
                var loadFinishedReported = false
                var fallbackReported = false
                var lastPhase = -1
                var lastStep = -1
                while (studioBusy) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val snapshot = ImageProgress.of(com.littlebit.chat.studio.SdNative.progress())
                    val (label, fraction) = tracker.update(snapshot)
                    val elapsed = ((now - startedAt) / 1000L).toInt()
                    studioState.elapsedSeconds = elapsed
                    studioState.attempt = snapshot.attempt
                    val verdict = watchdog.observe(
                        now,
                        ImageStallWatchdog.Observation(
                            snapshot.phase, snapshot.step, snapshot.total, snapshot.attempt,
                        ),
                    )
                    studioState.stalledSeconds = (verdict.silentForMs / 1000L).toInt()
                    studioState.progress = when {
                        cancelSentAt != 0L -> "Stalled — cancelling… (${studioState.stalledSeconds}s without progress)"
                        studioState.stalledSeconds >= 10 ->
                            "$label · ${elapsed}s · no progress ${studioState.stalledSeconds}s"
                        else -> "$label · ${elapsed}s"
                    }
                    studioState.progressFraction = fraction
                    if (!loadStartedReported && snapshot.phase == ImageProgress.PHASE_LOADING) {
                        loadStartedReported = true
                        Diagnostics.record(operation, "MODEL_LOAD_STARTED", "attempt=${snapshot.attempt}")
                    }
                    if (snapshot.attempt > 0 && !fallbackReported) {
                        fallbackReported = true
                        Diagnostics.record(operation, "FALLBACK_STARTED", "attempt=${snapshot.attempt}")
                    }
                    if (snapshot.samplingStarted && !backendReported) {
                        backendReported = true
                        val selected = com.littlebit.chat.studio.SdNative.backend()
                        studioState.backend = selected
                        Diagnostics.record(operation, "SELECTED_BACKEND", selected)
                        // REG-07-03: prove whether the RAM check kept the
                        // checkpoint resident or fell back to disk streaming.
                        val profile = com.littlebit.chat.studio.SdNative.profile()
                        studioState.profile = profile
                        Diagnostics.record(operation, "MEMORY_PROFILE", profile)
                    }
                    if (snapshot.phase == ImageProgress.PHASE_SAMPLING && !loadFinishedReported) {
                        loadFinishedReported = true
                        Diagnostics.record(operation, "SAMPLING_STARTED", "attempt=${snapshot.attempt}")
                        Diagnostics.record(operation, "MODEL_LOAD_COMPLETED", "attempt=${snapshot.attempt}")
                    }
                    // REG-05: native step 0 means "no step has finished yet".
                    // It is not a completed sampler step; record the authoritative
                    // denominator so running and completed are distinguishable.
                    if (snapshot.step > 0 && snapshot.step != lastStep &&
                        snapshot.phase == ImageProgress.PHASE_SAMPLING
                    ) {
                        lastStep = snapshot.step
                        Diagnostics.record(
                            operation,
                            "STEP_COMPLETED",
                            "step=${snapshot.step}/${snapshot.total} requested=${snapshot.requested}",
                        )
                    }
                    if (snapshot.phase != lastPhase) {
                        if (lastPhase != -1) {
                            Diagnostics.record(
                                operation,
                                "PHASE_CHANGED",
                                "phase=${ImageProgress.phaseName(snapshot.phase)}",
                            )
                        }
                        if (snapshot.phase == ImageProgress.PHASE_VAE) {
                            Diagnostics.record(operation, "VAE_DECODE_STARTED", "")
                        }
                        lastPhase = snapshot.phase
                    }
                    if (verdict.stalled && cancelSentAt == 0L) {
                        cancelSentAt = now
                        imageCancelRequestedAt = now
                        studioState.cancelling = true
                        Diagnostics.record(operation, "STALL_DETECTED", verdict.message)
                        runCatching { com.littlebit.chat.studio.SdNative.cancel() }
                    }
                    if (cancelSentAt != 0L && now - cancelSentAt >= CANCEL_RELEASE_TIMEOUT_MS) {
                        // The native call never acknowledged the cancel. Release
                        // the UI, but retain native ownership: a second render
                        // must never overlap the context that is still running.
                        Diagnostics.record(operation, "CANCEL_ACK_TIMEOUT", verdict.message)
                        studioStuck = true
                        studioBusy = false
                        studioState.cancelling = false
                        studioState.progress = ""
                        studioState.progressFraction = 0f
                        imageRun++
                        studioNote = "The image engine stopped responding. Chat still works; " +
                            "reopen Image Studio after the stuck step exits."
                        return@launch
                    }
                    delay(250.milliseconds)
                }
            }
            val clearRamNote = notice == null && ramNote != null
            var imageLease: EngineCoordinator.Lease? = null
            try {
                cancelPrewarmAndWait()
                quietSpeechForEngineWork()
                // T45: decide before the chat model is released, so a denial
                // keeps the working model instead of leaving the user with
                // neither chat nor an image. The bytes that will be freed are
                // credited to the image role.
                val (imgTotalRam, imgAvailRam, imgLowMemory) = ramInfo()
                val memory = RamBudgetEstimator.admit(
                    role = RamBudgetEstimator.Role.IMAGE,
                    extraBytes = stagedBytes,
                    totalRamBytes = imgTotalRam,
                    availRamBytes = imgAvailRam,
                    lowMemory = imgLowMemory,
                    residentBytes = residentBytes(),
                    currentlyLoadedBytes = freedChatBytes,
                )
                if (!memory.allowed) {
                    Diagnostics.record(operation, "MEMORY_DENIED", memory.reason.orEmpty())
                    ui { studioError = "Image generation needs more memory: ${memory.reason}" }
                    return@launch
                }
                withContext(inference) {
                    engineMutex.withLock {
                        val owner = claimEngine(EngineOwner.MODEL_LOAD)
                        if (owner == null) {
                            ui { studioError = ENGINE_BUSY }
                            return@withContext
                        }
                        try {
                            if (engine.isLoaded) {
                                Diagnostics.record(operation, "CHAT_ENGINE_RELEASE", "freeing chat model")
                            }
                            releaseModel()
                            ui {
                                modelInfo = null; modelName = null; activeModelPath = null; draftName = null
                                capacity = 0
                            }
                            cacheSession = null; cachePromptHash = null
                        } finally {
                            releaseEngine(owner)
                        }
                    }
                }
                // Admission: the coordinator lets one heavyweight engine own
                // the device. Chat released its lease above, so a denial here
                // means another render still owns native memory.
                val admission = EngineCoordinator.shared.acquire(
                    EngineCoordinator.Engine.IMAGE,
                    "image:$run",
                )
                val lease = when (admission) {
                    is EngineCoordinator.Result.Granted -> admission.lease
                    is EngineCoordinator.Result.Denied -> {
                        Diagnostics.record(
                            operation,
                            "COORDINATOR_DENIED",
                            "engine=IMAGE holder=${admission.holder} token=${admission.token} " +
                                "reason=${admission.reason}",
                        )
                        ui {
                            studioError = "Another engine is still using the device memory. " +
                                "Wait for it to finish, then generate again."
                        }
                        return@launch
                    }
                }
                imageLease = lease
                Diagnostics.record(
                    operation,
                    "BACKEND_REQUEST",
                    runCatching { com.littlebit.chat.studio.SdNative.backendPlan() }
                        .getOrDefault("unknown"),
                )
                // The native render runs on [imageThread] outside `engineMutex`: a
                // wedged SD step can no longer block Send, a model load or an
                // unload, and an abandoned run cannot overwrite a newer result.
                //
                // The breadcrumb is fsynced before the JNI call and removed only
                // when it returns, so a SIGSEGV inside `nativeRender` leaves the
                // phase text for the next launch to recover.
                val markerDir = getApplication<Application>().filesDir
                InFlightMarker.arm(
                    markerDir,
                    InFlightMarker.IMAGE_RENDER,
                    "run=$run size=${studioState.shape.first}x${studioState.shape.second} " +
                        "steps=${studioState.steps} backend=${studioState.backend.ifBlank { "auto" }}",
                )
                // An open use pins the lease: a release attempt while the JNI
                // call is still running is refused by the coordinator. A refused
                // use means this render no longer owns the device memory, so it
                // must not touch the native handle at all.
                if (!EngineCoordinator.shared.beginUse(lease)) {
                    InFlightMarker.clear(markerDir, InFlightMarker.IMAGE_RENDER)
                    Diagnostics.record(operation, "COORDINATOR_DENIED", "engine=IMAGE stage=beginUse run=$run")
                    if (imageRun == run) ui {
                        studioError = "Another engine is still using the device memory. " +
                            "Wait for it to finish, then generate again."
                    }
                    return@launch
                }
                val bitmap = try {
                    render()
                } finally {
                    InFlightMarker.clear(markerDir, InFlightMarker.IMAGE_RENDER)
                    EngineCoordinator.shared.endUse(lease)
                }
                Diagnostics.record(operation, "NATIVE_RESULT", "ok=true run=$run")
                if (imageRun == run) ui { studioResult = bitmap }
                Diagnostics.record(operation, "COMPLETED", "run=$run")
            } catch (e: CancellationException) {
                // A chat load cancelled this run so it could unload the engine.
                if (imageRun == run) ui { studioError = null }
                Diagnostics.record(operation, "CANCELLED", "run=$run")
                throw e
            } catch (e: Throwable) {
                // Native cancel surfaces as IllegalStateException("Cancelled").
                // Throwable also covers a JNI/OutOfMemoryError: the Studio must
                // report it instead of crashing the whole app from a coroutine.
                if (e.message == "Cancelled") {
                    Diagnostics.record(operation, "CANCELLED", "run=$run")
                    if (imageRun == run) ui {
                        studioError = null
                        studioNote = "Cancelled — RAM freed."
                    }
                } else {
                    val nativeError = runCatching {
                        com.littlebit.chat.studio.SdNative.lastError()
                    }.getOrNull()?.trim().orEmpty()
                    val reason = nativeError.ifBlank {
                        e.message?.takeIf { it.isNotBlank() } ?: "Image generation failed."
                    }
                    // REG-06: the user-facing reason may name a model path;
                    // the trace only records the failure type and app frame.
                    Diagnostics.record(operation, "FAILED", "run=$run ${Diagnostics.describeFailure(e)}")
                    if (imageRun == run) ui { studioError = reason }
                }
            } finally {
                imageLease?.let { lease ->
                    // A refused release means native work is still open: track the
                    // lease so a later retry hands it back instead of leaking it.
                    if (!EngineCoordinator.shared.release(lease)) {
                        val ticket = ++ownerSequence
                        deferredLeases[ticket] = lease
                        Diagnostics.record("engine", "RELEASE_DEFERRED", "ticket=$ticket engine=${lease.engine} owner=image")
                    }
                }
                // The image lease may have just freed the device: a hand-back
                // deferred by any engine can now complete, not only on a claim.
                retryDeferredReleases()
                cancelWatchdog?.cancel()
                cancelWatchdog = null
                if (imageCancelRequestedAt > 0L) {
                    imageCancelAckAt = android.os.SystemClock.elapsedRealtime()
                    Diagnostics.record(
                        operation,
                        "CANCEL_ACKNOWLEDGED",
                        "afterMs=${imageCancelAckAt - imageCancelRequestedAt}",
                    )
                }
                withContext(NonCancellable) {
                    progressPoll.cancelAndJoin()
                    // Cancellation can cancel this coroutine's context, so the
                    // reset must run NonCancellable or the Studio stays "Stopping…".
                    uiNow {
                        if (imageRun == run) {
                            studioBusy = false
                            studioState.cancelling = false
                            studioState.progress = ""
                            studioState.progressFraction = 0f
                            studioState.elapsedSeconds = 0
                            studioState.stalledSeconds = 0
                            studioState.backend = ""
                            studioState.profile = ""
                            if (clearRamNote && studioNote?.startsWith("Freed chat model RAM") == true) {
                                studioNote = null
                            }
                        } else if (studioStuck) {
                            // The abandoned native call has finally returned, so a
                            // new render may start again.
                            studioStuck = false
                            studioBusy = false
                            studioState.cancelling = false
                            studioState.progress = ""
                            studioNote = "Image engine recovered — ready to generate again."
                        }
                    }
                }
            }
        }
        studioJob = job
        job.invokeOnCompletion { if (studioJob === job) studioJob = null }
    }
    // A pending RAM dialog also blocks re-entry, so a second tap cannot replace
    // the stored pending load while the modal is open.
    //
    // Declared here, above `init`, on purpose: Kotlin initializes properties in
    // source order, so a getter read from `init` (createChat() -> `if (busy)`)
    // would dereference this delegate before it existed and crash on launch.
    data class RamWarning(val budget: RamBudgetEstimator.Budget, val name: String)

    var ramWarning by mutableStateOf<RamWarning?>(null)
        private set
    val busy get() = studioBusy || summarizing || isGenerating || benchmarking || labRunning ||
        kvSaving || loadProgress >= 0f || ramWarning != null
    private var cacheSession: String? = null
    private var cacheSystem: String? = null
    private var cacheContextSignature: String? = null
    private var cachePromptHash: String? = null
    var regeneratingMessageId by mutableStateOf<String?>(null)
        private set
    var isStopping by mutableStateOf(false)
        private set
    var thinkingStartMs by mutableLongStateOf(0L)
        private set
    var lastThinkingSeconds by mutableStateOf<Double?>(null)
        private set
    var lastThinkingOwner by mutableStateOf<Pair<String, Int>?>(null)
        private set
    val sortedSessions get() = sessions.sortedWith(compareByDescending<ChatSession> { it.pinned }.thenByDescending { it.updatedAt })
    val isCurrentSessionPersisted: Boolean get() = currentSession?.let { store.isPersisted(it.id) } ?: false

    fun rename(id: String, name: String) {
        if (name.isBlank()) return
        val target = sessions.find { it.id == id } ?: currentSession?.takeIf { it.id == id } ?: return
        target.title = name.trim().take(100)
        store.ensurePersisted(target, messageCountHint = target.messages.size)
        store.save()
    }
    fun pin(id: String) {
        val target = sessions.find { it.id == id } ?: currentSession?.takeIf { it.id == id } ?: return
        target.pinned = !target.pinned
        store.ensurePersisted(target, messageCountHint = target.messages.size)
        store.save()
    }
    fun clearAttachment() { attachmentRequest++; attachment = null; cancelPrewarm() }
    fun attach(uri: Uri) {
        clearAttachment()
        val request = attachmentRequest
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { readAttachment(getApplication(), uri) }
            }
            if (request == attachmentRequest) result.onSuccess { attachment = it }.onFailure { chatError = it.message }
        }
    }

    fun clearImage() {
        clearStagedImage()
        cancelPrewarm()
    }

    /**
     * VIS-08: a staged image belongs to the conversation it was picked for, so
     * leaving that conversation drops it (and its temp file) before the next
     * send can attach it to another chat's history.
     */
    private fun clearStagedImage() {
        imageRequest++
        imageAttachment?.let { AttachmentStore.delete(getApplication<Application>(), it.name) }
        imageAttachment = null
    }

    /**
     * Imports a picked gallery image for the next turn.
     *
     * The projector is required at pick time so the composer never accepts an
     * image the loaded model cannot actually see; the send path re-checks the
     * capability because the model may change while the composer is populated.
     */
    fun attachImage(uri: Uri) {
        if (!engine.isLoaded) {
            chatError = "Load a GGUF vision model and its mmproj projector before attaching an image."
            return
        }
        if (!engine.supportsVision()) {
            chatError = "This model has no vision projector. Import a matching mmproj GGUF in Model Hub, then reload."
            return
        }
        clearImage()
        val request = imageRequest
        chatError = null
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val name = AttachmentStore.importFromUri(getApplication<Application>(), uri)
                    val file = AttachmentStore.file(getApplication<Application>(), name)
                        ?: throw IllegalStateException("The image could not be stored.")
                    PendingImage(name, com.littlebit.chat.engine.vision.VisionImagePreprocessor.decode(file, 320))
                }
            }
            if (request != imageRequest) {
                result.getOrNull()?.let { stale -> AttachmentStore.delete(getApplication<Application>(), stale.name) }
                return@launch
            }
            result
                .onSuccess { pending ->
                    imageAttachment = pending
                    // A101: a photo cannot be read without a projector. The limit is
                    // stated at attach time from the engine's own capability flag, so
                    // the turn is not silently attempted and then failed.
                    when {
                        !engine.isLoaded -> chatError =
                            "No model is loaded yet. The photo stays attached; send it once a model with a projector is running."
                        !engine.supportsVision() -> chatError =
                            "This model has no vision projector. Load a matching mmproj in Model Hub to read images."
                    }
                    cancelPrewarm()
                    invalidateDraft()
                }
                .onFailure { chatError = it.message ?: "The image could not be attached." }
        }
    }
    fun invalidateDraft() {
        cancelPrewarm()
        cacheSession = null
        cacheContextSignature = null
        cachePromptHash = null
    }
    var activeModelPath by mutableStateOf<String?>(null)
        private set
    var chatError by mutableStateOf<String?>(null)
        private set

    /**
     * A133: set only when the inference dispatcher itself threw. The composer is
     * locked until the user recovers or dismisses, so a dead engine is never
     * presented as ready to send.
     */
    var engineFailure by mutableStateOf<String?>(null)
        private set

    /** Clears the A133 lock; the message remains in the diagnostics trace. */
    fun dismissEngineFailure() {
        engineFailure = null
        chatError = null
    }

    /** STAB-00-C: the stage that produced [chatError], shown above the composer. */
    var chatErrorStage by mutableStateOf<String?>(null)
        private set

    /**
     * STAB-00-D: safe retry for the last failed send. Non-null only when the
     * accepted user message is already committed, so a retry cannot duplicate it.
     */
    var chatErrorRetry by mutableStateOf<(() -> Unit)?>(null)
        private set

    /** The one accepted Send currently being prepared. */
    private val sendCoordinator = SendCoordinator()

    /** The accepted user message whose reply has not produced its first token. */
    var pendingSendMessageId by mutableStateOf<String?>(null)
        private set

    // STAB-00-E: the native engine has one named owner at a time. Cancellation
    /// only signals the operation it actually owns, so stopping a pre-warm can
    // never stop the generation that replaced it.
    @Volatile private var activeOwner = EngineOwner.NONE
    @Volatile private var activeOwnerTicket = 0L
    private var ownerSequence = 0L

    /**
     * Coordinator leases held by chat tickets, keyed by ticket.
     *
     * llama.cpp is already serialized by [engineMutex]; the lease is how the
     * image engine learns that a chat owner is active, and how a denied claim is
     * recorded instead of silently overlapping native memory.
     */
    private val engineLeases = java.util.concurrent.ConcurrentHashMap<Long, EngineCoordinator.Lease>()

    /**
     * Claims whose release a still-open native use refused. They stay recorded so
     * the next claim retries the hand-back: without that retry one late native
     * call leaves the LLM lease held for the rest of the process, and every later
     * turn is refused for a lease nobody is using.
     */
    private val deferredLeases = java.util.concurrent.ConcurrentHashMap<Long, EngineCoordinator.Lease>()

    /**
     * Non-fatal notice about prompt trimming or deferred compaction (CTX-01/
     * CTX-03). Rendered as a dismissible pill, never as an error banner.
     */
    var contextNotice by mutableStateOf<String?>(null)
        private set

    fun dismissContextNotice() { contextNotice = null }

    var promptDecoded by mutableStateOf(false)
        private set
    var promptProgress by mutableStateOf("")
        private set
    var isPrefilling by mutableStateOf(false)
        private set
    val lastModelName: String?
        get() = settings.lastModelPath?.let { if (it.startsWith("content://")) settings.lastDocumentName else File(it).takeIf(File::exists)?.name }

    var sharedText by mutableStateOf<String?>(null)
        private set
    fun dismissShared() { sharedText = null }
    fun receiveText(intent: android.content.Intent?) {
        if (intent == null) return
        // `type` is often null for a text selection and no filter on it at all:
        // rejecting a non-`text/plain` type dropped real selections.
        val extracted = SharedIntents.extract(
            action = intent.action,
            type = intent.type,
            extraText = intent.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT)?.toString(),
            processText = intent.getCharSequenceExtra(android.content.Intent.EXTRA_PROCESS_TEXT)?.toString(),
        )
        if (extracted !is SharedIntents.Result.Text) return
        val text = extracted.text.take(SharedIntents.MAX_CHARS).takeIf { it.isNotBlank() } ?: return
        // Staged only. The composer keeps whatever the user was typing until
        // the confirmation dialog is answered; the intent itself is consumed by
        // the activity, so a repeated delivery cannot overwrite newly typed text.
        sharedText = text
    }

    /**
     * Applies a confirmed share / select-text payload.
     *
     * The active draft is merged, never replaced, so confirming a share can not
     * silently drop text the user already typed.
     */
    fun acceptSharedText(text: String) {
        val merged = SharedIntents.mergeDraft(input, text)
        sharedText = null
        if (merged != input) onInputChange(merged)
    }
    private var backgroundJob: Job? = null
    fun foregrounded() { backgroundJob?.cancel() }
    fun backgrounded() {
        // FEAT-02: never leave read-aloud running in the background.
        ttsController?.stop()
        if (canCancelLoad) cancelModelLoad()
        if (!isGenerating && !benchmarking) cancelPrewarm()
        backgroundJob?.cancel()
        // Both option sets are honoured through one mapping: Never and Off keep
        // the model resident, After 1 min and After 5 min wait, Immediately does not.
        val delayMillis = BackgroundUnloadPolicy.delayMillisFor(settings.unloadPolicy) ?: return
        backgroundJob = viewModelScope.launch {
            if (delayMillis > 0L) delay(delayMillis.milliseconds)
            while (busy) delay(500.milliseconds)
            if (isLoaded) unloadModel(reason = "Model unloaded while in background to save RAM")
        }
    }

    fun reloadLastModel() {
        startReloadLastModel()
    }

    private fun startReloadLastModel(): Boolean {
        val path = settings.lastModelPath ?: return false
        if (path.startsWith("content://")) { loadModelFromUri(path.toUri()); return true }
        val file = File(path)
        return if (file.isFile) {
            loadLocalModel(file)
            true
        } else {
            chatError = "Previously loaded model is missing: $path"
            false
        }
    }

    fun dismissChatError() {
        chatError = null
        chatErrorStage = null
        chatErrorRetry = null
    }

    /** Banner for a refusal or a failed stage; never leaves a silent no-op. */
    private fun failSend(stage: String, message: String, retry: (() -> Unit)? = null) {
        chatErrorStage = stage
        chatError = message
        chatErrorRetry = retry
        // Stage only: an exception message can echo user text, and the trace
        // must never contain prompts or replies.
        Diagnostics.record("chat", "SEND_FAILED", stage)
    }

    /** Recent offline trace for the Diagnostics sheet and Settings page. */
    fun diagnosticsReport(): String = Diagnostics.exportText()

    fun clearDiagnostics() = Diagnostics.clear()

    /**
     * Snapshot-backed mirror of [LlamaEngine.loadedFlow].
     *
     * Compose only recomposes on snapshot state, and the engine's `@Volatile`
     * handle is invisible to it — which is why the empty state kept saying
     * "Load a GGUF model…" after Qwen3 finished loading. Mirroring the flow into
     * `mutableStateOf` makes the empty state, backend chip and composer react the
     * instant a model is loaded, switched or unloaded. Logic paths keep reading
     * [LlamaEngine.isLoaded] so a one-frame lag can never gate a native call.
     */
    var isLoaded by mutableStateOf(false)
        private set

    /**
     * The one place streaming text reaches Compose. Background token callbacks
     * write this flow; a Main collector mirrors it into [rawStream], so no
     * screen observes a cross-thread snapshot write.
     */
    private data class StreamSnapshot(
        val raw: String = "",
        val reasoning: String = "",
        val answer: String = "",
        val hasSplit: Boolean = false,
    )

    private val streamFlow = MutableStateFlow(StreamSnapshot())
    private val coalescer = TokenCoalescer()

    private fun publishStream(
        text: String,
        reasoning: String = "",
        answer: String = "",
        hasSplit: Boolean = false,
    ) {
        streamFlow.value = StreamSnapshot(text, reasoning, answer, hasSplit)
    }

    // Compose snapshot state is Main-confined. Native callbacks and IO workers
    // hand every mutation to this queue instead of writing snapshot state from
    // their own thread. Posts preserve FIFO order, so a callback's final metadata
    // lands before the completion block dispatched with `uiNow`.
    private val mainHandler = Handler(Looper.getMainLooper())
    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
    private suspend fun uiNow(block: () -> Unit) =
        withContext(Dispatchers.Main.immediate) { block() }

    /** Set when the previous process died inside a Vulkan native call. */
    private var forceCpuAfterVulkanCrash = false

    /** Non-fatal recovery banner; dismissed independently of chat errors. */
    var vulkanCrashNotice by mutableStateOf<String?>(null)
        private set

    fun dismissVulkanCrashNotice() {
        vulkanCrashNotice = null
    }

    init {
        Diagnostics.configure(
            filesDir = getApplication<Application>().filesDir,
            device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}",
            version = "v${com.littlebit.chat.BuildConfig.VERSION_NAME} (${com.littlebit.chat.BuildConfig.VERSION_CODE})" +
                " @${com.littlebit.chat.BuildConfig.SOURCE_COMMIT}",
        )
        // Android 11+ records why the previous process died even when a native
        // SIGSEGV skipped every Kotlin handler. Keeping the line on disk means
        // the crash survives the next 256 trace events and lands in exports.
        PreviousExit.recoverAll(getApplication())?.let { (line, record) ->
            Diagnostics.record("process-exit", "PREVIOUS_EXIT", line)
            // Crashes are the one previous exit the user has to be told about:
            // the process that died could not show anything.
            if (PreviousExit.isFatal(record)) {
                chatError = "The previous session ended unexpectedly (${PreviousExit.reasonLabel(record.reasonCode)}). " +
                    "Diagnostics were saved; export them from Settings if it happens again."
            }
        }
        // The Pocket Station client publishes from its own dispatcher; this
        // collector is the only writer of the Compose-observed snapshot.
        if (pocketSupported) {
            viewModelScope.launch {
                pocketClient.state.collect { snapshot ->
                    pocket = snapshot
                    if (snapshot.chatReady) {
                        // No local model: the distributed context is the window
                        // the prompt planner must budget against.
                        if (!engine.isLoaded) {
                            capacity = snapshot.contextSize
                            pocketCapacityApplied = true
                        }
                    } else if (pocketCapacityApplied && !engine.isLoaded && !pocketTurnActive) {
                        // A worker dropping mid-turn must not zero the window the
                        // running distributed session is budgeted against, and
                        // must not clear the turn marker the Stop path reads. The
                        // turn's own finally block releases both.
                        capacity = 0
                        pocketCapacityApplied = false
                    }
                }
            }
        }
        VulkanCrashGuard.consume(getApplication<Application>().filesDir)?.let {
            forceCpuAfterVulkanCrash = true
            vulkanCrashNotice =
                "Vulkan stopped responding during the last reply. CPU · KleidiAI is active for this session."
        }
        // The MNN image render arms its own marker: a native crash inside
        // `nativeRender` never returns, so the marker is the only evidence of
        // which phase killed the previous process.
        InFlightMarker.consume(getApplication<Application>().filesDir, InFlightMarker.IMAGE_RENDER)?.let { detail ->
            Diagnostics.record("process-exit", "IMAGE_RENDER_IN_FLIGHT", detail)
            chatError = "The image engine stopped unexpectedly during the last render. Chat is unaffected — generate again to retry."
        }
        isLoaded = engine.isLoaded
        // A pick staged by a previous process cannot be completed by this one.
        runCatching { AttachmentStore.clearPending(getApplication<Application>()) }
        // A missing or unloadable libllama_jni.so is a device/build failure, not
        // a crash: name it once here, and refuse further model loads below.
        engine.initError?.let { chatError = it }
        viewModelScope.launch {
            engine.loadedFlow.collect { loaded ->
                isLoaded = loaded
                // A133: a successful replacement load proves the dispatcher is
                // healthy again. Drop only the failure text this lock owns, so a
                // newer unrelated chat error survives.
                if (loaded) {
                    val stale = engineFailure
                    if (stale != null) {
                        engineFailure = null
                        if (chatError == stale) chatError = null
                    }
                }
            }
        }
        // `Dispatchers.Main` (not immediate) runs after construction, so the
        // collector cannot touch `rawStream` before its property initializer.
        viewModelScope.launch(Dispatchers.Main) {
            streamFlow.collect { snap ->
                rawStream = snap.raw
                streamReasoning = snap.reasoning
                streamAnswer = snap.answer
                streamHasSplit = snap.hasSplit
            }
        }
        // Dictation state mirrors the recogniser so the mic can never look armed
        // after it stopped, and a failure is always shown (FEAT-01).
        viewModelScope.launch(Dispatchers.Main) {
            asr.listening.collect { dictating = it }
        }
        viewModelScope.launch(Dispatchers.Main) {
            asr.message.collect { dictationNotice = it }
        }
        viewModelScope.launch(Dispatchers.Main) {
            downloader.progress.collect { progress ->
                modelDownload = progress
                // A finished file is a private copy: refresh the hub list once.
                if (progress?.state == com.littlebit.chat.data.ResumableModelDownloader.State.COMPLETE) {
                    refreshLocalModels()
                }
            }
        }
    }
    val isUsingVulkan: Boolean get() = (modelInfo?.gpuLayers ?: 0) > 0

    /** Zero after a crash, otherwise the user's requested offload. */
    private fun requestedGpuLayers(): Int = when {
        forceCpuAfterVulkanCrash -> 0
        settings.vulkanOffload -> settings.vulkanGpuLayers
        else -> 0
    }
    val activeBackendLabel: String
        get() = when {
            pocketTurnActive -> "Pocket Station · ${pocket.paired.size} worker(s)"
            isUsingVulkan -> "GPU · Vulkan"
            else -> "CPU · KleidiAI"
        }

    // ------------------------------------------------------------------- chat
    val sessions: List<ChatSession> get() = store.sessions
    var currentSession by mutableStateOf<ChatSession?>(null)
        private set
    val currentMessages = mutableStateListOf<ChatMessage>()

    // -------------------------------------------------------------- generation
    var searchOnce by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
        private set
    var input by mutableStateOf("")
    var isGenerating by mutableStateOf(false)
        private set
    var streamActive by mutableStateOf(false)
        private set
    var rawStream by mutableStateOf("")
        private set
    var streamReasoning by mutableStateOf("")
        private set
    var streamAnswer by mutableStateOf("")
        private set
    var streamHasSplit by mutableStateOf(false)
        private set
    var lastTps by mutableDoubleStateOf(0.0)
        private set
    var lastTokens by mutableIntStateOf(0)
        private set

    // ------------------------------------------------------------ fast / think
    /** Fast mode appends /no_think and hides the thought-process accordion. */
    var fastMode by mutableStateOf(settings.fastMode)
        private set

    fun updateFastMode(enabled: Boolean) {
        if (fastMode == enabled) return
        fastMode = enabled
        settings.fastMode = enabled
        cancelPrewarm()
    }

    // ---------------------------------------------------- speculative pre-warm
    var instantReply by mutableStateOf(settings.instantReply)
        private set

    fun updateInstantReply(enabled: Boolean) {
        if (instantReply == enabled) return
        instantReply = enabled
        settings.instantReply = enabled
        if (!enabled) cancelPrewarm()
    }

    var preWarming by mutableStateOf(false)
        private set

    /**
     * A100: true while the running attempt is a vision turn. The prefill counter is
     * real for both paths; this only names the phase, it never invents progress.
     */
    var visionTurn by mutableStateOf(false)
        private set
    private var speculative: SpeculativeDraft? = null
    private var prewarmJob: Job? = null

    private val engineMutex = Mutex()

    // ------------------------------------------------------------ RAM guard

    /** Live total/available RAM and the low-memory flag from ActivityManager. */
    private fun ramInfo(): Triple<Long, Long, Boolean> {
        val am = getApplication<Application>().getSystemService(android.content.Context.ACTIVITY_SERVICE)
            as? android.app.ActivityManager ?: return Triple(0L, 0L, false)
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return Triple(info.totalMem, info.availMem, info.lowMemory)
    }

    /** Process resident memory (PSS) for the reply telemetry row. */
    private fun residentBytes(): Long = runCatching {
        val info = android.os.Debug.MemoryInfo()
        android.os.Debug.getMemoryInfo(info)
        info.totalPss.toLong() * 1024L
    }.getOrDefault(0L)

    private var pendingLoad: (() -> Unit)? = null

    fun ramBudget(modelBytes: Long, nCtx: Int = settings.contextSize): RamBudgetEstimator.Budget {
        val (total, avail, low) = ramInfo()
        // A replacement load unloads the current model first, so its resident
        // bytes count as free space for the estimate.
        val loaded = if (engine.isLoaded) modelInfo?.sizeBytes ?: 0L else 0L
        val useVulkan = settings.vulkanOffload && !forceCpuAfterVulkanCrash
        return RamBudgetEstimator.estimate(
            modelBytes, nCtx, useVulkan, total, avail, low,
            currentlyLoadedModelBytes = loaded,
        )
    }

    private fun guardRam(modelBytes: Long, name: String, proceed: () -> Unit) {
        // Power users can turn the pre-load modal off in Settings.
        if (!settings.ramSafetyWarnings) { proceed(); return }
        val budget = ramBudget(modelBytes)
        val decision = RamBudgetEstimator.loadGate(budget)
        when (decision.gate) {
            RamBudgetEstimator.LoadGate.SAFE -> proceed()
            RamBudgetEstimator.LoadGate.WARN_NEAR_LIMIT -> {
                pendingLoad = proceed
                ramWarning = RamWarning(budget, name)
            }
            // Refused before llama.cpp allocates anything, with the estimate and
            // the recovery options in the banner (STAB-02).
            RamBudgetEstimator.LoadGate.BLOCK_CRITICAL_OOM -> chatError = decision.message
        }
    }

    /**
     * Runs the pending load after a dialog action.
     *
     * This must never touch `loadProgress` before invoking [pendingLoad]: every
     * load entry point starts with `if (busy) return`, and `busy` is true
     * whenever `loadProgress >= 0f`. Setting progress here made the callback
     * bail out immediately and left the hub at a frozen progress bar with the
     * Load buttons permanently disabled (the v1.3.1 showstopper).
     */
    private fun resumeLoad() {
        val proceed = pendingLoad
        pendingLoad = null
        ramWarning = null
        if (proceed == null) {
            loadProgress = -1f
            canCancelLoad = false
            return
        }
        try {
            proceed()
        } catch (t: Throwable) {
            loadProgress = -1f
            canCancelLoad = false
            loadStatus = null
            loadError = "Model load failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    /** "Load at 2K/1K Context": clamps to the next lower window and enables Q8_0 KV. */
    fun loadAtSafeContext() {
        RamDialogPlan.lowerContext(settings.contextSize)?.let { settings.contextSize = it }
        settings.flash = true
        resumeLoad()
    }

    /** "Load on CPU": drops Vulkan offload for this load. */
    fun loadOnCpu() {
        settings.vulkanOffload = false
        resumeLoad()
    }

    /** "Load Anyway": bypasses the guard for this one load. */
    fun loadDespiteRamWarning() = resumeLoad()

    /** Cancel / Back / scrim: drop the pending load and reset every loading flag. */
    fun dismissRamWarning() {
        pendingLoad = null
        ramWarning = null
        loadProgress = -1f
        canCancelLoad = false
        isCopyingModel = false
        loadStatus = null
    }

    // ------------------------------------------------------------- chat flows
    private var newChatAfterTurn = false
    fun newChatFromMeter() {
        if (isGenerating) { newChatAfterTurn = true; stopGeneration() } else createChat()
    }

    fun createChat() {
        if (busy) return
        val current = currentSession
        if (current != null && !store.isPersisted(current.id) && currentMessages.isEmpty()) {
            invalidateDraft()
            clearAttachment()
            input = ""
            return
        }
        clearStagedImage()
        cancelPrewarm()
        syncActiveToStore()
        activate(store.newDraftSession())
    }

    /** Clones the conversation through [index] into a new chat and switches to it. */
    fun fork(index: Int) {
        if (busy || index !in currentMessages.indices) return
        val source = currentSession ?: return
        val sourceOrdinal = source.oldestOrdinal + index
        val storedSlice = store.messagesThrough(source.id, sourceOrdinal)
        val slice = storedSlice.ifEmpty { ChatExport.forkSlice(currentMessages.toList(), index) }
        if (slice.isEmpty()) return
        clearStagedImage()
        cancelPrewarm()
        val branch = store.newDraftSession()
        branch.title = ChatExport.forkTitle(source.title)
        branch.trimmed = source.trimmed
        // VIS-05: a fork owns its images. Copy every attachment into the new
        // chat's folder so deleting the original cannot blank the fork.
        val context = getApplication<Application>()
        val owned = slice.map { message ->
            if (message.imagePath == null) {
                message
            } else {
                // A failed copy drops the reference: a fork that kept the
                // original chat's path would be blanked (and could be rewritten)
                // the moment that chat is deleted.
                message.copy(
                    imagePath = AttachmentStore.copyToChat(context, message.imagePath, branch.id),
                )
            }
        }
        store.replaceMessages(branch, owned)
        store.touch(branch)
        activate(branch)
    }

    fun switchChat(id: String) {
        if (busy) return
        if (currentSession?.id == id) return
        clearStagedImage()
        cancelPrewarm()
        syncActiveToStore()
        store.sessions.firstOrNull { it.id == id }?.let(::activate)
    }

    /** True when SQLite contains an older page that is not currently in memory. */
    val hasOlderMessages: Boolean get() = currentSession?.hasOlderMessages == true

    /** Prepends one older SQLite page and returns the number of messages added. */
    fun loadEarlierMessages(): Int {
        if (busy) return 0
        val session = currentSession ?: return 0
        if (!session.hasOlderMessages) return 0
        val older = store.loadEarlier(session)
        if (older.isNotEmpty()) currentMessages.addAll(0, older)
        return older.size
    }

    /** Complete stored history for exports, independent of the loaded UI page. */
    fun fullMessages(sessionId: String): List<ChatMessage> = store.allMessages(sessionId)

    /**
     * Stable identity for a loaded message.
     *
     * The UI list is a contiguous SQLite ordinal range, so prepending an older
     * page changes list indexes but not the existing messages' ordinals.
     */
    /**
     * Stable list key: the message's own identity, so a removed or edited row
     * never re-keys every later row. Falls back to the stored ordinal for
     * virtual rows that have not been assigned an id yet.
     */
    fun messageKey(index: Int): String {
        val session = currentSession ?: return "message:$index"
        val message = currentMessages.getOrNull(index)
            ?: return "${session.id}:${session.oldestOrdinal + index}"
        return "${session.id}:${message.id}"
    }

    /** Searches every stored page on a worker thread; title matches stay on the UI side. */
    suspend fun searchContentSessionIds(query: String): Set<String> = withContext(Dispatchers.IO) {
        store.searchChatIds(query)
    }

    fun deleteChat(id: String) {
        if (busy) return
        clearStagedImage()
        cancelPrewarm()
        val deletingCurrent = currentSession?.id == id
        val outcome = com.littlebit.chat.data.DraftChatPolicy.afterDelete(
            persistedIds = store.sessions.map { it.id },
            deletedId = id,
            activeId = currentSession?.id,
        )
        store.delete(id)
        KvCacheStore.discard(kvCacheDir, id)
        runCatching { AttachmentStore.deleteChat(getApplication<Application>(), id) }
        if (deletingCurrent) {
            currentSession = null
            currentMessages.clear()
            val next = outcome.nextActiveId?.let { nextId -> store.sessions.firstOrNull { it.id == nextId } }
            activate(next ?: store.newDraftSession())
        }
    }

    // -------------------------------------------------------- idle / memory auto-unload

    /** Non-null when a model unloaded (manual, idle, background, or memory pressure). */
    var unloadBannerReason by mutableStateOf<String?>(null)
        private set

    /** Set when the idle timer unloaded the model, so the chat can offer one-tap reload. */
    var idleUnloaded by mutableStateOf(false)
        private set
    private var idleJob: Job? = null

    fun dismissUnloadBanner() {
        unloadBannerReason = null
        idleUnloaded = false
    }

    fun dismissIdleUnloaded() = dismissUnloadBanner()

    /** Handles Android trim-memory signals without confusing UI_HIDDEN for low RAM. */
    fun onSystemMemoryPressure(level: Int) {
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return
        val critical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE
        if (!critical) return
        refreshedFacts()
        viewModelScope.launch {
            cancelPrewarm()
            // CHAT-05: the imported speech bundles are the biggest allocation the
            // app can give back without losing user data, and no chat state
            // depends on them. Free them — and wait for the native close — first,
            // whatever the chat engine is doing.
            ttsController?.releaseModel()
            asrController?.releaseModel()
            if (!engine.isLoaded || busy || isGenerating || benchmarking || studioBusy) return@launch
            if (engine.hasActiveNativeCall) return@launch
            unloadModel(reason = "Model unloaded due to low device RAM")
        }
    }

    fun idleUnloadMinutes(): Int = when (settings.idleUnload) {
        "2 min" -> 2
        "5 min" -> 5
        "10 min" -> 10
        else -> 0
    }

    /** Restarts the idle timer. Never unloads while generating, speaking or benchmarking. */
    fun scheduleIdleUnload() {
        idleJob?.cancel()
        val minutes = idleUnloadMinutes()
        if (minutes <= 0 || !engine.isLoaded) return
        idleJob = viewModelScope.launch {
            delay((minutes * 60_000L).milliseconds)
            if (!engine.isLoaded) return@launch
            if (busy || isGenerating || benchmarking || studioBusy) return@launch
            if (ttsController?.speakingId?.value != null) return@launch
            idleUnloaded = true
            unloadModel(reason = "Model unloaded after idle timeout to save RAM")
        }
    }

    private fun activate(session: ChatSession) {
        // Leaving a chat stops any read-aloud from the previous one (FEAT-02).
        ttsController?.stop()
        invalidateDraft()
        clearAttachment()
        used = 0; ttft = 0.0; prefill = 0.0; lastTps = 0.0
        thinkingStartMs = 0L
        lastThinkingSeconds = null
        lastThinkingOwner = null
        currentSession = session
        currentMessages.clear()
        currentMessages.addAll(session.messages)
        input = ""
        coalescer.reset()
        publishStream("")
        streamActive = false
    }

    /** Copy the observable message list back into the persistent session. */
    private fun syncActiveToStore() {
        val s = currentSession ?: return
        if (!store.isPersisted(s.id) &&
            !com.littlebit.chat.data.DraftChatPolicy.shouldPersist(currentMessages.size, s.title, s.pinned)
        ) {
            return
        }
        try {
            val before = currentMessages.toList()
            val retained = store.replaceMessages(s, before)
            if (retained != before) {
                // This method is called from the inference thread too. Compose
                // snapshot state belongs to Main, so replace the visible list on
                // the Main queue rather than applying a background snapshot.
                ui {
                    if (currentSession?.id == s.id && currentMessages.toList() == before) {
                        currentMessages.clear()
                        currentMessages.addAll(retained)
                    }
                }
            }
            store.touch(s)
            store.lastError?.let { error -> ui { chatError = error } }
        } catch (t: Throwable) {
            ui { chatError = "Chat history save failed: ${t.message ?: t.javaClass.simpleName}" }
        }
    }

    private fun persistStreamingDraft(s: ChatSession, history: List<ChatMessage>, partial: String) {
        try {
            store.persistDraft(s, history, partial)
            store.lastError?.let { error -> ui { chatError = error } }
        } catch (t: Throwable) {
            ui { chatError = "Chat draft save failed: ${t.message ?: t.javaClass.simpleName}" }
        }
    }

    // ------------------------------------------------------------ model flows
    fun refreshLocalModels() {
        viewModelScope.launch(Dispatchers.IO) {
            localModels = ModelFiles.listLocalModels(getApplication())
            localProjectors = ModelFiles.listProjectors(getApplication())
        }
    }

    fun dismissLoadError() {
        loadError = null
        copyFallbackAvailable = false
        // Dropping the banner also drops the one-tap retry for that document.
        lastDirectUri = null
    }

    @Volatile private var cancelLoad = false
    var canCancelLoad by mutableStateOf(false)
        private set
    private fun foreground(stage: String, cancel: () -> Unit) =
        com.littlebit.chat.InferenceForegroundService.begin(getApplication(), stage, cancel)
    private fun finishForeground() =
        com.littlebit.chat.InferenceForegroundService.finish(getApplication())

    fun cancelModelLoad() { cancelLoad = true; canCancelLoad = false; loadStatus = "Cancelling…" }

    /**
     * A126: the backup payload handed to the Data tab. The caller writes it through a
     * SAF stream on IO, so this only serialises the stored conversations.
     */
    fun exportChatsJson(): String = store.exportJson()

    val linkedModels: List<Pair<String, String>> get() {
        val docs = org.json.JSONObject(settings.linkedModelNames)
        return docs.keys().asSequence().map { it to docs.getString(it) }.sortedBy { it.second.lowercase() }.toList()
    }

    fun forgetDocument(source: String) {
        if (busy) return
        val docs = org.json.JSONObject(settings.linkedModelNames)
        docs.remove(source)
        settings.linkedModelNames = docs.toString()
        if (settings.lastModelPath == source) settings.lastModelPath = null
        if (lastDirectUri?.toString() == source) lastDirectUri = null
        // The projector is stored under the document URI; drop it with the link.
        settings.setProjectorFor(source, null)
        copyFallbackAvailable = false
        runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(
            source.toUri(), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    data class Approval(val uri: Uri, val name: String, val bytes: Long, val copy: Boolean,
                        val header: com.littlebit.chat.data.GgufHeader?)
    var approval by mutableStateOf<Approval?>(null)
        private set
    private var sourceFd: android.os.ParcelFileDescriptor? = null
    private var draftFd: android.os.ParcelFileDescriptor? = null
    private var lastDirectUri: Uri? = null

    /** Direct loading failed for a seekable document: offer a private copy. */
    var copyFallbackAvailable by mutableStateOf(false)
        private set
    private var sendAfterLoad: Pair<String?, String>? = null

    fun declineModel() { approval = null; sendAfterLoad = null }
    fun approveModel() {
        val item = approval ?: return
        approval = null
        openDocument(item.uri, preview = false, copyApproved = item.copy)
    }

    /** One-tap recovery from the `Model error` banner after a direct load failed. */
    fun importPrivateCopy() {
        val uri = lastDirectUri ?: return
        if (busyForLlmLoad) return
        copyFallbackAvailable = false
        openDocument(uri, preview = false, copyApproved = true)
    }
    fun pickModel(uri: Uri) = openDocument(uri, preview = true)
    fun loadModelFromUri(uri: Uri) = openDocument(uri, preview = false)

    private fun openDocument(uri: Uri, preview: Boolean, copyApproved: Boolean = false, ramApproved: Boolean = false) {
        if (busyForLlmLoad) return
        // Nothing can load into an engine that failed to start; surface the one
        // line that says why instead of failing again inside nativeInit.
        engine.initError?.let { chatError = it; return }
        // Picking a file (preview) must not disturb the Studio; an actual load
        // releases the image engine before the RAM check.
        if (!preview) freeImageEngine()
        val app = getApplication<Application>()
        cancelLoad = false
        canCancelLoad = true
        loadProgress = 0f
        copyFallbackAvailable = false
        // No foreground service while picking/opening: Android 14-16 may kill a
        // service that has not promoted itself in time, so the notification is
        // only started once token generation begins.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                loadError = null
                val (rawName, size) = ModelFiles.queryDocumentMetadata(app, uri)
                val name = rawName ?: settings.lastDocumentName
                require(name.endsWith(".gguf", true)) { "Choose a .gguf model." }
                if (!preview && !ramApproved && settings.ramSafetyWarnings) {
                    val budget = ramBudget(size)
                    val decision = RamBudgetEstimator.loadGate(budget)
                    if (!decision.mayLoad) {
                        // An estimate at or above physical RAM is refused before
                        // copy/load, so the kernel cannot kill the app instead.
                        loadError = decision.message
                        return@launch
                    }
                    if (decision.gate == RamBudgetEstimator.LoadGate.WARN_NEAR_LIMIT) {
                        pendingLoad = {
                            openDocument(uri, preview = false, copyApproved = copyApproved, ramApproved = true)
                        }
                        ramWarning = RamWarning(budget, name)
                        return@launch
                    }
                }
                // Image Studio weights must never reach llama.cpp, and a diffusion
                // file must not offer a private copy either.
                if (DiffusionModelGuard.detect(app, uri, name)) {
                    diffusionModel = name
                    loadError = null
                    copyFallbackAvailable = false
                    lastDirectUri = null
                    return@launch
                }
                if (copyApproved) {
                    isCopyingModel = true
                    val file = ModelFiles.copyModelToAppStorage(app, uri) { done, total ->
                        check(!cancelLoad) { "Copy cancelled" }
                        copyTotalBytes = total
                        loadProgress = if (total > 0) done.toFloat()/total else 0f
                    }
                    if (DiffusionModelGuard.detect(file)) {
                        ModelFiles.deleteLocalModel(app, file)
                        diffusionModel = file.name
                        return@launch
                    }
                    loadFromFile(file)
                    // The document now lives in app storage: no direct-load retry applies.
                    lastDirectUri = null
                    copyFallbackAvailable = false
                    localModels = ModelFiles.listLocalModels(app)
                } else {
                    // A denied persistent grant does not imply that the provider is a pipe.
                    val resolver = app.contentResolver
                    resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val fd = requireNotNull(resolver.openFileDescriptor(uri, "r")) { "Document unavailable" }
                    var retained = false
                    try {
                        val file = File(ModelPath.fromDescriptor(fd.fd))
                        val seekable = runCatching {
                            android.system.Os.lseek(fd.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR)
                            file.isFile && file.length() > 0
                        }.getOrDefault(false)
                        if (!cancelLoad && (!seekable || preview)) {
                            val header = if (seekable) {
                                runCatching {
                                    java.io.FileInputStream(fd.fileDescriptor).use {
                                        com.littlebit.chat.data.GgufHeader.read(it.channel)
                                    }
                                }.getOrNull().also {
                                    runCatching {
                                        android.system.Os.lseek(fd.fileDescriptor, 0, android.system.OsConstants.SEEK_SET)
                                    }
                                }
                            } else null
                            approval = Approval(uri, name, if (seekable) file.length() else size, !seekable, header)
                        } else if (!cancelLoad) {
                            lastDirectUri = uri
                            loadFromFile(file, name, uri.toString(), fd)
                            retained = sourceFd === fd
                        }
                    } finally { if (!retained) fd.close() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!cancelLoad) loadError = "Opening model: ${e.message}"
            } finally {
                isCopyingModel = false
                finishForeground()
                canCancelLoad = false
                loadProgress = -1f
                finishPendingSend()
            }
        }
    }

    fun inspectFile(file: File) = runCatching {
        file.inputStream().use { com.littlebit.chat.data.GgufHeader.read(it.channel) }
    }.getOrNull()

    private suspend fun finishPendingSend() = kotlinx.coroutines.withContext(Dispatchers.Main) {
        if (approval != null) return@withContext
        val pending = sendAfterLoad
        sendAfterLoad = null
        if (pending != null && !cancelLoad && loadError == null && isLoaded &&
            currentSession?.id == pending.first && input == pending.second) {
            send()
        } else if (pending != null) {
            // A replay used to disappear here. Say which condition stopped it.
            failSend(
                "Reload",
                when {
                    loadError != null -> loadError.orEmpty()
                    currentSession?.id != pending.first ->
                        "Send cancelled because you switched chats while the model loaded. Your draft was kept."
                    !isLoaded -> "The model did not finish loading, so the draft was not sent."
                    else -> "The draft changed while the model loaded, so it was not sent. Tap Send to retry."
                },
            )
        }
    }

    var draftName by mutableStateOf<String?>(null)
        private set

    fun selectDraft(uri: Uri?) {
        if (busy || !engine.isLoaded) return
        cancelLoad = false
        canCancelLoad = true
        loadProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                cancelPrewarm()
                engineMutex.withLock {
                    draftName = null
                    try {
                        engine.clearDraft()
                    } finally {
                        // The engine no longer maps the old draft: release its
                        // descriptor even if clearing fails, so a replacement or a
                        // cancelled pick cannot leak it.
                        draftFd?.close()
                        draftFd = null
                    }
                    if (uri != null) {
                        val app = getApplication<Application>()
                        val name = ModelFiles.queryDocumentMetadata(app, uri).first ?: "Draft model"
                        val descriptor = requireNotNull(app.contentResolver.openFileDescriptor(uri, "r"))
                        var retained = false
                        try {
                            val file = File(ModelPath.fromDescriptor(descriptor.fd))
                            require(file.isFile && file.length() > 0) { "Select a local, seekable draft model" }
                            engine.attachDraft(file.path, settings.threads) { fraction ->
                                check(!cancelLoad) { "Cancelled" }
                                loadProgress = fraction
                            }
                            if (cancelLoad) engine.clearDraft() else {
                                draftName = name
                                // Keep the provider's descriptor alive for the engine's lifetime.
                                draftFd = descriptor
                                retained = true
                            }
                        } finally {
                            if (!retained) descriptor.close()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!cancelLoad) loadError = "Draft disabled: ${e.message}. Main model remains available."
            } finally {
                finishForeground()
                canCancelLoad = false
                loadProgress = -1f
            }
        }
    }

    fun loadLocalModel(file: File) {
        if (busyForLlmLoad) {
            failSend("Model load", "Finish the current task before loading a model.")
            return
        }
        // Free the image engine first: the RAM estimate below must not count a
        // cached `native image session` that this load is about to replace.
        freeImageEngine()
        guardRam(file.length(), file.name) { startLocalLoad(file) }
    }

    private fun startLocalLoad(file: File) {
        if (busyForLlmLoad) return
        freeImageEngine()
        cancelLoad = false
        canCancelLoad = true
        loadProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            // IMG-00-F: the image engine must actually release before a chat
            // model takes the RAM it was using.
            stopStudioForLlmLoad()
            if (studioStuck) {
                ui {
                    loadError = "Image Studio is still holding the native engine. " +
                        "Wait for the stuck step to exit, then load the model."
                    canCancelLoad = false
                    loadProgress = -1f
                }
                finishForeground()
                return@launch
            }
            ui { loadError = null }
            try {
                if (DiffusionModelGuard.detect(file)) {
                    ui { diffusionModel = file.name }
                    return@launch
                }
                loadFromFile(file)
            } finally {
                finishForeground()
                ui {
                    canCancelLoad = false
                    loadProgress = -1f
                }
                finishPendingSend()
            }
        }
    }

    fun deleteLocalModel(file: File) {
        if (busy) return
        loadProgress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (activeModelPath == file.absolutePath) {
                    cancelPrewarm()
                    engineMutex.withLock {
                        if (engine.isLoaded) releaseModel()
                draftName = null
                    }
                    modelInfo = null
                    modelName = null
                    activeModelPath = null
                }
                if (!ModelFiles.deleteLocalModel(getApplication(), file)) {
                    throw IllegalStateException("Could not delete ${file.name}.")
                }
                localModels = ModelFiles.listLocalModels(getApplication())
                localProjectors = ModelFiles.listProjectors(getApplication())
                loadError = null
                loadStatus = "Deleted ${file.name}."
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                loadError = "Delete failed: ${t.message ?: t.javaClass.simpleName}"
            } finally { loadProgress = -1f }
        }
    }

    private suspend fun loadFromFile(file: File, name: String = file.name, source: String = file.absolutePath, fd: android.os.ParcelFileDescriptor? = null) {
        ui {
            loadError = null
            loadStatus = "Loading $name…"
            loadProgress = 0.35f
        }
        try {
            require(file.isFile && file.length() > 0L) {
                "The selected model file is missing or empty."
            }
            require(name.endsWith(".gguf", ignoreCase = true)) {
                "Only .gguf model files can be loaded."
            }
            // T44: validate the replacement *before* releaseModel() below, so a
            // broken or wrong file cannot cost the user the model that works.
            val validationSize = fd?.statSize?.takeIf { it > 0L } ?: file.length()
            val validation = ModelValidation.validate(
                file = file,
                fileSize = validationSize,
                fd = fd,
                role = ModelValidation.ROLE_TEXT,
            )
            require(validation.ok) {
                validation.message ?: "This GGUF cannot be loaded as a text model."
            }

            // symmetric auto-unload: a running or stalled Image Studio job is
            // cancelled, its native context freed, and only then does llama.cpp
            // take the shared engine lock. Staged weights are left on disk.
            stopStudioForLlmLoad()
            if (studioStuck) {
                // Never allocate the LLM beside a native step that still owns
                // the device's RAM; the UI explains how to recover.
                throw IllegalStateException(
                    "Image Studio is still stopping inside the native engine. Wait for it, then load the model.",
                )
            }
            cancelPrewarm()
            engineMutex.withLock {
                // Always release: a previous model and the provider descriptor it
                // mapped must be gone before this load adopts a new one.
                releaseModel()
                draftName = null
            }
            ui {
                modelInfo = null
                modelName = null
                activeModelPath = null
            }

            val requestedGpu = requestedGpuLayers()
            val requestedContext = settings.contextSize
            val (totalRam, availRam, lowMemory) = ramInfo()
            // Refresh dynamic facts at load boundary so free RAM, thermal pressure
            // and probed GPU capabilities feed both safety presets and the planner.
            val presetFacts = refreshedFacts()
            val presetFit = RamBudgetEstimator.deviceFit(file.length(), totalRam.coerceAtLeast(1L)).tier
            val livePreset = PresetRecommender.recommend(presetFacts, presetFit)
            val presetModel = PresetRecommender.modelKey(file.name, file.length())
            val presetConfigTag = buildPresetConfigTag(requestedGpu)
            val presetBackendTag = buildPresetBackendTag(presetFacts, requestedGpu)
            val presetEngineVersion = buildPresetEngineVersion()
            val presetHardware = PresetRecommender.profileHardwareKey(
                facts = presetFacts,
                backendTag = presetBackendTag,
                configTag = presetConfigTag,
                engineVersion = presetEngineVersion,
            )
            activePresetModel = presetModel
            val presetStore = PresetProfileStore(getApplication<Application>())
            val storedPreset = presetStore.load(presetHardware, presetModel)?.preset
            // T48: a measured benchmark for this exact hardware/model/backend
            // outranks the heuristic. Live RAM/thermal safety still has the last
            // word, so a measurement from a cool run can never over-cap a
            // throttling device.
            val measuredProfiles = MeasuredProfileStore(getApplication<Application>())
            val measured = measuredProfiles.load(presetHardware, presetModel)
            val measuredPreset = PresetAutotuner.select(measured, presetHardware, presetModel, livePreset)
            val preset = PresetRecommender.clampToSafety(measuredPreset ?: storedPreset, livePreset)
            if (storedPreset == null && measuredPreset == null && livePreset != null) {
                presetStore.save(PresetProfile(PresetProfileCodec.VERSION, presetHardware, presetModel, livePreset))
            }
            if (measured != null) {
                Diagnostics.record("preset", "MEASURED_PROFILE", measured.best.describe())
            }
            activePreset = preset
            val gpuLayers = PresetRecommender.applyGpuGate(requestedGpu, preset)
            // A default 4K window on a 5 GB phone can reserve more KV cache than
            // the device has headroom for. Explicit user choices still go through
            // the RAM dialog unchanged; only the untouched default is capped.
            val loadContext = if (settings.contextSizeChosen) requestedContext else
                RamBudgetEstimator.safeLoadContext(
                    modelFileBytes = file.length(),
                    requested = requestedContext,
                    useVulkan = gpuLayers > 0,
                    totalRamBytes = totalRam,
                    availRamBytes = availRam,
                    lowMemory = lowMemory,
                )
            val contextNote = if (loadContext != requestedContext) {
                "Tight RAM: context capped to $loadContext tokens."
            } else null
            var loadedCapacity = 0
            val vulkanLoad = gpuLayers > 0
            val loadThreads = preset?.let { minOf(settings.threads, it.threadCap) } ?: settings.threads
            val loadBatch = preset?.let { minOf(settings.batch, it.batchCap) } ?: settings.batch
            quietSpeechForEngineWork()
            if (vulkanLoad) VulkanCrashGuard.arm(getApplication<Application>().filesDir, "load:$name")
            val info = try {
                kotlinx.coroutines.withContext(inference) {
                    engineMutex.withLock {
                        engine.loadModel(
                            path = file.absolutePath,
                            contextSize = loadContext,
                            threads = loadThreads,
                            nGpuLayers = gpuLayers,
                            batch = loadBatch, flash = settings.flash,
                            onProgress = { progress ->
                                check(!cancelLoad) { "Load cancelled" }
                                ui { loadProgress = 0.35f + (progress.coerceIn(0f, 1f) * 0.65f) }
                            },
                        ).also {
                            if (cancelLoad) { engine.unload(); error("Load cancelled") }
                            loadedCapacity = engine.metrics()[3].toInt()
                        }
                    }
                }
            } finally {
                if (vulkanLoad) VulkanCrashGuard.clear(getApplication<Application>().filesDir)
            }
            cacheSession = null
            engine.lastPlan?.let { appliedPlan ->
                Diagnostics.record(
                    "model",
                    "PLAN_APPLIED",
                    appliedPlan.describe(engine.lastRequestedConfig, engine.lastEffectiveConfig),
                )
            }
            Diagnostics.record("model", "BACKEND_EFFECTIVE", engine.backendDetail())
            attachProjector(source)
            if (gpuLayers > 0 && info.gpuLayers == 0) {
                ui { chatError = "Vulkan unavailable for this load. Using CPU · KleidiAI." }
            }
            uiNow {
                capacity = loadedCapacity
                used = 0
                modelInfo = info
                modelName = name
                sourceFd = fd
                activeModelPath = source
                loadProgress = 1f
                loadStatus = contextNote
                loadError = null
                if (source.startsWith("content://")) {
                    settings.linkedModelNames = org.json.JSONObject(settings.linkedModelNames).put(source, name).toString()
                } else {
                    // A local/private copy has no SAF document behind it, so a stale
                    // "import a private copy" prompt must not survive this load.
                    lastDirectUri = null
                }
                copyFallbackAvailable = false
                unloadBannerReason = null
                idleUnloaded = false
                modelLoadSuccessVersion += 1
            }
            settings.lastDocumentName = name
            settings.lastModelPath = source
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (!engine.isLoaded) {
                // Nothing owns a descriptor after a failed load: close it before the
                // caller decides whether it was retained.
                closeDescriptors()
                ui {
                    modelInfo = null
                    modelName = null
                    activeModelPath = null
                }
            }
            ui {
                loadStatus = null
                // Offer the recovery copy only for the document that just failed.
                copyFallbackAvailable = !cancelLoad && lastDirectUri?.toString() == source
                loadError = if (cancelLoad) null else "Model load failed for $name: ${t.message ?: t.javaClass.simpleName}"
            }
        }
    }

    /** Closes every retained provider descriptor. Safe to call repeatedly. */
    private fun closeDescriptors() {
        draftFd?.close()
        draftFd = null
        sourceFd?.close()
        sourceFd = null
    }

    /**
     * Unloads the engine and always releases the descriptors it mapped, so a
     * failed replacement or an unload cannot leak a ParcelFileDescriptor.
     */
    private fun releaseModel() {
        try {
            engine.unload()
        } finally {
            closeDescriptors()
        }
    }

    /**
     * Loads the mmproj projector the user imported for [modelKey], if any.
     *
     * A missing or mismatched projector never blocks a text model: the failure
     * is surfaced once and the app continues without vision until the user
     * imports a projector that matches this GGUF.
     */
    private suspend fun attachProjector(modelKey: String) {
        val configured = settings.projectorFor(modelKey) ?: return
        val projector = java.io.File(configured)
        if (!projector.isFile) {
            // The models directory can be cleared by the OS; drop the stale link
            // instead of failing every load with the same error.
            settings.setProjectorFor(modelKey, null)
            ui { chatError = "The vision projector for this model is missing. Import it again in Model Hub." }
            return
        }
        // T44/T45: a projector is a GGUF with its own role, and it maps beside
        // the text model, so both the structure and the headroom are checked
        // before the native context is created.
        val verdict = ModelValidation.validate(
            file = projector,
            fileSize = projector.length(),
            role = ModelValidation.ROLE_PROJECTOR,
        )
        if (!verdict.ok) {
            settings.setProjectorFor(modelKey, null)
            ui { chatError = verdict.message ?: "That file is not a vision projector." }
            return
        }
        val (totalRam, availRam, lowMemory) = ramInfo()
        val admission = RamBudgetEstimator.admit(
            role = RamBudgetEstimator.Role.VISION,
            extraBytes = projector.length(),
            totalRamBytes = totalRam,
            availRamBytes = availRam,
            lowMemory = lowMemory,
            residentBytes = residentBytes(),
        )
        if (!admission.allowed) {
            ui { chatError = "Vision unavailable: ${admission.reason}" }
            return
        }
        try {
            kotlinx.coroutines.withContext(inference) {
                engineMutex.withLock { engine.loadProjector(projector.absolutePath) }
            }
        } catch (cancelled: CancellationException) {
            // A projector load that was cancelled must not be reported as a
            // vision failure, and must not swallow the cancellation.
            throw cancelled
        } catch (failure: Exception) {
            ui { chatError = "Vision unavailable: ${failure.message ?: "the mmproj projector could not be loaded."}" }
        }
    }

    /** The projector registered for [modelKey], or null when it has none. */
    fun projectorForModel(modelKey: String): String? = settings.projectorFor(modelKey)

    /**
     * Forgets the projector registered for [modelKey] and frees its native
     * context when that model is loaded, so a removed projector stops being
     * resident and vision state matches what Settings shows (VIS-06).
     */
    fun registerProjectorRemoval(modelKey: String) {
        settings.setProjectorFor(modelKey, null)
        if (activeModelPath != modelKey) return
        viewModelScope.launch(inference) {
            engineMutex.withLock {
                runCatching { engine.unloadProjector() }
                    .onSuccess {
                        cacheSession = null
                        cacheContextSignature = null
                        invalidateDraft()
                    }
                    .onFailure { failure ->
                        ui {
                            chatError = "Vision could not be released: " +
                                (failure.message ?: "the projector is still loaded.")
                        }
                    }
            }
        }
    }

    /** Surfaces a non-fatal problem in the same place every other error goes. */
    fun reportError(message: String) {
        ui { chatError = message }
    }

    /**
     * Registers an imported mmproj GGUF against [modelKey] and loads it now when
     * that model is the active one, so vision works without a reload.
     */
    fun registerProjector(modelKey: String, projectorPath: String) {
        settings.setProjectorFor(modelKey, projectorPath)
        viewModelScope.launch(inference) {
            val projector = File(projectorPath)
            // T44: the remembered projector must be a real mmproj, not a text
            // model that happens to have a .gguf name.
            val verdict = ModelValidation.validate(
                file = projector,
                fileSize = projector.length(),
                role = ModelValidation.ROLE_PROJECTOR,
            )
            if (!verdict.ok) {
                settings.setProjectorFor(modelKey, null)
                ui { chatError = verdict.message ?: "That file is not a vision projector." }
                return@launch
            }
            if (activeModelPath != modelKey) return@launch
            val (totalRam, availRam, lowMemory) = ramInfo()
            val admission = RamBudgetEstimator.admit(
                role = RamBudgetEstimator.Role.VISION,
                extraBytes = projector.length(),
                totalRamBytes = totalRam,
                availRamBytes = availRam,
                lowMemory = lowMemory,
                residentBytes = residentBytes(),
            )
            if (!admission.allowed) {
                ui { chatError = "Vision unavailable: ${admission.reason}" }
                return@launch
            }
            engineMutex.withLock {
                runCatching { engine.loadProjector(projectorPath) }
                    .onSuccess {
                        cacheSession = null
                        cacheContextSignature = null
                        invalidateDraft()
                        ui { chatError = null }
                    }
                    .onFailure { failure ->
                        ui { chatError = "Vision unavailable: ${failure.message ?: "the projector could not be loaded."}" }
                    }
            }
        }
    }

    fun unloadModel(reason: String? = "Model unloaded — RAM freed.") {
        if (busy) return
        // CHAT-04: a cancellation timeout is not permission to free a model that
        // a worker is still decoding inside. Keep it resident and try later.
        if (engine.hasActiveNativeCall) {
            Diagnostics.record("engine", "UNLOAD_DEFERRED", "native=true")
            return
        }
        cancelPrewarm()
        loadProgress = 0f
        viewModelScope.launch {
            try {
                withContext(inference) { engineMutex.withLock { releaseModel() } }
                draftName = null
                cacheSession = null
                cacheSystem = null
                cacheContextSignature = null
                cachePromptHash = null
                modelInfo = null
                modelName = null
                activeModelPath = null
                lastDirectUri = null
                copyFallbackAvailable = false
                unloadBannerReason = reason
                loadStatus = reason ?: "Model unloaded — RAM freed."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                chatError = "Could not unload the model: ${EngineInitState.readable(failure)}"
            } finally {
                loadProgress = -1f
            }
        }
    }

    /** Live-apply the thread count while a model is loaded. */
    fun onThreadsChanged(n: Int) {
        settings.threads = n
        if (!busy) viewModelScope.launch { engineMutex.withLock { if (engine.isLoaded) engine.setThreads(settings.threads) } }
    }

    // --------------------------------------------------------- generation flow
    fun onInputChange(value: String) {
        input = value
        if (speculative != null) {
            // Instant cancel: the millisecond the user types or deletes,
            // signal the native atomic stop flag and discard the buffer.
            cancelPrewarm()
        }
        schedulePrewarm(value)
    }

    /**
     * Every gate that can stop a send, in the shape [SendGuard] classifies.
     *
     * STAB-00: the composer used to bail out through four bare `return`s, so a
     * tap on Send with a loaded model produced no bubble, no reply and no
     * banner. `send()` now asks this snapshot why, and shows the answer.
     */
    private fun sendSnapshot() = SendGuard.Snapshot(
        hasDraft = input.isNotBlank() || attachment != null || imageAttachment != null,
        modelLoaded = engine.isLoaded || pocketReady(),
        modelRemembered = lastModelName != null,
        cloudReady = cloudMode && cloudSupported,
        calculatorOnly = settings.calculator && attachment == null &&
            input.trimStart().startsWith("/calc "),
        generating = isGenerating,
        summarizing = summarizing,
        benchmarking = benchmarking,
        studioBusy = studioBusy,
        loading = loadProgress >= 0f,
        ramDialog = ramWarning != null,
        promptLab = labRunning,
        kvSaving = kvSaving,
    )

    /** STAB-00-E: named owners of the single native llama context. */
    private enum class EngineOwner {
        NONE, CHAT, PREWARM, BENCHMARK, COMPACTION, PROMPT_LAB, MODEL_LOAD,
        /** REG-01: the deferred KV sidecar writer. */
        KV_SAVE,
    }

    /**
     * Claims the engine; call while holding [engineMutex].
     *
     * Returns null when the coordinator refused the claim. A denial is not a
     * lease: the caller must not run inference on memory the coordinator gave
     * to another engine (an image render, the vision projector or speech), so
     * every call site treats null as "do not start" and reports it.
     */
    private fun claimEngine(owner: EngineOwner): Long? {
        // A previous turn whose hand-back was refused gets another chance now that
        // the native call that blocked it has had time to return.
        retryDeferredReleases()
        val ticket = ++ownerSequence
        return when (val claim = EngineCoordinator.shared.acquire(EngineCoordinator.Engine.LLM, "chat:$ticket")) {
            is EngineCoordinator.Result.Granted -> {
                activeOwnerTicket = ticket
                activeOwner = owner
                engineLeases[ticket] = claim.lease
                ticket
            }
            is EngineCoordinator.Result.Denied -> {
                Diagnostics.record(
                    "engine",
                    "COORDINATOR_DENIED",
                    "engine=LLM owner=$owner holder=${claim.holder} reason=${claim.reason}",
                )
                null
            }
        }
    }

    /**
     * Releases only the claim this ticket still owns.
     *
     * CHAT-04: a refused release means native work is still open. The lease then
     * stays in the tracking map so a later release can still hand it back —
     * dropping it here would leak the claim and lock every engine out.
     */
    private fun releaseEngine(ticket: Long?) {
        if (ticket == null) return
        val lease = engineLeases[ticket]
        if (lease != null) {
            if (EngineCoordinator.shared.release(lease)) {
                engineLeases.remove(ticket)
                deferredLeases.remove(ticket)
                // A freed engine can complete hand-backs deferred by other owners.
                retryDeferredReleases()
            } else {
                Diagnostics.record("engine", "RELEASE_DEFERRED", "ticket=$ticket engine=${lease.engine}")
                deferredLeases[ticket] = lease
                return
            }
        }
        if (activeOwnerTicket == ticket) {
            activeOwnerTicket = 0L
            activeOwner = EngineOwner.NONE
        }
    }

    /**
     * Retries every deferred hand-back. A claim whose native use is still open is
     * deferred again rather than forced: the coordinator refuses a release while
     * a use counter is open precisely so memory is never freed under inference.
     */
    private fun retryDeferredReleases() {
        if (deferredLeases.isEmpty()) return
        for ((ticket, lease) in deferredLeases) {
            if (!EngineCoordinator.shared.release(lease)) continue
            deferredLeases.remove(ticket)
            engineLeases.remove(ticket)
            if (activeOwnerTicket == ticket) {
                activeOwnerTicket = 0L
                activeOwner = EngineOwner.NONE
            }
            Diagnostics.record("engine", "RELEASE_RETRIED", "ticket=$ticket engine=${lease.engine}")
        }
    }

    /**
     * Submit the current composer draft. Returns `true` only when the send (or
     * reload-and-replay) transaction is accepted so callers only dismiss the
     * keyboard on an accepted dispatch.
     */
    fun send(): Boolean {
        val decision = SendGuard.decide(sendSnapshot())
        Diagnostics.record("chat", "SEND_TAP", "gate=${decision.gate}")
        // A remembered model is reloaded first and then replays the draft; it
        // must not read as "no model loaded".
        if (decision.gate == SendGuard.Gate.RELOAD) {
            val savedSessionId = currentSession?.id
            val savedInput = input
            if (startReloadLastModel()) {
                sendAfterLoad = savedSessionId to savedInput
                return true
            }
            return false
        }
        if (decision.gate == SendGuard.Gate.READY) {
            return sendFrom(null)
        }
        // EMPTY is the only intentional no-op: the composer has nothing to send.
        decision.message?.let { failSend("Send gate", it) }
        return false
    }

    /**
     * STAB-00-D: one Send transaction.
     *
     * The accepted user message is appended and persisted before any fallible
     * inference preparation, so a formatting, tokenizer or engine failure can
     * never make the turn disappear. Every accepted transaction ends in exactly
     * one of COMPLETED / CANCELLED / FAILED.
     */
    private fun sendFrom(replaceFrom: Int?, storedImage: String? = null): Boolean {
        val file = attachment
        val image = imageAttachment
        val typed = listOfNotNull(input.trim().takeIf { it.isNotEmpty() }, file?.prompt).joinToString("\n\n")
        // An image with no text still asks a real question, so the mmproj has
        // something to ground its answer in.
        val text = if (typed.isBlank() && (image != null || storedImage != null)) DEFAULT_VISION_PROMPT else typed
        val calc = settings.calculator && file == null && image == null &&
            storedImage == null && text.startsWith("/calc ")
        if (text.isBlank()) {
            failSend("Compose", "Type a message before sending.")
            return false
        }
        // The programmatic callers (resend/regenerate) reach the same gates, so
        // they must report too instead of returning a silent false.
        val decision = SendGuard.decide(sendSnapshot())
        if (!decision.proceeds) {
            decision.message?.let { failSend("Send gate", it) }
            return false
        }
        if (decision.gate == SendGuard.Gate.RELOAD) {
            failSend("Model", "Reload the model from Model Hub, then send again.")
            return false
        }
        // The model can change between picking the image and sending it.
        if ((image != null || storedImage != null) && pocketReady()) {
            failSend(
                "Vision",
                "Pocket Station distributes text models only. Send without the image, or switch back to a local vision model.",
            )
            return false
        }
        if ((image != null || storedImage != null) && !engine.supportsVision()) {
            failSend(
                "Vision",
                "The loaded model has no vision projector, so the image cannot be sent. " +
                    "Import a matching mmproj GGUF in Model Hub, reload, then send again.",
            )
            return false
        }
        if ((image != null || storedImage != null) && cloudMode && cloudSupported) {
            failSend("Vision", "Image questions run on the local vision model only. Switch to Local, then send.")
            return false
        }
        if (cloudMode && cloudSupported && !calc) {
            searchOnce = false
            return sendCloud(text, replaceFrom)
        }
        val session = currentSession
        if (session == null) {
            failSend("Session", "No chat is open. Start a new chat, then send.")
            return false
        }
        // The pending pick becomes a real attachment only once the turn is
        // accepted, so an abandoned draft never leaves a file in the chat.
        val imageName = storedImage ?: image?.let { pending ->
            runCatching { AttachmentStore.moveToChat(getApplication<Application>(), pending.name, session.id) }
                .getOrElse { error ->
                    failSend("Vision", error.message ?: "The attached image could not be stored.")
                    return false
                }
        }
        // A stored pick can disappear (the OS cleared the models directory);
        // never send a vision prompt whose image will not reach the projector.
        if (storedImage != null && AttachmentStore.file(getApplication<Application>(), storedImage) == null) {
            failSend("Vision", "That image is no longer available. Attach it again, then resend.")
            return false
        }
        val priorHint = if (replaceFrom != null) currentMessages.take(replaceFrom) else currentMessages.toList()
        val query = if (com.littlebit.chat.BuildConfig.WEB_SEARCH && searchOnce && !calc) {
            SearchQueryBuilder.build(text, priorHint.filter { it.role == "user" }.map { it.visibleContent })
        } else ""
        // Capture Instant Reply before cancelling it: cancelPrewarmAndWait()
        // clears the speculative slot, and the draft must survive that cancel.
        val speculativeDraft = speculative?.takeIf { imageName == null && query.isEmpty() && it.prompt == text }
        val tx = sendCoordinator.begin(
            userMessageId = java.util.UUID.randomUUID().toString(),
            sessionId = session.id,
            text = text,
            replaceFrom = replaceFrom,
            hadAttachment = file != null || imageName != null,
        ) ?: run {
            failSend("Send", "A reply is already being prepared. Wait for it to finish, then send.")
            return false
        }
        searchOnce = false
        sendAcceptedAtMs = android.os.SystemClock.elapsedRealtime()
        Diagnostics.record("chat", "SEND_ACCEPTED", "tx=${tx.id} chars=${text.length} replace=$replaceFrom")
        activeTurnId = tx.id
        // REG-07-01: a reply never schedules a sidecar write, so there is
        // nothing to cancel here; an explicit manual save is gated by SendGuard.
        // 1. Commit and persist the accepted turn *before* any fallible work.
        if (replaceFrom != null) {
            while (currentMessages.size > replaceFrom) currentMessages.removeAt(currentMessages.lastIndex)
        }
        currentMessages.add(
            ChatMessage("user", text, searchQuery = query, imagePath = imageName, fast = fastMode, id = tx.userMessageId),
        )
        pendingSendMessageId = tx.userMessageId
        syncActiveToStore()
        Diagnostics.record("chat", "USER_MESSAGE_COMMITTED", "tx=${tx.id} chars=${text.length}")
        // 2. Only a committed turn may clear the composer.
        input = ""
        attachmentRequest++
        attachment = null
        imageRequest++
        imageAttachment = null
        stopRequested = false
        // A new turn replaces the reply being read aloud (FEAT-02).
        ttsController?.stop()
        if (settings.notifyGeneration) foreground("Generating…", ::stopGeneration)
        isGenerating = true
        val job = viewModelScope.launch {
            var result: GenerateResult? = null
            try {
                if (!sendCoordinator.advance(tx.id, SendStage.PREPARING)) return@launch
                // A control-path wait, not a step on the inference dispatcher:
                // pre-warming may be inside a blocking native call, and a
                // coroutine queued behind it could never reach its own cancel.
                cancelPrewarmAndWait()
                if (stopRequested || !sendCoordinator.isActive(tx.id)) {
                    sendCoordinator.conclude(tx.id, SendStage.CANCELLED)
                    failSend(
                        "Cancelled",
                        "Send cancelled before the reply started. The message is kept — tap Retry to generate a reply.",
                        ::retryLastSend,
                    )
                    return@launch
                }
                sendCoordinator.advance(tx.id, SendStage.WAITING_FOR_ENGINE)
                withContext(inference) {
                    engineMutex.withLock {
                        val owner = claimEngine(EngineOwner.CHAT)
                        if (owner == null) {
                            sendCoordinator.conclude(tx.id, SendStage.FAILED)
                            failSend("Engine busy", ENGINE_BUSY, ::retryLastSend)
                            return@withLock
                        }
                        Diagnostics.record("chat", "ENGINE_LOCK_ACQUIRED", "tx=${tx.id} owner=CHAT")
                        try {
                            if (stopRequested || !sendCoordinator.isActive(tx.id)) {
                                sendCoordinator.conclude(tx.id, SendStage.CANCELLED)
                                return@withLock
                            }
                            sendCoordinator.advance(tx.id, SendStage.FORMATTING)
                            Diagnostics.record("chat", "PROMPT_ASSEMBLY_STARTED", "tx=${tx.id}")
                            val storedPrior = if (replaceFrom != null) {
                                store.messagesBefore(session.id, session.oldestOrdinal + replaceFrom)
                            } else {
                                store.allMessages(session.id)
                            }
                            val prior = storedPrior.filter { it.id != tx.userMessageId }.ifEmpty { priorHint }
                            // A text turn that follows an image turn re-attaches
                            // that image: the native spec drops KV after an image,
                            // and the prior image is otherwise invisible text.
                            // VIS-04: only the direct follow-up re-encodes it. Once
                            // the conversation moves past the image turn, later
                            // text turns reuse the KV cache instead of paying for
                            // the same pixels on every message.
                            val historyImage = if (imageName == null) followUpImage(prior) else null
                            val mediaName = imageName ?: historyImage
                            val draft = speculativeDraft?.takeIf {
                                mediaName == null && it.prompt == text && it.tokens > 0 && it.formatted.isNotEmpty() &&
                                    it.sampling == samplingParams() && !settings.clock &&
                                    cacheSession == session.id && it.promptHash.isNotEmpty() &&
                                    it.promptHash == assembleForTurn(text, prior).promptHash &&
                                    replaceFrom == null && prior.size == priorHint.size
                            }
                            val offlineLiveRequest = com.littlebit.chat.BuildConfig.OFFLINE &&
                                mediaName == null && LocalToolTurn.requiresLiveData(text)
                            val textRound = mediaName == null && query.isEmpty()
                            val toolExpression = if (textRound && settings.toolUse && settings.calculator) {
                                LocalToolTurn.calculatorExpression(text)
                            } else null
                            val results = fetchSearch(query)
                            val promptText = if (mediaName != null) "$VISION_IMAGE_MARKER\n$text" else text
                            var includedResults = emptyList<SearchResult>()
                            val prompt = if (calc || offlineLiveRequest) "" else draft?.formatted ?: formatPrompt(
                                promptText, prior, searchResults = results,
                                onSourcesUsed = { includedResults = it },
                                offerTools = toolExpression != null,
                            )
                            Diagnostics.record("chat", "TEMPLATE_COMPLETED", "tx=${tx.id} chars=${prompt.length}")
                            if (!calc && !offlineLiveRequest && engine.isLoaded) {
                                Diagnostics.record("chat", "TOKEN_COUNT", "tx=${tx.id} promptTokens=${engine.promptSize(prompt)}")
                                if (draft == null && query.isBlank() && mediaName == null) tryWarmKvCache(prior)
                            }
                            if (!sendCoordinator.advance(tx.id, SendStage.GENERATING)) return@withLock
                            if (calc || offlineLiveRequest) {
                                val answer = if (offlineLiveRequest) LocalToolTurn.OFFLINE_ANSWER else
                                    explicitCalculation(text)
                                uiNow {
                                    if (!stopRequested && sendCoordinator.isActive(tx.id) && currentSession?.id == session.id) {
                                        currentMessages.add(ChatMessage("assistant", answer))
                                        if (calc) used = 0
                                    }
                                }
                                syncActiveToStore()
                                sendCoordinator.conclude(tx.id, if (stopRequested) SendStage.CANCELLED else SendStage.COMPLETED)
                            } else {
                                result = generateReply(
                                    prompt = prompt,
                                    draft = draft,
                                    targetSessionId = session.id,
                                    transactionId = tx.id,
                                    sources = includedResults.map { it.url },
                                    sourceTitles = includedResults.associate { it.url to it.title },
                                    searched = query,
                                    visionImage = mediaName,
                                    toolRound = if (textRound) LocalToolRound(toolExpression) { instruction ->
                                        formatPrompt(text, prior, offerTools = false, privateInstruction = instruction)
                                    } else null,
                                )
                            }
                        } finally {
                            releaseEngine(owner)
                        }
                    }
                }
                val finished = result
                when {
                    finished == null -> {
                        if (sendCoordinator.isActive(tx.id)) {
                            sendCoordinator.conclude(tx.id, SendStage.CANCELLED)
                            failSend(
                                "Cancelled",
                                "The reply stopped before it started. The message is kept — tap Retry.",
                                ::retryLastSend,
                            )
                        }
                    }
                    finished.isContextFull -> {
                        sendCoordinator.conclude(tx.id, SendStage.FAILED)
                        failSend(
                            "Context full",
                            "The reply ran out of context. Reload with a larger context, compact the chat, then Retry.",
                            ::retryLastSend,
                        )
                    }
                    finished.isStopped -> {
                        sendCoordinator.conclude(tx.id, SendStage.CANCELLED)
                        Diagnostics.record("chat", "CANCELLED", "tx=${tx.id} tokens=${finished.tokens}")
                    }
                    finished.status < 0 -> {
                        sendCoordinator.conclude(tx.id, SendStage.FAILED)
                        failSend(
                            "Generation",
                            "${finished.error ?: "Generation failed."} The message is kept — tap Retry.",
                            ::retryLastSend,
                        )
                    }
                    finished.output.isBlank() -> {
                        sendCoordinator.conclude(tx.id, SendStage.FAILED)
                        failSend(
                            "Empty reply",
                            "The engine returned no tokens. The message is kept — tap Retry or reload the model.",
                            ::retryLastSend,
                        )
                    }
                    else -> {
                        sendCoordinator.conclude(tx.id, SendStage.COMPLETED)
                        Diagnostics.record("chat", "COMPLETED", "tx=${tx.id} tokens=${finished.tokens}")
                    }
                }
            } catch (t: CancellationException) {
                sendCoordinator.conclude(tx.id, SendStage.CANCELLED)
                if (sendCoordinator.transaction(tx.id) != null && currentSession?.id == session.id) {
                    syncActiveToStore()
                }
                Diagnostics.record("chat", "SEND_CANCELLED", "tx=${tx.id}")
                // REG-07-02: a new turn may already own the composer after a
                // control-path Stop consumed this transaction. Its banner and
                // state must survive this late continuation.
                if (sendCoordinator.transaction(tx.id) != null) {
                    failSend(
                        "Cancelled",
                        "The reply was cancelled. The message is kept — tap Retry to generate a reply.",
                        ::retryLastSend,
                    )
                }
                throw t
            } catch (t: Throwable) {
                sendCoordinator.conclude(tx.id, SendStage.FAILED)
                Diagnostics.record("chat", "SEND_FAILED", "tx=${tx.id} ${Diagnostics.describeFailure(t)}")
                if (sendCoordinator.transaction(tx.id) != null) {
                    failSend(
                        "Preparation",
                        "${EngineInitState.readable(t)} The message is kept — tap Retry.",
                        ::retryLastSend,
                    )
                }
            } finally {
                // Only the turn that still owns its transaction may clear the
                // composer or end the turn. A control-path Stop already did it,
                // and a newer turn may be running now.
                if (sendCoordinator.transaction(tx.id) != null) {
                    pendingSendMessageId = null
                    sendCoordinator.consume(tx.id)
                    endTurn()
                }
            }
        }
        activeSendJob = job
        job.invokeOnCompletion { if (activeSendJob === job) activeSendJob = null }
        return true
    }

    /** A stored query exists only for a turn whose Search toggle was enabled. */
    private suspend fun fetchSearch(query: String): List<SearchResult> {
        if (!com.littlebit.chat.BuildConfig.WEB_SEARCH || query.isBlank()) return emptyList()
        try {
            uiNow { searchQuery = query }
            return withContext(Dispatchers.IO) {
                Search.fetch(query, settings.searchProvider, settings.searxUrl)
            }
        } finally {
            ui { searchQuery = "" }
        }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        // A busy refusal is reported by SendGuard, never dropped here.
        input = text
        send()
    }

    /**
     * STAB-00-D/F: retries the reply for the last accepted user message without
     * appending it again. The composer banner's Retry action calls this.
     */
    fun retryLastSend() {
        if (busy) {
            failSend("Retry", "Wait for the current task to finish, then retry.")
            return
        }
        val index = currentMessages.indexOfLast { it.role == "user" }
        if (index < 0) {
            failSend("Retry", "There is no user message to retry.")
            return
        }
        if (index != currentMessages.lastIndex) {
            failSend("Retry", "A newer turn exists. Use Regenerate on that message instead.")
            return
        }
        val user = currentMessages[index]
        if (!engine.isLoaded && !(cloudMode && cloudSupported) && !pocketReady()) {
            failSend("Retry", "Load a model, or load a Pocket Station model, then retry.")
            return
        }
        chatError = null
        chatErrorStage = null
        chatErrorRetry = null
        Diagnostics.record("chat", "SEND_RETRY", "index=$index")
        if (cloudMode && cloudSupported) {
            // The accepted user message is already committed: regenerate only
            // the reply instead of appending a duplicate turn.
            sendCloud(user.visibleContent, replaceFrom = null, appendUser = false)
            return
        }
        invalidateDraft()
        regenerateAssistant(
            userIndex = index,
            targetSessionId = currentSession?.id,
            targetMessageId = null,
            user = user,
        )
    }

    @Volatile private var stopRequested = false
    @Volatile private var sendAcceptedAtMs = 0L

    /** REG-02: true only while a blocking native generate call is on the stack. */
    @Volatile private var nativeCallActive = false
    @Volatile private var nativeReturnedAtMs = 0L

    /** The accepted Send whose turn is still on the inference path. */
    @Volatile private var activeTurnId = 0L

    /**
     * REG-07-02: the coroutine that owns the accepted Send. It is cancelled on
     * the control path so a Stop never has to queue behind a native owner that
     * is blocking the inference dispatcher.
     */
    private var activeSendJob: Job? = null

    fun stopGeneration() {
        val active = sendCoordinator.active()
        val stage = active?.stage
        val tx = active?.id ?: activeTurnId
        // STAB-00-B/D: a rapid second tap on the Send button must not cancel the
        // turn it just accepted. Stop is armed once preparation has had a
        // moment, or as soon as the reply is actually generating/finalizing.
        if (stage != null && !stage.terminal && stage != SendStage.GENERATING &&
            stage != SendStage.FINALIZING &&
            android.os.SystemClock.elapsedRealtime() - sendAcceptedAtMs < STOP_ARM_DELAY_MS
        ) {
            Diagnostics.record("chat", "STOP_IGNORED", "tx=$tx stage=$stage double-tap guard")
            return
        }
        // REG-07-02: a transaction that has not reached native work is released
        // on the control path. On the device a Stop behind a native KV write
        // waited 7.1 s / 6.0 s for the inference dispatcher to free up.
        if (active != null && !nativeCallActive &&
            (stage == SendStage.PENDING || stage == SendStage.PREPARING ||
                stage == SendStage.WAITING_FOR_ENGINE || stage == SendStage.FORMATTING)
        ) {
            stopRequested = true
            // owner=CHAT covers a generation that started between the active
            // check and this line; the native stop flag then aborts it.
            if (activeOwner == EngineOwner.CHAT || activeOwner == EngineOwner.NONE) {
                runCatching { engine.stop() }
            }
            Diagnostics.record(
                "chat",
                "STOP_WAITING",
                "tx=${active.id} stage=$stage owner=$activeOwner",
            )
            if (sendCoordinator.cancelWaiting(active.id)) {
                activeSendJob?.cancel()
                activeSendJob = null
                activeTurnId = 0L
                pendingSendMessageId = null
                isStopping = false
                Diagnostics.record("chat", "CANCELLED", "tx=${active.id} stage=$stage control=1")
                failSend(
                    "Cancelled",
                    "Send cancelled while it waited for the engine. The message is kept — tap Retry.",
                    ::retryLastSend,
                )
                endTurn()
                return
            }
            // Generation won the transition. Its own coroutine still owns finalization.

        }

        stopRequested = true
        isStopping = true
        // Only the operation that is actually running may be stopped. A stale
        // stop must never cancel the generation that replaced it.
        if (activeOwner == EngineOwner.CHAT || activeOwner == EngineOwner.NONE) {
            engine.stop()
        }
        if (pocketTurnActive) {
            // Cooperative: the SDK aborts the native request and still emits a
            // terminal Cancelled event with the tokens produced so far.
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { pocketClient.cancelGeneration() }
        }
        cloudJob?.cancel()
        Diagnostics.record(
            "chat",
            "STOP_REQUESTED",
            "tx=$tx stage=${stage ?: SendStage.IDLE} owner=$activeOwner native=$nativeCallActive",
        )
        // REG-02: a Stop that arrives after the native call returned is not a
        // native cancellation. Record that accurately instead of reporting a
        // slow stop; only the safe finalization path remains.
        if (!nativeCallActive && stage == SendStage.FINALIZING) {
            val finalizingMs = nativeReturnedAtMs.takeIf { it > 0L }
                ?.let { android.os.SystemClock.elapsedRealtime() - it } ?: -1L
            Diagnostics.record("chat", "STOP_AFTER_NATIVE", "tx=$tx finalizingMs=$finalizingMs")
        }
    }

    fun removeMessage(index: Int) {
        if (busy || index !in currentMessages.indices) return
        invalidateDraft()
        currentMessages.removeAt(index)
        syncActiveToStore()
    }
    fun resend(index: Int, replacement: String): Boolean {
        if (busy) {
            failSend("Resend", "Wait for the current task to finish, then resend.")
            return false
        }
        if (currentMessages.getOrNull(index)?.role != "user") {
            failSend("Resend", "That message is no longer available to resend.")
            return false
        }
        if (replacement.isBlank()) {
            failSend("Resend", "The message is empty.")
            return false
        }
        if (!isLoaded && !(cloudMode && cloudSupported) && !pocketReady()) {
            failSend("Resend", "Load a model or a Pocket Station model before resending a message.")
            return false
        }
        // VIS-07: an edited visual prompt keeps its photo. Resending used to
        // drop the attachment and silently send a text-only turn instead.
        val priorImage = currentMessages[index].imagePath
        val previousInput = input
        input = replacement
        val started = sendFrom(index, storedImage = priorImage)
        if (!started) {
            input = previousInput
            return false
        }
        invalidateDraft()
        clearAttachment()
        return true
    }

    fun regenerate(index: Int) {
        if (busy) {
            failSend("Regenerate", "Wait for the current task to finish, then regenerate.")
            return
        }
        if (index !in currentMessages.indices || index != currentMessages.lastIndex) {
            failSend("Regenerate", "Only the newest reply can be regenerated.")
            return
        }
        val target = currentMessages[index]
        if (target.role == "user") {
            resend(index, target.content)
            return
        }
        val userIndex = currentMessages.subList(0, index).indexOfLast { it.role == "user" }
        if (userIndex < 0) return
        val user = currentMessages[userIndex]
        if (cloudMode && cloudSupported) {
            sendCloud(user.content, replaceFrom = null, replaceIndex = index)
            return
        }
        if (!engine.isLoaded) {
            failSend("Regenerate", "Load a model before regenerating a reply.")
            return
        }
        invalidateDraft()
        clearAttachment()
        regenerateAssistant(
            userIndex = userIndex,
            targetSessionId = currentSession?.id,
            targetMessageId = target.id,
            user = user,
        )
    }

    /**
     * VIS-03: regenerate and continue replay the same turn, so they must hand
     * the engine the image that turn was grounded in - the user's own
     * attachment, or the newest earlier one the text turn would re-attach.
     */
    private fun visionFor(user: ChatMessage, prior: List<ChatMessage>): String? {
        if (!engine.isLoaded || !engine.supportsVision()) return null
        return user.imagePath ?: followUpImage(prior)
    }

    /**
     * VIS-04: the image a plain text turn may re-attach, or null.
     *
     * Only the immediately preceding user turn counts as a visual follow-up.
     * Re-attaching an older image to every later message kept re-encoding it
     * forever, on unrelated topics, and defeated text KV-cache reuse.
     */
    private fun followUpImage(prior: List<ChatMessage>): String? {
        if (!engine.isLoaded || !engine.supportsVision()) return null
        val previousUser = prior.lastOrNull { it.role == "user" } ?: return null
        // An assistant turn in between still counts as the same exchange; only
        // moving on to another user turn ends the follow-up window.
        return previousUser.imagePath
    }

    private fun regenerateAssistant(
        userIndex: Int,
        targetSessionId: String?,
        targetMessageId: String?,
        user: ChatMessage,
    ) {
        val session = currentSession
        val storedPrior = session?.let { chatSession ->
            val userOrdinal = chatSession.oldestOrdinal + userIndex
            store.messagesBefore(chatSession.id, userOrdinal)
        }.orEmpty()
        val prior = storedPrior.ifEmpty { currentMessages.take(userIndex) }
        stopRequested = false
        regeneratingMessageId = targetMessageId
        if (settings.notifyGeneration) foreground("Generating…", ::stopGeneration)
        isGenerating = true
        viewModelScope.launch {
            try {
                cancelPrewarmAndWait()
                withContext(inference) {
                    engineMutex.withLock {
                        val owner = claimEngine(EngineOwner.CHAT)
                        if (owner == null) {
                            ui { chatError = ENGINE_BUSY }
                            return@withLock
                        }
                        try {
                            if (stopRequested) return@withLock
                            val query = user.searchQuery.takeIf { com.littlebit.chat.BuildConfig.WEB_SEARCH }.orEmpty()
                            val image = visionFor(user, prior)
                            val textRound = image == null && query.isBlank()
                            val expression = if (textRound && settings.toolUse && settings.calculator) {
                                LocalToolTurn.calculatorExpression(user.content)
                            } else null
                            val fixedReply = when {
                                image == null && settings.calculator && user.content.startsWith("/calc ") ->
                                    explicitCalculation(user.content)
                                image == null && com.littlebit.chat.BuildConfig.OFFLINE &&
                                    LocalToolTurn.requiresLiveData(user.content) -> LocalToolTurn.OFFLINE_ANSWER
                                else -> null
                            }
                            val results = fetchSearch(query)
                            var includedResults = emptyList<SearchResult>()
                            val prompt = if (fixedReply != null) "" else formatPrompt(
                                user.content, prior, user.fast, searchResults = results,
                                onSourcesUsed = { includedResults = it },
                                offerTools = expression != null,
                            )
                            if (fixedReply == null && query.isBlank() && image == null) tryWarmKvCache(prior)
                            val result = generateReply(
                                prompt = prompt,
                                draft = null,
                                targetSessionId = targetSessionId,
                                targetMessageId = targetMessageId,
                                appendContinuation = false,
                                sources = includedResults.map { it.url },
                                sourceTitles = includedResults.associate { it.url to it.title },
                                searched = query,
                                visionImage = image,
                                toolRound = if (textRound) LocalToolRound(expression) { instruction ->
                                    formatPrompt(user.content, prior, user.fast, privateInstruction = instruction)
                                } else null,
                                fixedAnswer = fixedReply,
                            )
                            if (result.output.isBlank() && !result.isStopped) {
                                failSend("Empty reply", "The message is kept. Try generating a reply again.", ::retryLastSend)
                            }
                        } finally {
                            releaseEngine(owner)
                        }
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                failSend("Regenerate", EngineInitState.readable(t), ::retryLastSend)
            } finally { endTurn() }
        }
    }

    /** Steps the visible swipe of the reply at [index]. */
    fun prevVariant(index: Int) = shiftVariant(index, -1)

    fun nextVariant(index: Int) = shiftVariant(index, 1)

    private fun shiftVariant(index: Int, delta: Int) {
        if (busy || index !in currentMessages.indices) return
        val shifted = currentMessages[index].withVariantShift(delta)
        if (shifted === currentMessages[index]) return
        currentMessages[index] = shifted
        syncActiveToStore()
    }

    /** Shows one stored swipe of the reply at [index]. */
    fun selectVariant(index: Int, variant: Int) {
        if (busy || index !in currentMessages.indices) return
        val selected = currentMessages[index].withVariantAt(variant)
        if (selected === currentMessages[index]) return
        currentMessages[index] = selected
        syncActiveToStore()
    }

    /** Rewrites the message at [index] in place, keeping its swipe history. */
    fun editMessage(index: Int, content: String): Boolean {
        if (busy || index !in currentMessages.indices || content.isBlank()) return false
        val trimmedContent = content.trim().ifBlank { return false }
        val edited = currentMessages[index].withEditedContent(trimmedContent)
        if (edited == currentMessages[index]) return true
        currentMessages[index] = edited
        invalidateDraft()
        syncActiveToStore()
        return true
    }

    /**
     * Rewrites one message identified by id, not by the index the sheet captured.
     *
     * A committed reply can trim the leading loaded rows, which shifts every turn
     * after it down one index. Resolving the id at Save time keeps the edit on the
     * turn the user opened, and refuses when that turn is no longer loaded.
     */
    fun editMessageById(id: String, content: String): Boolean {
        val index = currentMessages.indexOfFirst { it.id == id }
        if (index < 0) return false
        return editMessage(index, content)
    }

    /**
     * Folds older turns into the session's rolling summary.
     *
     * Runs only when the engine is idle. A blank or failed result leaves the
     * stored notes untouched, and the KV prefix is dropped so the next turn
     * re-prefills with the new summary block.
     */
    fun summarizeChat(force: Boolean = false) {
        val session = currentSession ?: return
        if (!force && !settings.autoSummarize) return
        // CTX-03: every refusal names itself instead of returning silently.
        ChatSummary.compactionBlocker(
            loaded = isLoaded,
            summarizing = summarizing,
            engineBusy = isGenerating || benchmarking || studioBusy || loadProgress >= 0f,
        )?.let { reason ->
            chatError = reason
            return
        }
        val stored = store.allMessages(session.id)
        val foldSelection = ChatSummary.selectIncrementalFold(stored, session.summarizedUntilOrdinal)
        val turns = foldSelection.turns.map { it.copy(content = it.visibleContent) }
        if (turns.isEmpty()) {
            if (force) chatError = "Nothing older to fold yet — the newest turns always stay verbatim."
            return
        }
        needsCompaction.remove(session.id)
        // The chat stays busy until the fold is persisted or abandoned, so it
        // cannot be deleted while the write is in flight.
        summarizing = true
        val job = viewModelScope.launch(inference) {
            try {
                engineMutex.withLock {
                    val owner = claimEngine(EngineOwner.COMPACTION)
                    if (owner == null) {
                        ui { chatError = ENGINE_BUSY }
                        return@withLock
                    }
                    try {
                    if (!engine.isLoaded) {
                        ui { chatError = NO_MODEL_FOR_SUMMARY }
                        return@withLock
                    }
                    // CTX-02: the summarizer only ever sees 70 % of the window, so
                    // the request itself cannot overflow and lose the fold.
                    val selected = ChatSummary.fitTurnsToBudget(
                        turns = turns,
                        budget = ChatSummary.inputBudget(capacity),
                        promptFor = { folded ->
                            ChatSummary.buildSummaryPrompt(session.summaryText.orEmpty(), folded)
                        },
                        tokenSize = { text -> engine.promptSize(text) },
                    )
                    if (selected.isEmpty()) {
                        ui { chatError = COMPACTION_FAILED }
                        return@withLock
                    }
                    val prompt = ChatSummary.buildSummaryPrompt(session.summaryText.orEmpty(), selected)
                    val params = samplingParams(SUMMARY_MAX_TOKENS).copy(
                        sampler = settings.samplerConfig.copy(temperature = SUMMARY_TEMPERATURE),
                    )
                    val produced = StringBuilder()
                    val result = engine.generate(prompt, params, { _, _ -> }) { piece ->
                        if (produced.length < ChatSummary.MAX_SUMMARY_CHARS) produced.append(piece)
                    }
                    val nextUntil = if (selected.size >= turns.size) {
                        foldSelection.nextFoldedCount
                    } else {
                        (session.summarizedUntilOrdinal.coerceAtLeast(0) + selected.size)
                            .coerceAtMost(foldSelection.nextFoldedCount)
                    }
                    currentCoroutineContext().ensureActive()
                    if (result.status >= 0 && produced.isNotBlank()) {
                        // A fold cancelled after the native call returned is dropped:
                        // Cancel promises that the stored notes are unchanged.
                        if (summarizing && store.setSummary(session, produced.toString(), nextUntil)) {
                            // The summary is now part of the system prompt.
                            cacheSession = null
                            invalidateDraft()
                            ui {
                                contextNotice = "Folded ${selected.size} older turns into memory."
                            }
                        }
                    } else if (summarizing) {
                        // Dropping this silently was the CTX-02 defect.
                        ui { chatError = COMPACTION_FAILED }
                    }
                    } finally {
                        releaseEngine(owner)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A refused or failed summary must never break the chat, but it
                // must be visible: the banner names the failure, the trace keeps
                // the reason.
                Diagnostics.record("chat", "COMPACTION_FAILED", EngineInitState.readable(e).take(160))
                ui { chatError = COMPACTION_FAILED }
            } finally {
                ui {
                    summarizing = false
                    summaryJob = null
                }
            }
        }
        summaryJob = job
        job.invokeOnCompletion { if (summaryJob === job) summaryJob = null }
    }

    /**
     * Stops a running fold and resets the UI immediately.
     *
     * The native generate is a blocking call, so [LlamaEngine.stop] is what
     * actually returns it; the coroutine cancel covers the queued case.
     */
    fun cancelCompaction() {
        if (!summarizing) return
        // Only a fold may be stopped from here.
        if (activeOwner == EngineOwner.COMPACTION || activeOwner == EngineOwner.NONE) {
            runCatching { engine.stop() }
        }
        summaryJob?.cancel()
        summaryJob = null
        summarizing = false
        contextNotice = "Compaction cancelled — older turns were preserved."
    }

    // ------------------------------------------------------------- prompt lab
    /** One side of a Prompt Lab A/B comparison (FEAT-03). */
    data class LabRun(
        val label: String,
        val output: String = "",
        val ttftMs: Double = 0.0,
        val tokensPerSec: Double = 0.0,
        val tokens: Int = 0,
        val error: String? = null,
    )

    var labRunA by mutableStateOf<LabRun?>(null)
        private set
    var labRunB by mutableStateOf<LabRun?>(null)
        private set

    /** REG-04: the lab's own error channel. Ordinary chat errors stay separate. */
    var labError by mutableStateOf<String?>(null)
        private set

    /** "A", "B" or "Cancelling…" while the run owns the engine. */
    var labStage by mutableStateOf("")
        private set

    /** Set by Cancel; cleared when the native call has actually returned. */
    @Volatile private var labCancelRequested = false

    /**
     * Runs [prompt] twice — sampler [presetA], then [presetB] — on the loaded
     * model and reports TTFT, decode speed and token count for each.
     *
     * The active chat is untouched: the prompt is formatted as a fresh one-turn
     * conversation and nothing is written to the store. Sequential on purpose,
     * because only one generate may own llama.cpp at a time.
     */
    fun runPromptLab(prompt: String, presetA: SamplerPreset, presetB: SamplerPreset) {
        if (labRunning) {
            labError = "A Prompt Lab run is already going. Cancel it first."
            return
        }
        val text = prompt.trim()
        if (!isLoaded) {
            labError = "Load a model to run the Prompt Lab."
            return
        }
        if (text.isEmpty()) {
            labError = "Type a test prompt first."
            return
        }
        // REG-04: name the owner that is actually in the way, in the lab's own
        // banner. The engine is never shared with another native operation.
        val blocker = when {
            isGenerating -> "A reply is still streaming. Tap Stop, then run the lab."
            summarizing -> "Older turns are folding into memory. Cancel it, then run the lab."
            benchmarking -> "A benchmark is running. Wait for it to finish, then run the lab."
            studioBusy -> "Image Studio is still rendering. Finish or cancel it, then run the lab."
            loadProgress >= 0f -> "A model is still loading. Wait for it to finish, then run the lab."
            ramWarning != null -> "The RAM warning is open. Choose how to load the model, then run the lab."
            else -> null
        }
        if (blocker != null) {
            labError = blocker
            return
        }
        // A valid run clears whatever the previous refusal said.
        labError = null
        labStage = "A"
        labRunning = true
        labRunA = null
        labRunB = null
        labCancelRequested = false
        val operation = Diagnostics.startOperation("lab")
        viewModelScope.launch(inference) {
            try {
                engineMutex.withLock {
                    val owner = claimEngine(EngineOwner.PROMPT_LAB)
                    if (owner == null) {
                        ui { labError = ENGINE_BUSY }
                        return@withLock
                    }
                    try {
                    cancelPrewarmAndWait()
                    // The chat's KV state must not bias either side, and the
                    // lab's state must never be reused by the chat afterwards.
                    invalidateDraft()
                    cacheSystem = null
                    val formatted = engine.formatChat(
                        settings.systemPrompt,
                        listOf("user" to text),
                        thinking = settings.thinkingBudget != "Off",
                    )
                    suspend fun measure(preset: SamplerPreset, side: String): LabRun {
                        // Same prompt and same empty cache for both sides: the
                        // comparison must be about the sampler preset only.
                        engine.reset()
                        Diagnostics.record(
                            operation,
                            "LAB_RUN_STARTED",
                            "side=$side preset=${preset.id}",
                        )
                        val params = SamplingParams(
                            sampler = preset.config,
                            maxTokens = minOf(settings.maxTokens, LAB_MAX_TOKENS),
                            thinkingBudget = -1,
                            stopStrings = settings.stopStrings.lines()
                                .filter { it.isNotBlank() }
                                .take(8),
                        )
                        val builder = StringBuilder()
                        val result = engine.generate(formatted, params, { _, _ -> }) { piece ->
                            builder.append(piece)
                        }
                        val metrics = engine.metrics()
                        val body = builder.toString().trim()
                        Diagnostics.record(
                            operation,
                            "LAB_RUN_FINISHED",
                            "side=$side status=${result.status} tokens=${result.tokens}",
                        )
                        return if (result.status >= 0) {
                            LabRun(preset.label, body, metrics[0], result.tokensPerSec, result.tokens)
                        } else {
                            LabRun(
                                label = preset.label,
                                output = body,
                                ttftMs = metrics[0],
                                tokens = result.tokens,
                                error = when {
                                    result.isStopped -> "Cancelled."
                                    else -> result.error ?: "Generation stopped."
                                },
                            )
                        }
                    }
                    val first = measure(presetA, "A")
                    uiNow { labRunA = first }
                    if (labCancelRequested) return@withLock
                    uiNow { labStage = "B" }
                    val second = measure(presetB, "B")
                    uiNow { labRunB = second }
                    } finally {
                        // The context now holds lab tokens, never the chat's.
                        invalidateDraft()
                        cacheSystem = null
                        releaseEngine(owner)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Diagnostics.record(operation, "LAB_FAILED", Diagnostics.describeFailure(e))
                ui { labError = "Prompt Lab failed: ${EngineInitState.readable(e)}" }
            } finally {
                ui {
                    labRunning = false
                    labStage = ""
                    labCancelRequested = false
                }
            }
        }
    }

    /**
     * REG-04: asks the lab's own native call to stop without dropping ownership.
     *
     * The job, the engine mutex and the [EngineOwner.PROMPT_LAB] claim are kept
     * until `engine.generate` returns; only then does the run's finally clear
     * `labRunning`. A new run therefore cannot overlap the call being cancelled.
     */
    fun cancelPromptLab() {
        if (!labRunning || labCancelRequested) return
        labCancelRequested = true
        labStage = "Cancelling…"
        Diagnostics.record("chat", "LAB_CANCEL_REQUESTED", "")
        if (activeOwner == EngineOwner.PROMPT_LAB || activeOwner == EngineOwner.NONE) {
            runCatching { engine.stop() }
        }
    }

    /** Context usage as a whole percentage; 0 when the window is unknown. */
    fun contextUsagePercent(): Int =
        if (capacity <= 0) 0 else ((used.toLong() * 100L) / capacity).toInt().coerceIn(0, 100)

    /**
     * CTX-04: offer "Compact chat" from the chat screen once the window is 60 %
     * full, in addition to the Settings entry.
     */
    val canCompactNow: Boolean
        get() = isLoaded && !busy && capacity > 0 && contextUsagePercent() >= COMPACT_OFFER_PERCENT

    /** Auto-summarization check, called once a turn finishes. */
    private fun maybeSummarize() {
        if (!settings.autoSummarize || busy) return
        if (!ChatSummary.shouldSummarize(used, capacity)) return
        if (!isLoaded) {
            // CTX-03: deferred, not forgotten. The chat screen offers the fold
            // again once a model is loaded; raw turns stay untouched meanwhile.
            currentSession?.takeIf { !needsCompaction.contains(it.id) }?.let { needsCompaction.add(it.id) }
            contextNotice =
                "Context is ${contextUsagePercent()}% full. Load a model to compact older turns."
            return
        }
        summarizeChat(force = true)
    }

    private companion object {
        /** Summaries are capped so one generation cannot run for the whole turn budget. */
        const val SUMMARY_MAX_TOKENS = 512
        val SUMMARY_TEMPERATURE = 0.2

        /** Usage at which the chat screen offers a one-tap compact (CTX-04). */
        const val COMPACT_OFFER_PERCENT = 60

        /** Prompt Lab answers are deliberately short so A/B stays quick. */
        const val LAB_MAX_TOKENS = 160


        const val NO_MODEL_FOR_SUMMARY = ChatSummary.NO_MODEL_MESSAGE
        const val COMPACTION_FAILED = "Context compaction failed — older turns were preserved."
        const val ENGINE_BUSY = "Another engine is still using the device memory. " +
            "Wait for it to finish, then try again."

        /** Author's Note cap, generous enough for real editorial placement. */
        const val MAX_NOTE_CHARS = 8 * 1024

        /** How long a GGUF load waits for a cancelled native image render to exit. */
        const val STUDIO_RELEASE_TIMEOUT_MS = 8_000L

        /** IMG-00: grace period before a Cancel releases the UI unconditionally. */
        const val CANCEL_RELEASE_TIMEOUT_MS = 6_000L

        /** Bounded wait for a cancelled speculative pre-warm to leave native. */
        const val PREWARM_ACK_TIMEOUT_MS = 8_000L

        /** A second tap this soon after Send is a double-tap, not a Stop. */
        const val STOP_ARM_DELAY_MS = 600L
    }
    fun continueReply(index: Int) {
        if (busy || !isLoaded || index != currentMessages.lastIndex) return
        val previous = currentMessages.getOrNull(index) ?: return
        val user = currentMessages.getOrNull(index - 1) ?: return
        if (!previous.cutOff || user.role != "user") return
        val targetSessionId = currentSession?.id
        val targetMessageId = previous.id
        stopRequested = false
        if (settings.notifyGeneration) foreground("Generating…", ::stopGeneration)
        isGenerating = true
        viewModelScope.launch(inference) {
            try {
                cancelPrewarm()
                engineMutex.withLock {
                    val owner = claimEngine(EngineOwner.CHAT)
                    if (owner == null) {
                        ui { chatError = ENGINE_BUSY }
                        return@withLock
                    }
                    try {
                        val session = currentSession
                        val userOrdinal = session?.oldestOrdinal?.plus(index - 1)
                        val storedPrior = session?.let { chatSession ->
                            userOrdinal?.let { store.messagesBefore(chatSession.id, it) }
                        }.orEmpty()
                        val prior = storedPrior.ifEmpty { currentMessages.take(index - 1) }
                        val prompt = formatPrompt(user.content, prior, user.fast, previous.visibleContent)
                        generateReply(
                            prompt = prompt,
                            draft = null,
                            seed = previous.visibleContent,
                            targetSessionId = targetSessionId,
                            targetMessageId = targetMessageId,
                            appendContinuation = true,
                            visionImage = visionFor(user, prior),
                        )
                    } finally {
                        releaseEngine(owner)
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                failSend("Continue", EngineInitState.readable(t), ::retryLastSend)
            } finally { endTurn() }
        }
    }
    private fun endTurn() {
        val turn = activeTurnId
        if (turn != 0L && sendAcceptedAtMs > 0L) {
            Diagnostics.record(
                "chat",
                "TURN_COMPLETED",
                "tx=$turn ms=${android.os.SystemClock.elapsedRealtime() - sendAcceptedAtMs}",
            )
        }
        activeTurnId = 0L
        finishForeground()
        ui {
            regeneratingMessageId = null
            isStopping = false
            thinkingStartMs = 0L
            coalescer.reset()
            publishStream("")
            streamActive = false
            isPrefilling = false
            isGenerating = false
            scheduleIdleUnload()
            // Only folds history at the context threshold; a no-op otherwise.
            maybeSummarize()
            if (newChatAfterTurn) {
                newChatAfterTurn = false
                viewModelScope.launch { createChat() }
            }
        }
    }

    // Called with the engine mutex. Trim whole oldest turns in the inference
    // prompt only; the complete conversation remains available in history.
    private fun formatPrompt(
        userText: String,
        prior: List<ChatMessage> = currentMessages.toList(),
        fast: Boolean = fastMode || settings.thinkingBudget == "Off",
        tail: String = "",
        searchResults: List<SearchResult> = emptyList(),
        onSourcesUsed: (List<SearchResult>) -> Unit = {},
        offerTools: Boolean = false,
        privateInstruction: String = "",
    ): String {
        var includedResults = searchResults
        var workingPrior = prior.toMutableList()
        var effectiveUser = userText
        var trimmed = false
        var truncated = false
        var includeRetrieval = true
        var lastPlanned: com.littlebit.chat.data.prompt.ContextPlanner.PlannedContext? = null
        val budget = com.littlebit.chat.data.PromptBudget.promptBudget(capacity)
        while (true) {
            val assembled = assembleForTurn(
                userText = SearchPrompts.withResults(effectiveUser, includedResults),
                prior = workingPrior,
                fast = fast,
                grounded = includedResults.isNotEmpty(),
                includeRetrieval = includeRetrieval,
                // A grounded search turn has its own result contract; keep the
                // tool protocol off it.
                offerTools = offerTools && includedResults.isEmpty(),
                privateInstruction = privateInstruction,
                useEngineTokenizer = !nativeCallActive,
                onPlanned = { lastPlanned = it },
                modelDefaultRenderer = { sys, turns ->
                    if (engine.isLoaded && !pocketReady()) {
                        engine.formatChat(sys, turns.map { it.role to it.content }, thinking = !fast)
                    } else {
                        // The distributed SDK exposes no tokenizer or GGUF
                        // template. A model-default turn therefore uses the
                        // app's ChatML renderer; an explicit Chat Template in
                        // Prompt & Samplers overrides it without native code.
                        // It is chosen regardless of a locally loaded model so
                        // the distributed prompt never depends on which local
                        // weights happen to be loaded.
                        ChatTemplate.CHATML.render(sys, turns)
                    }
                },
            )
            val prompt = assembled.text + tail
            // A distributed session owns its tokenizer; without a local model
            // the estimate is the only budget signal available.
            val size = if (pocketReady()) {
                TokenEstimator.estimate(prompt).coerceAtLeast(1)
            } else {
                engine.promptSize(prompt)
            }
            // STAB-00-F: a native tokenizer that returns no tokens must fail
            // loudly instead of passing the budget check with a bogus zero.
            check(size > 0) {
                "Tokenizer returned no tokens for this turn. Reload the model, then retry."
            }
            val planned = lastPlanned
            if (planned != null && planned.droppedHistoryTurns > 0) {
                trimmed = true
            }
            if (size <= budget) {
                val alloc = com.littlebit.chat.data.PromptBudget.allocation(
                    capacity,
                    promptTokens = size,
                    noteTokens = 0,
                    historyTokens = 0,
                )
                val replyReserve = alloc.output
                val retrievalCount = planned?.retrievedTurns?.size ?: 0
                ui {
                    contextNotice = when {
                        truncated ->
                            "This message was truncated to fit the $capacity-token context window."
                        trimmed && retrievalCount > 0 ->
                            "Kept recent turns + $retrievalCount lexical matches inside the $capacity-token window " +
                                "($replyReserve tokens reserved)."
                        trimmed ->
                            "Older turns were trimmed to fit the $capacity-token context window " +
                                "($replyReserve tokens reserved for the reply)."
                        else -> null
                    }
                }
                Diagnostics.record(
                    "context",
                    "CONTEXT_PLANNED",
                    "cap=$capacity prompt=$size reserve=$replyReserve notes=${planned?.notes?.size ?: 0} " +
                        "lore=${planned?.loreMatches?.size ?: 0} kept=${planned?.history?.size ?: 0} " +
                        "retrieved=$retrievalCount mode=${planned?.retrievalMode?.name ?: "NONE"}",
                )
                val atDepthSignature = assembled.turns
                    .filter { it.role == "system" }
                    .joinToString("\n") { it.content }
                val contextSignature = PromptAssembler.hash(
                    systemPrompt = "${assembled.system}\n--depth--\n$atDepthSignature\n--proj--\n${projectorIdentity()}",
                    lore = emptyList(),
                    authorNote = authorNote,
                    summary = currentSession?.summaryText.orEmpty(),
                    history = emptyList(),
                    userText = settings.thinkingBudget,
                    fast = fast,
                    template = settings.chatTemplate,
                    customTemplate = settings.customTemplate,
                )
                if (
                    trimmed ||
                    size >= capacity - 128 ||
                    cacheSession != currentSession?.id ||
                    cacheSystem != assembled.system ||
                    cacheContextSignature != contextSignature
                ) {
                    engine.reset()
                }
                cacheSession = currentSession?.id
                cacheSystem = assembled.system
                cacheContextSignature = contextSignature
                cachePromptHash = assembled.promptHash
                onSourcesUsed(includedResults)
                return prompt
            }
            if (includeRetrieval && (planned?.retrievedTurns?.isNotEmpty() == true)) {
                includeRetrieval = false
                continue
            }
            val candidateHistory = planned?.history ?: workingPrior
            if (candidateHistory.isNotEmpty()) {
                val dropped = candidateHistory.toMutableList()
                dropped.removeAt(0)
                while (dropped.isNotEmpty() && dropped.first().role != "user") {
                    dropped.removeAt(0)
                }
                workingPrior = dropped
                trimmed = true
                continue
            }
            // Drop whole excerpts so every displayed source actually reached the model.
            if (includedResults.size > 1) {
                includedResults = includedResults.dropLast(1)
                continue
            }
            // Nothing older is left to drop, so shrink the turn itself. This used
            // to throw a raw "exceeds the loaded context" error, which the
            // composer showed as nothing at all (CTX-01).
            val fitted = if (truncated) {
                null
            } else {
                fitUserTurn(effectiveUser, fast, tail, budget, includedResults)
            }
            requireNotNull(fitted) {
                "This message does not fit the $capacity-token context. Shorten it or reload with a larger context."
            }
            effectiveUser = fitted
            truncated = true
        }
    }

    /**
     * Longest prefix of [text] whose assembled prompt (plus the truncation marker)
     * fits [budget]. Prompt size grows with the prefix, so a binary search over
     * the measured cost finds the cut in a few tokenizer calls, and every
     * candidate returned has actually been measured.
     */
    private fun fitUserTurn(
        text: String, fast: Boolean, tail: String, budget: Int, searchResults: List<SearchResult>,
    ): String? {
        val marker = com.littlebit.chat.data.PromptBudget.TRUNCATION_MARKER
        if (text.length <= marker.length) return null
        fun fits(candidate: String): Boolean {
            val assembled = assembleForTurn(
                userText = SearchPrompts.withResults(candidate, searchResults),
                prior = emptyList(),
                fast = fast,
                grounded = searchResults.isNotEmpty(),
                modelDefaultRenderer = { sys, turns ->
                    if (engine.isLoaded && !pocketReady()) {
                        engine.formatChat(sys, turns.map { it.role to it.content }, thinking = !fast)
                    } else {
                        ChatTemplate.CHATML.render(sys, turns)
                    }
                },
            )
            val candidateText = assembled.text + tail
            val candidateSize = if (pocketReady()) {
                TokenEstimator.estimate(candidateText).coerceAtLeast(1)
            } else {
                engine.promptSize(candidateText)
            }
            return candidateSize <= budget
        }
        var low = 0
        var high = text.length
        var best: String? = null
        while (high - low > 1) {
            val mid = (low + high) / 2
            val candidate = text.take(mid) + marker
            if (fits(candidate)) {
                best = candidate
                low = mid
            } else {
                high = mid
            }
        }
        return best
    }


    private fun samplingParams(maxTokens: Int = assistantMaxTokens ?: settings.maxTokens) = SamplingParams(
        sampler = settings.samplerConfig.let { config ->
            config.copy(temperature = assistantTemperature ?: config.temperature)
        },
        maxTokens = maxTokens,
        thinkingBudget = if (fastMode) -1 else settings.thinkingBudget.toIntOrNull() ?: -1,
        stopStrings = settings.stopStrings.lines().filter { it.isNotBlank() }.take(8),
    )

    private fun updateMetrics() = ui {
        val m = engine.metrics()
        ttft = m[0]
        prefill = m[1]
        used = m[2].toInt()
        capacity = m[3].toInt()
        lastTps = m[4]
        if (isGenerating && settings.notifyGeneration && lastTps > 0) com.littlebit.chat.InferenceForegroundService.speed(getApplication(), lastTps)
    }

    // Caller owns engineMutex. Reopen SAF documents for the entire reload.
    private fun retryOnCpu() {
        val source = requireNotNull(activeModelPath)
        engine.unload()
        ui {
            modelInfo = null
            draftName = null
        }
        cacheSession = null
        refreshedFacts()
        val retryThreads = activePreset?.let { minOf(settings.threads, it.threadCap) } ?: settings.threads
        val retryBatch = activePreset?.let { minOf(settings.batch, it.batchCap) } ?: settings.batch
        fun load(path: String) = engine.loadModel(path, capacity, retryThreads, 0, retryBatch, false) {
            check(!stopRequested) { "CPU retry cancelled" }
        }
        if (!source.startsWith("content://")) {
            val loaded = load(source)
            ui { modelInfo = loaded }
            return
        }
        // The engine keeps the provider descriptor for its whole lifetime: a
        // reopened descriptor must not be closed in a `.use {}` block while the
        // model is still mapped.
        val existing = sourceFd
        if (existing != null) {
            val loaded = load(ModelPath.fromDescriptor(existing.fd))
            ui { modelInfo = loaded }
            return
        }
        val reopened = requireNotNull(
            getApplication<Application>().contentResolver.openFileDescriptor(source.toUri(), "r"),
        )
        val loaded = try {
            load(ModelPath.fromDescriptor(reopened.fd))
        } catch (t: Throwable) {
            reopened.close()
            throw t
        }
        sourceFd = reopened
        ui { modelInfo = loaded }
    }

    private suspend fun explicitCalculation(text: String): String =
        when (val decision = com.littlebit.chat.plugins.ToolCallBudget.decide("calculator", text, 0)) {
            is com.littlebit.chat.plugins.ToolCallBudget.Decision.Reject -> decision.refusal.message
            is com.littlebit.chat.plugins.ToolCallBudget.Decision.Run ->
                com.littlebit.chat.plugins.PluginRegistry.calculator.execute(decision.call.input)
        }

    private data class LocalToolRound(
        val expression: String?,
        val formatFollowUp: (String) -> String,
    )

    private suspend fun generateReply(
        prompt: String,
        draft: SpeculativeDraft?,
        seed: String = "",
        targetSessionId: String? = currentSession?.id,
        targetMessageId: String? = null,
        appendContinuation: Boolean = false,
        sources: List<String> = emptyList(),
        sourceTitles: Map<String, String> = emptyMap(),
        warm: Boolean = false,
        searched: String = "",
        /** STAB-00-D: when set, completion is refused once the turn is stale. */
        transactionId: Long? = null,
        /** Stored attachment name for a multimodal turn; null keeps the text path. */
        visionImage: String? = null,
        toolRound: LocalToolRound? = null,
        fallbackAnswer: String = "",
        fixedAnswer: String? = null,
    ): GenerateResult = kotlinx.coroutines.coroutineScope {
        fun ownsReply(): Boolean =
            (transactionId == null || sendCoordinator.isActive(transactionId)) &&
                currentSession?.id == targetSessionId
        if (!ownsReply() || stopRequested) {
            return@coroutineScope GenerateResult(GenerateResult.STATUS_STOPPED, 0, 0.0, "")
        }
        val seedText = seed + (draft?.buffer?.toString() ?: "")
        coalescer.reset(seedText)
        uiNow {
            streamActive = true
            isStopping = false
            thinkingStartMs = 0L
            lastThinkingSeconds = null
            lastThinkingOwner = null
            isPrefilling = seedText.isEmpty()
            lastTokens = draft?.tokens ?: 0
            lastTps = 0.0
            promptDecoded = false
            promptProgress = ""
            visionTurn = false
        }
        publishStream(seedText)
        // A distributed turn must not touch the local llama context: no local
        // model is necessarily loaded, and the SDK owns its own native session.
        val pocketTurn = pocketReady() && fixedAnswer == null && visionImage == null
        pocketTurnActive = pocketTurn
        if (!pocketTurn) {
            val (decodeThreads, prefillThreads) = adaptedRuntimePool()
            engine.setThreadPool(decodeThreads, prefillThreads)
        }
        var prefillReported = false
        val progress: (Int, Int) -> Unit = { done, total ->
            if (stopRequested && !pocketTurn) engine.stop()
            if (!prefillReported) {
                prefillReported = true
                Diagnostics.record("chat", "PREFILL_STARTED", "tx=$transactionId tokens=$total")
            }
            ui {
                promptDecoded = total > 0 && done == total
                promptProgress = "$done / $total tokens"
            }
        }
        val promptOpensReasoning = !appendContinuation && seed.isEmpty() && ThinkBlocks.promptStartsInReasoning(prompt)
        val output = StringBuilder()
        val reasoningBuf = StringBuilder()
        val answerBuf = StringBuilder()
        var liveThinkingSeconds: Double? = null
        val result: GenerateResult
        val limit: Int
        val nativeEnteredAt: Long
        val nativeReturnedAt: Long
        var saveJob: Job? = null
        var segmenter = StreamSegmenter.openResilient(initialInReasoning = promptOpensReasoning)
        try {
            var blockStartMs: Long? = null
            var accumulatedThinkingMs = 0L
            var activeThinkingStartUi = 0L

            fun recordSegment(seg: StreamSegmenter.Segment?, now: Long) {
                if (seg == null) return
                if (seg.reasoning.isNotEmpty()) {
                    reasoningBuf.append(seg.reasoning)
                    if (blockStartMs == null && seg.reasoning.any { !it.isWhitespace() }) {
                        blockStartMs = now
                        if (activeThinkingStartUi == 0L) {
                            activeThinkingStartUi = now
                            ui { thinkingStartMs = now }
                        }
                    }
                }
                if (seg.reasoningClosed) {
                    blockStartMs?.let { start ->
                        accumulatedThinkingMs += (now - start).coerceAtLeast(100L)
                        val totalSec = accumulatedThinkingMs / 1000.0
                        liveThinkingSeconds = totalSec
                        ui { lastThinkingSeconds = totalSec }
                    }
                    blockStartMs = null
                }
                if (seg.answer.isNotEmpty()) {
                    answerBuf.append(seg.answer)
                }
            }

            fun resetStreamPipeline(seedValue: String, closeCurrent: Boolean = true) {
                if (closeCurrent) {
                    segmenter.close()
                    segmenter = StreamSegmenter.openResilient(initialInReasoning = promptOpensReasoning)
                }
                output.setLength(0)
                output.append(seedValue)
                reasoningBuf.setLength(0)
                answerBuf.setLength(0)
                blockStartMs = null
                accumulatedThinkingMs = 0L
                activeThinkingStartUi = 0L
                liveThinkingSeconds = null
                coalescer.reset(seedValue)
                val nowReset = android.os.SystemClock.elapsedRealtime()
                if (seedValue.isNotEmpty()) {
                    recordSegment(segmenter.feed(seedValue, streaming = true), nowReset)
                }
                publishStream(
                    text = seedValue,
                    reasoning = LocalToolTurn.cleanReply(reasoningBuf.toString(), fallbackAnswer.isNotEmpty()),
                    answer = LocalToolTurn.cleanReply(answerBuf.toString(), fallbackAnswer.isNotEmpty()),
                    hasSplit = true,
                )
            }

            resetStreamPipeline(seedText, closeCurrent = false)
            var nextSave = android.os.SystemClock.elapsedRealtime() + 2000L
            val session = currentSession
            val history = currentMessages.toList()
            var pieces = 0
            val accept: (String) -> Unit = { piece ->
                if (stopRequested && !pocketTurn) engine.stop()
                output.append(piece)
                val now = android.os.SystemClock.elapsedRealtime()
                coalescer.appendAndDrainDelta(piece, now)?.let { delta ->
                    val wasFallback = segmenter.recoveredToFallback
                    val segment = segmenter.feed(delta, streaming = true)
                    if (!wasFallback && segmenter.recoveredToFallback) {
                        Diagnostics.record("chat", "STREAM_SEGMENTER_FALLBACK", "tx=$transactionId")
                    }
                    recordSegment(segment, now)
                    publishStream(
                        text = LocalToolTurn.cleanReply(output.toString(), fallbackAnswer.isNotEmpty()),
                        reasoning = LocalToolTurn.cleanReply(reasoningBuf.toString(), fallbackAnswer.isNotEmpty()),
                        answer = LocalToolTurn.cleanReply(answerBuf.toString(), fallbackAnswer.isNotEmpty()),
                        hasSplit = true,
                    )
                    ui { isPrefilling = false }
                }
                if (pieces == 0) {
                    Diagnostics.record("chat", "FIRST_TOKEN", "tx=$transactionId")
                    // REG-03: the accepted user bubble stops saying "Sending…" as
                    // soon as real assistant output is visible. The rest of the
                    // turn is finalization, not sending.
                    ui { pendingSendMessageId = null }
                }
                pieces++
                if (pieces == 1 || pieces % 8 == 0) {
                    updateMetrics()
                }
                if (now >= nextSave && targetMessageId == null && session != null &&
                    saveJob?.isActive != true && ownsReply()
                ) {
                    val partial = LocalToolTurn.cleanReply(output.toString(), fallbackAnswer.isNotEmpty())
                    if (ThinkBlocks.strip(partial).isNotBlank()) {
                        saveJob = launch(Dispatchers.IO) { persistStreamingDraft(session, history, partial) }
                    }
                    nextSave = now + 2000L
                }
            }
            limit = when {
                fixedAnswer != null -> 1
                // The SDK caps a request at 4096 tokens and owns its own
                // tokenizer, so the local engine's prompt size cannot budget it.
                pocketTurn -> (assistantMaxTokens ?: settings.maxTokens)
                    .coerceIn(1, com.littlebit.chat.pocket.POCKET_MAX_TOKENS)
                else -> outputBudget(
                    assistantMaxTokens ?: settings.maxTokens, capacity, engine.promptSize(prompt),
                )
            }
            val params = samplingParams(limit)
            // A Stop that arrived during prompt formatting / the engine wait must
            // not be lost when llama_jni resets its own flag at generation entry.
            if (stopRequested) {
                uiNow { isPrefilling = false }
                return@coroutineScope GenerateResult(
                    status = GenerateResult.STATUS_STOPPED,
                    tokens = 0,
                    tokensPerSec = 0.0,
                    output = seedText,
                )
            }
            // A Mali Vulkan driver can terminate the process instead of returning a
            // decode error. The marker is fsynced before the first native prefill and
            // removed only after the native call returns (success or clean error).
            val guardArmed = (modelInfo?.gpuLayers ?: 0) > 0
            if (guardArmed) VulkanCrashGuard.arm(getApplication<Application>().filesDir, "generate:${modelName ?: "model"}")
            nativeEnteredAt = android.os.SystemClock.elapsedRealtime()
            nativeCallActive = true
            Diagnostics.record(
                "chat",
                "NATIVE_GENERATE_ENTER",
                "tx=$transactionId warm=$warm draft=${draft != null} limit=$limit " +
                    "backend=$activeBackendLabel owner=$activeOwner",
            )
            result = try {
                when {
                    fixedAnswer != null -> {
                        accept(fixedAnswer)
                        GenerateResult(0, 0, 0.0, fixedAnswer)
                    }
                    pocketTurn -> {
                        val reply = pocketClient.generate(
                            prompt = prompt,
                            maxTokens = limit,
                            onToken = accept,
                            isCancelled = { stopRequested },
                        )
                        Diagnostics.record(
                            "chat",
                            "POCKET_STATION_RETURNED",
                            "tx=$transactionId status=${reply.status} tokens=${reply.tokens} " +
                                "ttft=${reply.ttftMs} prefill=${reply.prefillMs} reuse=${reply.reuseReason} " +
                                "workers=${pocket.paired.size}",
                        )
                        if (reply.promptTokens > 0) {
                            ui {
                                capacity = pocket.contextSize
                                used = reply.promptTokens + reply.tokens
                            }
                        }
                        GenerateResult(
                            status = if (reply.stopped) GenerateResult.STATUS_STOPPED else reply.status,
                            tokens = reply.tokens,
                            tokensPerSec = reply.tokensPerSec,
                            output = output.toString(),
                            error = reply.error,
                            timing = if (reply.tokens > 0) {
                                // The SDK reports prefill, first-token and total
                                // timings directly; nothing here is estimated.
                                com.littlebit.chat.engine.ReplyTiming(
                                    promptTokens = reply.promptTokens,
                                    promptMs = reply.prefillMs,
                                    tokens = reply.tokens,
                                    genMs = reply.totalMs,
                                    firstMs = reply.ttftMs,
                                    used = reply.promptTokens + reply.tokens,
                                    capacity = pocket.contextSize,
                                )
                            } else null,
                        )
                    }
                    visionImage != null -> {
                        ui { visionTurn = true }
                        val prepared = AttachmentStore.file(getApplication<Application>(), visionImage)?.let { stored ->
                            runCatching { VisionImagePreprocessor.prepare(stored) }
                                .onFailure { Diagnostics.record("chat", "VISION_IMAGE_FAILED", it.message ?: "decode failed") }
                                .getOrNull()
                        }
                        if (prepared == null) {
                            GenerateResult(
                                -1, 0, 0.0, output.toString(),
                                "The attached image could not be decoded. Re-attach it and try again.",
                            )
                        } else {
                            Diagnostics.record(
                                "chat", "VISION_TURN", "tx=$transactionId ${prepared.width}x${prepared.height}",
                            )
                            // T47: decode and convert stages are recorded separately, so a
                            // first-token stall on a vision turn has a cause in the log.
                            Diagnostics.record(
                                "chat", "VISION_BUDGET", com.littlebit.chat.engine.vision.MultimodalBudget
                                    .describe(prepared.width, prepared.height, prepared.decodeMs, prepared.convertMs),
                            )
                            engine.generateVision(
                                prompt, prepared.rgb, prepared.width, prepared.height, params, progress, accept,
                            )
                        }
                    }
                    draft == null -> {
                        var first = if (warm) engine.continueGenerate(params, accept) else engine.generate(prompt, params, progress, accept)
                        if (first.status < 0 && warm) {
                            // A stale/failed cache must never block the turn: reset and
                            // prefill the whole prompt exactly like a cold start.
                            engine.reset()
                            resetStreamPipeline(seed)
                            ui {
                                isPrefilling = true
                                promptDecoded = false
                            }
                            first = engine.generate(prompt, params, progress, accept)
                        }
                        val initialDecodeFailure = first.error?.startsWith("prefill_decode") == true ||
                            (first.tokens <= 1 && first.error?.startsWith("token_decode") == true)
                        if (first.status < 0 && initialDecodeFailure && !stopRequested && (modelInfo?.gpuLayers ?: 0) > 0) {
                            ui { chatError = "${first.error}. Retrying on CPU · KleidiAI." }
                            resetStreamPipeline(seed)
                            ui { isPrefilling = true }
                            retryOnCpu()
                            engine.generate(prompt, params, progress, accept)
                        } else first
                    }
                    draft.isComplete -> requireNotNull(draft.result)
                    else -> {
                        val remaining = (limit - draft.tokens).coerceAtLeast(1)
                        val continued = engine.continueGenerate(samplingParams(remaining), accept)
                        if (continued.status < 0) {
                            resetStreamPipeline(seed)
                            engine.reset()
                            engine.generate(prompt, params, progress, accept)
                        } else continued.copy(tokens = continued.tokens + draft.tokens,
                            timing = draft.result?.timing?.followedBy(continued.timing) ?: continued.timing)
                    }
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                Diagnostics.record("chat", "NATIVE_FAILED", "tx=$transactionId ${Diagnostics.describeFailure(t)}")
                GenerateResult(-1, pieces, 0.0, output.toString(), EngineInitState.readable(t))
            } finally {
                if (guardArmed) VulkanCrashGuard.clear(getApplication<Application>().filesDir)
                nativeCallActive = false
                // The distributed marker must not outlive its turn: activeBackendLabel
                // is also the KV-cache compatibility tag, so a stale "Pocket Station"
                // label would key a later local save under the wrong backend.
                pocketTurnActive = false
            }
            nativeReturnedAt = android.os.SystemClock.elapsedRealtime()
            val pendingDelta = coalescer.drainPendingDelta()
            val tailSegment = if (pendingDelta.isNotEmpty()) {
                segmenter.feed(pendingDelta, streaming = false)
            } else {
                segmenter.finish()
            }
            recordSegment(tailSegment, nativeReturnedAt)
            blockStartMs?.let { start ->
                accumulatedThinkingMs += (nativeReturnedAt - start).coerceAtLeast(100L)
                liveThinkingSeconds = accumulatedThinkingMs / 1000.0
            }
        } finally {
            segmenter.close()
        }
        nativeReturnedAtMs = nativeReturnedAt
        // REG-01/02: this is the actual end of the blocking JNI call. The old
        // GENERATION_RETURNED was logged after commit, store sync and the KV
        // save, so it could not prove where a 25 s turn really went.
        Diagnostics.record(
            "chat",
            "NATIVE_RETURNED",
            "tx=$transactionId status=${result.status} tokens=${result.tokens} " +
                "ms=${nativeReturnedAt - nativeEnteredAt} stop=$stopRequested",
        )
        // T48: one comparable profile score per measured turn, so the benchmark
        // history ranks runs instead of only listing raw numbers.
        val profileScore = com.littlebit.chat.engine.BenchmarkScore
            .of(result.tokensPerSec, result.tokens)
        Diagnostics.record(
            "bench",
            "TURN_PROFILE",
            "tx=$transactionId tps=" +
                String.format(java.util.Locale.US, "%.2f", result.tokensPerSec) +
                " tokens=${result.tokens} score=$profileScore" +
                " class=${com.littlebit.chat.engine.BenchmarkScore.label(profileScore)}",
        )
        if (stopRequested) {
            Diagnostics.record(
                "chat",
                if (result.isStopped) "STOP_ACKNOWLEDGED" else "STOP_AFTER_NATIVE",
                "tx=$transactionId status=${result.status}",
            )
        }
        transactionId?.let { sendCoordinator.advance(it, SendStage.FINALIZING) }
        saveJob?.join()
        Diagnostics.record(
            "chat",
            "DRAFT_FLUSH_JOINED",
            "tx=$transactionId ms=${android.os.SystemClock.elapsedRealtime() - nativeReturnedAt}",
        )
        if (engine.isLoaded) updateMetrics()
        val rawOutput = output.toString()
        val hasSegmentedReasoning = reasoningBuf.any { !it.isWhitespace() }
        val rawFinal = if (promptOpensReasoning && hasSegmentedReasoning &&
            !ThinkBlocks.hasMeaningfulReasoning(rawOutput)
        ) {
            "${ThinkBlocks.SHORT_OPEN}$reasoningBuf${ThinkBlocks.SHORT_CLOSE}$answerBuf"
        } else {
            rawOutput
        }
        val cleaned = LocalToolTurn.cleanReply(rawFinal, fallbackAnswer.isNotEmpty())
        val visibleAnswer = ThinkBlocks.strip(cleaned)
        var fallback = fallbackAnswer
        if (toolRound != null && result.status == 0 && visibleAnswer.isBlank() && !stopRequested && ownsReply()) {
            val controlAnswer = ThinkBlocks.strip(rawFinal)
            val followUp = LocalToolTurn.followUp(controlAnswer, toolRound.expression) { !stopRequested && ownsReply() }
            if (followUp != null && !stopRequested && ownsReply()) {
                fallback = followUp.fallback
                // The hidden instruction changes the system signature. formatPrompt resets
                // incompatible KV and builds from the original user turn and stored history.
                val followUpPrompt = try {
                    toolRound.formatFollowUp(followUp.instruction)
                } catch (error: IllegalStateException) {
                    Diagnostics.record("tools", "FOLLOW_UP_FORMAT_FAILED", "tx=$transactionId ${Diagnostics.describeFailure(error)}")
                    null
                }
                if (followUpPrompt != null && !stopRequested && ownsReply()) {
                    Diagnostics.record("tools", "FOLLOW_UP", "tx=$transactionId calculator=${fallback.isNotEmpty()}")
                    transactionId?.let { sendCoordinator.advance(it, SendStage.GENERATING) }
                    return@coroutineScope generateReply(
                        prompt = followUpPrompt,
                        draft = null,
                        targetSessionId = targetSessionId,
                        targetMessageId = targetMessageId,
                        sources = sources,
                        sourceTitles = sourceTitles,
                        searched = searched,
                        transactionId = transactionId,
                        fallbackAnswer = fallback,
                    )
                }
            }
        }
        val finalText = LocalToolTurn.visibleReply(cleaned, fallback, stopRequested || result.isStopped)
        val finalThinkingSeconds = if (hasSegmentedReasoning) {
            liveThinkingSeconds
        } else {
            null
        }
        coalescer.reset(finalText)
        publishStream(
            text = finalText,
            reasoning = if (hasSegmentedReasoning) LocalToolTurn.cleanReply(reasoningBuf.toString(), fallbackAnswer.isNotEmpty()) else "",
            answer = LocalToolTurn.cleanReply(answerBuf.toString(), fallbackAnswer.isNotEmpty()),
            hasSplit = true,
        )
        val resident = residentBytes()
        uiNow {
            if (!ownsReply()) return@uiNow
            lastTokens = result.tokens
            lastTps = result.tokensPerSec
            lastThinkingSeconds = finalThinkingSeconds
            val sameSession = currentSession?.id == targetSessionId
            val resolvedReplaced = if (sameSession && targetMessageId != null) {
                currentMessages.firstOrNull { it.id == targetMessageId }
            } else {
                null
            }
            if (result.status < 0 && (fallback.isEmpty() || finalText != fallback)) chatError = "${result.error ?: "token_decode: generation failed"} " +
                "[${modelInfo?.architecture ?: "unknown"} · $activeBackendLabel · ctx $capacity · ${settings.threads} threads]"
            val baseTiming = if (appendContinuation && resolvedReplaced != null) {
                resolvedReplaced.timing?.followedBy(result.timing) ?: result.timing
            } else {
                result.timing
            }
            val currentThinkingMs = (finalThinkingSeconds ?: 0.0) * 1000.0
            val persistedThinkingMs = if (appendContinuation && resolvedReplaced?.timing != null) {
                resolvedReplaced.timing.thinkingMs + currentThinkingMs
            } else {
                currentThinkingMs
            }
            val timing = baseTiming?.copy(residentBytes = resident, thinkingMs = persistedThinkingMs)
            val message = ChatMessage(
                role = "assistant",
                content = finalText,
                cutOff = result.isStopped || result.isContextFull || result.tokens >= limit,
                timing = timing,
                backend = activeBackendLabel,
                sources = if (searched.isNotBlank()) sources else resolvedReplaced?.sources.orEmpty(),
                sourceTitles = if (searched.isNotBlank()) sourceTitles else resolvedReplaced?.sourceTitles.orEmpty(),
                searchQuery = searched.ifBlank { resolvedReplaced?.searchQuery.orEmpty() },
                // A regenerated reply keeps the row identity so swipes stay stable.
                id = resolvedReplaced?.id ?: java.util.UUID.randomUUID().toString(),
            )
            val stillOwned = transactionId == null || sendCoordinator.isActive(transactionId)
            val extendsReply = !appendContinuation || message.content != resolvedReplaced?.visibleContent
            if (message.content.isNotBlank() && extendsReply && stillOwned && sameSession) {
                if (targetMessageId == null) {
                    currentMessages.add(message)
                    if (finalThinkingSeconds != null) {
                        lastThinkingOwner = message.id to 0
                    }
                } else {
                    val resolvedIdx = currentMessages.indexOfFirst { it.id == targetMessageId }
                    if (resolvedIdx >= 0) {
                        val previous = currentMessages[resolvedIdx]
                        if (appendContinuation) {
                            currentMessages[resolvedIdx] = previous.withEditedContent(message.content).copy(
                                cutOff = message.cutOff,
                                backend = message.backend,
                                sources = message.sources,
                                sourceTitles = message.sourceTitles,
                                searchQuery = message.searchQuery,
                                timing = timing,
                            )
                            if (finalThinkingSeconds != null) {
                                lastThinkingOwner = targetMessageId to previous.activeVariant
                            }
                        } else {
                            // Regenerating keeps the reply being replaced as variant 0
                            // and appends this one, so the user can swipe back. An
                            // identical reply just re-selects that swipe.
                            val identical = previous.variants.lastOrNull()?.content == message.content ||
                                (previous.variants.isEmpty() && previous.content == message.content)
                            val swiped = if (identical) {
                                if (previous.variants.isEmpty()) previous else previous.withVariantAt(previous.variants.lastIndex)
                            } else {
                                previous.swipeTo(
                                    message.content,
                                    timingJson = com.littlebit.chat.data.db.ChatSql.timingJson(timing),
                                    now = System.currentTimeMillis(),
                                )
                            }
                            currentMessages[resolvedIdx] = swiped.copy(
                                cutOff = message.cutOff,
                                backend = message.backend,
                                sources = message.sources,
                                sourceTitles = message.sourceTitles,
                                searchQuery = message.searchQuery,
                                timing = timing,
                            )
                            if (finalThinkingSeconds != null) {
                                lastThinkingOwner = targetMessageId to swiped.activeVariant
                            }
                        }
                    }
                }
            }
            regeneratingMessageId = null
            streamActive = false
            coalescer.reset()
            publishStream("")
        }
        val committedAt = android.os.SystemClock.elapsedRealtime()
        Diagnostics.record("chat", "MESSAGE_COMMITTED", "tx=$transactionId ms=${committedAt - nativeReturnedAt}")
        if (ownsReply()) syncActiveToStore()
        Diagnostics.record(
            "chat",
            "STORE_SYNCED",
            "tx=$transactionId ms=${android.os.SystemClock.elapsedRealtime() - committedAt}",
        )
        // REG-07-01: a finished reply never starts a disk KV write. The device
        // measured 26.2 s and 31.0 s native writes holding the engine while the
        // user was already typing; persistence is now an explicit Settings action.
        Diagnostics.record(
            "chat",
            "GENERATION_RETURNED",
            "tx=$transactionId status=${result.status} tokens=${result.tokens} stopped=${result.isStopped} " +
                "ms=${android.os.SystemClock.elapsedRealtime() - nativeReturnedAt}",
        )
        when {
            stopRequested && finalText.isBlank() -> result.copy(status = GenerateResult.STATUS_STOPPED, output = "")
            fallback.isNotEmpty() && finalText == fallback -> result.copy(status = 0, error = null, output = finalText)
            else -> result.copy(output = finalText)
        }
    }

    @Volatile private var activeBenchmark: LlmEngine? = null

    var comparison by mutableStateOf<Pair<Double,Double>?>(null)
        private set
    fun compareBackends() {
        if (busy || !isLoaded) return
        val path = sourceFd?.let { ModelPath.fromDescriptor(it.fd) } ?: activeModelPath ?: return
        val layers = if (settings.vulkanOffload) settings.vulkanGpuLayers else 0
        comparison = null
        benchmarking = true
        stopRequested = false
        viewModelScope.launch(inference) {
            try {
                cancelPrewarm()
                engineMutex.withLock {
                    val owner = claimEngine(EngineOwner.BENCHMARK)
                    if (owner == null) {
                        ui { chatError = ENGINE_BUSY }
                        return@withLock
                    }
                    try {
                    fun load(n: Int) {
                        engine.unload(); modelInfo = null; draftName = null; cacheSession = null
                        refreshedFacts()
                        val benchThreads = activePreset?.let { minOf(settings.threads, it.threadCap) } ?: settings.threads
                        val benchBatch = activePreset?.let { minOf(settings.batch, it.batchCap) } ?: settings.batch
                        modelInfo = engine.loadModel(path, settings.contextSize, benchThreads, n, benchBatch, settings.flash)
                    }
                    fun score(n: Int): Double {
                        load(n)
                        if (n > 0 && !isUsingVulkan) return 0.0
                        val prompt = engine.formatChat(SettingsStore.DEFAULT_SYSTEM_PROMPT,listOf("user" to "Describe the water cycle."), thinking = false)
                        val r = engine.generate(
                            prompt,
                            SamplingParams(sampler = settings.samplerConfig.copy(seed = 42), maxTokens = 64),
                        )
                        require(r.status == 0 && r.tokens > 0) { r.error ?: "Comparison interrupted" }
                        return r.tokensPerSec
                    }
                    try { comparison = score(0) to score(99) }
                    finally { load(layers); capacity = engine.metrics()[3].toInt(); used = 0 }
                    } finally {
                        releaseEngine(owner)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                chatError = e.message
            } finally {
                benchmarking = false
            }
        }
    }
    fun applyWinner() {
        val (cpu,gpu) = comparison ?: return
        if (busy) return
        settings.vulkanOffload = gpu > cpu
        settings.vulkanGpuLayers = 99
        reloadLastModel()
    }

    /** T48 identity inputs, shared by load and benchmark so they cannot drift. */
    private fun buildPresetConfigTag(gpuLayers: Int): String =
        "c${settings.contextSize}_g${gpuLayers}_t${settings.threads}_b${settings.batch}_f${if (settings.flash) 1 else 0}"

    private fun buildPresetBackendTag(facts: DeviceFacts, gpuLayers: Int): String =
        if (gpuLayers > 0 && facts.vulkan) "vk_${facts.gpuFamily.label}" else "cpu"

    private fun buildPresetEngineVersion(): String =
        "${com.littlebit.chat.BuildConfig.VERSION_CODE}_${com.littlebit.chat.BuildConfig.SOURCE_COMMIT}_${RustCore.ABI_VERSION}"

    /** Stops a running benchmark from the setup dialog or the notification. */
    fun cancelBenchmark() {
        stopRequested = true
        activeBenchmark?.stop()
        engine.stop()
    }

    /**
     * Runs [preset] on [backend] ("Current", "CPU" or "Vulkan"). A backend that
     * differs from the loaded one is loaded for the run and then restored, so the
     * measured numbers always match the label.
     */
    fun benchmark(preset: BenchmarkPreset = BenchmarkPreset.QUICK, backend: String = "Current") {
        val path = sourceFd?.let { ModelPath.fromDescriptor(it.fd) } ?: activeModelPath
        // STAB-00: this used to be `if (busy || !isLoaded) return` plus a `?: return`
        // on the path, which is why Benchmark… looked like a dead button.
        val blocked = SendGuard.benchmarkBlocker(
            hasModel = isLoaded,
            hasPath = path != null,
            generating = isGenerating,
            summarizing = summarizing,
            benchmarking = benchmarking,
            studioBusy = studioBusy,
            loading = loadProgress >= 0f,
            ramDialog = ramWarning != null,
            promptLab = labRunning,
        )
        if (blocked != null || path == null) {
            chatError = blocked ?: "This model has no reusable file path. Reload it from Model Hub, then benchmark."
            return
        }
        val original = modelInfo?.gpuLayers ?: 0
        val originalConfig = engine.lastRequestedConfig ?: return
        val originalSource = activeModelPath
        val restoreVision = engine.supportsVision()
        val requested = when (backend) {
            "CPU" -> 0
            "Vulkan" -> settings.vulkanGpuLayers.coerceAtLeast(1)
            else -> original
        }
        stopRequested = false
        foreground("Benchmarking…") { cancelBenchmark() }
        benchmarking = true
        var coroutineCancelled = false
        // Set only once this run actually owns the engine. A memory or lease
        // denial must not trigger the restore-reload below: nothing was touched.
        var engineTouched = false
        viewModelScope.launch(inference) {
            try {
                cancelPrewarm()
                // T45: a benchmark reuses or reloads the same model, so it must
                // not start while the device is already reclaiming memory.
                val (benchTotalRam, benchAvailRam, benchLowMemory) = ramInfo()
                val admission = RamBudgetEstimator.admit(
                    role = RamBudgetEstimator.Role.BENCHMARK,
                    extraBytes = 0L,
                    totalRamBytes = benchTotalRam,
                    availRamBytes = benchAvailRam,
                    lowMemory = benchLowMemory,
                )
                if (!admission.allowed) {
                    ui { chatError = "Benchmark skipped: ${admission.reason}" }
                    return@launch
                }
                engineMutex.withLock {
                    val owner = claimEngine(EngineOwner.BENCHMARK)
                    if (owner == null) {
                        ui { chatError = ENGINE_BUSY }
                        return@withLock
                    }
                    engineTouched = true
                    try {
                        if (stopRequested) return@withLock
                    if (requested != original) {
                        engine.unload()
                        modelInfo = null; draftName = null; cacheSession = null
                        refreshedFacts()
                        val benchThreads = activePreset?.let { minOf(settings.threads, it.threadCap) } ?: settings.threads
                        val benchBatch = activePreset?.let { minOf(settings.batch, it.batchCap) } ?: settings.batch
                        modelInfo = engine.loadModel(path, originalConfig.contextSize, benchThreads, requested,
                            benchBatch, settings.flash)
                        capacity = engine.metrics()[3].toInt()
                    }
                    val modelBytes = checkNotNull(modelInfo) { "Benchmark model metadata is unavailable" }.sizeBytes
                    val bench = engine.benchmarkContext()
                    activeBenchmark = bench
                    try {
                        val facts = refreshedFacts()
                        val fit = RamBudgetEstimator.deviceFit(modelBytes, benchTotalRam).tier
                        val livePreset = PresetRecommender.recommend(facts, fit)
                        val loadedConfig = checkNotNull(bench.effectiveConfig()) { "Benchmark configuration is unavailable" }
                        val modelKey = activePresetModel
                        val tuning = backend == "Current" && preset == BenchmarkPreset.QUICK &&
                            livePreset != null && modelKey != null &&
                            (requestedGpuLayers() == 0) == (loadedConfig.gpuLayers == 0)
                        val available = if (tuning) CandidatePreset.entries.filter { candidate ->
                            candidate.ordinal <= requireNotNull(livePreset).ordinal &&
                                (loadedConfig.gpuLayers == 0 || candidate.gpuAllowed) &&
                                minOf(settings.batch, candidate.batchCap) ==
                                    minOf(settings.batch, activePreset?.batchCap ?: settings.batch)
                        } else emptyList()
                        val candidates = available.ifEmpty { listOf(activePreset ?: CandidatePreset.BALANCED) }
                        val params = SamplingParams(
                            sampler = settings.samplerConfig.copy(seed = 42), maxTokens = preset.genTokens,
                        )
                        val prompt = bench.formatChat(
                            SettingsStore.DEFAULT_SYSTEM_PROMPT,
                            listOf("user" to ThinkBlocks.withNoThink(preset.promptText(), modelInfo?.architecture)),
                            thinking = false,
                        )
                        val measurements = ArrayList<PresetMeasurement>()
                        val seenPools = HashSet<Pair<Int, Int>>()
                        var comparedAll = true
                        for (candidate in candidates) {
                            if (stopRequested) break
                            val pool = if (available.isEmpty()) adaptedRuntimePool() else {
                                val plan = InferencePlanner.plan(
                                    facts = facts,
                                    requestedThreads = minOf(settings.threads, candidate.threadCap),
                                    requestedBatch = minOf(settings.batch, candidate.batchCap),
                                    requestedGpuLayers = loadedConfig.gpuLayers,
                                    flashAttention = loadedConfig.flashAttention,
                                    kvQ8 = false,
                                    modelMib = modelBytes / (1024L * 1024L),
                                )
                                plan.threads to plan.prefillThreads
                            }
                            bench.setThreadPool(pool.first, pool.second)
                            val effective = bench.effectiveConfig()
                            if (effective == null) {
                                comparedAll = false
                                continue
                            }
                            if (!seenPools.add(effective.decodeThreads to effective.prefillThreads)) continue
                            val effectiveTag = "ctx=${bench.metrics()[3].toInt()}:${effective}"
                            val samples = ArrayList<PresetMeasurement>()

                            fun sample(): PresetMeasurement? {
                                if (stopRequested) return null
                                bench.reset()
                                val result = bench.generate(prompt, params, prefill = { _, _ ->
                                    if (stopRequested) bench.stop()
                                })
                                if (stopRequested || result.status != 0 || result.tokens < 16) return null
                                val m = bench.metrics()
                                return PresetMeasurement(
                                    preset = candidate,
                                    tokensPerSec = result.tokensPerSec,
                                    prefillPerSec = m[1],
                                    ttftMs = m[0],
                                    tokens = result.tokens,
                                    threads = effective.decodeThreads,
                                    gpuLayers = effective.gpuLayers,
                                    measuredAtEpochMs = System.currentTimeMillis(),
                                    effectiveConfiguration = effectiveTag,
                                ).takeIf(PresetMeasurement::isUsable)
                            }

                            if (available.isNotEmpty()) {
                                if (sample() == null) {
                                    comparedAll = false
                                    break
                                } // Warm-up, excluded from selection.
                                for (run in 0 until PresetAutotuner.BENCHMARK_SAMPLES) {
                                    currentCoroutineContext().ensureActive()
                                    val measured = sample() ?: break
                                    samples += measured
                                }
                                PresetAutotuner.representative(samples)?.let(measurements::add)
                            } else {
                                sample()?.let(measurements::add)
                            }
                            val after = refreshedFacts()
                            if (after.thermal > facts.thermal || ramInfo().third) {
                                comparedAll = false
                                break
                            }
                        }
                        if (stopRequested) return@withLock
                        val actual = PresetAutotuner.winner(measurements) ?: error("No complete benchmark samples")
                        val after = refreshedFacts()
                        val safe = after.thermal == facts.thermal && !ramInfo().third &&
                            PresetRecommender.recommend(after, fit)?.let { it.ordinal >= actual.preset.ordinal } == true
                        if (available.isNotEmpty() && comparedAll && safe && measurements.size == seenPools.size &&
                            measurements.all { it.tokens == actual.tokens } && modelKey != null
                        ) {
                            val hardware = PresetRecommender.profileHardwareKey(
                                facts = facts,
                                backendTag = buildPresetBackendTag(facts, requestedGpuLayers()),
                                configTag = buildPresetConfigTag(requestedGpuLayers()),
                                engineVersion = buildPresetEngineVersion(),
                            )
                            val store = MeasuredProfileStore(getApplication<Application>())
                            PresetAutotuner.record(store.load(hardware, modelKey), hardware, modelKey, actual)?.let(store::save)
                            Diagnostics.record("preset", "MEASURED_SAVED", "candidates=${measurements.size} ${actual.describe()}")
                        } else {
                            Diagnostics.record("preset", "MEASURED_NOT_PERSISTED", "safe=$safe ${actual.describe()}")
                        }
                        val label = if (actual.gpuLayers > 0) "GPU · Vulkan" else "CPU · KleidiAI"
                        val row = "%s · %s · %d threads · %d GPU layers\n%.1f p/s · %.1f t/s · %.0f ms TTFT (%d tokens)".format(
                            modelName, label, actual.threads, actual.gpuLayers, actual.prefillPerSec,
                            actual.tokensPerSec, actual.ttftMs, actual.tokens,
                        )
                        val old = org.json.JSONArray(settings.benchmarkHistory)
                        val rows = org.json.JSONArray().put(row)
                        for (i in 0 until minOf(4, old.length())) rows.put(old.getString(i))
                        settings.benchmarkHistory = rows.toString()
                    } finally {
                        activeBenchmark = null
                        bench.unload()
                    }
                    } finally {
                        releaseEngine(owner)
                    }
                }
            } catch (e: CancellationException) {
                coroutineCancelled = true
                throw e
            } catch (e: Exception) {
                // A message-less failure used to leave the button looking dead.
                if (!stopRequested) chatError = e.message ?: "Benchmark failed: ${e.javaClass.simpleName}"
            } finally {
                try {
                    if (!coroutineCancelled && engineTouched && (requested != original || !engine.isLoaded)) {
                        restoreAfterBenchmark(path, originalConfig, originalSource.takeIf { restoreVision })
                    }
                } finally {
                    finishForeground()
                    benchmarking = false
                    scheduleIdleUnload()
                }
            }
        }
    }

    /** Restores the chat engine after an alternate-backend benchmark. */
    private suspend fun restoreAfterBenchmark(
        path: String,
        config: RequestedEngineConfig,
        projectorSource: String?,
    ) {
        try {
            engineMutex.withLock {
                if (engine.isLoaded) engine.unload()
                modelInfo = null
                draftName = null
                cacheSession = null
                refreshedFacts()
                modelInfo = engine.loadModel(
                    path, config.contextSize, config.threads, config.gpuLayers, config.batch, config.flashAttention,
                )
                capacity = engine.metrics()[3].toInt()
                used = 0
            }
            if (projectorSource != null) attachProjector(projectorSource)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            chatError = "Reload after benchmark failed: ${failure.message}"
        }
    }

    // --------------------------------------------------------- pre-warm logic
    private fun schedulePrewarm(value: String) {
        prewarmJob?.cancel()
        val text = value.trim()
        if (!instantReply || searchOnce || !engine.isLoaded || busy || attachment != null || imageAttachment != null ||
            text.startsWith("/calc ")
        ) return
        if (text.isEmpty() || !ThinkBlocks.isSentenceComplete(text)) return
        if (com.littlebit.chat.BuildConfig.OFFLINE && LocalToolTurn.requiresLiveData(text)) return
        val debounce = viewModelScope.launch {
            delay(1800.milliseconds) // debounce: user paused typing
            if (input.trim() != text) return@launch
            if (!engine.isLoaded || isGenerating || speculative != null) return@launch
            val facts = refreshedFacts()
            val fit = modelInfo?.sizeBytes?.let { bytes ->
                RamBudgetEstimator.deviceFit(bytes, facts.totalRamMib.coerceAtLeast(1L) * 1024L * 1024L).tier
            } ?: RamBudgetEstimator.FitTier.SMOOTH
            if (!InferencePlanner.allowSpeculativePrewarm(facts, fit != RamBudgetEstimator.FitTier.SMOOTH)) {
                Diagnostics.record("prewarm", "PREWARM_SKIPPED", "thermal=${facts.thermal} fit=${fit.name}")
                return@launch
            }
            // T45: speculative work reuses the loaded context, so it needs no
            // new weights, but it must never run while Android is reclaiming.
            val (totalRam, availRam, lowMemory) = ramInfo()
            val admission = RamBudgetEstimator.admit(
                role = RamBudgetEstimator.Role.PREWARM,
                extraBytes = 0L,
                totalRamBytes = totalRam,
                availRamBytes = availRam,
                lowMemory = lowMemory,
                residentBytes = residentBytes(),
            )
            if (!admission.allowed) {
                Diagnostics.record("prewarm", "PREWARM_SKIPPED", "memory=${admission.reason}")
                return@launch
            }
            startPrewarm(text)
        }
        prewarmJob = debounce
        debounce.invokeOnCompletion { if (prewarmJob === debounce) prewarmJob = null }
    }

    private fun startPrewarm(text: String) {
        val draft = SpeculativeDraft(prompt = text, sampling = samplingParams())
        speculative = draft
        preWarming = true
        val job = viewModelScope.launch(inference) {
            engineMutex.withLock {
                val owner = claimEngine(EngineOwner.PREWARM)
                if (owner == null) {
                    // No lease, no pre-warm: the draft must not advertise tokens
                    // that were never generated.
                    ui { speculative = null; preWarming = false }
                    return@withLock
                }
                withOwnedLease(
                    lease = owner,
                    before = {
                        // 2 threads keeps the keyboard smooth and the phone cool.
                        engine.setThreads(2)
                    },
                    cleanup = {
                        val (decodeThreads, prefillThreads) = adaptedRuntimePool()
                        engine.setThreadPool(decodeThreads, prefillThreads)
                        releaseEngine(owner)
                    },
                ) {
                    // The cancel may have landed before this coroutine got the
                    // thread; llama_jni clears its stop flag at generation entry.
                    // Explicit receiver: the surrounding scope receiver would
                    // otherwise be picked up implicitly inside this lambda.
                    currentCoroutineContext().ensureActive()
                    Diagnostics.record("prewarm", "PREWARM_STARTED", "chars=${text.length}")
                    try {
                        val prompt = formatPrompt(text)
                        draft.formatted = prompt
                        draft.promptHash = cachePromptHash.orEmpty()
                        val limit = minOf(384, settings.maxTokens)
                        val res = engine.generate(prompt, draft.sampling.copy(maxTokens = limit)) { piece ->
                            draft.buffer.append(piece)
                            draft.tokens++
                        }
                        draft.result = res
                        draft.tokens = res.tokens
                        draft.isComplete = res.status == 0 && (res.tokens < limit || limit == settings.maxTokens)
                        if (res.status < 0) draft.tokens = 0
                        Diagnostics.record(
                            "prewarm",
                            if (res.status == 0) "PREWARM_COMPLETED" else "PREWARM_STOPPED",
                            "status=${res.status}",
                        )
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Throwable) {
                        // Speculative work is never fatal, but a failure must leave
                        // a trace instead of being swallowed.
                        draft.buffer.setLength(0)
                        draft.tokens = 0
                        Diagnostics.record("prewarm", "PREWARM_FAILED", EngineInitState.readable(t).take(160))
                    }
                }
            }
            // Compose state is Main-confined; this coroutine runs on inference.
            ui { preWarming = false }
        }
        prewarmJob = job
        job.invokeOnCompletion { if (prewarmJob === job) prewarmJob = null }
    }

    /**
     * Non-blocking cancel used from typing and from callers already queued on
     * the inference dispatcher. Only a pre-warm owns [LlamaEngine.stop].
     */
    private fun cancelPrewarm() {
        val job = prewarmJob ?: run {
            speculative = null
            ui { preWarming = false }
            return
        }
        speculative = null
        ui { preWarming = false }
        if (activeOwner == EngineOwner.PREWARM) engine.stop()
        job.cancel()
        // Job ownership is retained until the coroutine leaves native; its
        // invokeOnCompletion clears the field.
    }

    /**
     * STAB-00-E: control-path cancel that waits for native acknowledgment.
     *
     * This must not run on [inference]: a pre-warm occupying that single thread
     * would leave the Send coroutine unable to reach its own cancellation.
     * Returns once the pre-warm left native, or after a bounded wait.
     */
    private suspend fun cancelPrewarmAndWait() {
        val job = prewarmJob
        speculative = null
        withContext(Dispatchers.Main) { preWarming = false }
        if (job == null) return
        if (activeOwner == EngineOwner.PREWARM) {
            Diagnostics.record("chat", "PREWARM_CANCEL_REQUESTED", "job=${job.hashCode()}")
            engine.stop()
        }
        job.cancel()
        val acknowledged = withTimeoutOrNull(PREWARM_ACK_TIMEOUT_MS.milliseconds) { job.join() } != null
        Diagnostics.record(
            "chat",
            if (acknowledged) "PREWARM_CANCEL_ACKNOWLEDGED" else "PREWARM_CANCEL_TIMEOUT",
            "job=${job.hashCode()}",
        )
        if (acknowledged && prewarmJob === job) prewarmJob = null
    }


    override fun onCleared() {
        cancelLoad = true
        stopRequested = true
        cloudJob?.cancel()
        ttsController?.shutdown()
        ttsController = null
        asrController?.shutdown()
        asrController = null
        modelDownloader?.shutdown()
        modelDownloader = null
        activeBenchmark?.stop()
        finishForeground()
        runCatching { engine.stop() }
        draftName = null
        val send = activeSendJob
        val summary = summaryJob
        val image = studioJob
        val unloadImage = studioNativeLoaded
        if (unloadImage) runCatching { com.littlebit.chat.studio.SdNative.cancel() }
        // A native call cannot be cancelled by disposing its executor. Wait for
        // its owner to unwind before closing the dispatcher or storage.
        val cleanup = kotlinx.coroutines.CoroutineScope(Dispatchers.IO)
        cleanup.launch {
            try {
                send?.join()
                summary?.join()
                runCatching { engineMutex.withLock { releaseModel() } }.onFailure {
                    Diagnostics.record("engine", "FINAL_UNLOAD_FAILED", Diagnostics.describeFailure(it))
                }
                // Closes the worker listener, every relay, the foreground
                // service and the native session when the feature was used.
                runCatching { pocketClient.shutdown() }
            } finally {
                inference.close()
                store.close()
            }
        }
        cleanup.launch {
            try {
                image?.join()
                if (unloadImage) runCatching { com.littlebit.chat.studio.SdNative.unload() }.onFailure {
                    Diagnostics.record("engine", "FINAL_IMAGE_UNLOAD_FAILED", Diagnostics.describeFailure(it))
                }
            } finally {
                imageThread.close()
            }
        }
        super.onCleared()
    }

    // ------------------------------------------------------------- assistants
    fun canSelectAssistant(assistant: Assistant): Boolean {
        val linkedModel = assistant.modelUri.trim()
        return linkedModel.isEmpty() || linkedModel == activeModelPath || !busyForLlmLoad
    }

    fun selectAssistant(id: String) {
        val assistant = assistants.firstOrNull { it.id == id } ?: return
        if (!canSelectAssistant(assistant)) {
            chatError = "Wait for the current turn or model load to finish before switching to this assistant."
            return
        }
        activeAssistantId = id
        assistantStore.setActive(id)
        applyAssistant(assistant, persist = true)
    }

    fun saveAssistant(assistant: Assistant): Boolean {
        if (activeAssistantId == assistant.id && !canSelectAssistant(assistant)) {
            chatError = "Finish generating or loading before changing the active assistant's model."
            return false
        }
        val list = assistants.toMutableList()
        val index = list.indexOfFirst { it.id == assistant.id }
        if (index >= 0) list[index] = assistant else list.add(assistant)
        assistants = list
        assistantStore.save(list)
        if (activeAssistantId == assistant.id) applyAssistant(assistant, persist = true)
        return true
    }

    fun deleteAssistant(id: String) {
        if (id == Assistants.GENERAL_ID) return
        val remaining = assistants.filterNot { it.id == id }
        assistants = remaining.ifEmpty { Assistants.defaults }
        assistantStore.save(assistants)
        if (activeAssistantId == id) {
            activeAssistantId = null
            assistantStore.setActive(null)
            assistantTemperature = null
            assistantMaxTokens = null
        }
    }

    private fun applyAssistant(assistant: Assistant?, persist: Boolean) {
        if (assistant == null) {
            assistantTemperature = null
            assistantMaxTokens = null
            return
        }
        assistantTemperature = assistant.temperature
        assistantMaxTokens = assistant.maxTokens
        if (!persist) return
        // Linked character cards are composed by PromptAssembler so BEFORE_CHAR
        // and AFTER_CHAR lore keep their exact positions without duplicating
        // the card inside settings.systemPrompt.
        settings.systemPrompt = assistant.systemPrompt
        settings.customPrompt = assistant.systemPrompt
        settings.persona = if (assistant.id == Assistants.GENERAL_ID) "Concise" else "Custom"
        assistant.preferThinkMode?.let { updateFastMode(!it) }
        // Linked metadata wins when explicitly configured on the assistant.
        assistant.templateId.takeIf { it.isNotBlank() }?.let { settings.chatTemplate = it }
        assistant.samplerPresetId.takeIf { it.isNotBlank() }?.let { presetId ->
            SamplerPresets.byId(presetId)?.let { settings.samplerConfig = it.config }
        }
        val linkedModel = assistant.modelUri.trim()
        if (linkedModel.isNotEmpty() && linkedModel != activeModelPath && !busyForLlmLoad) {
            if (linkedModel.startsWith("content://")) {
                loadModelFromUri(linkedModel.toUri())
            } else {
                val localFile = File(linkedModel)
                if (localFile.isFile) loadLocalModel(localFile)
            }
        }
        invalidateDraft()
    }

    // ------------------------------------------------------- character cards

    val characters: List<CharacterCard> get() = characterStore.cards.toList()

    fun loadCharacters() = characterStore.load()

    fun deleteCharacter(id: String) {
        characterStore.delete(id)
        // Unlink every assistant pointing at the removed card.
        assistants.filter { it.linkedCharacterId == id }.forEach { assistant ->
            saveAssistant(assistant.copy(linkedCharacterId = ""))
        }
    }

    /** Imports card bytes (JSON document or PNG with a `chara` chunk). */
    fun importCharacter(bytes: ByteArray, sourceName: String): CharacterJson.Result =
        characterStore.importBytes(bytes, sourceName)

    /** Links or unlinks one card on an assistant and re-applies the prompt. */
    fun linkCharacter(assistantId: String, characterId: String) {
        val assistant = assistants.firstOrNull { it.id == assistantId } ?: return
        val cleaned = if (assistant.linkedCharacterId == characterId) "" else characterId
        saveAssistant(assistant.copy(linkedCharacterId = cleaned))
    }

    /** Card the active assistant is using, if any. */
    fun activeCharacter(): CharacterCard? {
        val linked = assistants.firstOrNull { it.id == activeAssistantId }?.linkedCharacterId
            ?: return null
        if (linked.isBlank()) return null
        return characterStore.find(linked)
    }

    // ------------------------------------------------------- lorebooks & notes
    val lorebooks: List<Lorebook> get() = lorebookStore.books.toList()

    /**
     * Author's Note text and depth, persisted with the settings.
     *
     * Initialized from the settings directly: an `init` block would run before
     * this initializer and read an unset value.
     */
    var authorNote by mutableStateOf(
        AuthorNote(settings.authorNote, PromptAssembler.normalizeDepth(settings.authorNoteDepth)),
    )
        private set

    fun loadLorebooks() = lorebookStore.load()

    fun setAuthorNote(text: String, depth: Int = authorNote.depth) {
        authorNote = AuthorNote(text = text.take(MAX_NOTE_CHARS), depth = PromptAssembler.normalizeDepth(depth))
        settings.authorNote = authorNote.text
        settings.authorNoteDepth = authorNote.depth
        invalidateDraft()
    }

    suspend fun importLorebookAsync(bytes: ByteArray, name: String): String? {
        val parsed = withContext(Dispatchers.IO) {
            if (bytes.isEmpty()) {
                LorebookJson.Result.Failure("That file is empty.")
            } else {
                val text = String(bytes, Charsets.UTF_8)
                LorebookJson.parse(text, fallbackId = LorebookStore.sanitizeId(name) + ".json")
            }
        }
        return when (parsed) {
            is LorebookJson.Result.Failure -> {
                chatError = parsed.message
                parsed.message
            }
            is LorebookJson.Result.Success -> {
                val book = parsed.book
                val stamped = if (book.id.isBlank()) book.copy(id = LorebookStore.sanitizeId(name)) else book
                withContext(NonCancellable) {
                    val saved = withContext(Dispatchers.IO) { lorebookStore.writeFile(stamped) }
                    if (saved != null) {
                        lorebookStore.commitUpsert(saved)
                        settings.activeLorebookId = saved.id
                        chatError = null
                        invalidateDraft()
                        null
                    } else {
                        val error = lorebookStore.lastError ?: "Could not save that lorebook."
                        chatError = error
                        error
                    }
                }
            }
        }
    }

    fun importLorebook(bytes: ByteArray, name: String) {
        when (val result = lorebookStore.importBytes(bytes, name)) {
            is LorebookJson.Result.Success -> {
                settings.activeLorebookId = result.book.id
                chatError = null
                invalidateDraft()
            }
            is LorebookJson.Result.Failure -> chatError = result.message
        }
    }

    fun saveLorebook(book: Lorebook): Boolean {
        return if (lorebookStore.upsert(book)) {
            chatError = null
            invalidateDraft()
            true
        } else {
            chatError = lorebookStore.lastError ?: "Could not save that lorebook."
            false
        }
    }

    fun deleteLorebook(id: String): Boolean {
        if (!lorebookStore.delete(id)) {
            chatError = lorebookStore.lastError ?: "Could not delete that lorebook."
            return false
        }
        if (settings.activeLorebookId == id) settings.activeLorebookId = ""
        chatError = null
        invalidateDraft()
        return true
    }

    fun selectLorebook(id: String) {
        if (settings.activeLorebookId == id) return
        settings.activeLorebookId = id
        invalidateDraft()
    }

    private fun measureContextTokens(text: String, useEngineTokenizer: Boolean): Int {
        if (text.isEmpty()) return 0
        if (useEngineTokenizer && engine.isLoaded && !nativeCallActive) {
            val count = runCatching { engine.countTokens(text, parseSpecial = false) }.getOrDefault(0)
            if (count > 0) return count
        }
        return TokenEstimator.estimate(text)
    }

    private fun projectorIdentity(): String {
        val modelKey = activeModelPath ?: return "none"
        val configured = settings.projectorFor(modelKey) ?: return if (engine.supportsVision()) "vision" else "none"
        val f = File(configured)
        return if (f.isFile) "${f.name}:${f.length()}:${engine.supportsVision()}" else "missing"
    }

    /** Scans the active lorebook using the same thought-stripped history normalization as generation. */
    fun previewLoreMatches(
        book: Lorebook,
        prior: List<ChatMessage>,
        currentInput: String,
    ): List<LoreMatch> {
        val scanLines = prior.map(::historyLine) + listOfNotNull(currentInput.takeIf { it.isNotBlank() })
        val useTok = engine.isLoaded && !nativeCallActive && !isGenerating
        val noteBudget = if (capacity > 0) {
            com.littlebit.chat.data.PromptBudget.allocation(capacity, measureContextTokens(currentInput, useTok)).notes
                .coerceAtLeast(LoreScanner.DEFAULT_TOKEN_BUDGET / 2)
        } else {
            LoreScanner.DEFAULT_TOKEN_BUDGET
        }
        return LoreScanner.scan(book, scanLines, tokenBudget = noteBudget) { measureContextTokens(it, useTok) }
    }

    /**
     * Assembles the prompt through [PromptAssembler], so local and cloud turns
     * share one path and the KV hash covers lore and the Author's Note.
     */
    fun assemblePrompt(userText: String, prior: List<ChatMessage>): AssembledPrompt =
        assembleForTurn(
            userText = userText,
            prior = prior,
            fast = fastMode || settings.thinkingBudget == "Off",
            grounded = false,
            useEngineTokenizer = engine.isLoaded && !nativeCallActive && !isGenerating,
            modelDefaultRenderer = { system, turns ->
                if (!engine.isLoaded) {
                    ""
                } else {
                    runCatching {
                        engine.formatChat(
                            system,
                            turns.map { it.role to it.content },
                            thinking = !(fastMode || settings.thinkingBudget == "Off"),
                        )
                    }.getOrDefault("")
                }
            },
        )

    private fun assembleForTurn(
        userText: String,
        prior: List<ChatMessage>,
        fast: Boolean = fastMode || settings.thinkingBudget == "Off",
        grounded: Boolean = false,
        /** T46: advertise the tool protocol on this turn. */
        offerTools: Boolean = settings.toolUse,
        privateInstruction: String = "",
        includeCurrentUserInLore: Boolean = true,
        includeRetrieval: Boolean = true,
        useEngineTokenizer: Boolean = !nativeCallActive && !isGenerating,
        onPlanned: ((com.littlebit.chat.data.prompt.ContextPlanner.PlannedContext) -> Unit)? = null,
        modelDefaultRenderer: ((String, List<ChatTemplate.Turn>) -> String)? = null,
    ): AssembledPrompt {
        val session = currentSession
        val noteLines = Notes.contextLines(notes, session?.id)
        val personaSystem = SearchPrompts.forMode(settings.systemPrompt, grounded)
        // T46: the tool contract is part of the assembled system prompt, so the
        // KV hash, the speculative-draft hash and the token budget all see the
        // same text. It is offered only on turns that can actually run a round.
        val toolHint = if (offerTools && settings.toolUse && settings.calculator && LocalToolTurn.calculatorExpression(userText) != null) {
            ToolProtocol.systemHint(com.littlebit.chat.plugins.ToolOrchestrator.builtinTools.values.map { it.spec })
        } else ""
        val offline = com.littlebit.chat.BuildConfig.OFFLINE
        val offlineHint = if (offline) "You are offline. Say when current information cannot be verified." else ""
        val richHint = if (privateInstruction.isBlank() && !grounded) {
            com.littlebit.chat.ui.rich.RichProtocol.systemHint(userText, offline)
        } else ""
        val promptHints = listOf(toolHint, offlineHint, richHint, privateInstruction)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val baseModeSystem = when {
            promptHints.isEmpty() -> personaSystem
            personaSystem.isBlank() -> promptHints
            else -> "$personaSystem\n\n$promptHints"
        }
        val baseWithClock = if (settings.clock) {
            val timeLine = com.littlebit.chat.plugins.PluginRegistry.timeContext()
            if (baseModeSystem.isBlank()) timeLine else "$baseModeSystem\n$timeLine"
        } else {
            baseModeSystem
        }
        val book = activeLorebook()?.takeIf { it.enabled }
        val scanLines = prior.map(::historyLine) +
            listOfNotNull(userText.takeIf { includeCurrentUserInLore && it.isNotBlank() })
        val countFn: (String) -> Int = { measureContextTokens(it, useEngineTokenizer) }
        val planned = com.littlebit.chat.data.prompt.ContextPlanner.planTurn(
            contextCapacity = capacity,
            baseSystemPrompt = baseWithClock,
            noteLines = noteLines,
            lorebook = book,
            loreScanLines = scanLines,
            authorNote = authorNote,
            summary = session?.summaryText,
            history = prior,
            userText = userText,
            countTokens = countFn,
            retriever = com.littlebit.chat.data.prompt.LexicalContextRetriever,
            includeRetrieval = includeRetrieval,
        )
        onPlanned?.invoke(planned)
        val effectiveSystem = SearchPrompts.withNotes(baseWithClock, planned.notes)
        val sanitizedHistory = planned.history.map { message ->
            val visible = message.visibleContent
            val normalized = when {
                message.role == "assistant" -> ThinkBlocks.strip(visible)
                message.fast -> ThinkBlocks.withNoThink(visible, modelInfo?.architecture)
                else -> visible
            }
            message.copy(content = normalized)
        }
        val effectiveUser = if (userText.isNotEmpty() && fast) {
            ThinkBlocks.withNoThink(userText, modelInfo?.architecture)
        } else {
            userText
        }
        return PromptAssembler.assemble(
            systemPrompt = effectiveSystem,
            characterCard = activeCharacter(),
            userPersona = settings.persona,
            userName = settings.persona,
            loreMatches = planned.loreMatches,
            authorNote = authorNote,
            chatSummary = planned.summary,
            history = sanitizedHistory,
            userText = effectiveUser,
            fast = fast,
            chatTemplate = settings.chatTemplate,
            customTemplate = settings.customTemplate,
            retrievedContext = planned.retrievedBlock,
            modelDefaultRenderer = modelDefaultRenderer,
        )
    }

    private fun activeLorebook(): Lorebook? =
        settings.activeLorebookId.takeIf { it.isNotBlank() }?.let { lorebookStore.find(it) }

    private fun historyLine(message: ChatMessage): String {
        val visible = message.visibleContent
        return if (message.fast) {
            ThinkBlocks.withNoThink(visible, modelInfo?.architecture)
        } else {
            ThinkBlocks.strip(visible)
        }
    }

    // ------------------------------------------------------------ context notes
    fun saveNote(note: ContextNote) {
        val list = notes.toMutableList()
        val index = list.indexOfFirst { it.id == note.id }
        if (index >= 0) list[index] = note else list.add(note)
        notes = list
        notesStore.save(list)
        invalidateDraft()
    }

    fun deleteNote(id: String) {
        val list = notes.filterNot { it.id == id }
        notes = list
        notesStore.save(list)
        invalidateDraft()
    }

    fun toggleNote(id: String, enabled: Boolean) {
        val list = notes.map { if (it.id == id) it.copy(enabled = enabled) else it }
        notes = list
        notesStore.save(list)
        invalidateDraft()
    }

    fun notesForCurrentChat(): List<String> = Notes.contextLines(notes, currentSession?.id)

    // -------------------------------------------------------------------- TTS
    fun speak(messageId: String, text: String) {
        // One voice path at a time: speaking cancels an open microphone.
        if (asrController?.listening?.value == true) asrController?.cancel()
        tts.speak(messageId, text)
    }

    fun stopSpeaking() {
        ttsController?.stop()
    }

    fun dismissTtsMessage() {
        ttsController?.dismissMessage()
    }

    /**
     * Yields speech before another engine takes the device.
     *
     * Platform TTS and dictation hold no native memory, so they take no
     * [EngineCoordinator] lease; what they do hold is the speaker and the
     * microphone. Releasing those before a model load or an image generation
     * keeps the audio paths from talking over the work, and makes the
     * "no lease, no overlap" rule explicit rather than implicit.
     *
     * The native releases are *awaited*: launching them and starting the next
     * engine immediately would allocate beside a model that is still closing,
     * which is exactly the RAM spike this handoff exists to prevent.
     */
    private suspend fun quietSpeechForEngineWork() {
        ttsController?.stop()
        asrController?.cancel()
        // CHAT-05: the imported Kokoro and Parakeet bundles are hundreds of MB
        // of native memory that the device counted as free only because nothing
        // else asked for it. A GGUF load or an image generation is exactly that
        // ask, so hand the memory back before it starts; both re-open lazily.
        val ttsReleased = ttsController?.releaseModel() ?: true
        val asrReleased = asrController?.releaseModel() ?: true
        if (!ttsReleased || !asrReleased) {
            // Never report a speech release that has not happened: the native
            // bundles are still draining, and the next engine allocation will
            // race them for the same memory.
            Diagnostics.record(
                "speech", "SPEECH_RELEASE_PENDING",
                "tts=$ttsReleased asr=$asrReleased",
            )
            ui { chatError = "A speech model is still closing. Wait a moment before loading another engine." }
        }
    }

    // --------------------------------------------------------------- KV cache
    /**
     * Imports a chat export (LittleBit Chat JSON, SillyTavern `.jsonl`, or
     * OpenAI `conversations.json`). Returns a user-facing error, or null on success.
     */
    fun importChat(text: String, chatJson: Boolean = true): String? {
        if (chatJson) {
            return when (val parsed = ChatImporter.parse(text)) {
                is ChatImporter.Result.Failure -> parsed.message
                is ChatImporter.Result.Success -> {
                    adoptImportedChats(parsed.detected.chats.map { it.title to it.messages })
                    null
                }
            }
        }
        val parsed = ChatImport.parse(text)
        if (parsed is ChatImportResult.Failure) return parsed.message
        parsed as ChatImportResult.Success
        adoptImportedChats(parsed.chats.map { it.title to it.messages })
        return null
    }

    /**
     * Imports a SillyTavern `.jsonl` log, mapping swipes to reply variants.
     * Returns a user-facing error, or null on success.
     */
    fun importSillyTavern(text: String): String? {
        val parsed = SillyTavernJsonl.parse(text)
        if (parsed is SillyTavernJsonl.Result.Failure) return parsed.message
        parsed as SillyTavernJsonl.Result.Success
        adoptImportedChats(parsed.chats.map { it.title to it.messages })
        return null
    }

    /**
     * Imports an OpenAI `conversations.json` export.
     * Returns a user-facing error, or null on success.
     */
    fun importOpenAiConversations(text: String): String? {
        val parsed = OpenAiConversations.parse(text)
        if (parsed is OpenAiConversations.Result.Failure) return parsed.message
        parsed as OpenAiConversations.Result.Success
        adoptImportedChats(parsed.chats.map { it.title to it.messages })
        return null
    }

    private fun adoptImportedChats(chats: List<Pair<String, List<ChatMessage>>>) {
        var first: ChatSession? = null
        for ((title, messages) in chats) {
            if (messages.isEmpty()) continue
            val session = store.newDraftSession()
            session.title = title
            store.replaceMessages(session, messages)
            store.touch(session)
            if (first == null) first = session
        }
        first?.let { activate(it) }
    }

    fun refreshKvCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = KvCacheStore.sizeBytes(kvCacheDir)
            ui { kvCacheBytes = bytes }
        }
    }

    fun clearKvCache() {
        if (kvSaving) {
            loadStatus = "Wait for the KV save to finish, then clear."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            kvCacheDir.deleteRecursively()
            ui {
                kvCacheBytes = 0L
                loadStatus = "KV cache cleared."
            }
        }
    }

    private fun modelFingerprint(): String {
        val info = modelInfo ?: return ""
        val eff = info.effectiveConfig ?: engine.effectiveConfig()
        val fa = eff?.flashAttention ?: settings.flash
        val mmap = eff?.useMmap ?: true
        return KvCacheStore.sha256(
            "${info.description}|${info.fileType}|${info.sizeBytes}|${info.architecture}|" +
                "${info.gpuLayers}|fa=$fa|mmap=$mmap|proj=${projectorIdentity()}",
        )
    }

    private fun kvCacheType(): String =
        modelInfo?.effectiveConfig?.kvCacheType
            ?: engine.effectiveConfig()?.kvCacheType
            ?: if ((modelInfo?.gpuLayers ?: 0) > 0 && settings.flash) "Q8_0" else "F16"

    /** Loads a validated sidecar into the live context. Any mismatch is a miss, never a crash. */
    private suspend fun tryWarmKvCache(prior: List<ChatMessage>): Boolean {
        if (!settings.saveKvCache || !engine.isLoaded) return false
        ui { kvResumeMillis = -1L }
        val started = System.currentTimeMillis()
        val session = currentSession ?: return false
        val dir = kvCacheDir
        val meta = KvCacheStore.readMeta(KvCacheStore.metaFile(dir, session.id)) ?: return false
        val tag = assembleForTurn(
            userText = "",
            prior = prior,
            includeCurrentUserInLore = false,
            includeRetrieval = false,
        ).promptHash
        val compatible = meta.matches(
            modelFingerprint = modelFingerprint(),
            nCtx = capacity,
            kvCacheType = kvCacheType(),
            backendMode = activeBackendLabel,
            nGpuLayers = modelInfo?.gpuLayers ?: 0,
            savedTokenCount = null,
            promptHash = tag,
        )
        if (!compatible) {
            KvCacheStore.discard(dir, session.id)
            return false
        }
        val loaded = runCatching {
            engine.loadKvCache(KvCacheStore.stateFile(dir, session.id).absolutePath)
        }.getOrDefault(-1)
        if (loaded <= 0 || loaded != meta.savedTokenCount) {
            engine.reset()
            KvCacheStore.discard(dir, session.id)
            return false
        }
        // The restored state ends at the previous assistant reply; the new user
        // turn is prefilled by the normal generate() call.
        ui {
            promptProgress = ""
            kvResumeMillis = (System.currentTimeMillis() - started).coerceAtLeast(0L)
        }
        return true
    }

    /**
     * Explicit manual persistence after a turn. No reply schedules this.
     *
     * @return tokens persisted, or 0 when the chat is too short, the commit
     * failed, or persistence is off — so the caller can report the truth.
     */
    private fun saveKvCacheAfterTurn(sessionId: String): Int {
        if (!settings.saveKvCache || !engine.isLoaded) return 0
        // A vision turn's positions belong to multimodal embeddings that a text
        // restore cannot replay; native code reports -1 for the same reason.
        if (sessionEndsOnImageTurn(sessionId)) return 0
        val dir = kvCacheDir
        if (!dir.exists() && !dir.mkdirs()) return 0
        val tokens = runCatching {
            engine.saveKvCache(KvCacheStore.tempFile(dir, sessionId).absolutePath)
        }.getOrDefault(-1)
        if (tokens < KvCacheStore.MIN_SAVE_TOKENS) {
            // Too small to be worth the write: a 1K-token prefill is cheaper than
            // serialising and validating a cache file.
            KvCacheStore.tempFile(dir, sessionId).delete()
            return 0
        }
        val tag = assembleForTurn(
            userText = "",
            prior = store.allMessages(sessionId),
            includeCurrentUserInLore = false,
            includeRetrieval = false,
        ).promptHash
        val meta = KvCacheMeta(
            chatId = sessionId,
            modelFingerprint = modelFingerprint(),
            nCtx = capacity,
            kvCacheType = kvCacheType(),
            backendMode = activeBackendLabel,
            nGpuLayers = modelInfo?.gpuLayers ?: 0,
            llamaCommit = KvCacheStore.LLAMA_COMMIT,
            savedTokenCount = tokens,
            promptHash = tag,
            savedAt = System.currentTimeMillis(),
        )
        if (!KvCacheStore.commit(dir, sessionId, meta)) return 0
        KvCacheStore.prune(dir, sessionId)
        val bytes = KvCacheStore.sizeBytes(dir)
        ui { kvCacheBytes = bytes }
        return tokens
    }

    /** True when the newest user turn in [sessionId] was sent with an image. */
    private fun sessionEndsOnImageTurn(sessionId: String): Boolean = runCatching {
        store.allMessages(sessionId).lastOrNull { it.role == "user" }?.imagePath != null
    }.getOrDefault(false)

    /**
     * REG-07-01: the only path that writes a sidecar.
     *
     * Nothing schedules this after a reply. [kvSaving] makes the send gate and
     * every other engine owner refuse while the native call runs, and
     * [KvCacheSaveOwnership] keeps the claim until the synchronous JNI call has
     * actually returned. No cancel is offered or recorded: a native write cannot
     * be interrupted safely, so advertising an early cancellation would be false.
     */
    fun saveKvCacheNow() {
        val session = currentSession ?: run {
            kvSaveStatus = "Open a chat before saving its KV cache."
            return
        }
        if (sessionEndsOnImageTurn(session.id)) {
            kvSaveStatus =
                "This chat's last turn carried an image. A text KV cache cannot replay visual tokens, so nothing was saved."
            return
        }
        if (!KvCachePolicy.manualSaveAllowed(settings.saveKvCache, engine.isLoaded, !busy)) {
            kvSaveStatus = when {
                !settings.saveKvCache -> "Turn on disk KV cache first."
                !engine.isLoaded -> "Load a model before saving the KV cache."
                else -> "Wait for the current task to finish, then save."
            }
            return
        }
        val ticket = kvSaveOwnership.begin() ?: return
        kvSaving = true
        kvSaveStatus = "Saving… chat stays paused until the native write returns."
        Diagnostics.record("chat", "KV_SAVE_REQUESTED", "session=${session.id.take(8)}")
        val job = viewModelScope.launch(inference) {
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                engineMutex.withLock {
                    if (isGenerating || summarizing || benchmarking || studioBusy || labRunning ||
                        !engine.isLoaded
                    ) {
                        Diagnostics.record("chat", "KV_SAVE_SKIPPED", "reason=engine-owned")
                        ui { kvSaveStatus = "The engine was busy — nothing was written." }
                        return@withLock
                    }
                    val owner = claimEngine(EngineOwner.KV_SAVE)
                    if (owner == null) {
                        ui { kvSaveStatus = ENGINE_BUSY }
                        return@withLock
                    }
                    try {
                        Diagnostics.record("chat", "KV_SAVE_STARTED", "session=${session.id.take(8)}")
                        val tokens = saveKvCacheAfterTurn(session.id)
                        val bytes = KvCacheStore.sizeBytes(kvCacheDir)
                        Diagnostics.record(
                            "chat",
                            "KV_SAVE_DONE",
                            "ms=${android.os.SystemClock.elapsedRealtime() - started} tokens=$tokens",
                        )
                        ui {
                            kvSaveStatus = if (tokens >= KvCacheStore.MIN_SAVE_TOKENS) {
                                "Saved ${KvCacheStore.formatBytes(bytes)} — restored next time this chat opens."
                            } else {
                                "This chat is shorter than 1K tokens, so no cache file was written."
                            }
                        }
                    } finally {
                        releaseEngine(owner)
                        // Ownership is only advertised as released here: the
                        // synchronous native write has actually returned.
                        Diagnostics.record(
                            "chat",
                            "KV_SAVE_EXITED",
                            "ms=${android.os.SystemClock.elapsedRealtime() - started}",
                        )
                    }
                }
            } catch (e: CancellationException) {
                Diagnostics.record("chat", "KV_SAVE_CANCEL_REQUESTED", "vm-scope")
                throw e
            } catch (t: Throwable) {
                Diagnostics.record("chat", "KV_SAVE_FAILED", Diagnostics.describeFailure(t))
                ui { kvSaveStatus = "The KV cache was not saved." }
            }
        }
        // A cancelled scope can skip the body entirely; release from the job so
        // a dead scope cannot strand the single save owner.
        job.invokeOnCompletion {
            kvSaveOwnership.release(ticket)
            ui { kvSaving = false }
        }
    }

    // ------------------------------------------------------------------ cloud
    fun updateCloudMode(enabled: Boolean) {
        if (!cloudSupported) return
        cloudMode = enabled
        settings.cloudMode = enabled
        cancelPrewarm()
        invalidateDraft()
    }

    fun applyCloudPreset(preset: CloudPreset) {
        settings.cloudPreset = preset.label
        if (preset != CloudPreset.CUSTOM) settings.cloudEndpoint = preset.baseUrl
        cloudModels = emptyList()
    }

    fun cloudHasKey(): Boolean = runCatching { cloudClient.hasApiKey() }.getOrDefault(false)

    fun saveCloudKey(key: String): String? = try {
        cloudClient.saveApiKey(key)
        null
    } catch (t: Throwable) {
        t.message ?: "Could not store the API key."
    }

    fun clearCloudKey() {
        runCatching { cloudClient.clearApiKey() }
    }

    fun fetchCloudModels() {
        if (!cloudSupported || cloudBusy) return
        cloudBusy = true
        cloudAuthFailed = false
        // A fresh handshake owns its own result: the previous provider's model
        // list must not be reported as this request's success.
        cloudModels = emptyList()
        cloudFetchError = null
        stopCloudRetryCountdown()
        viewModelScope.launch {
            try {
                val models = withContext(Dispatchers.IO) { cloudClient.listModels(settings.cloudEndpoint) }
                cloudModels = models.take(200)
                cloudAuthFailed = false
                if (models.isEmpty()) {
                    cloudFetchError = "The provider returned no models."
                    chatError = "The provider returned no models."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                cloudFetchError = message
                // A68: only the provider's own status can mark the credential wrong.
                // Classify by the HTTP status, never by a body that may mention 401.
                val status = (e as? CloudHttpException)?.statusCode
                cloudAuthFailed = if (status != null) {
                    status == 401 || status == 403
                } else {
                    message.contains("HTTP 401") || message.contains("HTTP 403")
                }
                // A67: the countdown exists only when this request carried Retry-After.
                startCloudRetryCountdown((e as? CloudHttpException)?.retryAfterSeconds)
                chatError = "Fetch models: $message"
            } finally {
                cloudBusy = false
            }
        }
    }

    private fun startCloudRetryCountdown(seconds: Int?) {
        stopCloudRetryCountdown()
        val total = seconds ?: 0
        if (total <= 0) return
        cloudRetryIn = total
        cloudRetryJob = viewModelScope.launch {
            while (cloudRetryIn > 0) {
                delay(1_000.milliseconds)
                cloudRetryIn -= 1
            }
        }
    }

    /** Cancels the 429 countdown; called before every new handshake. */
    fun stopCloudRetryCountdown() {
        cloudRetryJob?.cancel()
        cloudRetryJob = null
        cloudRetryIn = 0
    }

    fun dismissDiffusionModel() {
        diffusionModel = null
    }

    /** Standard edition only: stream an OpenAI-compatible reply into the chat. */
    private fun sendCloud(
        text: String,
        replaceFrom: Int?,
        replaceIndex: Int? = null,
        /** False for Retry: the accepted user turn is already in the chat. */
        appendUser: Boolean = true,
    ): Boolean {
        val preset = CloudPreset.byLabel(settings.cloudPreset)
        val session = currentSession
        val cutoffIndex = when {
            replaceIndex != null -> currentMessages.subList(0, replaceIndex).indexOfLast { it.role == "user" }.coerceAtLeast(0)
            replaceFrom != null -> replaceFrom
            else -> null
        }
        val storedHistory = session?.let { chatSession ->
            if (cutoffIndex != null) {
                val targetOrdinal = chatSession.oldestOrdinal + cutoffIndex
                store.messagesBefore(chatSession.id, targetOrdinal)
            } else {
                store.allMessages(chatSession.id)
            }
        }.orEmpty()
        val historyMessages = storedHistory.ifEmpty {
            cutoffIndex?.let { currentMessages.take(it) } ?: currentMessages.toList()
        }.let { history ->
            // A Retry reuses the user turn that is already at the end of the
            // stored history; dropping it here keeps the prompt from containing
            // the same turn twice.
            if (!appendUser && history.lastOrNull()?.role == "user") history.dropLast(1) else history
        }
        if (preset.needsKey && !cloudHasKey()) {
            failSend("Cloud", "Add an API key in Settings → Cloud API before using Cloud mode.")
            return false
        }
        if (settings.cloudModel.isBlank()) {
            failSend("Cloud", "Choose a cloud model in Settings → Cloud API.")
            return false
        }
        if (replaceIndex == null && appendUser) {
            input = ""
            attachment = null
            attachmentRequest++
        }
        val targetSessionId = session?.id
        val targetMessageId = replaceIndex?.let { currentMessages.getOrNull(it)?.id }
        stopRequested = false
        regeneratingMessageId = targetMessageId
        isGenerating = true
        streamActive = true
        thinkingStartMs = 0L
        lastThinkingSeconds = null
        lastThinkingOwner = null
        coalescer.reset()
        publishStream("")
        isPrefilling = false
        lastTokens = 0
        lastTps = 0.0
        cloudJob = viewModelScope.launch {
            val thinking = StringBuilder()
            val answer = StringBuilder()
            var cloudThinkingStart = 0L
            var cloudThinkingSeconds: Double? = null
            val backend = "Cloud · ${preset.label}"
            fun render(): String = buildString {
                val hasReasoning = thinking.any { !it.isWhitespace() }
                if (hasReasoning) {
                    append(ThinkBlocks.SHORT_OPEN).append(thinking).append(ThinkBlocks.SHORT_CLOSE)
                }
                append(answer)
            }.also { full ->
                publishStream(
                    text = full,
                    reasoning = if (thinking.any { !it.isWhitespace() }) thinking.toString() else "",
                    answer = answer.toString(),
                    hasSplit = true,
                )
            }
            fun commitCloudReply(replyText: String, cutOff: Boolean) {
                if (replyText.isBlank() || currentSession?.id != targetSessionId) return
                val hasReasoning = cloudThinkingSeconds != null && ThinkBlocks.hasMeaningfulReasoning(replyText)
                val cloudTiming = cloudThinkingSeconds?.let { sec ->
                    ReplyTiming(0, 0.0, 0, 0.0, 0.0, 0, 0, thinkingMs = sec * 1000.0)
                }
                if (targetMessageId == null) {
                    val committed = ChatMessage(
                        "assistant",
                        replyText,
                        cutOff = cutOff,
                        timing = cloudTiming,
                        backend = backend,
                    )
                    currentMessages.add(committed)
                    if (hasReasoning) lastThinkingOwner = committed.id to 0
                } else {
                    val resolvedIdx = currentMessages.indexOfFirst { it.id == targetMessageId }
                    if (resolvedIdx < 0) return
                    val previous = currentMessages[resolvedIdx]
                    val identical = previous.variants.lastOrNull()?.content == replyText ||
                        (previous.variants.isEmpty() && previous.content == replyText)
                    val swiped = if (identical) {
                        if (previous.variants.isEmpty()) previous else previous.withVariantAt(previous.variants.lastIndex)
                    } else {
                        previous.swipeTo(
                            replyText,
                            timingJson = com.littlebit.chat.data.db.ChatSql.timingJson(cloudTiming),
                            now = System.currentTimeMillis(),
                        )
                    }
                    currentMessages[resolvedIdx] = swiped.copy(cutOff = cutOff, timing = cloudTiming, backend = backend)
                    if (hasReasoning) lastThinkingOwner = targetMessageId to swiped.activeVariant
                }
            }
            try {
                if (replaceIndex == null && appendUser) {
                    if (replaceFrom != null) {
                        while (currentMessages.size > replaceFrom) currentMessages.removeAt(currentMessages.lastIndex)
                    }
                    currentMessages.add(ChatMessage("user", text, fast = fastMode))
                    syncActiveToStore()
                }
                val assembled = assembleForTurn(
                    userText = text,
                    prior = historyMessages,
                    fast = false,
                    grounded = false,
                )
                val cloudMessages = buildList {
                    if (assembled.system.isNotBlank()) add("system" to assembled.system)
                    assembled.turns.forEach { add(it.role to it.content) }
                }
                val request = CloudRequest(
                    endpoint = settings.cloudEndpoint,
                    model = settings.cloudModel.trim(),
                    messages = cloudMessages,
                    temperature = assistantTemperature ?: settings.temperature,
                    maxTokens = assistantMaxTokens ?: settings.maxTokens,
                )
                var nextUpdate = 0L
                withContext(Dispatchers.IO) {
                    cloudClient.stream(request) { chunk ->
                        if (stopRequested) throw CancellationException("Stopped")
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (chunk.reasoning.isNotEmpty()) {
                            thinking.append(chunk.reasoning)
                            if (cloudThinkingStart == 0L && chunk.reasoning.any { !it.isWhitespace() }) {
                                cloudThinkingStart = now
                                ui { thinkingStartMs = now }
                            }
                        }
                        if (chunk.content.isNotEmpty()) {
                            if (cloudThinkingStart > 0L && cloudThinkingSeconds == null && chunk.content.any { !it.isWhitespace() }) {
                                cloudThinkingSeconds = ((now - cloudThinkingStart).coerceAtLeast(100L)) / 1000.0
                                val elapsed = cloudThinkingSeconds
                                ui { lastThinkingSeconds = elapsed }
                            }
                            answer.append(chunk.content)
                        }
                        if (now >= nextUpdate) {
                            render()
                            nextUpdate = now + 32L
                        }
                    }
                }
                if (cloudThinkingStart > 0L && cloudThinkingSeconds == null && thinking.any { !it.isWhitespace() }) {
                    cloudThinkingSeconds = ((android.os.SystemClock.elapsedRealtime() - cloudThinkingStart).coerceAtLeast(100L)) / 1000.0
                    lastThinkingSeconds = cloudThinkingSeconds
                }
                val completed = render()
                commitCloudReply(completed, cutOff = false)
                publishStream("")
                syncActiveToStore()
            } catch (expected: CancellationException) {
                if (cloudThinkingStart > 0L && cloudThinkingSeconds == null && thinking.any { !it.isWhitespace() }) {
                    cloudThinkingSeconds = ((android.os.SystemClock.elapsedRealtime() - cloudThinkingStart).coerceAtLeast(100L)) / 1000.0
                    lastThinkingSeconds = cloudThinkingSeconds
                }
                // A stop mid-stream still commits what arrived, so the reply is kept.
                commitCloudReply(render(), cutOff = true)
                publishStream("")
                syncActiveToStore()
            } catch (e: Exception) {
                if (cloudThinkingStart > 0L && cloudThinkingSeconds == null && thinking.any { !it.isWhitespace() }) {
                    cloudThinkingSeconds = ((android.os.SystemClock.elapsedRealtime() - cloudThinkingStart).coerceAtLeast(100L)) / 1000.0
                    lastThinkingSeconds = cloudThinkingSeconds
                }
                val partial = render()
                commitCloudReply(partial, cutOff = true)
                publishStream("")
                if (partial.isNotBlank()) syncActiveToStore()
                failSend(
                    "Cloud",
                    "Cloud: ${e.message ?: e.javaClass.simpleName}",
                    ::retryLastSend,
                )
            } finally {
                regeneratingMessageId = null
                isStopping = false
                cloudJob = null
                streamActive = false
                isGenerating = false
            }
        }
        return true
    }

    // Deliberately the LAST thing in the class body: property initializers run in
    // source order, and this block reaches into `busy`, `input`, `currentMessages`
    // and other snapshot state through `createChat()`/`activate()`. Running it
    // before those delegates existed threw an NPE during ViewModel construction.
    init {
        store.load()
        store.lastError?.let { chatError = it }
        val restored = store.sessions.firstOrNull()
        if (restored != null) activate(restored) else activate(store.newDraftSession())
        refreshLocalModels()
        val (loadedAssistants, active) = assistantStore.load(settings.persona, settings.systemPrompt, settings.customPrompt)
        assistants = loadedAssistants
        activeAssistantId = active
        notes = notesStore.load()
        lorebookStore.load()
        if (active != null) applyAssistant(loadedAssistants.firstOrNull { it.id == active }, persist = false)
        if (cloudClient.supported) cloudMode = settings.cloudMode
        refreshKvCacheSize()
        // A 6 GB-class phone keeps the safe 2K window on first launch. An explicit
        // user choice is never overwritten.
        if (!settings.contextSizeChosen && RamBudgetEstimator.isSmallDevice(ramInfo().first)) {
            settings.contextSize = 2048
        }
    }

    private class SpeculativeDraft(
        val prompt: String,
        val sampling: SamplingParams,
        var formatted: String = "",
        var promptHash: String = "",
        var result: GenerateResult? = null,
        val buffer: StringBuilder = StringBuilder(),
        @Volatile var tokens: Int = 0,
        @Volatile var isComplete: Boolean = false,
    )
}

/** Asked when an image is sent with no typed text, so the turn is still a question. */
private const val DEFAULT_VISION_PROMPT = "Describe this image in detail."
