package com.littlebit.chat.ui.rich

import com.littlebit.chat.ui.v4.MathFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RichSpecParserTest {

    @Test
    fun `link accepts https and defaults the title to the host`() {
        val spec = RichSpecParser.parse(
            """
            type: link
            url: https://www.example.com/a?b=1
            description: Docs
            """.trimIndent(),
        ) as RichSpec.Link
        assertEquals("https://www.example.com/a?b=1", spec.url)
        assertEquals("example.com", spec.title)
        assertEquals("Docs", spec.description)
    }

    @Test
    fun `link rejects unsafe or malformed urls`() {
        val bad = listOf(
            "http://example.com",
            "javascript:alert(1)",
            "data:text/html,<b>x</b>",
            "file:///etc/passwd",
            "https://user:pw@example.com/",
            "https://localhost",
            "https://exa mple.com",
            "https://127.0.0.1/",
            "https://192.168.1.10/",
            "https://10.0.0.5/",
            "https://[::1]/",
            "https://printer.local/",
            "https://example.com/" + "a".repeat(RichSpecParser.MAX_URL_CHARS),
        )
        for (url in bad) {
            assertNull(url, RichSpecParser.parse("type: link\nurl: $url"))
        }
    }

    @Test
    fun `map validates ranges and clamps zoom`() {
        val spec = RichSpecParser.parse("type: map\nlat: 48.8584\nlon: 2.2945\nlabel: Tower\nzoom: 99") as RichSpec.Map
        assertEquals(48.8584, spec.latitude, 0.0)
        assertEquals(19, spec.zoom)
        assertNull(RichSpecParser.parse("type: map\nlat: 91\nlon: 0"))
        assertNull(RichSpecParser.parse("type: map\nlat: 0\nlon: -181"))
        assertNull(RichSpecParser.parse("type: map\nlat: NaN\nlon: 0"))
    }

    @Test
    fun `chart parses every kind and keeps unicode labels`() {
        val line = RichSpecParser.parse(
            "type: chart\nkind: line\ntitle: Latency\nunit: ms\nQ4_K_M | 41\nQ8_0 | 63.5",
        ) as RichSpec.Chart
        assertEquals(RichSpec.Chart.Kind.LINE, line.kind)
        assertEquals(2, line.points.size)
        assertEquals("ms", line.unit)

        val pie = RichSpecParser.parse("type: chart\nkind: pie\nA | 1\nB | 3") as RichSpec.Chart
        assertEquals(RichSpec.Chart.Kind.PIE, pie.kind)

        val unicode = RichSpecParser.parse(
            "type: chart\nمعدل | 2\n速度 | 3\n🎯 | 4",
        ) as RichSpec.Chart
        assertEquals("🎯", unicode.points[2].label)
    }

    @Test
    fun `chart rejects values it cannot draw honestly`() {
        assertNull("one row", RichSpecParser.parse("type: chart\nA | 1"))
        assertNull("not a number", RichSpecParser.parse("type: chart\nA | 1\nB | x"))
        assertNull("pie with zero", RichSpecParser.parse("type: chart\nkind: pie\nA | 0\nB | 3"))
        assertNull("unknown kind", RichSpecParser.parse("type: chart\nkind: radar\nA | 1\nB | 2"))
        val many = (1..RichSpecParser.MAX_POINTS + 1).joinToString("\n") { "P$it | $it" }
        assertNull("too many", RichSpecParser.parse("type: chart\n$many"))
    }

    @Test
    fun `malformed or unsupported output yields null so Markdown is used`() {
        assertNull(RichSpecParser.parse(""))
        assertNull(RichSpecParser.parse("type: video\nurl: https://example.com"))
        assertNull("duplicate field", RichSpecParser.parse("type: link\nurl: https://a.com\nurl: https://b.com"))
        assertNull("oversized", RichSpecParser.parse("type: link\nurl: https://a.com\n" + "x".repeat(RichSpecParser.MAX_BODY_CHARS)))
        assertNull(RichSpecParser.parse("just prose"))
        assertTrue(RichSpecParser.isRichLanguage("littlebit-rich"))
        assertTrue(!RichSpecParser.isRichLanguage("chart"))
    }

    @Test
    fun `math card keeps the expression intact`() {
        val spec = RichSpecParser.parse("type: math\n\\frac{a}{b} = \\sqrt{2}") as RichSpec.Math
        assertEquals("\\frac{a}{b} = \\sqrt{2}", spec.tex)
    }

    @Test
    fun `math formatter renders fractions roots powers and scientific notation`() {
        assertEquals("(a)/(b)", MathFormatter.format("\\frac{a}{b}"))
        assertEquals("√(2)", MathFormatter.format("\\sqrt{2}"))
        assertEquals("(3)√(x)", MathFormatter.format("\\sqrt[3]{x}"))
        assertEquals("x²", MathFormatter.format("x^{2}"))
        assertEquals("x^(ab)", MathFormatter.format("x^{ab}"))
        assertEquals("1.5 × 10⁻⁵", MathFormatter.format("1.5e-5"))
        assertEquals("π ≈ 3.14", MathFormatter.format("\\pi \\approx 3.14"))
    }
}
