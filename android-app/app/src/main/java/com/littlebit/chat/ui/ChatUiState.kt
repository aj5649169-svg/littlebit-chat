package com.littlebit.chat.ui

import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.data.lore.Lorebook

/** The eight screens a [ChatAction] can target. */
enum class Screen {
    CHAT,
    HISTORY,
    MODEL_HUB,
    SETTINGS,
    IMAGE_STUDIO,
    ASSISTANTS,
    LOREBOOKS,
    PROMPT_INSPECTOR,
}

/**
 * Immutable snapshot of everything the UI renders.
 *
 * Screens read this instead of poking at `ChatViewModel` fields, so a shared
 * refactor (and the v1.4.0 pass) can re-layout a screen without inheriting
 * hidden mutable state. Deriving it from the existing snapshot state changes no
 * behaviour: the same values are read, once per recomposition, through a stable
 * data class.
 */
data class ChatUiState(
    val currentScreen: Screen = Screen.CHAT,
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val busy: Boolean = false,
    val streaming: Boolean = false,
    val stream: String = "",
    val streamReasoning: String = "",
    val streamAnswer: String = "",
    val streamHasSplit: Boolean = false,
    val isPrefilling: Boolean = false,
    val promptProgress: String = "",
    val promptDecoded: Boolean = false,
    val chatError: String? = null,
    val sessions: List<ChatSession> = emptyList(),
    val activeSessionId: String? = null,
    val activeSessionTitle: String = "",
    val activeSummary: String? = null,
    val summarizedUntil: Int = -1,
    val assistants: List<Assistant> = emptyList(),
    val activeAssistantId: String? = null,
    val characters: List<CharacterCard> = emptyList(),
    val activeCharacterId: String? = null,
    val lorebooks: List<Lorebook> = emptyList(),
    val activeLorebookId: String? = null,
    val modelLoaded: Boolean = false,
    val modelName: String? = null,
    val usedTokens: Int = 0,
    val contextCapacity: Int = 0,
    val lastTps: Double = 0.0,
    val lastTokens: Int = 0,
    val fastMode: Boolean = false,
    val cloudMode: Boolean = false,
    val searchQuery: String = "",
    val sources: List<String> = emptyList(),
    val notes: List<com.littlebit.chat.data.ContextNote> = emptyList(),
    val systemPrompt: String = "",
    val persona: String = "",
    val attachments: Int = 0,
    val unloadBannerVisible: Boolean = false,
    val editingMessageIndex: Int? = null,
    /** A model path is remembered, so Send can reload it before dispatching. */
    val canReloadModel: Boolean = false,
) {
    val hasStream: Boolean get() =
        stream.isNotEmpty() || streamAnswer.isNotEmpty() || streamReasoning.isNotEmpty()
    val contextFraction: Float
        get() = if (contextCapacity > 0) (usedTokens.toFloat() / contextCapacity).coerceIn(0f, 1f) else 0f
    val canSend: Boolean get() = input.isNotBlank() && !busy && (modelLoaded || cloudMode)

    /**
     * The composer's dispatch gate.
     *
     * Matches what the view model actually accepts: a draft or an attachment, an
     * idle engine, and either a loaded model, a cloud route or a remembered model
     * that can be reloaded first. `canSend` stays the stricter text-only check.
     */
    val canDispatch: Boolean
        get() = !busy &&
            (modelLoaded || cloudMode || canReloadModel) &&
            (input.isNotBlank() || attachments > 0)

    /** True when the newest reply carries swipes, so a switcher is worth drawing. */
    val swipesVisible: Boolean get() = messages.lastOrNull()?.hasSwipes == true

    companion object {
        /**
         * Static launch snapshot.
         *
         * It is built from the data-class defaults alone, so constructing it
         * reads no `ChatViewModel` delegate. [com.littlebit.chat.ui.ChatViewModel]
         * uses it as the `stateIn` initial value: an eagerly captured snapshot
         * read `streamActive` before that delegate existed and crashed the app
         * on launch.
         */
        val Initial = ChatUiState()
    }
}

/** Everything the UI can ask the app to do. */
sealed interface ChatAction {
    // ---------------------------------------------------------------- chat
    data object OpenChat : ChatAction
    data object OpenHistory : ChatAction
    data object OpenModelHub : ChatAction
    data object OpenSettings : ChatAction
    data object OpenImageStudio : ChatAction
    data object OpenAssistants : ChatAction
    data object OpenLorebooks : ChatAction
    data object OpenPromptInspector : ChatAction

    data class UpdateInput(val text: String) : ChatAction
    data object Send : ChatAction
    data object StopGeneration : ChatAction
    data class Regenerate(val index: Int) : ChatAction
    data class ContinueReply(val index: Int) : ChatAction
    data class PreviousVariant(val index: Int) : ChatAction
    data class NextVariant(val index: Int) : ChatAction
    data class SelectVariant(val index: Int, val variant: Int) : ChatAction

    /** Rewrites one stored message in place. */
    data class EditMessage(val index: Int, val content: String) : ChatAction
    data class RemoveMessage(val index: Int) : ChatAction
    data object DismissError : ChatAction

    // ------------------------------------------------------------- sessions
    data object NewChat : ChatAction
    data class OpenSession(val id: String) : ChatAction
    data object LoadOlderMessages : ChatAction
    data object SummarizeChat : ChatAction

    // ----------------------------------------------------------- model & IO
    data object UnloadModel : ChatAction
    data object ReloadLastModel : ChatAction
    data class QuickSwitchModel(val uri: String) : ChatAction
    data object DismissUnloadBanner : ChatAction
    data class ImportSharedText(val text: String) : ChatAction
    data class ImportChatJson(val text: String) : ChatAction
    data class ImportSillyTavern(val text: String) : ChatAction
    data class ImportOpenAi(val text: String) : ChatAction
    data class ImportCharacter(val bytes: ByteArray, val name: String) : ChatAction {
        // A data class holding a ByteArray needs structural equality by value,
        // otherwise two imports of the same bytes compare unequal.
        override fun equals(other: Any?): Boolean = other === this ||
            (other is ImportCharacter && other.name == name && other.bytes.contentEquals(bytes))
        override fun hashCode(): Int = (31 * name.hashCode()) + bytes.contentHashCode()
    }
    data class LinkCharacter(val assistantId: String, val characterId: String) : ChatAction
    data class DeleteCharacter(val id: String) : ChatAction

    // --------------------------------------------------------------- lore
    data class ImportLorebook(val bytes: ByteArray, val name: String) : ChatAction {
        override fun equals(other: Any?): Boolean = other === this ||
            (other is ImportLorebook && other.name == name && other.bytes.contentEquals(bytes))
        override fun hashCode(): Int = (31 * name.hashCode()) + bytes.contentHashCode()
    }
    data class SelectLorebook(val id: String) : ChatAction
    data class SetAuthorNote(val text: String, val depth: Int) : ChatAction

    // ---------------------------------------------------------- appearance
    data class SelectAssistant(val id: String) : ChatAction
    data class SelectTemplate(val id: String) : ChatAction
}