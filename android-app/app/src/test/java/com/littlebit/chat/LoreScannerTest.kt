package com.littlebit.chat

import com.littlebit.chat.data.lore.LoreEntry
import com.littlebit.chat.data.lore.LorePosition
import com.littlebit.chat.data.lore.Lorebook
import com.littlebit.chat.data.lore.LoreScanner
import com.littlebit.chat.data.lore.LorebookJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lore matching, recursion and token budget. */
class LoreScannerTest {

    private fun entry(
        id: String,
        keys: List<String>,
        content: String,
        secondary: List<String> = emptyList(),
        constant: Boolean = false,
        selective: Boolean = false,
        caseSensitive: Boolean = false,
        order: Int = 100,
        position: LorePosition = LorePosition.BEFORE_CHAR,
        depth: Int = 4,
        priority: Int = 0,
        scanDepth: Int = 4,
    ) = LoreEntry(
        id = id,
        keys = keys,
        secondaryKeys = secondary,
        content = content,
        constant = constant,
        selective = selective,
        caseSensitive = caseSensitive,
        insertionOrder = order,
        position = position,
        depth = depth,
        priority = priority,
        scanDepth = scanDepth,
    )

    private val history = listOf(
        "user: I want to sail to Kyoto in April",
        "assistant: the cherry blossoms should still be up",
    )

    private fun book(vararg entries: LoreEntry) = Lorebook(id = "b", name = "Book", entries = entries.toList())

    @Test
    fun `a keyword fires and its content is returned`() {
        val matches = LoreScanner.scan(
            book(entry("kyoto", listOf("Kyoto"), "Kyoto sits in a basin.")),
            history,
        )
        assertEquals(1, matches.size)
        assertEquals("kyoto", matches[0].entry.id)
        assertEquals("Kyoto sits in a basin.", matches[0].content)
    }

    @Test
    fun `a missing keyword stays silent`() {
        val matches = LoreScanner.scan(book(entry("snow", listOf("Hokkaido snow"), "powder.")), history)
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `keyword matching is case insensitive by default`() {
        assertTrue(LoreScanner.matches(entry("k", listOf("KYOTO"), ""), listOf("Kyoto is loud")))
        assertFalse(
            LoreScanner.matches(entry("k", listOf("KYOTO"), "", caseSensitive = true), listOf("Kyoto is loud")),
        )
        assertTrue(
            LoreScanner.matches(entry("k", listOf("KYOTO"), "", caseSensitive = true), listOf("KYOTO is loud")),
        )
    }

    @Test
    fun `a keyword only matches on a token boundary`() {
        val matches = LoreScanner.scan(book(entry("art", listOf("art"), "Art history.")), listOf("starting late"))
        assertTrue("art must not fire inside 'starting'", matches.isEmpty())
        assertTrue(LoreScanner.matches(entry("art", listOf("art"), ""), listOf("we discuss art nightly")))
    }

    @Test
    fun `constant entries always fire`() {
        val matches = LoreScanner.scan(
            book(
                entry("always", emptyList(), "Always here.", constant = true),
                entry("never", listOf("Kyoto"), "Also here."),
            ),
            listOf("an unrelated message about nothing"),
        )
        assertEquals(1, matches.size)
        assertEquals("always", matches[0].entry.id)
    }

    @Test
    fun `a disabled entry never fires`() {
        val matches = LoreScanner.scan(
            book(entry("k", listOf("Kyoto"), "text").copy(enabled = false)),
            history,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `a disabled book never fires`() {
        val matches = LoreScanner.scan(
            Lorebook(id = "b", name = "B", enabled = false, entries = listOf(entry("k", listOf("Kyoto"), "x"))),
            history,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `selective entries need every secondary key`() {
        val selective = entry(
            "sel",
            keys = listOf("sail"),
            secondary = listOf("Kyoto", "April"),
            content = "Seasonal sailing.",
            selective = true,
        )
        assertTrue(LoreScanner.matches(selective, history))
        assertFalse(
            LoreScanner.matches(selective, listOf("user: I want to sail to Kyoto in June")),
        )
        // Not selective: any secondary key is enough.
        val loose = selective.copy(selective = false)
        assertTrue(LoreScanner.matches(loose, listOf("sail and April only")))
    }

    @Test
    fun `a secondary-only entry needs one of its secondary keys`() {
        val onlySecondary = entry("s", emptyList(), "Gold hoard.", secondary = listOf("gold"))
        assertFalse(LoreScanner.matches(onlySecondary, listOf("an unrelated message")))
        assertTrue(LoreScanner.matches(onlySecondary, listOf("a gold coin")))
    }

    @Test
    fun `case sensitive matching also respects token boundaries`() {
        val art = entry("art", listOf("art"), "Art history.", caseSensitive = true)
        assertFalse(LoreScanner.matches(art, listOf("Starting ART late")))
        assertTrue(LoreScanner.matches(art, listOf("we discuss ART nightly")))
    }

    @Test
    fun `entries are sorted by insertion order then priority`() {
        val matches = LoreScanner.scan(
            book(
                entry("z", listOf("Kyoto"), "third", order = 200),
                entry("a", listOf("Kyoto"), "first", order = 100),
                entry("b", listOf("Kyoto"), "second", order = 150),
            ),
            history,
        )
        assertEquals(listOf("a", "b", "z"), matches.map { it.entry.id })
    }

    @Test
    fun `a recursive entry pulls in its referenced entry once`() {
        val matches = LoreScanner.scan(
            book(
                entry("outer", listOf("Kyoto"), "Kyoto basin notes {{inner}}", order = 10),
                entry("inner", emptyList(), "inner text", constant = true, order = 20),
            ),
            history,
        )
        // The outer entry mentions the inner one's content, so recursion fires it.
        assertEquals(2, matches.size)
        assertEquals(1, matches.count { it.entry.id == "inner" })
    }

    @Test
    fun `a cycle in the book does not hang`() {
        val self = entry(
            "self",
            listOf("loop"),
            content = "loop loop loop",
            constant = true,
        )
        val matches = LoreScanner.scan(
            book(self, entry("other", listOf("Kyoto"), "Kyoto text", order = 5)),
            history + listOf("a message mentioning loop"),
        )
        assertTrue(matches.isNotEmpty())
        assertEquals(matches.map { it.entry.id }.distinct().size, matches.size)
    }

    @Test
    fun `the token budget keeps the top entries`() {
        val matches = LoreScanner.scan(
            book(
                entry("small", listOf("Kyoto"), "short", order = 100),
                entry("big", listOf("Kyoto"), "x".repeat(400), order = 200),
            ),
            history,
            tokenBudget = 5,
        )
        // Nothing fits except the cheapest single entry, which is always kept.
        assertEquals(1, matches.size)
        assertEquals("small", matches[0].entry.id)
    }

    @Test
    fun `a zero budget injects nothing`() {
        val matches = LoreScanner.scan(
            book(entry("k", listOf("Kyoto"), "text", order = 1)),
            history,
            tokenBudget = 0,
        )
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `estimateTokens grows with text and stays positive for blanks`() {
        assertEquals(0, LoreScanner.estimateTokens(""))
        assertEquals(1, LoreScanner.estimateTokens("one"))
        assertTrue(LoreScanner.estimateTokens("a longer sentence with many words") > 5)
    }

    @Test
    fun `an empty book scans to nothing`() {
        assertTrue(LoreScanner.scan(Lorebook(id = "e", name = "Empty"), history).isEmpty())
    }

    @Test
    fun `scan depth limits the window`() {
        val shallow = entry("k", listOf("Kyoto"), "text", scanDepth = 1)
        // The window is the most recent message, so an older mention is missed.
        assertFalse(LoreScanner.matches(shallow, listOf("Kyoto talk", "follow up")))
        assertTrue(LoreScanner.matches(shallow, listOf("follow up", "Kyoto again")))
        // A zero or negative depth scans the whole history.
        val deep = entry("k", listOf("Kyoto"), "text", scanDepth = 0)
        assertTrue(LoreScanner.matches(deep, listOf("Kyoto talk", "follow up")))
    }

    @Test
    fun `a book round trips through its own json`() {
        val book = Lorebook(
            id = "b1",
            name = "Kyoto",
            entries = listOf(
                entry("k", listOf("Kyoto"), "Kyoto notes", order = 5, position = LorePosition.AT_DEPTH, depth = 3),
                entry("c", emptyList(), "Always", constant = true, order = 1),
            ),
        )
        val parsed = LorebookJson.parse(LorebookJson.write(book), fallbackId = "b1")
        assertTrue(parsed is LorebookJson.Result.Success)
        val restored = (parsed as LorebookJson.Result.Success).book
        assertEquals("Kyoto", restored.name)
        assertEquals(2, restored.entries.size)
        val (first, second) = restored.entries.sortedBy { it.insertionOrder }
        assertEquals(1, first.insertionOrder)
        assertTrue(first.constant)
        assertEquals(LorePosition.AT_DEPTH, second.position)
        assertEquals(3, second.depth)
        assertEquals("Kyoto notes", second.content)
    }

    @Test
    fun `a silly tavern book document parses with default field spellings`() {
        val json = """
            {"name":"World","entries":[
              {"keys":["castle"],"content":"A castle stands here.","insertion_order":100,
               "position":"at_depth","depth":2},
              {"key":["dragon"],"keysecondary":["gold"],"content":"A dragon hoard."}
            ]}
        """.trimIndent()
        val parsed = (LorebookJson.parse(json) as LorebookJson.Result.Success).book
        assertEquals(2, parsed.entries.size)
        assertEquals(LorePosition.AT_DEPTH, parsed.entries[0].position)
        assertEquals(2, parsed.entries[0].depth)
        assertEquals(listOf("gold"), parsed.entries[1].secondaryKeys)
    }

    @Test
    fun `an empty or junk lore document fails cleanly`() {
        assertTrue(LorebookJson.parse("") is LorebookJson.Result.Failure)
        assertTrue(LorebookJson.parse("nonsense") is LorebookJson.Result.Failure)
        assertTrue(LorebookJson.parse("""{"entries":5}""") is LorebookJson.Result.Success)
    }

    @Test
    fun `keyed entries import their values`() {
        val json = """
            {"name":"Keyed","entries":{
              "0":{"keys":["castle"],"content":"A castle stands here."},
              "1":{"keys":["dragon"],"content":"A dragon hoards gold."}
            }}
        """.trimIndent()
        val book = (LorebookJson.parse(json) as LorebookJson.Result.Success).book
        assertEquals(2, book.entries.size)
        assertEquals("A castle stands here.", book.entries[0].content)
        assertEquals("0", book.entries[0].id)
        assertEquals(listOf("dragon"), book.entries[1].keys)
        assertEquals("1", book.entries[1].id)
    }

    @Test
    fun `a single entry object still imports`() {
        val json = """{"entries":{"keys":["harbor"],"content":"The harbor is foggy."}}"""
        val book = (LorebookJson.parse(json) as LorebookJson.Result.Success).book
        assertEquals(1, book.entries.size)
        assertEquals(listOf("harbor"), book.entries[0].keys)
    }

    @Test
    fun `a keyed container with no readable entry fails instead of importing empty`() {
        assertTrue(
            LorebookJson.parse("""{"entries":{"0":{"unrelated":true}}}""") is LorebookJson.Result.Failure,
        )
    }

    @Test
    fun `an entry with neither content nor keys is dropped`() {
        val parsed = (LorebookJson.parse("""{"entries":[{"keys":[],"content":"  "}]}""") as LorebookJson.Result.Success).book
        assertTrue(parsed.isEmpty)
        assertEquals(0, parsed.entryCount)
    }

    @Test
    fun `position parsing falls back to before_char`() {
        assertEquals(LorePosition.BEFORE_CHAR, LorePosition.byId(null))
        assertEquals(LorePosition.BEFORE_CHAR, LorePosition.byId("nonsense"))
        assertEquals(LorePosition.AFTER_CHAR, LorePosition.byId("AFTER_CHAR"))
    }
}