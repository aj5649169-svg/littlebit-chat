package com.littlebit.chat

import com.littlebit.chat.data.import.SillyTavernJsonl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SillyTavern JSONL import, including swipe handling. */
class SillyTavernImportTest {

    private val log = """
        {"user_name":"Ravi","character_name":"Elena","create_date":"2024-05-01"}
        {"user_name":"Ravi","character_name":"Elena","mes":"Who are you?","is_user":true,"send_date":1}
        {"name":"Elena","is_user":false,"swipes":["Elena: A cartographer.","Elena: A thief of maps.","Elena: A ghost."],"swipe_id":2,"send_date":2}
        {"name":"Elena","is_user":false,"mes":"Which river?","send_date":3}
    """.trimIndent()

    @Test
    fun `header supplies the title and is not a message`() {
        val result = SillyTavernJsonl.parse(log)
        assertTrue(result is SillyTavernJsonl.Result.Success)
        val chats = (result as SillyTavernJsonl.Result.Success).chats
        assertEquals(1, chats.size)
        assertEquals("Elena", chats[0].title)
        assertEquals(3, chats[0].messages.size)
        assertEquals(listOf("user", "assistant", "assistant"), chats[0].messages.map { it.role })
    }

    @Test
    fun `swipes become variants with the visible one selected`() {
        val result = SillyTavernJsonl.parse(log) as SillyTavernJsonl.Result.Success
        val reply = result.chats[0].messages[1]
        assertEquals(3, reply.variants.size)
        assertEquals(
            listOf("Elena: A cartographer.", "Elena: A thief of maps.", "Elena: A ghost."),
            reply.variants.map { it.content },
        )
        // SillyTavern's swipe_id is 1-based.
        assertEquals(1, reply.activeVariant)
        assertEquals("Elena: A thief of maps.", reply.visibleContent)
        reply.variants.forEach { variant -> assertTrue(variant.id.startsWith("swipe-")) }
    }

    @Test
    fun `a swipe id of two selects the last reply`() {
        val text = """
            {"character_name":"Elena"}
            {"name":"Elena","is_user":false,"swipes":["a","b"],"swipe_id":2}
        """.trimIndent()
        val reply = (SillyTavernJsonl.parse(text) as SillyTavernJsonl.Result.Success)
            .chats[0].messages[0]
        assertEquals(1, reply.activeVariant)
        assertEquals("b", reply.visibleContent)
    }

    @Test
    fun `an out-of-range swipe id falls back to the first swipe`() {
        val text = """
            {"character_name":"Elena"}
            {"name":"Elena","is_user":false,"swipes":["a","b"],"swipe_id":9}
        """.trimIndent()
        val reply = (SillyTavernJsonl.parse(text) as SillyTavernJsonl.Result.Success)
            .chats[0].messages[0]
        assertEquals(0, reply.activeVariant)
        assertEquals("a", reply.visibleContent)
    }

    @Test
    fun `a missing swipe id defaults to the newest reply`() {
        val text = """
            {"character_name":"Elena"}
            {"name":"Elena","is_user":false,"swipes":["first","second","third"]}
        """.trimIndent()
        val reply = (SillyTavernJsonl.parse(text) as SillyTavernJsonl.Result.Success)
            .chats[0].messages[0]
        assertEquals("third", reply.visibleContent)
    }

    @Test
    fun `blank and junk inputs fail cleanly`() {
        assertTrue(SillyTavernJsonl.parse("") is SillyTavernJsonl.Result.Failure)
        assertTrue(SillyTavernJsonl.parse("   \n\n ") is SillyTavernJsonl.Result.Failure)
        assertTrue(SillyTavernJsonl.parse("not a log\n[[[\n") is SillyTavernJsonl.Result.Failure)
        // Objects that are not messages (no role/author) are skipped.
        assertTrue(
            SillyTavernJsonl.parse("""{"note":"no messages here"}""") is SillyTavernJsonl.Result.Failure,
        )
    }

    @Test
    fun `blank messages are skipped`() {
        val text = """
            {"character_name":"Elena"}
            {"name":"Elena","is_user":false,"mes":"   "}
            {"user_name":"Ravi","mes":"real question","is_user":true}
        """.trimIndent()
        val chats = (SillyTavernJsonl.parse(text) as SillyTavernJsonl.Result.Success).chats
        assertEquals(1, chats[0].messages.size)
        assertEquals("real question", chats[0].messages[0].content)
    }
}