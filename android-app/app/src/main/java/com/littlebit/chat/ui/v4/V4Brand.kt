package com.littlebit.chat.ui.v4

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.littlebit.chat.ui.theme.LocalV4Palette

/**
 * The official v4 mark: **Cantilever Slice**.
 *
 * A heavy architectural capital L is cut by a diagonal fault channel, and a
 * lightning bolt sits inside that channel inside a circular boundary with a
 * thickened lower-right structural arc. Geometry is the canonical 120x120
 * export in the master design system, drawn here at any size.
 *
 * The channel is a real boolean subtraction (`PathOperation.Difference`), not a
 * dark overlay, so the bolt reads as cutting the letter on both palettes and at
 * launcher size.
 */
object CantileverGeometry {
    const val Viewport = 120f

    /** Outer ring: `cx 60, cy 60, r 52`, 6 wide. */
    const val RingRadius = 52f
    const val RingWidth = 6f

    /** Lower-right structural arc: `M 112 60 A 52 52 0 1 60 112`, 10 wide. */
    const val ArcWidth = 10f

    /** Cantilevered L: `M 34 26 H 50 V 74 H 88 V 92 H 34 Z`. */
    const val LetterPath = "M34 26H50V74H88V92H34Z"

    /** Diagonal fault channel cut out of the L. */
    const val ChannelPath = "M80 18L54 58H72L42 102H50L80 60H62L88 18Z"

    /** Lightning bolt drawn in the primary accent. */
    const val BoltPath = "M78 22L52 58H69L44 98L76 62H59Z"
}

private fun letterPath(): Path {
    val letter = Path().apply {
        moveTo(34f, 26f)
        lineTo(50f, 26f)
        lineTo(50f, 74f)
        lineTo(88f, 74f)
        lineTo(88f, 92f)
        lineTo(34f, 92f)
        close()
    }
    val channel = Path().apply {
        moveTo(80f, 18f)
        lineTo(54f, 58f)
        lineTo(72f, 58f)
        lineTo(42f, 102f)
        lineTo(50f, 102f)
        lineTo(80f, 60f)
        lineTo(62f, 60f)
        lineTo(88f, 18f)
        close()
    }
    val cut = Path()
    cut.op(letter, channel, PathOperation.Difference)
    return cut
}

private fun boltPath(): Path = Path().apply {
    moveTo(78f, 22f)
    lineTo(52f, 58f)
    lineTo(69f, 58f)
    lineTo(44f, 98f)
    lineTo(76f, 62f)
    lineTo(59f, 62f)
    close()
}

/**
 * Renders the mark.
 *
 * [assembly] is the A01/C04 assembly clock in `0f..1f`: ring, arc, letter and
 * bolt each enter on their own beat, and at `1f` the mark is the final artwork.
 * Reduced motion passes `1f` and the composable draws the finished mark.
 */
@Composable
fun CantileverSlice(
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    assembly: Float = 1f,
    tint: Color = LocalV4Palette.current.onSurface,
    boltColor: Color = LocalV4Palette.current.primary,
) {
    val letter = remember { letterPath() }
    val bolt = remember { boltPath() }
    val ringBeat = (assembly / 0.42f).coerceIn(0f, 1f)
    val arcBeat = ((assembly - 0.18f) / 0.42f).coerceIn(0f, 1f)
    val letterBeat = ((assembly - 0.34f) / 0.36f).coerceIn(0f, 1f)
    val boltBeat = ((assembly - 0.58f) / 0.42f).coerceIn(0f, 1f)

    Canvas(modifier = modifier.size(size)) {
        val k = this.size.minDimension / CantileverGeometry.Viewport
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        scale(k, pivot = center) {
            // Ring
            drawCircle(
                color = tint.copy(alpha = ringBeat),
                radius = CantileverGeometry.RingRadius,
                center = center,
                style = Stroke(
                    width = CantileverGeometry.RingWidth,
                    cap = StrokeCap.Butt,
                ),
            )
            // Structural lower-right arc
            if (arcBeat > 0f) {
                drawArc(
                    color = tint.copy(alpha = arcBeat),
                    startAngle = 0f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(60f - CantileverGeometry.RingRadius, 60f - CantileverGeometry.RingRadius),
                    size = Size(
                        CantileverGeometry.RingRadius * 2f,
                        CantileverGeometry.RingRadius * 2f,
                    ),
                    style = Stroke(
                        width = CantileverGeometry.ArcWidth * arcBeat,
                        cap = StrokeCap.Butt,
                    ),
                )
            }
            // Cantilevered L, sliding in from (-6,-6)
            if (letterBeat > 0f) {
                translate(
                    left = (1f - letterBeat) * -6f,
                    top = (1f - letterBeat) * -6f,
                ) {
                    drawPath(
                        path = letter,
                        color = tint.copy(alpha = letterBeat),
                    )
                }
            }
            // Bolt, striking from (+12,-14) along the channel
            if (boltBeat > 0f) {
                translate(
                    left = (1f - boltBeat) * 12f,
                    top = (1f - boltBeat) * -14f,
                ) {
                    drawPath(
                        path = bolt,
                        color = boltColor.copy(alpha = boltBeat),
                    )
                }
            }
        }
    }
}

/**
 * The mark as a filled square badge, used where a full circle would fight a
 * dense row (telemetry strip, list avatar). Same geometry, clipped to bounds.
 */
@Composable
fun CantileverSliceBadge(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    tint: Color = LocalV4Palette.current.onSurface,
    boltColor: Color = LocalV4Palette.current.primary,
) {
    Canvas(modifier = modifier.size(size)) {
        val k = this.size.minDimension / CantileverGeometry.Viewport
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        scale(k, pivot = center) {
            drawRect(
                color = tint,
                topLeft = Offset(34f, 26f),
                size = Size(54f, 66f),
            )
            drawPath(path = boltPath(), color = boltColor)
        }
    }
}

/** Small helper so callers can size the mark with a rect when needed. */
internal fun markBounds(sizePx: Float): Rect = Rect(Offset.Zero, Size(sizePx, sizePx))
