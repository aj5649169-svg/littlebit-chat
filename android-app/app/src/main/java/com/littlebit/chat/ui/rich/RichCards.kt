package com.littlebit.chat.ui.rich

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import java.util.Locale

/**
 * T410: compact, self-contained renderers for the structured visual components.
 *
 * Every renderer receives a [RichSpec] that already passed validation, draws with
 * the design-system palette only, and never performs I/O. Website and map cards
 * hand a validated target to [RichPreview], which opens the standard-only viewer;
 * the chat itself never loads a page.
 */

@Composable
fun RichBlock(spec: RichSpec) {
    when (spec) {
        is RichSpec.Link -> RichLinkCard(spec)
        is RichSpec.Map -> RichMapCard(spec)
        is RichSpec.Chart -> RichChartCard(spec)
        // Math is rendered by the Markdown math path, not here.
        is RichSpec.Math -> Unit
    }
}

/** One row per link: host, title, optional one-line description. Never a page. */
@Composable
fun RichLinkCard(spec: RichSpec.Link) {
    val p = LocalV4Palette.current
    val context = LocalContext.current
    val host = remember(spec.url) { RichSpecParser.hostOf(spec.url) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceLow, RoundedCornerShape(6.dp))
            .border(1.dp, p.outlineVariant, RoundedCornerShape(6.dp))
            .clickable { RichPreview.openLink(context, spec) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .background(p.surfaceHigh, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("↗", style = V4Type.control.copy(fontSize = 15.sp), color = p.primary)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = spec.title,
                style = V4Type.control.copy(fontSize = 12.sp),
                color = p.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (spec.description.isNotEmpty()) "${spec.description} · $host" else host,
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = p.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(if (BuildConfig.OFFLINE) "COPY" else "OPEN", style = V4Type.control.copy(fontSize = 9.sp), color = p.primary)
    }
}

/** Compact map preview: a drawn grid with a pin, not a network tile request. */
@Composable
fun RichMapCard(spec: RichSpec.Map) {
    val p = LocalV4Palette.current
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceLow, RoundedCornerShape(6.dp))
            .border(1.dp, p.outlineVariant, RoundedCornerShape(6.dp))
            .clickable { RichPreview.openMap(context, spec) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(
            Modifier
                .size(width = 64.dp, height = 46.dp)
                .background(p.surfaceHigh, RoundedCornerShape(4.dp)),
        ) {
            val step = size.width / 4f
            for (i in 1..3) {
                drawLine(p.outlineVariant, Offset(step * i, 0f), Offset(step * i, size.height), 1f)
                drawLine(
                    p.outlineVariant,
                    Offset(0f, size.height / 4f * i),
                    Offset(size.width, size.height / 4f * i),
                    1f,
                )
            }
            drawCircle(p.primary, radius = size.minDimension * 0.13f, center = center)
            drawCircle(
                p.primary.copy(alpha = 0.35f),
                radius = size.minDimension * 0.28f,
                center = center,
                style = Stroke(width = 2f),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = spec.label,
                style = V4Type.control.copy(fontSize = 12.sp),
                color = p.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = String.format(Locale.ROOT, "%.4f, %.4f", spec.latitude, spec.longitude),
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = p.onSurfaceVariant,
            )
        }
        Text(if (BuildConfig.OFFLINE) "COPY" else "MAP", style = V4Type.control.copy(fontSize = 9.sp), color = p.primary)
    }
}

/** Bar, line and pie with value inspection: tap a point, bar or slice. */
@Composable
fun RichChartCard(spec: RichSpec.Chart) {
    if (!spec.isValid()) return
    val p = LocalV4Palette.current
    var selected by remember(spec) { mutableStateOf<Int?>(null) }
    val selectedPoint = selected?.let { spec.points.getOrNull(it) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceLow, RoundedCornerShape(6.dp))
            .border(1.dp, p.outlineVariant, RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = spec.title.uppercase(),
                style = V4Type.control.copy(fontSize = 9.sp),
                color = p.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (selectedPoint != null) {
                    "${selectedPoint.label} · ${formatValue(selectedPoint.value, spec.unit)}"
                } else {
                    spec.kind.name
                },
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = if (selectedPoint != null) p.onSurface else p.onSurfaceVariant,
                maxLines = 1,
            )
        }
        when (spec.kind) {
            RichSpec.Chart.Kind.BAR -> BarChart(spec, selected) { selected = it }
            RichSpec.Chart.Kind.LINE -> LineChart(spec, selected) { selected = it }
            RichSpec.Chart.Kind.PIE -> PieChart(spec, selected) { selected = it }
        }
    }
}

@Composable
private fun BarChart(spec: RichSpec.Chart, selected: Int?, onSelect: (Int?) -> Unit) {
    val p = LocalV4Palette.current
    val axis = remember(spec) { ChartGeometry.axis(spec.points.map { it.value }) }
    spec.points.forEachIndexed { index, point ->
        val fraction = axis.fraction(point.value)
        val active = selected == index
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (active) p.surfaceHigh else Color.Transparent, RoundedCornerShape(3.dp))
                .clickable { onSelect(if (active) null else index) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = point.label,
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = p.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(76.dp),
            )
            Canvas(Modifier.weight(1f).height(12.dp).padding(horizontal = 6.dp)) {
                drawRoundRect(p.surfaceHigh, cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f))
                val zero = axis.fraction(0.0) * size.width
                val value = fraction * size.width
                if (value != zero) {
                    drawRect(
                        color = if (point.value < 0.0) p.primary.copy(alpha = 0.58f) else p.primary,
                        topLeft = Offset(minOf(zero, value), 0f),
                        size = Size(kotlin.math.abs(value - zero), size.height),
                    )
                }
                drawLine(p.onSurfaceVariant, Offset(zero, 0f), Offset(zero, size.height), 1f)
            }
            Text(
                text = formatValue(point.value, spec.unit),
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = p.onSurface,
            )
        }
    }
}

@Composable
private fun LineChart(spec: RichSpec.Chart, selected: Int?, onSelect: (Int?) -> Unit) {
    val p = LocalV4Palette.current
    val axis = remember(spec) { ChartGeometry.axis(spec.points.map { it.value }) }
    fun x(index: Int, width: Float): Float {
        val inset = minOf(width / 2f, 4f)
        return inset + (width - 2f * inset) * index / (spec.points.size - 1)
    }
    fun y(value: Double, height: Float): Float {
        val inset = minOf(height / 2f, 6f)
        return height - inset - axis.fraction(value) * (height - 2f * inset)
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(112.dp)
            .pointerInput(spec, selected) {
                detectTapGestures { offset ->
                    val index = ChartGeometry.nearest(
                        spec.points.size, offset.x, offset.y,
                        { x(it, size.width.toFloat()) },
                        { y(spec.points[it].value, size.height.toFloat()) },
                    )
                    onSelect(index.takeUnless { it == selected })
                }
            },
    ) {
        val top = minOf(size.height / 2f, 6f)
        val bottom = size.height - top
        val baseline = y(0.0, size.height)
        drawLine(p.outlineVariant, Offset(0f, baseline), Offset(size.width, baseline), 1f)
        val path = Path()
        spec.points.forEachIndexed { i, point ->
            val px = x(i, size.width)
            val py = y(point.value, size.height)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, p.primary, style = Stroke(width = 2.5f))
        spec.points.forEachIndexed { i, point ->
            val center = Offset(x(i, size.width), y(point.value, size.height))
            drawCircle(p.primary, radius = if (selected == i) 5f else 3f, center = center)
            if (selected == i) {
                drawLine(
                    p.primary.copy(alpha = 0.4f),
                    Offset(center.x, top),
                    Offset(center.x, bottom),
                    1.5f,
                )
            }
        }
    }
    AxisLabels(spec)
}

@Composable
private fun PieChart(spec: RichSpec.Chart, selected: Int?, onSelect: (Int?) -> Unit) {
    val p = LocalV4Palette.current
    val fractions = remember(spec) { ChartGeometry.pieFractions(spec.points.map { it.value }) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxSize().padding(4.dp).pointerInput(spec, selected) {
                    detectTapGestures { offset ->
                        val index = ChartGeometry.pieIndex(
                            fractions, offset.x - size.width / 2f, offset.y - size.height / 2f,
                            minOf(size.width, size.height) / 2f,
                        )
                        if (index != null) onSelect(index.takeUnless { it == selected })
                    }
                },
            ) {
                var start = -90f
                fractions.forEachIndexed { index, fraction ->
                    val sweep = (fraction * 360.0).toFloat()
                    drawArc(
                        color = sliceColor(p.primary, index, selected == index),
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = true,
                    )
                    start += sweep
                }
                drawCircle(p.surfaceLow, radius = size.minDimension * 0.26f)
            }
            val fraction = selected?.let { fractions.getOrNull(it) }
            if (fraction != null) {
                Text(
                    text = String.format(Locale.ROOT, "%.0f%%", fraction * 100.0),
                    style = V4Type.control.copy(fontSize = 12.sp),
                    color = p.onSurface,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            spec.points.forEachIndexed { index, point ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(if (selected == index) null else index) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(Modifier.size(8.dp)) { drawCircle(sliceColor(p.primary, index, true)) }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = point.label,
                        style = V4Type.monoSm.copy(fontSize = 10.sp),
                        color = if (selected == index) p.onSurface else p.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatValue(point.value, spec.unit),
                        style = V4Type.monoSm.copy(fontSize = 10.sp),
                        color = p.onSurface,
                    )
                }
            }
        }
    }
}

/** Sampled x labels keep a 24-point series readable on a phone width. */
@Composable
private fun AxisLabels(spec: RichSpec.Chart) {
    val p = LocalV4Palette.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val points = spec.points
        val max = 5
        val stride = maxOf(1, (points.size + max - 1) / max)
        var index = 0
        while (index < points.size) {
            Text(
                text = points[index].label,
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = p.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            index += stride
        }
    }
}

private fun sliceColor(primary: Color, index: Int, active: Boolean): Color {
    val alpha = (0.95f - index * 0.12f).coerceAtLeast(0.35f)
    return primary.copy(alpha = if (active) alpha else alpha * 0.55f)
}

internal fun formatValue(value: Double, unit: String): String {
    val magnitude = kotlin.math.abs(value)
    val number = when {
        magnitude == 0.0 -> "0"
        magnitude < 0.01 || magnitude >= 1e12 -> String.format(Locale.ROOT, "%.3g", value)
        value % 1.0 == 0.0 -> value.toLong().toString()
        else -> String.format(Locale.ROOT, "%.2f", value)
    }
    return if (unit.isEmpty()) number else "$number $unit"
}
