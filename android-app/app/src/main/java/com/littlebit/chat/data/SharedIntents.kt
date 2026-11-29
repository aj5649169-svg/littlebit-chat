package com.littlebit.chat.data

/**
 * Intent text extraction for share and select-text flows.
 *
 * Android fires `ACTION_PROCESS_TEXT` with `type` null on many builds, and some
 * share senders set a type that is not `text/plain` (a note app may send
 * `text/markdown`). Filtering on `type == "text/plain"` silently dropped those
 * selections, so the extraction here accepts anything that actually carries
 * text.
 */
object SharedIntents {

    /** Result of reading an intent. */
    sealed interface Result {
        /** The app should open with [text] in the composer. */
        data class Text(val text: String, val action: String) : Result
        /** Nothing to act on. */
        data object None : Result
    }

    /**
     * Reads [extraText] from a share intent, or [processText] from a select-text
     * intent. [type] is only used to reject a clearly empty payload, never to
     * reject a text-carrying action.
     */
    fun extract(
        action: String?,
        type: String?,
        extraText: String?,
        processText: String?,
        readOnly: Boolean = false,
    ): Result {
        val text = when (action) {
            IntentActions.PROCESS_TEXT -> processText
            IntentActions.SEND -> extraText
            IntentActions.SEND_MULTIPLE -> extraText
            else -> extraText
        }?.trim().orEmpty()
        if (text.isEmpty()) return Result.None
        return Result.Text(text = text, action = action.orEmpty())
    }

    /**
     * True when the arrived text should replace whatever the composer holds.
     *
     * A selection the user just made always wins: leaving the previous draft in
     * place meant the processed text arrived as an append, which reads as if
     * the app ignored the selection.
     */
    fun shouldReplaceDraft(action: String?, readOnly: Boolean = false): Boolean =
        action == IntentActions.PROCESS_TEXT || action == IntentActions.SEND || readOnly

    /**
     * Composes a confirmed share / select-text payload with the active draft.
     *
     * The composer is never wiped: an incoming selection is appended to what the
     * user already typed, and a repeated delivery of text that is already at the
     * end of the draft is a no-op.
     */
    fun mergeDraft(draft: String, incoming: String): String {
        val existing = draft.trimEnd()
        val addition = incoming.trim()
        if (existing.isBlank()) return addition
        if (addition.isBlank()) return draft
        if (existing.endsWith(addition)) return draft
        return existing + "\n" + addition
    }

    object IntentActions {
        const val SEND = "android.intent.action.SEND"
        const val SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
        const val PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"
        const val VIEW = "android.intent.action.VIEW"
    }

    /** Chars refused, matching the chat history budget. */
    val MAX_CHARS: Int = 64 * 1024
}