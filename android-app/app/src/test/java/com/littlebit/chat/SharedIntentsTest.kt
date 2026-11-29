package com.littlebit.chat

import com.littlebit.chat.data.SharedIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Share and select-text intent extraction. */
class SharedIntentsTest {

    @Test
    fun `process text is read even when the type is null`() {
        // Android fires ACTION_PROCESS_TEXT with a null type on many builds.
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.PROCESS_TEXT,
            type = null,
            extraText = null,
            processText = "explain this paragraph",
        )
        assertEquals("explain this paragraph", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `process text is read for a non plain text type`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.PROCESS_TEXT,
            type = "text/markdown",
            extraText = null,
            processText = "selected markdown",
        )
        assertEquals("selected markdown", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `process text takes priority over the share extra`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.PROCESS_TEXT,
            type = null,
            extraText = "shared body",
            processText = "selection",
        )
        assertEquals("selection", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `a share intent reads extra text`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.SEND,
            type = "text/plain",
            extraText = "  shared a paragraph  ",
            processText = null,
        )
        assertEquals("shared a paragraph", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `a share with a non plain type is still read`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.SEND,
            type = "text/markdown",
            extraText = "shared markdown",
            processText = null,
        )
        assertTrue(result is SharedIntents.Result.Text)
        assertEquals("shared markdown", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `send multiple is accepted`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.SEND_MULTIPLE,
            type = null,
            extraText = "several links",
            processText = null,
        )
        assertEquals("several links", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `blank text is nothing to act on`() {
        assertEquals(
            SharedIntents.Result.None,
            SharedIntents.extract(null, null, "   ", "\t\n"),
        )
        assertEquals(
            SharedIntents.Result.None,
            SharedIntents.extract(SharedIntents.IntentActions.PROCESS_TEXT, null, null, ""),
        )
    }

    @Test
    fun `an unknown action still reads extra text`() {
        val result = SharedIntents.extract(
            action = "com.example.WEIRD_ACTION",
            type = null,
            extraText = "still text",
            processText = null,
        )
        assertEquals("still text", (result as SharedIntents.Result.Text).text)
    }

    @Test
    fun `a selection replaces the current draft`() {
        assertTrue(SharedIntents.shouldReplaceDraft(SharedIntents.IntentActions.PROCESS_TEXT))
        assertTrue(SharedIntents.shouldReplaceDraft(null, readOnly = true))
    }

    @Test
    fun `the returned action is echoed for the caller`() {
        val result = SharedIntents.extract(
            action = SharedIntents.IntentActions.PROCESS_TEXT,
            type = null,
            extraText = null,
            processText = "text",
        ) as SharedIntents.Result.Text
        assertEquals(SharedIntents.IntentActions.PROCESS_TEXT, result.action)
        assertEquals(64 * 1024, SharedIntents.MAX_CHARS)
    }

    @Test
    fun `a shared payload never wipes the active draft`() {
        assertEquals("typed draft\nshared text", SharedIntents.mergeDraft("typed draft", "shared text"))
        assertEquals("line one\nline two\nshared", SharedIntents.mergeDraft("line one\nline two\n", "shared"))
    }

    @Test
    fun `an empty composer takes the payload as-is`() {
        assertEquals("shared text", SharedIntents.mergeDraft("", "  shared text  "))
        assertEquals("shared text", SharedIntents.mergeDraft("   ", "shared text"))
    }

    @Test
    fun `a repeated delivery is idempotent`() {
        val once = SharedIntents.mergeDraft("typed draft", "shared")
        assertEquals(once, SharedIntents.mergeDraft(once, "shared"))
        assertEquals("typed draft", SharedIntents.mergeDraft("typed draft", "   "))
    }
}