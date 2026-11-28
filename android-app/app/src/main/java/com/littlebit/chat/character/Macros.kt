package com.littlebit.chat.character

/**
 * SillyTavern-style template macros.
 *
 * Expansion is deliberately limited to authored templates — card fields, the
 * system prompt, greeting and Author's Note. Raw user chat input is never
 * passed through here: a user typing `{{char}}` must see it echoed literally,
 * not silently replaced.
 *
 * Matching is case-insensitive (`{{Char}}`, `{{CHAR}}`) to match how character
 * cards are written in the wild.
 */
object Macros {

    const val CHAR = "char"
    const val USER = "user"
    const val DESCRIPTION = "description"
    const val PERSONALITY = "personality"
    const val SCENARIO = "scenario"
    const val PERSONA = "persona"

    /** Supported tokens in template order; unknown tokens are left untouched. */
    val SUPPORTED: List<String> = listOf(CHAR, USER, DESCRIPTION, PERSONALITY, SCENARIO, PERSONA)

    private val TOKEN = Regex("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}", RegexOption.IGNORE_CASE)

    /** Tokens present in [template], without expansion. */
    fun tokensIn(template: String): List<String> =
        TOKEN.findAll(template).map { it.groupValues[1].lowercase() }.distinct().toList()

    /**
     * Replaces every supported macro in [template] with [values].
     *
     * [values] keys are lowercase token names. A missing key, a blank value or
     * an unsupported token leaves the original `{{token}}` text in place.
     */
    fun expand(template: String, values: Map<String, String>): String {
        if (template.isEmpty() || !template.contains("{{")) return template
        return TOKEN.replace(template) { match ->
            val token = match.groupValues[1].lowercase()
            val value = values[token]?.trim()
            if (value.isNullOrEmpty()) match.value else value
        }
    }

    /** Convenience overload used by card, persona and Author's Note call sites. */
    fun expand(
        template: String,
        char: String,
        user: String,
        description: String = "",
        personality: String = "",
        scenario: String = "",
        persona: String = "",
    ): String = expand(
        template = template,
        values = mapOf(
            CHAR to char,
            USER to user,
            DESCRIPTION to description,
            PERSONALITY to personality,
            SCENARIO to scenario,
            PERSONA to persona,
        ),
    )

    /** Macro values implied by a card and the current persona name. */
    fun valuesFor(
        card: CharacterCard,
        userPersona: String,
        userName: String = "",
    ): Map<String, String> {
        val data = card.data
        return mapOf(
            CHAR to data.name,
            USER to userName.ifBlank { userPersona },
            DESCRIPTION to data.description,
            PERSONALITY to data.personality,
            SCENARIO to data.scenario,
            PERSONA to userPersona,
        )
    }

    /** True when [text] still contains a supported macro after expansion. */
    fun hasUnresolvedMacros(text: String): Boolean {
        if (!text.contains("{{")) return false
        return TOKEN.containsMatchIn(text)
    }
}