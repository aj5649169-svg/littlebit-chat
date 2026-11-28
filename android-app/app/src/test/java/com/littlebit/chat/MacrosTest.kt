package com.littlebit.chat

import com.littlebit.chat.character.CharacterCard
import com.littlebit.chat.character.Macros
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Template macros, including the "never expand raw user input" rule. */
class MacrosTest {

    private val card = CharacterCard(
        id = "card-1",
        name = "Elena",
        description = "A cartographer",
        personality = "curious, blunt",
        scenario = "a rain-soaked port town",
    )

    private fun values() = mapOf(
        Macros.CHAR to "Elena",
        Macros.USER to "Ravi",
        Macros.DESCRIPTION to "A cartographer",
        Macros.PERSONALITY to "curious, blunt",
        Macros.SCENARIO to "a rain-soaked port town",
        Macros.PERSONA to "Ravi",
    )

    @Test
    fun `every supported macro expands`() {
        val template = "{{char}} meets {{user}} in {{scenario}}; {{description}} " +
            "({{personality}}) as {{persona}}"
        val expanded = Macros.expand(template, values())
        assertEquals(
            "Elena meets Ravi in a rain-soaked port town; A cartographer " +
                "(curious, blunt) as Ravi",
            expanded,
        )
    }

    @Test
    fun `matching is case insensitive`() {
        val expanded = Macros.expand("{{Char}} and {{USER}} and {{Scenario}}", values())
        assertEquals("Elena and Ravi and a rain-soaked port town", expanded)
    }

    @Test
    fun `unsupported and unknown tokens are left alone`() {
        val expanded = Macros.expand("{{char}} {{unknown}} {{ time }}", values())
        assertEquals("Elena {{unknown}} {{ time }}", expanded)
    }

    @Test
    fun `blank values leave the token in place`() {
        val expanded = Macros.expand("{{char}} {{user}}", mapOf(Macros.CHAR to "Elena"))
        assertEquals("Elena {{user}}", expanded)
    }

    @Test
    fun `text without macros is returned untouched`() {
        val plain = "A plain line with no braces."
        assertEquals(plain, Macros.expand(plain, values()))
        // Fast path: a lone "{{" must not throw or mangle anything.
        assertEquals("literal {{ here", Macros.expand("literal {{ here", values()))
    }

    @Test
    fun `unsupported tokens are detectable`() {
        assertTrue(Macros.hasUnresolvedMacros("still {{unknown}}"))
        assertFalse(Macros.hasUnresolvedMacros("nothing left"))
        assertFalse(Macros.hasUnresolvedMacros("nothing left {{"))
    }

    @Test
    fun `tokens can be listed without expanding`() {
        assertEquals(
            listOf(Macros.CHAR, Macros.SCENARIO),
            Macros.tokensIn("{{char}} then {{SCENARIO}}"),
        )
    }

    @Test
    fun `card values build the macro set`() {
        val expanded = Macros.expand(
            "{{char}}:{{description}}/{{persona}}",
            Macros.valuesFor(card, userPersona = "Ravi", userName = "Ravi"),
        )
        assertEquals("Elena:A cartographer/Ravi", expanded)
    }

    @Test
    fun `greetings resolve through the same macro expansion`() {
        val card = CharacterCard(
            id = "card-2",
            name = "Elena",
            firstMessage = "{{char}} asks {{user}} to sit",
            alternateGreetings = listOf("{{char}} nods at {{user}}", "{{user}} is late"),
        )
        val values = Macros.valuesFor(card, userPersona = "Ravi", userName = "Ravi")
        assertEquals("Elena nods at Ravi", Macros.expand(card.greeting(0), values))
        assertEquals("Ravi is late", Macros.expand(card.greeting(1), values))
        // An out-of-range index clamps to the last greeting, never crashes.
        assertEquals("Ravi is late", Macros.expand(card.greeting(9), values))
    }
}