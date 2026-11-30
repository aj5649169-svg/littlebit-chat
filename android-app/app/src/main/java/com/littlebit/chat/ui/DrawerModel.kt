package com.littlebit.chat.ui

/**
 * Pure navigation order for the Gemini-style drawer.
 *
 * Workspace tools sit above chat history; Prompt Inspector and Plugins stay
 * behind the collapsible "More tools" row so the primary surfaces stay quiet.
 * Pure Kotlin so the ordering and collapse rules are JVM-testable.
 */
object DrawerModel {

    enum class Tool(val label: String, val inMoreTools: Boolean) {
        MODEL_HUB("Model Hub", false),
        IMAGE_STUDIO("Image Studio", false),
        CHARACTERS("Characters & Notes", false),
        LOREBOOKS("Lorebooks", false),
        PROMPT_INSPECTOR("Prompt Inspector", true),
        PLUGINS("Plugins & Tools", true),
    }

    val SECTIONS = listOf("Workspace", "Chats")

    val primaryTools: List<Tool> = Tool.entries.filter { !it.inMoreTools }
    val moreTools: List<Tool> = Tool.entries.filter { it.inMoreTools }

    fun tools(moreExpanded: Boolean): List<Tool> =
        primaryTools + if (moreExpanded) moreTools else emptyList()

    fun <T> visibleChats(chats: List<T>, showAll: Boolean, limit: Int = 12): List<T> =
        if (showAll) chats else chats.take(limit.coerceAtLeast(0))
}
