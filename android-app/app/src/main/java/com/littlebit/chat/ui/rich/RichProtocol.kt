package com.littlebit.chat.ui.rich

/** Optional presentation instructions for requests that explicitly ask for a visual. */
object RichProtocol {
    private val chart = Regex("""\b(?:chart|graph|plot|visuali[sz]e)\b""", RegexOption.IGNORE_CASE)
    private val map = Regex("""\b(?:map|latitude|longitude|coordinates)\b""", RegexOption.IGNORE_CASE)
    private val code = Regex("""\b(?:code|program|script|implement|python|kotlin|javascript|function)\b|\bc\+\+""", RegexOption.IGNORE_CASE)

    fun systemHint(userText: String, offline: Boolean): String {
        if (code.containsMatchIn(userText)) return ""
        return when {
            chart.containsMatchIn(userText) ->
                "If the user supplied numeric data, use ordinary Markdown plus a ```chart fence: " +
                    "kind: bar, line or pie, then one label | number per line. Close the fence."
            map.containsMatchIn(userText) && !offline ->
                "Use an ordinary HTTPS map link when known, or a ```littlebit-rich fence with separate " +
                    "type: map, lat: number, lon: number and label: name lines. Close the fence. Never guess coordinates."
            else -> ""
        }
    }
}
