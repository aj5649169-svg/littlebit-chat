package com.littlebit.chat.ui.v4

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.MarkdownParser
import com.littlebit.chat.ui.rich.RichBlock
import com.littlebit.chat.ui.rich.RichChartCard
import com.littlebit.chat.ui.rich.RichSpec
import com.littlebit.chat.ui.rich.RichSpecParser
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Message-body renderer for the v4 slab geometry.
 *
 * Parses fenced code, headings, bullets, nested/task lists, ordered lists,
 * grouped quotes, horizontal rules, pipe tables, LaTeX math slabs & inline
 * expressions, structured CSV/chart outputs, paragraphs and rich inline spans.
 * When `streaming = true`, completed prefix blocks are memoized through
 * [MarkdownParser.parseStream] so incremental frames only re-parse the tail.
 */
internal sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(
        val ordered: Boolean,
        val index: Int,
        val text: String,
        val indent: Int = 0,
        val checked: Boolean? = null,
    ) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val language: String, val body: String) : MdBlock
    data class Table(val rows: List<List<String>>) : MdBlock
    data class Math(val tex: String) : MdBlock
    data class Chart(
        val title: String,
        val bars: List<ChartBar>,
        val kind: RichSpec.Chart.Kind = RichSpec.Chart.Kind.BAR,
    ) : MdBlock
    data class Rich(val spec: RichSpec) : MdBlock
    data object Rule : MdBlock
}

internal data class ChartBar(val label: String, val value: Double)

internal object MdParser {

    /** `1. ` / `12. ` at the very start of a line, marker and gap included. */
    private val ORDERED = Regex("^\\d{1,3}\\.\\s+")

    /** Splits a message into blocks. Pure; no Android or Compose types. */
    fun parse(source: String): List<MdBlock> {
        if (source.isEmpty()) return emptyList()
        val blocks = ArrayList<MdBlock>(8)
        val paragraph = StringBuilder()
        val code = StringBuilder()
        val math = StringBuilder()
        val quote = StringBuilder()
        val table = ArrayList<List<String>>()
        var inCode = false
        var fenceMarker = '`'
        var fenceLength = 0
        var language = ""
        var inMath = false
        var mathClose = "$$"
        var orderedIndex = 0

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(paragraph.toString().trim())
                paragraph.setLength(0)
            }
        }

        fun flushQuote() {
            if (quote.isNotEmpty()) {
                blocks += MdBlock.Quote(quote.toString().trim())
                quote.setLength(0)
            }
        }

        fun flushTable() {
            if (table.isNotEmpty()) {
                blocks += MdBlock.Table(table.toList())
                table.clear()
            }
        }

        for (rawLine in source.lineSequence()) {
            val line = rawLine.trimEnd()
            val trimmed = line.trimStart()
            val indentSpaces = line.length - trimmed.length

            if (inMath) {
                if (trimmed == mathClose || (mathClose == "$$" && trimmed.endsWith("$$"))) {
                    if (mathClose == "$$" && trimmed != "$$") {
                        val contentBefore = trimmed.removeSuffix("$$").trimEnd()
                        if (contentBefore.isNotEmpty()) math.append(contentBefore)
                    }
                    val expr = math.toString().trim()
                    if (expr.isNotEmpty()) blocks += MdBlock.Math(expr)
                    math.setLength(0)
                    inMath = false
                } else {
                    if (math.isNotEmpty()) math.append('\n')
                    math.append(trimmed)
                }
                continue
            }

            val fence = fenceRun(trimmed)
            // CommonMark: closing fence matches opener char, >= length, whitespace after.
            if (inCode && fence != null && fence.first == fenceMarker &&
                fence.second >= fenceLength && trimmed.drop(fence.second).isBlank()
            ) {
                emitCodeOrStructured(blocks, language, code.toString().removeSuffix("\n"))
                code.setLength(0)
                inCode = false
                language = ""
                fenceMarker = '`'
                fenceLength = 0
                continue
            }
            if (inCode) {
                code.append(rawLine).append('\n')
                continue
            }
            if (fence != null && (fence.first != '`' || !trimmed.drop(fence.second).contains('`'))) {
                flushQuote()
                flushTable()
                flushParagraph()
                inCode = true
                fenceMarker = fence.first
                fenceLength = fence.second
                language = trimmed.drop(fence.second).trim()
                continue
            }

            // Single-line display math `$$ ... $$` or `\[ ... \]`
            if ((trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) ||
                (trimmed.startsWith("\\[") && trimmed.endsWith("\\]") && trimmed.length > 4)
            ) {
                flushQuote()
                flushTable()
                flushParagraph()
                val inner = trimmed.drop(2).dropLast(2).trim()
                if (inner.isNotEmpty()) blocks += MdBlock.Math(inner)
                continue
            }

            // Multi-line display math opener `$$` or `\[`
            if (trimmed == "$$" || trimmed == "\\[" || trimmed.startsWith("$$")) {
                flushQuote()
                flushTable()
                flushParagraph()
                inMath = true
                mathClose = if (trimmed.startsWith("\\[")) "\\]" else "$$"
                val firstPart = trimmed.drop(2).trimStart()
                if (firstPart.isNotEmpty()) math.append(firstPart)
                continue
            }

            val orderedMatch = ORDERED.find(trimmed)?.takeIf { it.range.first == 0 }
            val cells = tableCells(trimmed)
            if (cells != null) {
                flushQuote()
                flushParagraph()
                if (!tableSeparator(cells)) table += cells
                continue
            }
            flushTable()

            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quoteBody = if (trimmed.startsWith("> ")) trimmed.drop(2) else trimmed.drop(1)
                if (quote.isNotEmpty()) quote.append('\n')
                quote.append(quoteBody.trimEnd())
                continue
            }
            flushQuote()

            val headingHashes = headingLevel(trimmed)
            when {
                line.isBlank() -> {
                    flushParagraph()
                    orderedIndex = 0
                }
                headingHashes > 0 -> {
                    flushParagraph()
                    blocks += MdBlock.Heading(
                        headingHashes.coerceIn(1, 3),
                        trimmed.drop(headingHashes).trim(),
                    )
                }
                isHorizontalRule(trimmed) -> {
                    flushParagraph()
                    blocks += MdBlock.Rule
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    flushParagraph()
                    val rawItem = trimmed.drop(2).trim()
                    val (checked, itemText) = extractTaskCheck(rawItem)
                    blocks += MdBlock.Bullet(
                        ordered = false,
                        index = 0,
                        text = itemText,
                        indent = (indentSpaces / 2).coerceIn(0, 3),
                        checked = checked,
                    )
                }
                orderedMatch != null -> {
                    flushParagraph()
                    orderedIndex += 1
                    val rawItem = trimmed.substring(orderedMatch.range.last + 1).trim()
                    val (checked, itemText) = extractTaskCheck(rawItem)
                    blocks += MdBlock.Bullet(
                        ordered = true,
                        index = orderedIndex,
                        text = itemText,
                        indent = (indentSpaces / 2).coerceIn(0, 3),
                        checked = checked,
                    )
                }
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append('\n')
                    paragraph.append(line)
                }
            }
        }

        if (inMath && math.isNotEmpty()) blocks += MdBlock.Math(math.toString().trim())
        if (inCode && code.isNotEmpty()) {
            blocks += MdBlock.Code(language, code.toString().removeSuffix("\n"))
        }
        flushQuote()
        flushTable()
        flushParagraph()
        return blocks
    }

    private fun emitCodeOrStructured(blocks: MutableList<MdBlock>, language: String, body: String) {
        val langLower = language.lowercase()
        if (langLower == "csv") {
            val csvRows = parseCsvTable(body)
            if (csvRows != null) {
                blocks += MdBlock.Table(csvRows)
                return
            }
        }
        if (langLower == "chart" || langLower == "lb-chart") {
            val chart = parseChartSpec(body)
            if (chart != null) {
                blocks += chart
                return
            }
        }
        if (RichSpecParser.isRichLanguage(language)) {
            when (val spec = RichSpecParser.parse(body)) {
                is RichSpec.Link, is RichSpec.Map, null -> if (spec != null) {
                    blocks += MdBlock.Rich(spec)
                    return
                }
                is RichSpec.Chart -> {
                    blocks += MdBlock.Chart(
                        title = spec.title,
                        bars = spec.points.map { ChartBar(it.label, it.value) },
                        kind = spec.kind,
                    )
                    return
                }
                is RichSpec.Math -> {
                    blocks += MdBlock.Math(spec.tex)
                    return
                }
            }
        }
        blocks += MdBlock.Code(language, body)
    }

    internal fun parseCsvTable(body: String): List<List<String>>? {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 2 || lines.size > 60) return null
        val parsed = lines.map { splitCsvLine(it) }
        val cols = parsed.first().size
        if (cols < 2 || cols > 10 || parsed.any { it.size != cols }) return null
        return parsed
    }

    private fun splitCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    cur.append('"')
                    i += 2
                    continue
                }
                inQuotes = !inQuotes
            } else if (ch == ',' && !inQuotes) {
                out += cur.toString().trim()
                cur.setLength(0)
            } else {
                cur.append(ch)
            }
            i++
        }
        out += cur.toString().trim()
        return out
    }

    internal fun parseChartSpec(body: String): MdBlock.Chart? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        val bars = ArrayList<ChartBar>()
        var title = "Chart"
        var kind = RichSpec.Chart.Kind.BAR
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            title = obj.optString("title", "Chart").ifBlank { "Chart" }
            kind = when (obj.optString("kind", "bar").lowercase()) {
                "line" -> RichSpec.Chart.Kind.LINE
                "pie" -> RichSpec.Chart.Kind.PIE
                else -> RichSpec.Chart.Kind.BAR
            }
            val items = obj.optJSONArray("data") ?: obj.optJSONArray("bars") ?: return null
            for (i in 0 until items.length()) {
                val entry = items.optJSONObject(i) ?: continue
                val label = entry.optString("label", "").trim()
                val value = entry.optDouble("value", Double.NaN)
                if (label.isNotEmpty() && value.isFinite()) bars += ChartBar(label, value)
            }
        } else if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val label = entry.optString("label", "").trim()
                val value = entry.optDouble("value", Double.NaN)
                if (label.isNotEmpty() && value.isFinite()) bars += ChartBar(label, value)
            }
        } else {
            for (raw in trimmed.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val sep = line.indexOf(':').takeIf { it > 0 } ?: line.indexOf(',').takeIf { it > 0 } ?: continue
                val label = line.substring(0, sep).trim()
                val rawValue = line.substring(sep + 1).trim()
                val value = rawValue.toDoubleOrNull()
                if (label.equals("title", ignoreCase = true) && value == null && rawValue.isNotEmpty()) {
                    title = rawValue
                    continue
                }
                if (label.equals("kind", ignoreCase = true) && value == null) {
                    kind = when (rawValue.lowercase()) {
                        "line" -> RichSpec.Chart.Kind.LINE
                        "pie" -> RichSpec.Chart.Kind.PIE
                        else -> RichSpec.Chart.Kind.BAR
                    }
                    continue
                }
                if (value != null && label.isNotEmpty() && value.isFinite()) bars += ChartBar(label, value)
            }
        }
        if (kind == RichSpec.Chart.Kind.PIE && bars.any { it.value <= 0.0 }) return null
        return if (bars.size >= 2) MdBlock.Chart(title, bars.take(16), kind) else null
    }

    private fun extractTaskCheck(item: String): Pair<Boolean?, String> = when {
        item.startsWith("[ ] ") -> false to item.drop(4).trimStart()
        item.startsWith("[x] ", ignoreCase = true) -> true to item.drop(4).trimStart()
        else -> null to item
    }

    private fun headingLevel(trimmed: String): Int {
        var count = 0
        while (count < trimmed.length && trimmed[count] == '#') count++
        return if (count in 1..6 && count < trimmed.length && trimmed[count].isWhitespace()) count else 0
    }

    private fun isHorizontalRule(trimmed: String): Boolean {
        val compact = trimmed.filterNot { it == ' ' }
        if (compact.length < 3) return false
        val ch = compact[0]
        return (ch == '-' || ch == '*' || ch == '_') && compact.all { it == ch }
    }

    /** Marker character and run length of a fence line, or null. */
    private fun fenceRun(trimmed: String): Pair<Char, Int>? {
        val marker = trimmed.firstOrNull() ?: return null
        if (marker != '`' && marker != '~') return null
        val run = trimmed.takeWhile { it == marker }.length
        return if (run >= 3) marker to run else null
    }

    /** Cells of a `| a | b |` row, or null when the line is not a table row. */
    private fun tableCells(trimmed: String): List<String>? {
        if (!trimmed.startsWith("|") || trimmed.length < 3) return null
        val cells = trimmed.trim('|').split('|').map { it.trim() }
        if (cells.isEmpty() || cells.all { it.isEmpty() }) return null
        return cells
    }

    private fun tableSeparator(cells: List<String>): Boolean =
        cells.isNotEmpty() && cells.all { cell ->
            cell.isNotEmpty() && cell.all { it == '-' || it == ':' }
        }
}

internal object MathFormatter {
    private val SYMBOLS = listOf(
        "\\leftrightarrow" to "↔",
        "\\Rightarrow" to "⇒",
        "\\Leftarrow" to "⇐",
        "\\rightarrow" to "→",
        "\\leftarrow" to "←",
        "\\subseteq" to "⊆",
        "\\subseteq" to "⊆",
        "\\subset" to "⊂",
        "\\approx" to "≈",
        "\\partial" to "∂",
        "\\lambda" to "λ",
        "\\epsilon" to "ε",
        "\\forall" to "∀",
        "\\exists" to "∃",
        "\\infty" to "∞",
        "\\times" to "×",
        "\\notin" to "∉",
        "\\equiv" to "≡",
        "\\alpha" to "α",
        "\\omega" to "ω",
        "\\Omega" to "Ω",
        "\\gamma" to "γ",
        "\\Gamma" to "Γ",
        "\\delta" to "δ",
        "\\Delta" to "Δ",
        "\\theta" to "θ",
        "\\Theta" to "Θ",
        "\\sigma" to "σ",
        "\\Sigma" to "∑",
        "\\nabla" to "∇",
        "\\cdot" to "·",
        "\\beta" to "β",
        "\\sqrt" to "√",
        "\\prod" to "∏",
        "\\leq" to "≤",
        "\\geq" to "≥",
        "\\neq" to "≠",
        "\\div" to "÷",
        "\\int" to "∫",
        "\\sum" to "∑",
        "\\mu" to "μ",
        "\\pi" to "π",
        "\\Pi" to "∏",
        "\\phi" to "φ",
        "\\Phi" to "Φ",
        "\\psi" to "ψ",
        "\\tau" to "τ",
        "\\eta" to "η",
        "\\rho" to "ρ",
        "\\to" to "→",
        "\\pm" to "±",
        "\\mp" to "∓",
        "\\in" to "∈",
        "\\le" to "≤",
        "\\ge" to "≥",
        "\\ne" to "≠",
        "\\degree" to "°",
        "\\circ" to "°",
        "\\angle" to "∠",
        "\\propto" to "∝",
        "\\therefore" to "∴",
        "\\ldots" to "…",
        "\\dots" to "…",
        "\\ast" to "∗",
        "\\lt" to "<",
        "\\gt" to ">",
    )

    private val SUPER_MAP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'n' to 'ⁿ', 'i' to 'ⁱ',
    )

    private val SUB_MAP = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'n' to 'ₙ', 'x' to 'ₓ',
    )

    /** `\sqrt[n]{x}` and `\sqrt{x}`, grouped before the symbol table runs. */
    private val ROOT_INDEX = Regex("\\\\sqrt\\[([^\\]]{1,4})\\]\\{([^{}]*)\\}")
    private val ROOT = Regex("\\\\sqrt\\{([^{}]*)\\}")
    private val SCIENTIFIC = Regex("(?<![A-Za-z0-9.])(\\d+(?:\\.\\d+)?)[eE]([+-]?\\d{1,3})")

    fun format(rawTex: String): String {
        var s = rawTex.trim()
        s = ROOT_INDEX.replace(s) { "(${it.groupValues[1]})√(${it.groupValues[2]})" }
        s = ROOT.replace(s) { "√(${it.groupValues[1]})" }
        // Convert simple \frac{a}{b} iteratively.
        var guard = 0
        while (s.contains("\\frac{") && guard++ < 16) {
            val idx = s.indexOf("\\frac{")
            val num = extractBraceGroup(s, idx + 5) ?: break
            val den = extractBraceGroup(s, num.second) ?: break
            val replacement = "(${num.first})/(${den.first})"
            s = s.substring(0, idx) + replacement + s.substring(den.second)
        }
        s = s.replace("\\left", "").replace("\\right", "")
            .replace("\\,", " ").replace("\\;", " ").replace("\\!", "")
            .replace("\\text{", "{").replace("\\mathrm{", "{").replace("\\mathbf{", "{")
        for ((cmd, sym) in SYMBOLS) {
            s = s.replace(cmd, sym)
        }
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if ((ch == '^' || ch == '_') && i + 1 < s.length) {
                val map = if (ch == '^') SUPER_MAP else SUB_MAP
                if (s[i + 1] == '{') {
                    val grp = extractBraceGroup(s, i + 1)
                    if (grp != null && grp.first.isNotEmpty()) {
                        if (grp.first.all { it in map }) {
                            grp.first.forEach { out.append(map[it]) }
                        } else {
                            out.append(if (ch == '^') "^(" else "_(").append(grp.first).append(')')
                        }
                        i = grp.second
                        continue
                    }
                } else {
                    val mapped = map[s[i + 1]]
                    if (mapped != null) {
                        out.append(mapped)
                        i += 2
                        continue
                    }
                }
            }
            if (ch != '{' && ch != '}') out.append(ch)
            i++
        }
        val normalized = SCIENTIFIC.replace(out.toString()) { match ->
            buildString {
                append(match.groupValues[1]).append(" × 10")
                match.groupValues[2].removePrefix("+").forEach { digit -> append(SUPER_MAP[digit] ?: digit) }
            }
        }
        val collapsed = normalized.replace(Regex(" {2,}"), " ").trim()
        // A command we do not know would otherwise render as stray backslashes
        // with its braces stripped. Keep the source readable instead.
        return if (Regex("\\\\[A-Za-z]").containsMatchIn(collapsed)) rawTex.trim() else collapsed
    }

    private fun extractBraceGroup(s: String, openIndex: Int): Pair<String, Int>? {
        if (openIndex >= s.length || s[openIndex] != '{') return null
        var depth = 0
        var i = openIndex
        while (i < s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return s.substring(openIndex + 1, i) to (i + 1)
                }
            }
            i++
        }
        return null
    }
}

/**
 * Inline spans: `**bold**`, `__bold__`, `*italic*`, `_italic_`, `~~strike~~`,
 * backtick code, inline math `$...$` / `\(...\)`, Markdown links and URLs.
 */
internal fun inlineSpans(text: String, codeColor: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.W700)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(ch)
                    i += 1
                }
            }
            text.startsWith("__", i) -> {
                val end = text.indexOf("__", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.W700)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(ch)
                    i += 1
                }
            }
            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(ch)
                    i += 1
                }
            }
            ch == '`' -> {
                var ticks = 0
                while (i + ticks < text.length && text[i + ticks] == '`') ticks++
                val delimiter = "`".repeat(ticks)
                val end = text.indexOf(delimiter, i + ticks)
                if (end > i + ticks) {
                    withStyle(
                        SpanStyle(
                            color = codeColor,
                            fontFamily = V4Type.JetBrainsMono,
                            fontSize = 12.sp,
                        ),
                    ) {
                        append(text.substring(i + ticks, end).trim())
                    }
                    i = end + ticks
                } else {
                    append(delimiter)
                    i += ticks
                }
            }
            text.startsWith("\\(", i) -> {
                val end = text.indexOf("\\)", i + 2)
                if (end > i + 2) {
                    withStyle(
                        SpanStyle(
                            color = codeColor,
                            fontFamily = V4Type.JetBrainsMono,
                        ),
                    ) {
                        append(MathFormatter.format(text.substring(i + 2, end)))
                    }
                    i = end + 2
                } else {
                    append(ch)
                    i += 1
                }
            }
            ch == '$' && (i == 0 || text[i - 1] != '\\') &&
                i + 1 < text.length && text[i + 1] != '$' && !text[i + 1].isWhitespace() -> {
                val end = findClosingInlineMathDollar(text, i + 1)
                if (end > i + 1) {
                    val body = text.substring(i + 1, end)
                    // Do not turn plain monetary ranges (`$50 to $100`) into math.
                    val isCurrency = body.first().isDigit() && body.contains(' ')
                    if (!isCurrency) {
                        withStyle(
                            SpanStyle(
                                color = codeColor,
                                fontFamily = V4Type.JetBrainsMono,
                            ),
                        ) {
                            append(MathFormatter.format(body))
                        }
                        i = end + 1
                    } else {
                        append(ch)
                        i += 1
                    }
                } else {
                    append(ch)
                    i += 1
                }
            }
            ch == '[' -> {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(closeBracket + 2, closeParen).trim()
                        if (url.isNotEmpty() && !url.contains('\n')) {
                            withStyle(
                                SpanStyle(
                                    color = codeColor,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ) {
                                append(label)
                            }
                            i = closeParen + 1
                        } else {
                            append(ch)
                            i += 1
                        }
                    } else {
                        append(ch)
                        i += 1
                    }
                } else {
                    append(ch)
                    i += 1
                }
            }
            ch == '*' && i + 1 < text.length && text[i + 1] != '*' -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(ch)
                    i += 1
                }
            }
            ch == '_' && i + 1 < text.length && text[i + 1] != '_' &&
                (i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                val end = text.indexOf('_', i + 1)
                if (end > i + 1 && (end + 1 >= text.length || !text[end + 1].isLetterOrDigit())) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(ch)
                    i += 1
                }
            }
            else -> {
                append(ch)
                i += 1
            }
        }
    }
}

private fun findClosingInlineMathDollar(text: String, start: Int): Int {
    var j = start
    while (j < text.length) {
        if (text[j] == '\n') return -1
        if (text[j] == '$' && text[j - 1] != '\\' && !text[j - 1].isWhitespace()) {
            val nextIsDigit = j + 1 < text.length && text[j + 1].isDigit()
            if (!nextIsDigit) return j
        }
        j++
    }
    return -1
}

@Composable
fun V4Markdown(
    content: String,
    modifier: Modifier = Modifier,
    bodyColor: Color = LocalV4Palette.current.onSurface,
    compact: Boolean = false,
    /** A160: the saved Reading size; null keeps the design-system body size. */
    bodySize: androidx.compose.ui.unit.TextUnit? = null,
    streaming: Boolean = false,
) {
    val bodyStyle = if (bodySize != null) V4Type.bodyLg.copy(fontSize = bodySize) else V4Type.bodyLg
    val bulletStyle = if (bodySize != null) V4Type.bodyMd.copy(fontSize = bodySize) else V4Type.bodyMd
    val p = LocalV4Palette.current
    val streamMemo = remember { HashMap<String, List<MdBlock>>() }
    val blocks = remember(content, streaming) {
        if (streaming) {
            MarkdownParser.parseStream(content, streamMemo) { MdParser.parse(it) }
        } else {
            MdParser.parse(content)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> Text(
                    text = inlineSpans(block.text, p.primary),
                    style = bodyStyle,
                    color = bodyColor,
                )
                is MdBlock.Heading -> Text(
                    text = inlineSpans(block.text, p.primary),
                    style = when (block.level) {
                        1 -> V4Type.headlineMd
                        2 -> V4Type.titleMd
                        else -> V4Type.titleSm
                    },
                    color = bodyColor,
                )
                is MdBlock.Bullet -> Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = (block.indent * 12).dp),
                ) {
                    val markerText = when (block.checked) {
                        true -> "[✓]"
                        false -> "[ ]"
                        null -> if (block.ordered) "${block.index}." else "—"
                    }
                    Text(
                        text = markerText,
                        style = V4Type.monoMd,
                        color = if (block.checked == false) p.onSurfaceVariant else p.primary,
                        modifier = Modifier.width(if (block.checked != null) 34.dp else 24.dp),
                    )
                    Text(
                        text = inlineSpans(block.text, p.primary),
                        style = bulletStyle,
                        color = bodyColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Quote -> Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .background(p.surfaceLow)
                        .padding(8.dp),
                ) {
                    Box(Modifier.width(2.dp).fillMaxHeight().background(p.primary))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = inlineSpans(block.text, p.primary),
                        style = V4Type.bodyMd,
                        color = p.onSurfaceVariant,
                    )
                }
                is MdBlock.Math -> V4MathBlock(block.tex)
                is MdBlock.Chart -> V4ChartBlock(block.title, block.bars, block.kind)
                is MdBlock.Rich -> RichBlock(block.spec)
                is MdBlock.Code -> V4CodeBlock(block.language, block.body)
                is MdBlock.Table -> V4MdTable(block.rows, streaming = streaming)
                MdBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(p.outlineVariant))
            }
        }
    }
}

@Composable
private fun V4MathBlock(tex: String) {
    val p = LocalV4Palette.current
    val formatted = remember(tex) { MathFormatter.format(tex) }
    Box(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceLow, RoundedCornerShape(4.dp))
            .border(1.dp, p.outlineVariant, RoundedCornerShape(4.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = formatted,
            style = V4Type.monoMd,
            color = p.primary,
        )
    }
}

@Composable
private fun V4ChartBlock(
    title: String,
    bars: List<ChartBar>,
    kind: RichSpec.Chart.Kind = RichSpec.Chart.Kind.BAR,
) {
    // One renderer for every source: ```chart JSON/CSV and ```littlebit-rich.
    RichChartCard(
        RichSpec.Chart(
            title = title,
            kind = kind,
            points = bars.map { RichSpec.Chart.Point(it.label, it.value) },
            unit = "",
        ),
    )
}

/**
 * A51: a pipe table renders as hairlined rows. Wide tables scroll horizontally
 * instead of crushing columns, and streaming mode avoids per-row animations.
 */
@Composable
private fun V4MdTable(rows: List<List<String>>, streaming: Boolean = false) {
    val p = LocalV4Palette.current
    if (rows.isEmpty()) return
    val columns = rows.maxOf { it.size }
    val scroll = rememberScrollState()
    val useHorizontalScroll = columns > 3
    val tableModifier = if (useHorizontalScroll) {
        Modifier.fillMaxWidth().horizontalScroll(scroll)
    } else {
        Modifier.fillMaxWidth()
    }
    Column(tableModifier) {
        rows.forEachIndexed { rowIndex, row ->
            val rowMod = Modifier
                .let { base -> if (useHorizontalScroll) base else base.fillMaxWidth() }
                .let { base -> if (streaming) base else base.v4StaggerEnter(rowIndex) }
                .padding(vertical = 6.dp)
            Row(rowMod, verticalAlignment = Alignment.Top) {
                for (column in 0 until columns) {
                    val cellMod = if (useHorizontalScroll) {
                        Modifier.widthIn(min = 96.dp, max = 180.dp).padding(end = 10.dp)
                    } else {
                        Modifier.weight(1f).padding(end = 8.dp)
                    }
                    Text(
                        text = inlineSpans(row.getOrElse(column) { "" }, p.primary),
                        style = if (rowIndex == 0) V4Type.control.copy(fontSize = 10.sp) else V4Type.bodyMd,
                        color = if (rowIndex == 0) p.onSurfaceVariant else p.onSurface,
                        modifier = cellMod,
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (rowIndex == 0) p.outline else p.outlineVariant),
            )
        }
    }
}

/** A37/A39: framed monospace slab with a working COPY control. */
@Composable
private fun V4CodeBlock(language: String, body: String) {
    val p = LocalV4Palette.current
    val clipboard = LocalClipboardManager.current
    var copied by remember(body) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1200.milliseconds)
            copied = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceLowest, RoundedCornerShape(4.dp))
            .border(1.dp, p.outlineVariant, RoundedCornerShape(4.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(p.surfaceHigh)
                .padding(start = 8.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.ifBlank { "code" }.uppercase(),
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = p.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .height(28.dp)
                    .clickable {
                        clipboard.setText(AnnotatedString(body))
                        copied = true
                    }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (copied) LbIcons.Check else LbIcons.Copy,
                    contentDescription = null,
                    tint = p.primary,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (copied) "COPIED ✓" else "COPY",
                    style = V4Type.control.copy(fontSize = 9.sp),
                    color = p.primary,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = body,
            style = V4Type.monoMd,
            color = p.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(10.dp),
        )
    }
}
