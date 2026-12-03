package com.littlebit.chat.ui.v4

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.rememberV4Haptics
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * One cinematic request.
 *
 * [onCommit] applies the final functional state. It is called exactly once,
 * either at the choreography's keyframe or by [CinematicThemeController.skip],
 * so a skipped cinematic still leaves the app in the requested theme.
 */
@Immutable
class ThemeCinematicRequest(
    val id: Long,
    val targetDark: Boolean,
    val fromDark: Boolean,
    val origin: Offset,
    val durationMs: Int,
    val onCommit: (Boolean) -> Unit,
    val onFinished: () -> Unit,
)

/**
 * The theme a running cinematic has not committed yet.
 *
 * Process-scoped so an activity recreation during the choreography cannot lose
 * the user's choice: the restored composition applies it once, without replaying
 * the animation. It is cleared by the keyframe commit or by a skip.
 */
internal object ThemeCinematicPending {
    var targetDark: Boolean? = null
}

/**
 * The single owner of a running theme transition.
 *
 * A new request cancels the previous one; nothing else in the app may animate a
 * theme change. It holds callbacks only for the duration of the transition and
 * never touches the engine, the conversation, the draft or the selected model.
 */
@Stable
class CinematicThemeController {
    var request by mutableStateOf<ThemeCinematicRequest?>(null)
        private set
    var requestSerial by mutableLongStateOf(0L)
        private set

    /** True once the keyframe applied the target theme for the current request. */
    private var committed = false

    /** Returns true when a choreography is running; false when it was instant. */
    fun start(
        targetDark: Boolean,
        fromDark: Boolean,
        origin: Offset,
        durationMs: Int,
        onCommit: (Boolean) -> Unit,
        onFinished: () -> Unit = {},
    ): Boolean {
        // Same-theme activation is a no-op, never a five-second delay.
        if (targetDark == fromDark) {
            ThemeCinematicPending.targetDark = null
            onFinished()
            return false
        }
        if (durationMs <= 0) {
            ThemeCinematicPending.targetDark = null
            onCommit(targetDark)
            onFinished()
            return false
        }
        committed = false
        ThemeCinematicPending.targetDark = targetDark
        requestSerial += 1
        request = ThemeCinematicRequest(
            id = requestSerial,
            targetDark = targetDark,
            fromDark = fromDark,
            origin = origin,
            durationMs = durationMs,
            onCommit = onCommit,
            onFinished = onFinished,
        )
        return true
    }

    /**
     * Applies the target theme at the choreography's keyframe, exactly once.
     *
     * A skip after this point must not write the theme again.
     */
    internal fun markCommitted(running: ThemeCinematicRequest) {
        if (request?.id != running.id) return
        if (committed) return
        committed = true
        ThemeCinematicPending.targetDark = null
        running.onCommit(running.targetDark)
    }

    /** Jump to the final state: commit the target theme and clear the overlay. */
    fun skip() {
        val running = request ?: return
        if (!committed && running.targetDark != running.fromDark) running.onCommit(running.targetDark)
        committed = false
        ThemeCinematicPending.targetDark = null
        request = null
        running.onFinished()
    }

    internal fun complete(running: ThemeCinematicRequest) {
        if (request?.id != running.id) return
        committed = false
        request = null
        running.onFinished()
    }
}

@Composable
fun rememberCinematicThemeController(): CinematicThemeController =
    remember { CinematicThemeController() }

/**
 * C01 / C02: the five-second live theme reconstructions.
 *
 * C01 — Constructivist to Monolith Volt: three depth planes radiate from the
 * actual touch origin, the drafting grid rotates and slides while obsidian
 * wedges propagate, colour inverts and the Cantilever bolt strikes at ~52 %,
 * then typography and the perimeter lock in.
 *
 * C02 — Monolith Volt to Constructivist: a distinct 45-degree fault-line shear,
 * the volt drains into a calibration ruler while steel sheets unfold, then
 * orthogonal ink rules draw inward and the Constructivist seal locks.
 *
 * The theme state commits at a fixed keyframe, so all visual work after it is
 * decoration over already-correct content. Nothing here reads an engine event.
 */
@Composable
fun ThemeCinematicOverlay(
    controller: CinematicThemeController,
    modifier: Modifier = Modifier,
) {
    val request = controller.request ?: return
    val palette = LocalV4Palette.current
    val haptics = rememberV4Haptics()
    val progress = remember(request.id) { Animatable(0f) }
    var shownSeconds by remember(request.id) { mutableStateOf(0f) }

    BackHandler(enabled = true) { controller.skip() }

    LaunchedEffect(request.id) {
        val threshold = if (request.targetDark) 0.52f else 0.45f
        progress.animateTo(
            targetValue = threshold,
            animationSpec = tween(
                durationMillis = (request.durationMs * threshold).toInt().coerceAtLeast(1),
                easing = LinearEasing,
            ),
        )
        controller.markCommitted(request)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = (request.durationMs * (1f - threshold)).toInt().coerceAtLeast(1),
                easing = LinearEasing,
            ),
        )
        haptics.confirm()
        controller.complete(request)
    }

    // A 10 Hz label tick: the HUD shows elapsed time without recomposing at 60 Hz.
    LaunchedEffect(request.id) {
        while (progress.value < 1f) {
            shownSeconds = progress.value * request.durationMs / 1000f
            delay(100)
        }
    }

    val from = if (request.fromDark) monolithPalette(palette) else constructivistPalette(palette)
    val to = if (request.targetDark) monolithPalette(palette) else constructivistPalette(palette)

    Box(
        modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClickLabel = "Dismiss theme transition",
            ) { controller.skip() },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = progress.value
            if (request.targetDark) {
                drawConstructivistToVolt(palette, from, to, request.origin, p)
            } else {
                drawVoltToConstructivist(palette, from, to, request.origin, p)
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 84.dp)
                .background(palette.surfaceLowest)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (request.targetDark) "MONOLITH VOLT · DARK" else "CONSTRUCTIVIST · LIGHT",
                style = V4Type.control.copy(fontSize = 10.sp, letterSpacing = 1.sp),
                color = palette.primary,
            )
            Text(
                text = "${if (request.targetDark) "C01" else "C02"} · " +
                    "${"%.1f".format(shownSeconds)}s / ${"%.1f".format(request.durationMs / 1000f)}s",
                style = V4Type.monoSm,
                color = palette.onSurfaceVariant,
            )
        }
    }
}

/** The opposite palette of the running one, so a cinematic can interpolate. */
private fun monolithPalette(current: V4Palette): V4Palette = if (current.isDark) {
    current
} else {
    com.littlebit.chat.ui.theme.monolithVoltPalette(current.amoled)
}

private fun constructivistPalette(current: V4Palette): V4Palette = if (!current.isDark) {
    current
} else {
    com.littlebit.chat.ui.theme.constructivistPalette()
}

private fun lerpColor(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

/** The bolt silhouette, in viewport units scaled to the overlay. */
private fun DrawScope.drawCantileverBolt(center: Offset, scale: Float, color: Color) {
    val u = scale
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(center.x + 18f * u, center.y - 38f * u)
        lineTo(center.x - 8f * u, center.y - 2f * u)
        lineTo(center.x + 9f * u, center.y - 2f * u)
        lineTo(center.x - 16f * u, center.y + 38f * u)
        lineTo(center.x + 16f * u, center.y + 2f * u)
        lineTo(center.x - 1f * u, center.y + 2f * u)
        close()
    }
    drawPath(path, color)
}

/** C01 phases: disassembly, grid rotation, colour inverting wedges + bolt, lock. */
private fun DrawScope.drawConstructivistToVolt(
    palette: V4Palette,
    from: V4Palette,
    to: V4Palette,
    origin: Offset,
    progress: Float,
) {
    val w = size.width
    val h = size.height
    val ox = if (origin.x.isFinite()) origin.x else w / 2f
    val oy = if (origin.y.isFinite()) origin.y else h / 2f

    // 0.14–0.38: drafting grid rotation and translation.
    val gridT = phase(progress, 0.14f, 0.38f)
    if (gridRest(progress) > 0f) {
        val alpha = gridRest(progress) * 0.55f
        val angle = -6f + 18f * gridT
        rotate(degrees = angle, pivot = Offset(ox, oy)) {
            val step = 28.dp.toPx()
            var x = -w
            while (x < w * 2f) {
                drawLine(
                    color = from.onSurface.copy(alpha = alpha),
                    start = Offset(x, -h),
                    end = Offset(x, h * 2f),
                    strokeWidth = 1f,
                )
                x += step
            }
            var y = -h
            while (y < h * 2f) {
                drawLine(
                    color = from.onSurface.copy(alpha = alpha),
                    start = Offset(-w, y),
                    end = Offset(w * 2f, y),
                    strokeWidth = 1f,
                )
                y += step
            }
        }
    }

    // 0–0.14 and 0.88–1: three depth planes radiating from the touch origin.
    val planes = maxOf(planeIn(progress), planeOut(progress))
    if (planes > 0f) {
        val spread = 18.dp.toPx() * planeIn(progress) + 60.dp.toPx() * planeOut(progress)
        for (index in 0 until 3) {
            val inset = insetFor(index) + spread
            drawRect(
                color = if (progress < 0.5f) {
                    from.surfaceLow.copy(alpha = 0.10f)
                } else {
                    to.surfaceHigh.copy(alpha = 0.10f)
                },
                topLeft = Offset(inset, inset),
                size = Size(
                    (w - inset * 2f).coerceAtLeast(1f),
                    (h - inset * 2f).coerceAtLeast(1f),
                ),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }

    // 0.14–0.64: obsidian wedges propagating from the origin.
    val wedgeT = phase(progress, 0.14f, 0.64f)
    if (wedgeT > 0f) {
        val radius = wedgeT * w * 1.4f
        val wedges = 7
        for (index in 0 until wedges) {
            val start = (index * (360f / wedges)) + progress * 40f
            drawArc(
                color = lerpColor(from.surfaceLow, to.surface, 0.55f).copy(alpha = 0.22f),
                startAngle = start,
                sweepAngle = 360f / wedges * 0.62f,
                useCenter = true,
                topLeft = Offset(ox - radius, oy - radius),
                size = Size(radius * 2f, radius * 2f),
            )
        }
    }

    // 0.38–0.64: colour inversion front and the bolt strike at ~52 %.
    val invert = phase(progress, 0.38f, 0.64f)
    if (invert > 0f) {
        drawCircle(
            color = lerpColor(from.primary, to.primary, invert).copy(alpha = 0.18f * (1f - invert * 0.4f)),
            radius = invert * w * 0.9f,
            center = Offset(ox, oy),
        )
    }
    val bolt = boltPulse(progress)
    if (bolt > 0.02f) {
        drawCantileverBolt(
            center = Offset(w / 2f, h / 2f),
            scale = (0.9f + bolt * 0.5f) * (w / 120f) * 2.4f,
            color = to.primary.copy(alpha = bolt),
        )
    }

    // 0.88–1: structural lock, perimeter flash.
    val lock = phase(progress, 0.86f, 1f)
    if (lock > 0f) {
        drawRect(
            color = to.primary.copy(alpha = lock),
            topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
            size = Size(w - 2.dp.toPx(), h - 2.dp.toPx()),
            style = Stroke(width = 2.dp.toPx()),
        )
        // Calibration ticks along the top edge settle to the new rhythm.
        val ticks = 12
        for (index in 0 until ticks) {
            val x = w * index / (ticks - 1)
            drawLine(
                color = to.onSurface.copy(alpha = 0.5f * lock),
                start = Offset(x, 0f),
                end = Offset(x, 6.dp.toPx() * lock),
                strokeWidth = 1f,
            )
        }
    }
}

/** C02 phases: 45-degree shear, volt drain, ink rules, seal. */
private fun DrawScope.drawVoltToConstructivist(
    palette: V4Palette,
    from: V4Palette,
    to: V4Palette,
    origin: Offset,
    progress: Float,
) {
    val w = size.width
    val h = size.height
    val ox = if (origin.x.isFinite()) origin.x else w / 2f
    val oy = if (origin.y.isFinite()) origin.y else h / 2f

    // 0–0.18: 45-degree fault-line shear out of the touch origin.
    val shear = phase(progress, 0f, 0.18f)
    if (shear > 0f) {
        val reach = shear * (w + h)
        drawLine(
            color = to.primary.copy(alpha = 0.85f * (1f - shear * 0.4f)),
            start = Offset(ox - reach * 0.7f, oy + reach * 0.7f),
            end = Offset(ox + reach * 0.7f, oy - reach * 0.7f),
            strokeWidth = 2.dp.toPx(),
        )
        val offset = shear * 8.dp.toPx()
        clipRect(right = w) {
            translate(left = offset) {
                drawRect(
                    color = from.surfaceLow.copy(alpha = 0.35f * (1f - shear)),
                    topLeft = Offset.Zero,
                    size = Size(w, h),
                )
            }
            translate(left = -offset) {
                drawRect(
                    color = to.surfaceLow.copy(alpha = 0.25f * shear),
                    topLeft = Offset.Zero,
                    size = Size(w, h),
                )
            }
        }
    }

    // 0.18–0.45: volt drains into a central calibration ruler.
    val drain = phase(progress, 0.18f, 0.45f)
    if (drain > 0f) {
        val rulerWidth = w * 0.7f * (1f - drain * 0.55f)
        drawLine(
            color = lerpColor(from.primary, to.onSurfaceVariant, drain),
            start = Offset(w / 2f - rulerWidth / 2f, h / 2f),
            end = Offset(w / 2f + rulerWidth / 2f, h / 2f),
            strokeWidth = 2.dp.toPx(),
        )
        val ticks = 16
        for (index in 0 until ticks) {
            val t = index / (ticks - 1f)
            val x = w / 2f - rulerWidth / 2f + rulerWidth * t
            val tall = if (index % 4 == 0) 10.dp.toPx() else 5.dp.toPx()
            drawLine(
                color = lerpColor(from.primary, to.onSurfaceVariant, drain).copy(alpha = 0.8f),
                start = Offset(x, h / 2f - tall),
                end = Offset(x, h / 2f + tall),
                strokeWidth = 1f,
            )
        }
    }

    // 0.45–0.75: orthogonal ink rules draw left-to-right and top-to-bottom.
    val ink = phase(progress, 0.45f, 0.75f)
    if (ink > 0f) {
        val margin = 16.dp.toPx()
        drawLine(
            color = to.outline.copy(alpha = ink),
            start = Offset(margin, margin),
            end = Offset(margin + (w - margin * 2f) * ink, margin),
            strokeWidth = 2.dp.toPx(),
        )
        drawLine(
            color = to.outline.copy(alpha = ink),
            start = Offset(margin, margin),
            end = Offset(margin, margin + (h - margin * 2f) * ink),
            strokeWidth = 2.dp.toPx(),
        )
        drawLine(
            color = to.outline.copy(alpha = ink * 0.7f),
            start = Offset(w - margin, h - margin - (h - margin * 2f) * ink),
            end = Offset(w - margin, h - margin),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = to.outline.copy(alpha = ink * 0.7f),
            start = Offset(w - margin - (w - margin * 2f) * ink, h - margin),
            end = Offset(w - margin, h - margin),
            strokeWidth = 1.dp.toPx(),
        )
    }

    // 0.75–1: Constructivist seal with the crimson bolt.
    val seal = phase(progress, 0.75f, 1f)
    if (seal > 0f) {
        val radius = 26.dp.toPx() * seal
        drawCircle(
            color = to.onSurface.copy(alpha = 0.9f * seal),
            radius = radius,
            center = Offset(ox, oy),
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCantileverBolt(
            center = Offset(ox, oy),
            scale = (w / 120f) * 0.9f * seal,
            color = to.primary.copy(alpha = seal),
        )
    }
}

private fun phase(progress: Float, start: Float, end: Float): Float {
    if (progress <= start) return 0f
    if (progress >= end) return 1f
    return (progress - start) / (end - start)
}

/** 0 -> 1 over the first 14 %, then 0 again: the disassembly plane ring. */
private fun planeIn(progress: Float): Float = (1f - phase(progress, 0f, 0.14f))
private fun planeOut(progress: Float): Float = phase(progress, 0.88f, 1f)
private fun gridRest(progress: Float): Float = 1f - phase(progress, 0.64f, 0.88f)
private fun insetFor(index: Int): Float = (index + 1) * 6f

/** Bolt visibility: a single strike centred on 52 %. */
private fun boltPulse(progress: Float): Float {
    val centre = 0.52f
    val half = 0.09f
    val delta = abs(progress - centre)
    if (delta > half) return 0f
    return sin((1f - delta / half) * (Math.PI / 2)).toFloat()
}

/**
 * C03 / C04: the cold-launch assembly.
 *
 * A horizon rule sweeps, `00..100` calibration ticks resolve, the three-zone
 * wireframe locks and the Cantilever Slice assembles. It is a first-frame
 * moment only: a warm resume cuts straight to the workspace (A04), and the
 * overlay never waits for a model load.
 */
@Composable
fun LaunchAssemblyOverlay(
    onFinished: () -> Unit,
    durationMs: Int = 3200,
    modifier: Modifier = Modifier,
) {
    val palette = LocalV4Palette.current
    val haptics = rememberV4Haptics()
    val clock = remember { Animatable(0f) }
    val measurer = rememberTextMeasurer()
    var dismissed by remember { mutableStateOf(false) }

    fun finishOnce(withHaptic: Boolean = false) {
        if (!dismissed) {
            dismissed = true
            if (withHaptic) haptics.confirm()
            onFinished()
        }
    }

    BackHandler(enabled = true) { finishOnce() }

    LaunchedEffect(Unit) {
        if (durationMs <= 0) {
            finishOnce()
            return@LaunchedEffect
        }
        clock.animateTo(1f, tween(durationMs, easing = LinearEasing))
        finishOnce(withHaptic = true)
    }

    Box(
        modifier
            .fillMaxSize()
            .background(palette.background)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClickLabel = "Dismiss launch transition",
            ) { finishOnce() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = clock.value
            val w = size.width
            val h = size.height
            val margin = 22.dp.toPx()

            // Horizon rule sweep.
            val horizon = phase(p, 0f, 0.35f)
            drawLine(
                color = palette.outline.copy(alpha = 0.85f),
                start = Offset(margin, h * 0.5f),
                end = Offset(margin + (w - margin * 2f) * horizon, h * 0.5f),
                strokeWidth = 2.dp.toPx(),
            )

            // 00..100 calibration ticks.
            val ticks = phase(p, 0.2f, 0.6f)
            if (ticks > 0f) {
                val count = 21
                for (index in 0 until count) {
                    val t = index / (count - 1f)
                    if (t > ticks) break
                    val x = margin + (w - margin * 2f) * t
                    val tall = if (index % 5 == 0) 9.dp.toPx() else 4.dp.toPx()
                    drawLine(
                        color = palette.onSurfaceVariant.copy(alpha = 0.8f),
                        start = Offset(x, h * 0.5f + 5.dp.toPx()),
                        end = Offset(x, h * 0.5f + 5.dp.toPx() + tall),
                        strokeWidth = 1f,
                    )
                }
            }

            // Three-zone wireframe lock with meaningful zone labels centered inside each container.
            val zones = phase(p, 0.35f, 0.8f)
            if (zones > 0f) {
                val zoneLabels = listOf("LOCAL WORKSPACE", "OFFLINE ENGINE", "HEADER CONTROLS")
                val zoneHeight = (h * 0.10f) * zones
                for (index in 0 until 3) {
                    val top = h * 0.5f - 28.dp.toPx() - (index + 1) * (zoneHeight + 6.dp.toPx())
                    val boxTopLeft = Offset(margin, top)
                    val boxSize = Size(w - margin * 2f, zoneHeight)
                    drawRect(
                        color = palette.outlineVariant.copy(alpha = 0.7f),
                        topLeft = boxTopLeft,
                        size = boxSize,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    if (zones > 0.45f) {
                        drawLaunchBoxLabel(
                            measurer = measurer,
                            label = zoneLabels[index],
                            topLeft = boxTopLeft,
                            boxSize = boxSize,
                            color = palette.onSurfaceVariant.copy(alpha = ((zones - 0.45f) / 0.55f).coerceIn(0f, 0.85f)),
                        )
                    }
                }
                drawRect(
                    color = palette.primary.copy(alpha = 0.5f * zones),
                    topLeft = Offset(margin, h * 0.5f + 18.dp.toPx()),
                    size = Size((w - margin * 2f) * zones * 0.4f, 2.dp.toPx()),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CantileverSlice(size = 92.dp, assembly = phase(clock.value, 0.24f, 1f))
            Spacer(Modifier.height(14.dp))
            Text(
                "LITTLEBIT CHAT",
                style = V4Type.headlineMd,
                color = palette.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                "ARCHITECTURAL BRUTALISM · v${com.littlebit.chat.BuildConfig.VERSION_NAME}",
                style = V4Type.monoSm.copy(fontSize = 10.sp),
                color = palette.onSurfaceVariant,
            )
        }
        Text(
            text = com.littlebit.chat.BuildConfig.FLAVOR.uppercase() + " EDITION",
            style = V4Type.control.copy(fontSize = 10.sp),
            color = palette.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 40.dp),
        )
    }
}

private fun DrawScope.drawLaunchBoxLabel(
    measurer: TextMeasurer,
    label: String,
    topLeft: Offset,
    boxSize: Size,
    color: Color,
) {
    if (boxSize.width <= 16f || boxSize.height <= 12f) return
    val layout = measurer.measure(
        text = label,
        style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.8.sp, color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = (boxSize.width - 12.dp.toPx()).toInt().coerceAtLeast(1)),
    )
    val dx = (boxSize.width - layout.size.width) / 2f
    val dy = (boxSize.height - layout.size.height) / 2f
    drawText(layout, topLeft = Offset(topLeft.x + dx, topLeft.y + dy))
}
