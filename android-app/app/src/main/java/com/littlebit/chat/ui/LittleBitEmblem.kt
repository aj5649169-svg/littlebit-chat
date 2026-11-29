package com.littlebit.chat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.littlebit.chat.ui.theme.LocalReduceMotion

/**
 * Pure-Compose LittleBit Chat emblem: a warm-lit gradient speech bubble with a
 * crisp lightning bolt cutout, automatically tinted by the active theme swatch
 * (`primary` -> `secondary`).
 */
@Composable
fun LittleBitEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    breathing: Boolean = false,
    sweepProgress: Float? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    val glow = MaterialTheme.colorScheme.secondary
    val boltColor = MaterialTheme.colorScheme.onPrimary
    val reduceMotion = LocalReduceMotion.current

    val breath = if (breathing && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "emblem-breath")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "aura",
        )
        value
    } else {
        0.5f
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            if (breathing || sweepProgress != null) {
                val auraAlpha = if (breathing) 0.14f + 0.14f * breath else 0.20f
                val auraRadius = (minOf(w, h) * 0.56f) * (if (breathing) 0.94f + 0.08f * breath else 1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = auraAlpha), Color.Transparent),
                        center = center,
                        radius = auraRadius,
                    ),
                    radius = auraRadius,
                    center = center,
                )
            }

            // Map the 108x108 launcher vector silhouette cleanly into Canvas coordinates.
            val scale = minOf(w, h) / 72f
            val ox = (w - 108f * scale) / 2f
            val oy = (h - 108f * scale) / 2f
            fun px(x: Float) = ox + x * scale
            fun py(y: Float) = oy + y * scale

            val bubble = Path().apply {
                // Rounded speech bubble + tail matching ic_launcher_foreground.xml
                moveTo(px(54f), py(30f))
                cubicTo(px(40.75f), py(30f), px(30f), py(38.95f), px(30f), py(50f))
                cubicTo(px(30f), py(56.23f), px(33.42f), py(61.79f), px(38.76f), py(65.41f))
                lineTo(px(36.50f), py(74.00f))
                lineTo(px(46.43f), py(68.88f))
                cubicTo(px(48.83f), py(69.60f), px(51.39f), py(70f), px(54f), py(70f))
                cubicTo(px(67.25f), py(70f), px(78f), py(61.05f), px(78f), py(50f))
                cubicTo(px(78f), py(38.95f), px(67.25f), py(30f), px(54f), py(30f))
                close()
            }
            drawPath(
                path = bubble,
                brush = Brush.linearGradient(
                    colors = listOf(accent, glow),
                    start = Offset(w * 0.15f, h * 0.15f),
                    end = Offset(w * 0.85f, h * 0.85f),
                ),
            )

            val bolt = Path().apply {
                moveTo(px(57.5f), py(41.5f))
                lineTo(px(48.5f), py(53.5f))
                lineTo(px(54.5f), py(53.5f))
                lineTo(px(52.0f), py(63.5f))
                lineTo(px(61.0f), py(51.5f))
                lineTo(px(55.0f), py(51.5f))
                close()
            }
            drawPath(path = bolt, color = boltColor)

            if (sweepProgress != null) {
                val x = w * (-0.3f + 1.6f * sweepProgress.coerceIn(0f, 1f))
                // Clipped to the speech bubble: an unclipped 9.dp stroke left a
                // grey/white bar floating outside the mark on every launch.
                clipPath(bubble) {
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.42f), Color.Transparent),
                        ),
                        start = Offset(x - 6.dp.toPx(), h * 0.15f),
                        end = Offset(x + 6.dp.toPx(), h * 0.85f),
                        strokeWidth = 9.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}
