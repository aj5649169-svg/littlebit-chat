package com.littlebit.chat.data.prompt

import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.Macros
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.lore.LoreMatch
import com.littlebit.chat.data.lore.LorePosition
import com.littlebit.chat.engine.ChatTemplate
import java.security.MessageDigest

/** One assembled turn, ready for either the local or the cloud engine. */
data class AssembledPrompt(
    val system: String,
    val turns: List<ChatTemplate.Turn>,
    /** Rendered prompt text, empty when the template is MODEL_DEFAULT. */
    val text: String,
    /**
     * SHA-256 over everything the prompt was built from. Any change to lore,
     * an Author's Note, the card or the summary changes this, which is what
     * makes a KV cache cleanly re-sync instead of reusing a stale prefix.
     */
    val promptHash: String,
)

/** User-supplied note injected at a fixed depth from the bottom of history. */
data class AuthorNote(val text: String = "", val depth: Int = 4) {
    val isBlank: Boolean get() = text.isBlank()
}

/**
 * The single prompt assembly path for local and cloud turns.
 *
 * Both engines used to build their own prompt, so a lorebook edit changed the
 * local prompt but never the cloud one, and the KV hash was computed from raw
 * messages. Everything now flows through [assemble], and the hash covers the
 * assembled inputs.
 *
 * Macro expansion happens only on templates, cards, lore and the Author's Note.
 * Raw user chat input is passed through untouched: a user typing `{{char}}`
 * must see it echoed, never replaced.
 */
object PromptAssembler {

    /** Shared Author's Note / lore depth bounds enforced by both sliders and storage. */
    const val MIN_AUTHOR_NOTE_DEPTH = 1
    const val MAX_AUTHOR_NOTE_DEPTH = 99

    /** Empty-state sentinel for "no Author's Note". */
    val NO_NOTE = AuthorNote()

    /**
     * Assembles one turn.
     *
     * [history] is the conversation so far, oldest first, and [userText] is the
     * new turn. [modelDefaultRenderer] renders the [ChatTemplate.MODEL_DEFAULT]
     * case with the engine's own formatting; the hash is computed regardless so
     * cache invalidation never depends on which branch ran.
     */
    fun assemble(
        systemPrompt: String,
        characterCard: CharacterCard?,
        userPersona: String,
        userName: String,
        loreMatches: List<LoreMatch>,
        authorNote: AuthorNote,
        chatSummary: String?,
        history: List<ChatMessage>,
        userText: String,
        fast: Boolean,
        chatTemplate: String,
        customTemplate: String,
        macroValues: Map<String, String> = emptyMap(),
        retrievedContext: String? = null,
        modelDefaultRenderer: ((String, List<ChatTemplate.Turn>) -> String)? = null,
    ): AssembledPrompt {
        val values = mutableMapOf<String, String>()
        if (characterCard != null) values.putAll(Macros.valuesFor(characterCard, userPersona, userName))
        values.putAll(macroValues)

        // The card composes with the system prompt instead of replacing it.
        // They stay apart so BEFORE_CHAR lore can sit ahead of the card alone.
        val personaBlock = systemPrompt.takeIf { it.isNotBlank() }?.let { Macros.expand(it, values) }
        val cardBlocks = ArrayList<String>()
        characterCard?.let { card ->
            listOf(card.description, card.personality, card.scenario, card.cardSystemPrompt())
                .filter { it.isNotBlank() }
                .forEach { cardBlocks.add(Macros.expand(it, values)) }
            card.postHistoryInstructions?.takeIf { it.isNotBlank() }?.let {
                cardBlocks.add(Macros.expand(it, values))
            }
        }

        val matches = loreMatches.filter { it.content.isNotBlank() }
        val beforeChar = matches.filter { it.entry.position == LorePosition.BEFORE_CHAR }
            .map { Macros.expand(it.content, values) }
        val afterChar = matches.filter { it.entry.position == LorePosition.AFTER_CHAR }
            .map { Macros.expand(it.content, values) }

        val system = buildString {
            personaBlock?.let { append(it) }
            if (beforeChar.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(beforeChar.joinToString("\n"))
            }
            cardBlocks.forEach { block -> if (isNotEmpty()) append("\n\n"); append(block) }
            if (afterChar.isNotEmpty()) append("\n\n").append(afterChar.joinToString("\n"))
            if (chatSummary?.isNotBlank() == true) {
                append("\n\nSummary of earlier turns, already discussed with the user:\n")
                append(chatSummary.trim())
            }
            if (retrievedContext?.isNotBlank() == true) {
                append("\n\n").append(retrievedContext.trim())
            }
        }.trim()

        // The Author's Note is placed by depth exactly like an AT_DEPTH entry,
        // so the two features share one placement rule.
        val atDepth = buildList {
            matches.filter { it.entry.position == LorePosition.AT_DEPTH }.forEach {
                add(Macros.expand(it.content, values) to normalizeDepth(it.entry.depth))
            }
            if (!authorNote.isBlank) {
                add(Macros.expand(authorNote.text, values) to normalizeDepth(authorNote.depth))
            }
        }

        val base = history.filter { it.role != "system" || !it.content.isLoreMarker }
            .map { ChatTemplate.Turn(it.role, it.content) } + ChatTemplate.Turn("user", userText)
        val turns = placeAtDepth(base, atDepth)

        val template = ChatTemplate.byId(chatTemplate)
        val text = if (template == ChatTemplate.MODEL_DEFAULT) {
            modelDefaultRenderer?.invoke(system, turns).orEmpty()
        } else {
            template.render(system, turns, customTemplate)
        }

        return AssembledPrompt(
            system = system,
            turns = turns,
            text = text,
            promptHash = hash(
                systemPrompt = system,
                lore = matches.map { it.entry.id to it.content },
                authorNote = authorNote,
                summary = chatSummary.orEmpty(),
                history = history,
                userText = userText,
                fast = fast,
                template = chatTemplate,
                customTemplate = customTemplate,
            ),
        )
    }

    /**
     * Places each `note` at its depth from the bottom of [turns].
     *
     * Depth 1 lands directly above the newest turn. Notes are placed deepest
     * first, so a shallower note's index is unaffected by the earlier inserts
     * and injection order inside a single depth stays stable.
     */
    internal fun placeAtDepth(turns: List<ChatTemplate.Turn>, notes: List<Pair<String, Int>>): List<ChatTemplate.Turn> {
        if (notes.isEmpty() || turns.isEmpty()) return turns
        val result = ArrayList(turns)
        for ((content, depth) in notes.sortedByDescending { it.second }) {
            val index = (result.size - depth).coerceIn(0, result.size)
            result.add(index, ChatTemplate.Turn("system", content))
        }
        return result
    }

    /**
     * Deterministic hash over the assembled inputs.
     *
     * Covers the effective system text, matched lore ids and content, the
     * Author's Note and its depth, the summary, the message roles and content,
     * and the template. Field order is fixed so the hash is stable across runs.
     */
    fun hash(
        systemPrompt: String,
        lore: List<Pair<String, String>>,
        authorNote: AuthorNote,
        summary: String,
        history: List<ChatMessage>,
        userText: String,
        fast: Boolean,
        template: String,
        customTemplate: String = "",
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun feed(value: String) { digest.update(value.toByteArray(Charsets.UTF_8)) }
        fun separator() { digest.update(0x1F) }
        feed(systemPrompt); separator()
        for ((id, content) in lore) { feed(id); separator(); feed(content); separator() }
        feed(authorNote.text); separator()
        feed(authorNote.depth.toString()); separator()
        feed(summary); separator()
        for (message in history) {
            feed(message.role); separator()
            feed(message.content); separator()
        }
        feed(userText); separator()
        feed(if (fast) "fast" else "std"); separator()
        feed(template); separator()
        if (customTemplate.isNotEmpty()) {
            feed(customTemplate); separator()
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(java.util.Locale.ROOT, byte) }
    }

    /** Clamps an Author's Note or lore depth to a usable range. */
    fun normalizeDepth(depth: Int): Int = depth.coerceIn(MIN_AUTHOR_NOTE_DEPTH, MAX_AUTHOR_NOTE_DEPTH)
}

/** Marks a synthetic system turn so it is not double-injected or hashed twice. */
private const val LORE_MARKER = "@lore"

internal val String.isLoreMarker: Boolean get() = startsWith(LORE_MARKER)