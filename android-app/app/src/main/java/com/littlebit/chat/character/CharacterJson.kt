package com.littlebit.chat.character

import com.littlebit.chat.data.ChatBudget

/**
 * Pure JSON read/write for character cards.
 *
 * Accepts the `chara_card_v2` shape produced by SillyTavern and the flat
 * `chara_card_v1` shape produced by older editors, and always writes v2.
 *
 * Size caps mirror [ChatBudget]: a 20 MB "card" is a corrupt download, not a
 * character, and must never be parsed into the heap.
 */
object CharacterJson {

    /** Refuse to decode above this size, matching the chat history budget. */
    const val MAX_DECODED_CHARS: Long = 2L * 1024 * 1024

    private const val MAX_NAME_CHARS = 200
    private const val MAX_FIELD_CHARS = 64 * 1024

    /** Result of a parse attempt; failures carry a user-visible reason. */
    sealed interface Result {
        data class Success(val card: CharacterCard) : Result
        data class Failure(val message: String) : Result
    }

    /**
     * Parses a card document. The card `id` is assigned when the document does not carry
     * one inside `extensions`, so an imported card keeps a stable identity.
     */
    fun parse(json: String, fallbackId: String? = null): Result {
        if (json.isBlank()) return Result.Failure("That card is empty.")
        if (json.length > MAX_DECODED_CHARS) {
            return Result.Failure(
                "Card is ${json.length / (1024 * 1024)} MB, above the 2 MB limit.",
            )
        }
        // A truncated or trailing-content document parses to null and fails here.
        val root = runCatching { MiniJson.parse(json) }.getOrNull() as? Map<*, *>
            ?: return Result.Failure("Not a character card.")
        val spec = (root["spec"] as? String)?.takeIf { it.isNotBlank() } ?: SPEC_DEFAULT

        return when (spec) {
            CharacterCard.SPEC_V2 -> {
                val data = root["data"] as? Map<*, *> ?: root
                Result.Success(readCard(data, spec, root, fallbackId))
            }
            CharacterCard.SPEC_V1 -> Result.Success(readFlat(root, spec, fallbackId))
            // Documented-but-unversioned files from early editors: read the flat
            // shape and re-tag as v2 on the next write.
            else -> Result.Success(readFlat(root, CharacterCard.SPEC_V1, fallbackId))
        }
    }

    private const val SPEC_DEFAULT = CharacterCard.SPEC_V1

    private fun isV2(spec: String): Boolean = spec == CharacterCard.SPEC_V2

    private fun readCard(
        data: Map<*, *>,
        spec: String,
        root: Map<*, *>,
        fallbackId: String?,
    ): CharacterCard {
        val extensions = MiniJson.stringMap(data["extensions"]).ifEmpty {
            MiniJson.stringMap(root["extensions"])
        }
        val id = extensions["littlebit_id"]?.takeIf { it.isNotBlank() } ?: fallbackId.orEmpty()
        return CharacterCard(
            id = id.ifBlank { CharacterCard.blank().id },
            name = cap(MiniJson.stringOrEmpty(data["name"])),
            description = cap(MiniJson.stringOrEmpty(data["description"])),
            personality = cap(MiniJson.stringOrEmpty(data["personality"])),
            scenario = cap(MiniJson.stringOrEmpty(data["scenario"])),
            firstMessage = cap(MiniJson.stringOrEmpty(data["first_mes"])),
            messageExample = cap(MiniJson.stringOrEmpty(data["mes_example"])),
            systemPrompt = readOptional(data["system_prompt"]),
            postHistoryInstructions = readOptional(data["post_history_instructions"]),
            alternateGreetings = MiniJson.stringList(data["alternate_greetings"]).map(::cap),
            creatorNotes = cap(MiniJson.stringOrEmpty(data["creator_notes"])),
            tags = MiniJson.stringList(data["tags"]).map { it.take(64) },
            spec = if (isV2(spec)) CharacterCard.SPEC_V2 else CharacterCard.SPEC_V1,
            createdAt = (data["created_at"] as? Number)?.toLong()
                ?: (root["created_at"] as? Number)?.toLong()
                ?: System.currentTimeMillis(),
        )
    }

    private fun readFlat(
        root: Map<*, *>,
        spec: String,
        fallbackId: String?,
    ): CharacterCard = readCard(root, CharacterCard.SPEC_V1, root, fallbackId).let { card ->
        card.copy(spec = if (isV2(spec)) CharacterCard.SPEC_V2 else CharacterCard.SPEC_V1)
    }

    private fun readOptional(value: Any?): String? {
        val text = MiniJson.stringOrEmpty(value)
        return text.ifBlank { null }?.let(::cap)
    }

    private fun cap(text: String): String = text.take(MAX_FIELD_CHARS)

    /** Serializes a card in the canonical `chara_card_v2` field order. */
    fun write(card: CharacterCard): String {
        val extensions = LinkedHashMap<String, String>(card.extensions)
        extensions["littlebit_id"] = card.id
        extensions["littlebit_version"] = WRITE_VERSION.toString()
        val data = LinkedHashMap<String, Any?>()
        data["name"] = card.name.take(MAX_NAME_CHARS)
        data["description"] = card.description
        data["personality"] = card.personality
        data["scenario"] = card.scenario
        data["first_mes"] = card.firstMessage
        data["mes_example"] = card.messageExample
        if (card.systemPrompt != null) data["system_prompt"] = card.systemPrompt
        if (card.postHistoryInstructions != null) {
            data["post_history_instructions"] = card.postHistoryInstructions
        }
        data["alternate_greetings"] = card.alternateGreetings
        data["creator_notes"] = card.creatorNotes
        data["tags"] = card.tags
        data["extensions"] = extensions
        data["created_at"] = card.createdAt
        val root = LinkedHashMap<String, Any?>()
        root["spec"] = CharacterCard.SPEC_V2
        root["data"] = data
        return toJson(root)
    }

    /** Raw extension value helper for links and presets stored on a card. */
    fun extension(card: CharacterCard, key: String): String? = card.extensions[key]?.takeIf { it.isNotBlank() }

    const val WRITE_VERSION = 1
}