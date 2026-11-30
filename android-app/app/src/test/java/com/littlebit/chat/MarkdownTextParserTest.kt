package com.littlebit.chat

import com.littlebit.chat.ui.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reply renderer does not use [com.littlebit.chat.ui.MarkdownParser] for
 * block splitting: `MarkdownText` ships its own `parseMarkdown`. These tests
 * exercise that production parser so a regression there cannot pass while only
 * the sibling parser's suite stays green.
 */
class MarkdownTextParserTest {

    @Test
    fun `production parser separates heading and paragraph`() {
        val blocks = parseMarkdown("# Title\n\nBody text")
        assertEquals(2, blocks.size)
        assertEquals("Heading(level=1, text=Title)", blocks[0].toString())
        assertEquals("Paragraph(text=Body text)", blocks[1].toString())
    }

    @Test
    fun `production parser keeps a fenced code block intact`() {
        val blocks = parseMarkdown("Before\n\n```kotlin\nval x = 1\n```")
        assertTrue(blocks.last().toString().startsWith("Code(lang=kotlin"))
        assertTrue(blocks.last().toString().contains("val x = 1"))
    }

    @Test
    fun `production parser groups consecutive bullets`() {
        val blocks = parseMarkdown("- one\n- two")
        assertEquals(1, blocks.size)
        assertEquals("Bullets(items=[one, two])", blocks[0].toString())
    }
}
