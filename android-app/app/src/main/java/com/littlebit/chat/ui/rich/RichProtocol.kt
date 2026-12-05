package com.littlebit.chat.ui.rich

/**
 * T410: the system-prompt contract for structured visual output.
 *
 * Kept separate from [ToolProtocol] because a visual card is *presentation*, not
 * a tool call: nothing runs, nothing is fetched, and the surrounding text is
 * still ordinary Markdown. A malformed block renders as a code block, so the
 * model never gains a way to inject UI it was not granted.
 */
object RichProtocol {

    /**
     * Appended to the assembled system prompt for every reply. Short on purpose:
     * the token budget sees this text on every turn.
     */
    val systemHint: String = buildString {
        append("Visual cards: to show a website, a place or a chart, write one fenced block ")
        append("```littlebit-rich on its own lines. Nothing is fetched; a card opens ")
        append("in-app only when the user taps it. Supported forms:\n")
        append("type: link\\nurl: https://host/path\\ntitle: <short>\\n")
        append("type: map\\nlat: <number>\\nlon: <number>\\nlabel: <short>\\n")
        append("type: chart\\nkind: bar|line|pie\\ntitle: <short>\\n<label> | <number> (2-24 rows)\\n")
        append("type: math\\n<tex>\\n")
        append("Use a card only when it is clearer than text. Never put more than one ")
        append("card in a block, never invent a URL, and keep the answer itself in Markdown.")
    }
}
