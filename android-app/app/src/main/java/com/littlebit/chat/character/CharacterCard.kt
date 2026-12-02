package com.littlebit.chat.character

import java.util.UUID

/**
 * One character card, in the SillyTavern `chara_card_v2` field layout.
 *
 * A v1 (flat) card is lifted into the same shape at parse time so the rest of
 * the app only ever sees v2 fields. [systemPrompt] and
 * [postHistoryInstructions] are null for v1 cards, which never had them, so a
 * "is this card explicit?" check can tell "absent" from "empty".
 */
data class CharacterCard(
    val id: String,
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val messageExample: String = "",
    val systemPrompt: String? = null,
    val postHistoryInstructions: String? = null,
    val alternateGreetings: List<String> = emptyList(),
    val creatorNotes: String = "",
    val tags: List<String> = emptyList(),
    val extensions: Map<String, String> = emptyMap(),
    /** `chara_card_v1` or `chara_card_v2`. */
    val spec: String = SPEC_V2,
    val createdAt: Long = 0L,
) {
    /** Greeting shown when a chat starts: index 0, then alternates. */
    fun greeting(index: Int = 0): String {
        if (alternateGreetings.isEmpty()) return firstMessage
        val slot = index.coerceIn(alternateGreetings.indices)
        return alternateGreetings[slot]
    }

    /** Prompt block sent as the card system message; blank when the card has none. */
    fun cardSystemPrompt(): String = systemPrompt?.takeIf { it.isNotBlank() }.orEmpty()

    val isV1: Boolean get() = spec == SPEC_V1

    val isBlank: Boolean get() = name.isBlank() && description.isBlank() && firstMessage.isBlank()

    /** Small label used in lists and links. */
    val label: String get() = name.ifBlank { "Unnamed card" }

    companion object {
        const val SPEC_V1 = "chara_card_v1"
        const val SPEC_V2 = "chara_card_v2"

        /** A new blank card, used by the create action. */
        fun blank(): CharacterCard = CharacterCard(
            id = UUID.randomUUID().toString(),
            name = "",
            spec = SPEC_V2,
            createdAt = System.currentTimeMillis(),
        )
    }
}

/** Character link metadata stored on an assistant. */
data class CharacterLink(
    val characterId: String = "",
    val templateId: String = "",
    val samplerPresetId: String = "",
    val modelUri: String = "",
) {
    val hasCharacter: Boolean get() = characterId.isNotBlank()
    val isEmpty: Boolean
        get() = characterId.isBlank() && templateId.isBlank() &&
            samplerPresetId.isBlank() && modelUri.isBlank()
}