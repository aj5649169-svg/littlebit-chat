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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.theme.LocalReduceMotion

/**
 * Cold-start opening motion: an amber aura blooms, the LittleBit emblem settles in
 * with a specular sweep, the wordmark rises, and the overlay crossfades into
 * Chat at ~1.1 s. Skipped immediately on reduced motion and never replayed on
 * configuration changes.
 */
@Composable
fun LaunchSplashOverlay(onFinished: () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val timeline = remember { Animatable(0f) }
    LaunchedEffect(reduceMotion) {
        if (!reduceMotion) {
            timeline.animateTo(1f, tween(durationMillis = 1100, easing = LinearEasing))
        }
        onFinished()
    }
    if (reduceMotion) return
    val progress = timeline.value
    if (progress >= 1f) return

    val accent = MaterialTheme.colorScheme.primary
    val aura = (progress / 0.35f).coerceIn(0f, 1f)
    val markIn = ((progress - 0.18f) / 0.48f).coerceIn(0f, 1f)
    val sweep = ((progress - 0.28f) / 0.44f).coerceIn(0f, 1f)
    val wordIn = ((progress - 0.52f) / 0.38f).coerceIn(0f, 1f)
    val leaving = ((progress - 0.90f) / 0.10f).coerceIn(0f, 1f)
    val settle = FastOutSlowInEasing.transform(markIn)
    val markScale = 0.78f + 0.22f * settle + 0.045f * kotlin.math.sin(markIn * Math.PI).toFloat() * (1f - markIn)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - leaving }
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.58f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.28f * aura), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LittleBitEmblem(
                size = 112.dp,
                sweepProgress = sweep,
                modifier = Modifier.graphicsLayer {
                    scaleX = markScale
                    scaleY = markScale
                    alpha = markIn
                },
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = "LittleBit Chat",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.graphicsLayer {
                    alpha = wordIn
                    translationY = (1f - wordIn) * 8.dp.toPx()
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (com.littlebit.chat.BuildConfig.WEB_SEARCH) "Local-First AI" else "Offline · On-Device",
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 1.2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer {
                    alpha = wordIn
                    translationY = (1f - wordIn) * 8.dp.toPx()
                },
            )
        }
    }
}
