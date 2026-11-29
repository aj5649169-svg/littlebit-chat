package com.littlebit.chat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import kotlinx.coroutines.launch

/**
 * Cold-start opening motion, Material 3 Expressive.
 *
 * Sequence (900 ms total): obsidian handoff → radial amber bloom → damped spring
 * settle of the emblem (0.78 damping) → 6.dp wordmark glide → crossfade into
 * Chat. Durations are chosen so the first usable frame lands inside ~1 s; the
 * system animator duration scale still applies because Compose scales
 * duration-based animations, and reduced motion skips the whole overlay.
 */
@Composable
fun LaunchSplashOverlay(onFinished: () -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    val timeline = remember { Animatable(0f) }
    val settle = remember { Animatable(0.86f) }
    LaunchedEffect(reduceMotion) {
        if (!reduceMotion) {
            // The settle runs beside the timeline: a real damped spring, not a
            // sine bounce, so the mark comes to rest without overshooting twice.
            launch {
                settle.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
            timeline.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = SPLASH_MS, easing = LinearEasing),
            )
        }
        onFinished()
    }
    if (reduceMotion) return
    val progress = timeline.value
    if (progress >= 1f) return

    val accent = MaterialTheme.colorScheme.primary
    val aura = Entrance.transform((progress / 0.30f).coerceIn(0f, 1f))
    val markIn = Entrance.transform(((progress - 0.15f) / 0.47f).coerceIn(0f, 1f))
    val sweep = ((progress - 0.30f) / 0.40f).coerceIn(0f, 1f)
    val wordIn = Entrance.transform(((progress - 0.55f) / 0.37f).coerceIn(0f, 1f))
    val leaving = Exit.transform(((progress - 0.92f) / 0.08f).coerceIn(0f, 1f))
    val markScale = settle.value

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
                    translationY = (1f - wordIn) * 6.dp.toPx()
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
                    translationY = (1f - wordIn) * 6.dp.toPx()
                },
            )
        }
    }
}

/** Material 3 Expressive motion budget for the cold start. */
private const val SPLASH_MS = 900

/** Expressive entrance curve: quick departure, long soft landing. */
private val Entrance = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Expressive exit curve: fast, decisive handoff. */
private val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
