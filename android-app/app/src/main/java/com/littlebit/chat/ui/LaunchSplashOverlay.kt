package com.littlebit.chat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.ObsidianAmber

/**
 * Cold-start opening motion: an amber aura blooms, the mark settles in, then the
 * wordmark rises, and the whole overlay crossfades into Chat at ~1.15 s.
 *
 * Drawn with Compose Canvas and one timeline, so there is no video, no Lottie
 * and no asset, and it never delays the first screen by more than the budget.
 * With reduced motion the overlay finishes immediately.
 */
@Composable
fun LaunchSplashOverlay(onFinished: () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val timeline = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) timeline.animateTo(1f, tween(durationMillis = 1150, easing = LinearEasing))
        onFinished()
    }
    if (reduceMotion) return
    val progress = timeline.value
    if (progress >= 1f) return

    val accent = MaterialTheme.colorScheme.primary
    val glow = MaterialTheme.colorScheme.secondary
    val aura = ((progress / .35f).coerceIn(0f, 1f))
    val markIn = ((progress - .2f) / .5f).coerceIn(0f, 1f)
    val sweep = ((progress - .3f) / .45f).coerceIn(0f, 1f)
    val wordIn = ((progress - .55f) / .4f).coerceIn(0f, 1f)
    val leaving = ((progress - .95f) / .05f).coerceIn(0f, 1f)
    // A gentle spring overshoot: the mark settles a touch above its final size.
    val settle = FastOutSlowInEasing.transform(markIn)
    val markScale = .78f + .22f * settle + .05f * kotlin.math.sin(markIn * Math.PI).toFloat() * (1f - markIn)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - leaving }
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * .58f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = .30f * aura), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .graphicsLayer {
                        scaleX = markScale
                        scaleY = markScale
                        alpha = markIn
                    }
                    .clip(CircleShape),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(accent, glow),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                    )
                    // A diagonal specular sweep glides across the mark.
                    val x = size.width * (-.6f + 1.2f * sweep)
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = .50f), Color.Transparent),
                        ),
                        start = Offset(x - 8.dp.toPx(), -8.dp.toPx()),
                        end = Offset(x + 8.dp.toPx(), size.height + 8.dp.toPx()),
                        strokeWidth = 12.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = "LittleBit Chat",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = ObsidianAmber.textPrimary,
                modifier = Modifier.graphicsLayer {
                    alpha = wordIn
                    translationY = (1f - wordIn) * 8.dp.toPx()
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Private · On-Device",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                color = ObsidianAmber.textSecondary,
                modifier = Modifier.graphicsLayer {
                    alpha = wordIn
                    translationY = (1f - wordIn) * 8.dp.toPx()
                },
            )
        }
    }
}
