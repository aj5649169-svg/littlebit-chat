package com.littlebit.chat.plugins

import com.littlebit.chat.ui.SendCoordinator
import com.littlebit.chat.ui.SendStage
import com.littlebit.chat.ui.rich.RichProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalToolTurnTest {
    private fun calculator(expression: String) =
        "```littlebit-tool\n" + """{"tool":"calculator","args":{"expression":"$expression"}}""" + "\n```"

    @Test
    fun `device reproductions and ordinary chat never advertise or execute the calculator`() = runBlocking {
        val prompts = listOf(
            "Make me a calculator using Python code.",
            "Write a Python program that generates random passwords.",
            "Tell me the current weather in Varanasi.",
            "Show a Kotlin function to reverse a string.",
            "How are you doing?",
        )
        for (prompt in prompts) {
            assertNull(prompt, LocalToolTurn.calculatorExpression(prompt))
            assertEquals("", RichProtocol.systemHint(prompt, offline = true))
            val unwanted = LocalToolTurn.followUp(calculator("2+2"), null) { true }
            assertTrue(requireNotNull(unwanted).instruction.contains("Answer the original user message"))
            assertEquals("", unwanted.fallback)
        }
        assertTrue(LocalToolTurn.requiresLiveData(prompts[2]))
        assertFalse(LocalToolTurn.requiresLiveData("Write Python code to retrieve the current weather."))
    }

    @Test
    fun `valid request passes the real calculation to a private follow-up`() = runBlocking {
        val coordinator = SendCoordinator()
        val tx = requireNotNull(coordinator.begin("message", "chat", "Calculate (2 + 3) × 4.", null, false))
        assertTrue(coordinator.advance(tx.id, SendStage.GENERATING))
        val expression = LocalToolTurn.calculatorExpression(tx.text)
        assertEquals("(2+3)*4", expression)
        val response = LocalToolTurn.followUp(calculator("(2 + 3)*4"), expression) { coordinator.isActive(tx.id) }
        assertEquals("20", response?.fallback)
        assertTrue(response?.instruction.orEmpty().contains("Tool result (calculator): 20"))
        assertTrue(response?.instruction.orEmpty().contains("Do not request another tool"))
    }

    @Test
    fun `quoted and nested fences survive and useful answers never need replacement`() = runBlocking {
        val quoted = calculator("2+2").lines().joinToString("\n") { "> $it" }
        val example = "````markdown\n${calculator("2+2")}\n````"
        for (value in listOf(quoted, example, "Use `2 + 2`.", "```python\nprint(2 + 2)\n```")) {
            assertEquals(value, ToolProtocol.strip(value))
            assertNull(ToolProtocol.extract(value))
            assertNull(LocalToolTurn.followUp(value, "2+2") { true })
        }
        val mixed = "The answer is 4.\n${calculator("2+2")}"
        assertEquals("The answer is 4.", ToolProtocol.strip(mixed))
        assertNull(LocalToolTurn.followUp(mixed, "2+2") { true })
    }

    @Test
    fun `malformed or unrelated numeric requests get a bounded plain reply pass`() = runBlocking {
        val invalid = listOf(
            calculator("3+3"),
            calculator("2+2").removeSuffix("```"),
            calculator("2+2").replace("\"expression\"", "\"query\""),
            calculator("2+2").replace("\"expression\":\"2+2\"", "\"expression\":\"2+2\",\"expression\":\"2+2\""),
            calculator("2+2") + "\n" + calculator("2+2"),
        )
        for (reply in invalid) {
            val recovery = LocalToolTurn.followUp(reply, "2+2") { true }
            assertEquals("", recovery?.fallback)
            assertEquals("", ToolProtocol.strip(reply))
        }
        assertNull(LocalToolTurn.calculatorExpression("Calculate 2 / 0"))
        assertNull(LocalToolTurn.calculatorExpression("Calculate ((2 + 2)"))
    }

    @Test
    fun `cancelled or superseded generations cannot execute or start the next pass`() = runBlocking {
        val coordinator = SendCoordinator()
        val first = requireNotNull(coordinator.begin("first", "chat", "2+2", null, false))
        coordinator.advance(first.id, SendStage.GENERATING)
        assertFalse(coordinator.cancelWaiting(first.id))
        coordinator.conclude(first.id, SendStage.CANCELLED)
        val next = requireNotNull(coordinator.begin("next", "chat", "Hi", null, false))
        assertNull(LocalToolTurn.followUp(calculator("2+2"), "2+2") { coordinator.isActive(first.id) })
        assertTrue(coordinator.isActive(next.id))
        var checks = 0
        assertNull(LocalToolTurn.followUp(calculator("2+2"), "2+2") { ++checks == 1 })
    }

    @Test
    fun `a full tool turn can finish with one visible reply or a deterministic result`() = runBlocking {
        val prompt = "What is 6 * 7?"
        val expression = LocalToolTurn.calculatorExpression(prompt)
        val initial = calculator("6*7")
        val followUp = requireNotNull(LocalToolTurn.followUp(initial, expression) { true })
        val modelReply = listOf(
            "Tool result (calculator): 42",
            "",
            "The answer is **42**.",
            calculator("6*7"),
        ).joinToString("\n")
        val clean = LocalToolTurn.cleanReply(modelReply, hideObservation = true)
        assertEquals("The answer is **42**.", LocalToolTurn.visibleReply(clean, followUp.fallback, stopped = false))
        assertEquals("42", LocalToolTurn.visibleReply("", followUp.fallback, stopped = false))
        assertEquals("", LocalToolTurn.visibleReply("", followUp.fallback, stopped = true))
    }

}
