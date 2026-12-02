package com.littlebit.chat.ui

/** Applies a final transcript to the current draft. Null means the transcript was empty. */
internal fun appendDictationToDraft(draft: String, transcript: String): String? {
    val clean = transcript.trim()
    if (clean.isEmpty()) return null
    val separator = if (draft.isEmpty() || draft.last().isWhitespace()) "" else " "
    return draft + separator + clean
}
