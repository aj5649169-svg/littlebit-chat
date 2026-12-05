package com.littlebit.chat.ui.rich

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import com.littlebit.chat.ui.MarkdownParser
import com.littlebit.chat.ui.v4.MathFormatter
import com.littlebit.chat.ui.v4.MdBlock
import com.littlebit.chat.ui.v4.MdParser
import com.littlebit.chat.ui.v4.inlineSpans
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RichRenderingPipelineTest {
    @Test
    fun `completed multilingual Markdown carries exact interactive destinations`() {
        val source = "🧪 नमस्ते [docs](https://example.com/a(b)?mode=1#part) and https://example.org/中文. " +
            "Example: `https://example.net/code`."
        val text = (MdParser.parse(source).single() as MdBlock.Paragraph).text
        val result = inlineSpans(text, Color.Black, onLink = {})
        val links = result.getLinkAnnotations(0, result.length).map { (it.item as LinkAnnotation.Clickable).tag }
        assertEquals(listOf("https://example.com/a(b)?mode=1#part", "https://example.org/%E4%B8%AD%E6%96%87"), links)
        assertTrue(result.text.startsWith("🧪 नमस्ते docs"))
        assertTrue(result.text.contains("https://example.net/code"))
        assertNull(MarkdownLinks.at("[file](file:///test.txt)", 0))
    }

    @Test
    fun `actual map links and structured coordinates lead to a bounded script target`() {
        val url = "https://www.openstreetmap.org/?mlat=25.3176&mlon=82.9739#map=12/25.3176/82.9739"
        val map = requireNotNull(RichMapTarget.fromLink(RichSpec.Link(url, "Varanasi", "")))
        assertEquals(25.3176, map.latitude, 0.0)
        assertEquals(82.9739, map.longitude, 0.0)
        val embed = requireNotNull(RichMapTarget.embedUrl(map.latitude, map.longitude, map.zoom))
        assertTrue(embed.contains("marker=25.3176,82.9739"))
        assertTrue(RichMapTarget.isEmbed(embed))
        assertTrue(RichMapTarget.permitsResource("https://tile.openstreetmap.org/12/2992/1750.png"))
        assertFalse(RichMapTarget.isEmbed("https://example.org/export/embed.html"))
        assertFalse(RichMapTarget.permitsResource("https://example.org/script.js"))
        assertNull(RichMapTarget.embedUrl(Double.NaN, 10.0, 12))
        assertNotNull(RichMapTarget.embedUrl(90.0, 180.0, 19))
    }

    @Test
    fun `renderable charts use safe coordinates and malformed or partial blocks remain code`() {
        val chart = MdParser.parse("```chart\nkind: bar\nloss | -1.7e308\ngain | 1.7e308\n```").single() as MdBlock.Chart
        val axis = ChartGeometry.axis(chart.bars.map { it.value })
        assertEquals(0f, axis.fraction(chart.bars[0].value), 0f)
        assertEquals(0.5f, axis.fraction(0.0), 0f)
        assertEquals(1f, axis.fraction(chart.bars[1].value), 0f)
        assertEquals(1, ChartGeometry.nearest(3, 9f, 9f, { it * 10f }, { it * 10f }))
        val fractions = ChartGeometry.pieFractions(listOf(Double.MAX_VALUE, Double.MAX_VALUE))
        assertEquals(listOf(0.5, 0.5), fractions)
        assertEquals(0, ChartGeometry.pieIndex(fractions, 8f, 0f, 10f))
        assertEquals(1, ChartGeometry.pieIndex(fractions, -8f, 0f, 10f))
        assertNull(ChartGeometry.pieIndex(fractions, 0f, 0f, 10f))
        assertTrue(ChartGeometry.pieFractions(emptyList()).isEmpty())
        for (input in listOf(
            "```chart\nkind: pie\nloss | -1\ngain | 2\n```",
            "```chart\nA | 1\nB | Infinity\n```",
            "```chart\nkind: line\nA | 1\nB | 2",
            "```chart\n{\"kind\":\"line\",\"data\":[{\"label\":\"one\",\"value\":1}]}\n```",
        )) {
            assertTrue(MdParser.parse(input).single() is MdBlock.Code)
        }
    }

    @Test
    fun `streaming boundaries preserve ordered lists code and Unicode`() {
        val markdown = "3. First 🧪\n\n1. ثاني\n\n1. 第三"
        val stable = MdParser.parse(markdown)
        val streamed = MdParser.numberLists(MarkdownParser.parseStream(markdown, hashMapOf()) { MdParser.parse(it) })
        assertEquals(listOf(3, 4, 5), stable.filterIsInstance<MdBlock.Bullet>().map { it.index })
        assertEquals(stable, streamed)
        assertEquals(MdBlock.Code("python", "print('\$3', '🧪')"),
            MdParser.parse("```python\nprint('\$3', '🧪')\n```").single())
        assertEquals("\\limit{x}", MathFormatter.format("\\limit{x}"))
        assertEquals("π ≈ 3.14", MathFormatter.format("\\pi \\approx 3.14"))
        assertEquals("", RichProtocol.systemHint("Write Python code to plot this chart.", offline = false))
        assertEquals("", RichProtocol.systemHint("Show a map of this place", offline = true))
        assertTrue(RichProtocol.systemHint("Make a chart of these values", offline = true).contains("```chart"))
    }
}
