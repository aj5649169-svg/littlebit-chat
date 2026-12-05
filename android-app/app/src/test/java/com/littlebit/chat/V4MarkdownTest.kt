package com.littlebit.chat

import com.littlebit.chat.data.db.ChatSql
import com.littlebit.chat.engine.ReplyTiming
import com.littlebit.chat.ui.v4.MathFormatter
import com.littlebit.chat.ui.v4.MdBlock
import com.littlebit.chat.ui.v4.MdParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V4MarkdownTest {

    @Test
    fun `commonmark headings require whitespace and ignore hashes like #123`() {
        val blocks = MdParser.parse("# Heading\n\nIssue #123 stays paragraph.")
        assertEquals(2, blocks.size)
        assertEquals(MdBlock.Heading(1, "Heading"), blocks[0])
        assertEquals(MdBlock.Paragraph("Issue #123 stays paragraph."), blocks[1])
    }

    @Test
    fun `parses nested lists task items horizontal rules and grouped blockquotes`() {
        val src = """
            > line one
            > line two
            
            ***
            
            - [x] Done task
              - Nested bullet
            - [ ] Pending task
        """.trimIndent()
        val blocks = MdParser.parse(src)
        assertEquals(MdBlock.Quote("line one\nline two"), blocks[0])
        assertEquals(MdBlock.Rule, blocks[1])
        val b0 = blocks[2] as MdBlock.Bullet
        assertEquals(true, b0.checked)
        assertEquals("Done task", b0.text)
        val b1 = blocks[3] as MdBlock.Bullet
        assertEquals(1, b1.indent)
        assertEquals("Nested bullet", b1.text)
        val b2 = blocks[4] as MdBlock.Bullet
        assertEquals(false, b2.checked)
        assertEquals("Pending task", b2.text)
    }

    @Test
    fun `parses display math blocks and formats common latex expressions`() {
        val src = "Formula:\n\n$$\n\\frac{a + b}{c} \\times \\sqrt{x^2 + y_i}\n$$"
        val blocks = MdParser.parse(src)
        assertEquals(2, blocks.size)
        val math = blocks[1] as MdBlock.Math
        val formatted = MathFormatter.format(math.tex)
        assertTrue(formatted, formatted.contains("(a + b)/(c)"))
        assertTrue(formatted, formatted.contains("×"))
        assertTrue(formatted, formatted.contains("√"))
        assertTrue(formatted, formatted.contains("²"))
        assertTrue(formatted, formatted.contains("ᵢ"))
    }

    @Test
    fun `parses csv code fences into tables and chart fences with fallback`() {
        val csvMd = """
            ```csv
            Model,Tok/s
            Qwen3,24.5
            Gemma4,19.2
            ```
        """.trimIndent()
        val csvBlocks = MdParser.parse(csvMd)
        assertTrue(csvBlocks.firstOrNull() is MdBlock.Table)
        val table = csvBlocks.first() as MdBlock.Table
        assertEquals(3, table.rows.size)
        assertEquals(listOf("Model", "Tok/s"), table.rows[0])

        val chartMd = """
            ```chart
            title: Throughput
            Qwen3: 24.5
            Gemma4: 19.2
            ```
        """.trimIndent()
        // First line `title: Throughput` has non-numeric value so only numeric rows parse.
        val chartBlocks = MdParser.parse(chartMd)
        assertTrue(chartBlocks.firstOrNull() is MdBlock.Chart)
        val chart = chartBlocks.first() as MdBlock.Chart
        assertEquals(2, chart.bars.size)

        val brokenChart = MdParser.parse("```chart\nnot valid yet\n```")
        assertTrue(brokenChart.firstOrNull() is MdBlock.Code)
        assertFalse(brokenChart.firstOrNull() is MdBlock.Chart)
    }

    @Test
    fun `reply timing thinking duration round-trips cleanly through ChatSql json`() {
        val original = ReplyTiming(
            promptTokens = 128,
            promptMs = 310.0,
            tokens = 64,
            genMs = 2400.0,
            firstMs = 340.0,
            used = 256,
            capacity = 2048,
            thinkingMs = 1750.0,
        )
        val json = ChatSql.timingJson(original)
        val decoded = ChatSql.timingFromJson(json)
        assertEquals(1750.0, decoded?.thinkingMs ?: 0.0, 0.01)
        assertEquals(1.75, decoded?.thinkingSeconds ?: 0.0, 0.01)
    }
}
