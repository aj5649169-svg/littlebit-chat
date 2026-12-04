package com.littlebit.chat

import com.littlebit.chat.ui.MarkdownParser
import com.littlebit.chat.ui.MarkdownParser.Block
import com.littlebit.chat.ui.MarkdownParser.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Streaming Markdown parsing and the stable-prefix split. */
class MarkdownParseTest {

    @Test
    fun `paragraphs and headings split on blank lines`() {
        val blocks = MarkdownParser.parse("# Title\n\nFirst paragraph\n\n## Second\nbody")
        // A heading is a block of its own, so the line under it is a paragraph.
        assertEquals(4, blocks.size)
        val heading = blocks[0] as Block.Heading
        assertEquals(1, heading.level)
        assertEquals("Title", heading.text)
        assertEquals("First paragraph", (blocks[1] as Block.Paragraph).text)
        assertEquals("Second", (blocks[2] as Block.Heading).text)
        assertEquals("body", (blocks[3] as Block.Paragraph).text)
    }

    @Test
    fun `bullets nested and numbered lists are distinguished`() {
        val blocks = MarkdownParser.parse("- one\n- two\n\n1. first\n2. second")
        assertEquals(2, blocks.size)
        val bullets = blocks[0] as Block.Bullet
        assertEquals(listOf("one", "two"), bullets.items.map { it.text })
        val numbered = blocks[1] as Block.Numbered
        assertEquals(listOf("first", "second"), numbered.items.map { it.text })
    }

    @Test
    fun `task lists report checked state`() {
        val block = MarkdownParser.parse("- [ ] todo\n- [x] done")[0] as Block.TaskList
        assertEquals(listOf(false, true), block.items.map { it.checked })
        assertEquals(listOf("todo", "done"), block.items.map { it.text })
    }

    @Test
    fun `a fenced code block keeps its language and body`() {
        val blocks = MarkdownParser.parse("```kotlin\nfun main() {\n    println(\"hi\")\n}\n```")
        val code = blocks[0] as Block.CodeBlock
        assertEquals("kotlin", code.language)
        assertTrue(code.code.contains("fun main()"))
        assertTrue(code.code.endsWith("}"))
    }

    @Test
    fun `an unterminated fence is still rendered as code`() {
        val blocks = MarkdownParser.parse("```kotlin\nfun main() {")
        val code = blocks[0] as Block.CodeBlock
        assertEquals("kotlin", code.language)
        assertTrue(code.code.contains("fun main()"))
        assertTrue(MarkdownParser.isInsideFence("```kotlin\nfun main() {"))
        // The fence closes on the same backtick count, language or not.
        assertFalse(MarkdownParser.isInsideFence("```kotlin\nx\n```\ntext"))
        assertFalse(MarkdownParser.isInsideFence("```\nx\n```"))
    }

    @Test
    fun `a fence-like line with trailing text stays inside the code block`() {
        val blocks = MarkdownParser.parse("```\na\n```not-a-close\nb\n```")
        val code = blocks[0] as Block.CodeBlock
        assertTrue(code.code.contains("```not-a-close"))
        assertTrue(code.code.endsWith("b"))
    }

    @Test
    fun `strikethrough bold italic and code spans split cleanly`() {
        val spans = MarkdownParser.spans("plain **bold** ~~strike~~ *italic* `code`")
        assertEquals(8, spans.size)
        assertEquals("plain ", (spans[0] as Span.Plain).text)
        assertEquals("bold", (spans[1] as Span.Bold).text)
        assertEquals("strike", (spans[3] as Span.Strike).text)
        assertEquals("italic", (spans[5] as Span.Italic).text)
        assertEquals("code", (spans[7] as Span.InlineCode).text)
    }

    @Test
    fun `unclosed markers stay literal`() {
        val spans = MarkdownParser.spans("a **unclosed and ~~strike")
        assertEquals(1, spans.size)
        assertEquals("a **unclosed and ~~strike", (spans[0] as Span.Plain).text)
    }

    @Test
    fun `bare autolinks are detected and punctuation is excluded`() {
        val link = MarkdownParser.spans("See https://example.com/x for more.").filterIsInstance<Span.Link>()
        assertEquals(1, link.size)
        assertEquals("https://example.com/x", link[0].url)
        val http = MarkdownParser.spans("visit http://plain.example/a.").filterIsInstance<Span.Link>()
        assertEquals("http://plain.example/a", http.single().url)
    }

    @Test
    fun `text after an autolink is preserved`() {
        val spans = MarkdownParser.spans("see https://example.com/x after")
        assertEquals("see ", (spans[0] as Span.Plain).text)
        assertEquals("https://example.com/x", (spans[1] as Span.Link).url)
        assertEquals(" after", (spans[2] as Span.Plain).text)
    }

    @Test
    fun `rules and quotes are recognized`() {
        val blocks = MarkdownParser.parse("---\n\n> quoted\n> second")
        assertEquals(2, blocks.size)
        assertEquals(Block.Rule(""), blocks[0])
        assertEquals("quoted\nsecond", (blocks[1] as Block.Quote).text)
    }

    @Test
    fun `the stable split cuts at the last blank line outside a fence`() {
        val markdown = "first block\n\nsecond block\nmore"
        val (stable, tail) = MarkdownParser.splitStablePrefix(markdown)
        assertEquals("first block", stable)
        assertEquals("second block\nmore", tail)
    }

    @Test
    fun `the stable split stays put while a fence is open`() {
        val markdown = "intro\n\n```\ncode line"
        val (stable, tail) = MarkdownParser.splitStablePrefix(markdown)
        assertEquals("intro", stable)
        assertEquals("```\ncode line", tail)
        assertTrue(tail.contains("code line"))
    }

    @Test
    fun `a document without a blank line has no stable prefix`() {
        val (stable, tail) = MarkdownParser.splitStablePrefix("one long paragraph")
        assertEquals("", stable)
        assertEquals("one long paragraph", tail)
    }

    @Test
    fun `empty input splits to nothing`() {
        val (stable, tail) = MarkdownParser.splitStablePrefix("")
        assertEquals("" to "", stable to tail)
    }

    @Test
    fun `parseStream parses the whole document as the sum of its parts`() {
        val markdown = "first\n\nsecond\n\nthird"
        val memo = HashMap<String, List<Block>>()
        val streamed = MarkdownParser.parseStream(markdown, memo)
        assertEquals(MarkdownParser.parse(markdown).size, streamed.size)
        // A memoized re-parse of the same text is stable and cached.
        val again = MarkdownParser.parseStream(markdown, memo)
        assertEquals(1, memo.size)
        assertEquals(streamed, again)
    }

    @Test
    fun `parseStream memoizes a custom renderer's stable blocks`() {
        val memo = HashMap<String, List<String>>()
        val parsed = mutableListOf<String>()
        val parser: (String) -> List<String> = { text ->
            parsed.add(text)
            listOf(text)
        }
        MarkdownParser.parseStream("stable\n\ntail", memo, parser)
        val firstPass = parsed.toList()
        MarkdownParser.parseStream("stable\n\ntail", memo, parser)
        // Only the tail is reparsed; the finished prefix comes from the memo.
        assertEquals(firstPass + "tail", parsed)
        assertEquals(listOf("stable"), memo.keys.toList())
    }

    @Test
    fun `parseStream does not rewrite already committed blocks`() {
        val memo = HashMap<String, List<Block>>()
        val early = MarkdownParser.parseStream("alpha\n\nbeta", memo)
        val later = MarkdownParser.parseStream("alpha\n\nbeta\n\ngamma", memo)
        assertEquals(2, early.size)
        assertEquals(3, later.size)
        assertEquals(early, later.subList(0, early.size))
        assertEquals(2, memo.size)
    }

    @Test
    fun `a closed fence becomes a stable completed block`() {
        val memo = HashMap<String, List<Block>>()
        val early = MarkdownParser.parseStream("intro\n\n```kotlin\nval x = 1\n```", memo)
        val later = MarkdownParser.parseStream("intro\n\n```kotlin\nval x = 1\n```\n\nnext", memo)
        assertEquals(early, later.subList(0, early.size))
    }

    @Test
    fun `an open fence never commits its partial code`() {
        val memo = HashMap<String, List<Block>>()
        MarkdownParser.parseStream("intro\n\n```\nunfinished", memo)
        assertEquals(setOf("intro"), memo.keys)
    }

    @Test
    fun `tilde fences and display math blocks are not split prematurely`() {
        val memo = HashMap<String, List<String>>()
        val mathDoc = "Intro\n\n$$\nx = 1\n\ny = 2\n$$\n\ntail"
        MarkdownParser.parseStream(mathDoc, memo) { listOf(it) }
        assertTrue(memo.keys.any { it.contains("y = 2") })

        val tildeOpen = "Intro\n\n~~~\ncode\n\nmore"
        val memo2 = HashMap<String, List<String>>()
        MarkdownParser.parseStream(tildeOpen, memo2) { listOf(it) }
        assertEquals(setOf("Intro"), memo2.keys)
    }
}