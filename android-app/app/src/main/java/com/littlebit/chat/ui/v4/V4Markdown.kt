package com.littlebit.chat.ui.v4

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import kotlinx.coroutines.delay

/**
 * Message-body renderer for the v4 slab geometry.
 *
 * It parses only what the assistants actually emit — fenced code, headings,
 * bullets, ordered items, quotes, rules, paragraphs and **bold** / *italic* /
 * `inline code` spans — and renders each block with v4 type and frames. Parsing
 * stays pure and is re-run from the accumulated string, so streaming text never
 * keeps per-token layout state and completes without a reflow storm.
 */

internal sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val ordered: Boolean, val index: Int, val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val language: String, val body: String) : MdBlock
    data object Rule : MdBlock
}

internal object MdParser {

    private val ORDERED = Regex("^\\d{1,3}\\.")

    /** Splits a message into blocks. Pure; no Android or Compose types. */
    fun parse(source: String): List<MdBlock> {
        if (source.isEmpty()) return emptyList()
        val blocks = ArrayList<MdBlock>(8)
        val paragraph = StringBuilder()
        val code = StringBuilder()
        var inCode = false
        var language = ""
        var orderedIndex = 0

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(paragraph.toString().trim())
                paragraph.setLength(0)
            }
        }

        for (rawLine in source.lineSequence()) {
            val line = rawLine.trimEnd()
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```")) {
                if (inCode) {
                    blocks += MdBlock.Code(language, code.toString().trimEnd())
                    code.setLength(0)
                    inCode = false
                    language = ""
                } else {
                    flushParagraph()
                    inCode = true
                    language = trimmed.removePrefix("```").trim()
                }
                continue
            }
            if (inCode) {
                code.append(line).append('\n')
                continue
            }
            when {
                line.isBlank() -> {
                    flushParagraph()
                    orderedIndex = 0
                }
                trimmed.startsWith("#") -> {
                    flushParagraph()
                    val hashes = trimmed.takeWhile { it == '#' }.length
                    blocks += MdBlock.Heading(hashes.coerceIn(1, 3), trimmed.drop(hashes).trim())
                }
                trimmed.length >= 3 && trimmed.all { it == '-' } -> {
                    flushParagraph()
                    blocks += MdBlock.Rule
                }
                trimmed.startsWith("> ") -> {
                    flushParagraph()
                    blocks += MdBlock.Quote(trimmed.removePrefix("> ").trim())
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    flushParagraph()
                    blocks += MdBlock.Bullet(ordered = false, index = 0, text = trimmed.drop(2).trim())
                }
                ORDERED.matches(trimmed.take(4)) -> {
                    flushParagraph()
                    orderedIndex += 1
                    blocks += MdBlock.Bullet(
                        ordered = true,
                        index = orderedIndex,
                        text = trimmed.substringAfter('.').trim(),
                    )
                }
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append('\n')
                    paragraph.append(line)
                }
            }
        }
        if (inCode && code.isNotEmpty()) blocks += MdBlock.Code(language, code.toString().trimEnd())
        flushParagraph()
        return blocks
    }
}

/**
 * Inline spans: `**bold**`, `*italic*`, backtick code.
 *
 * Unclosed markers stay literal, so a half-streamed `**` never swallows the
 * rest of the paragraph.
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
            ch == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            color = codeColor,
                            fontFamily = V4Type.JetBrainsMono,
                            fontSize = 12.sp,
                        ),
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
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
            else -> {
                append(ch)
                i += 1
            }
        }
    }
}

@Composable
fun V4Markdown(
    content: String,
    modifier: Modifier = Modifier,
    bodyColor: Color = LocalV4Palette.current.onSurface,
    compact: Boolean = false,
) {
    val p = LocalV4Palette.current
    val blocks = remember(content) { MdParser.parse(content) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> Text(
                    text = inlineSpans(block.text, p.primary),
                    style = V4Type.bodyLg,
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
                is MdBlock.Bullet -> Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = if (block.ordered) "${block.index}." else "—",
                        style = V4Type.monoMd,
                        color = p.primary,
                        modifier = Modifier.width(24.dp),
                    )
                    Text(
                        text = inlineSpans(block.text, p.primary),
                        style = V4Type.bodyMd,
                        color = bodyColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Quote -> Row(
                    Modifier
                        .fillMaxWidth()
                        .background(p.surfaceLow)
                        .padding(8.dp),
                ) {
                    Box(Modifier.width(2.dp).height(18.dp).background(p.primary))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = inlineSpans(block.text, p.primary),
                        style = V4Type.bodyMd,
                        color = p.onSurfaceVariant,
                    )
                }
                is MdBlock.Code -> V4CodeBlock(block.language, block.body)
                MdBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(p.outlineVariant))
            }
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
            delay(1200)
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
                .padding(10.dp),
        )
    }
}
