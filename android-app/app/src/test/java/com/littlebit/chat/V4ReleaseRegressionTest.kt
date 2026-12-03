package com.littlebit.chat

import com.littlebit.chat.net.CloudHttpException
import com.littlebit.chat.ui.BackgroundUnloadPolicy
import com.littlebit.chat.ui.ChatUiState
import com.littlebit.chat.ui.SettingsSearch
import com.littlebit.chat.ui.v4.MdBlock
import com.littlebit.chat.ui.v4.MdParser
import com.littlebit.chat.ui.v4.V4CineEvent
import com.littlebit.chat.ui.v4.V4Route
import com.littlebit.chat.ui.v4.V4RouteStack
import com.littlebit.chat.ui.v4.clampLorePage
import com.littlebit.chat.ui.v4.hasResidualSecrets
import com.littlebit.chat.ui.v4.redactSecrets
import com.littlebit.chat.ui.v4.stageExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import org.junit.Test

/**
 * Regressions for the release-blocking review findings.
 *
 * Each case fails on the code as reviewed: ordered lists rendered as paragraphs,
 * a four-backtick block closed by three backticks, code trailing spaces eaten by
 * `trimEnd`, camelCase JSON credentials surviving redaction, and a lore page
 * index left past the last entry after a delete.
 */
class V4ReleaseRegressionTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // ------------------------------------------------------------- markdown

    @Test
    fun oneAndTwoDigitOrderedItemsAreLists() {
        val blocks = MdParser.parse("1. First\n2. Second\n12. Twelfth\n")
        val bullets = blocks.filterIsInstance<MdBlock.Bullet>()
        assertEquals(3, bullets.size)
        assertTrue(bullets.all { it.ordered })
        assertEquals(listOf(1, 2, 3), bullets.map { it.index })
        assertEquals(listOf("First", "Second", "Twelfth"), bullets.map { it.text })
    }

    @Test
    fun orderedMarkerWithoutTextStaysParagraph() {
        val blocks = MdParser.parse("2024. was a year\n")
        assertTrue(blocks.none { it is MdBlock.Bullet })
        assertTrue(blocks.single() is MdBlock.Paragraph)
    }

    @Test
    fun bareOrderedMarkerWithNoItemTextStaysLiteral() {
        // A marker with no item text after it is literal text, not an empty item.
        val blocks = MdParser.parse("1.\n")
        assertTrue(blocks.none { it is MdBlock.Bullet })
        assertEquals("1.", (blocks.single() as MdBlock.Paragraph).text)
    }

    @Test
    fun fourBacktickFenceIsNotClosedByThree() {
        val source = "````kotlin\nval a = 1\n```\nval b = 2\n````\n"
        val code = MdParser.parse(source).filterIsInstance<MdBlock.Code>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val a = 1\n```\nval b = 2", code.body)
    }

    @Test
    fun longerClosingFenceIsAccepted() {
        val source = "```\nbody\n`````\n"
        val code = MdParser.parse(source).filterIsInstance<MdBlock.Code>().single()
        assertEquals("body", code.body)
    }

    @Test
    fun tildeFenceIsCode() {
        val code = MdParser.parse("~~~python\nprint(1)\n~~~\n").filterIsInstance<MdBlock.Code>().single()
        assertEquals("python", code.language)
        assertEquals("print(1)", code.body)
    }

    @Test
    fun tableBeforeAFenceIsEmittedFirst() {
        val blocks = MdParser.parse("| a | b |\n|---|---|\n| 1 | 2 |\n```\ncode\n```\n")
        assertTrue(blocks.first() is MdBlock.Table)
        assertTrue(blocks.last() is MdBlock.Code)
    }

    @Test
    fun codeKeepsIndentationAndTrailingSpaces() {
        val source = "```python\ns = \"\"\"line  \n    indented\n\"\"\"\n```\n"
        val code = MdParser.parse(source).filterIsInstance<MdBlock.Code>().single()
        assertEquals("s = \"\"\"line  \n    indented\n\"\"\"", code.body)
    }

    // ------------------------------------------------------------- redaction

    @Test
    fun camelCaseJsonCredentialsAreMasked() {
        val out = redactSecrets(
            "{\"authToken\":\"auth-secret-value\",\"access_token\":\"access-secret-value\"," +
                "\"client_secret\":\"client-secret-value\"}",
        )
        assertFalse(out.contains("auth-secret-value"))
        assertFalse(out.contains("access-secret-value"))
        assertFalse(out.contains("client-secret-value"))
        assertFalse(hasResidualSecrets(out))
    }

    @Test
    fun prefixedQueryAndHeaderFormsAreMasked() {
        val out = redactSecrets("POST ?x-api-key=query-secret-value\nX-Api-Key: header-secret-value")
        assertFalse(out.contains("query-secret-value"))
        assertFalse(out.contains("header-secret-value"))
        assertFalse(hasResidualSecrets(out))
    }

    @Test
    fun residualGateFlagsUnredactedCamelCaseCredential() {
        // The gate must see the same key family the redactor does, otherwise a
        // missed pattern is exported instead of blocked.
        assertTrue(hasResidualSecrets("{\"authToken\":\"still-here\"}"))
        assertTrue(hasResidualSecrets("authToken=still-here"))
    }

    @Test
    fun samplerFieldsAreNotTreatedAsCredentials() {
        val input = "max_tokens=4096 tokenCount: 812"
        assertEquals(input, redactSecrets(input))
        assertFalse(hasResidualSecrets(input))
    }

    // --------------------------------------------------------------- lorebook

    @Test
    fun lorePageIsClampedToTheRemainingEntries() {
        assertEquals(0, clampLorePage(0, 0))
        assertEquals(0, clampLorePage(7, 0))
        assertEquals(3, clampLorePage(9, 3))
        assertEquals(3, clampLorePage(3, 3))
        assertEquals(0, clampLorePage(-2, 5))
    }

    // ----------------------------------------------------------------- export

    @Test
    fun everyExportGetsItsOwnFileName() {
        val first = stageExport(temporaryFolder.root, "littlebit-diagnostics", "txt") { it.writeText("first") }
        val second = stageExport(temporaryFolder.root, "littlebit-diagnostics", "txt") { it.writeText("second") }
        assertFalse(first.name == second.name)
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
    }

    // ------------------------------------------------------- composer admission

    @Test
    fun rememberedModelKeepsSendAvailableAfterAnIdleUnload() {
        val state = ChatUiState(input = "next question", modelLoaded = false, canReloadModel = true)
        assertTrue(state.canDispatch)
    }

    @Test
    fun attachmentOnlyDraftCanDispatch() {
        val state = ChatUiState(input = "", modelLoaded = true, attachments = 1)
        assertTrue(state.canDispatch)
    }

    @Test
    fun emptyOrBusyDraftsCannotDispatch() {
        assertFalse(ChatUiState(modelLoaded = true).canDispatch)
        assertFalse(ChatUiState(input = "q", modelLoaded = true, busy = true).canDispatch)
        assertFalse(ChatUiState(input = "q", modelLoaded = false, canReloadModel = false).canDispatch)
    }

    // ----------------------------------------------------- background unload

    @Test
    fun everyStoredUnloadPolicyMapsToItsRealDelay() {
        assertNull(BackgroundUnloadPolicy.delayMillisFor("Off"))
        assertNull(BackgroundUnloadPolicy.delayMillisFor("Never"))
        assertEquals(0L, BackgroundUnloadPolicy.delayMillisFor("Immediately"))
        assertEquals(60_000L, BackgroundUnloadPolicy.delayMillisFor("After 1 min"))
        assertEquals(300_000L, BackgroundUnloadPolicy.delayMillisFor("After 5 min"))
    }

    // ------------------------------------------------------------ cloud retry

    @Test
    fun retryAfterTravelsWithTheFailureThatReceivedIt() {
        val failure = CloudHttpException("HTTP 429: slow down", retryAfterSeconds = 42)
        assertEquals(42, failure.retryAfterSeconds)
        assertNull(CloudHttpException("HTTP 500: no header").retryAfterSeconds)
    }

    @Test
    fun partialExportIsDeletedWhenWritingFails() {
        assertThrows(IOException::class.java) {
            stageExport(temporaryFolder.root, "littlebit-diagnostics", "txt") {
                it.writeText("partial")
                throw IOException("write failed")
            }
        }
        assertTrue(temporaryFolder.root.listFiles().orEmpty().isEmpty())
    }

    // --------------------------------------------------- v4.0.0 UI/UX repairs

    @Test
    fun firstResponseCinematicAndConsumerIconShowcaseRoutesAreRemoved() {
        assertFalse(V4CineEvent.entries.any { it.name == "FIRST_RESPONSE" })
        assertFalse(V4Route.entries.any { it.name == "ICONS" })
        assertEquals("Model & Engine", SettingsSearch.byId("model")?.title)
    }

    @Test
    fun routeStackTracksMultiStepSettingsAndRelocatedDestinations() {
        var history = V4RouteStack.push("", V4Route.CHAT, V4Route.SETTINGS)
        history = V4RouteStack.push(history, V4Route.SETTINGS, V4Route.TOOLS)
        history = V4RouteStack.push(history, V4Route.TOOLS, V4Route.LOREBOOKS)
        assertEquals("CHAT,SETTINGS,TOOLS", history)

        val (step1, h1) = V4RouteStack.pop(history)
        assertEquals(V4Route.TOOLS, step1)
        val (step2, h2) = V4RouteStack.pop(h1)
        assertEquals(V4Route.SETTINGS, step2)
        val (step3, h3) = V4RouteStack.pop(h2)
        assertEquals(V4Route.CHAT, step3)
        assertEquals("", h3)

        assertEquals("", V4RouteStack.push(history, V4Route.TOOLS, V4Route.CHAT))
    }
}
