package com.littlebit.chat.ui.v4

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Event cinematics C05–C20.
 *
 * One overlay composable owns all of them so there is exactly one cinematic
 * clock in the application, separate from engine work. The overlay is:
 *
 * - **skippable** — any tap finishes it immediately;
 * - **honest** — it never displays a percentage, transfer figure or token count
 *   that the engine did not report; the label is the name of the transition;
 * - **decoupled** — it is started by a state transition that has already
 *   happened, and never gates, delays or advances loading, evaluation,
 *   downloads or inference;
 * - **reduced-motion aware** — a 120 ms polarity cut when motion is reduced or
 *   the cinematic mode is shortened to zero.
 *
 * C01/C02 live in V4Cinematics.kt because they own the theme commit; C03 lives in
 * the launch assembly; C04 is the mark assembly used by the launch screen.
 */
enum class V4CineEvent(
    val label: String,
    val durationMs: Int,
    val beats: List<String>,
) {
    ONBOARDING(
        "C05 · ONBOARDING COMPLETE", 2400,
        listOf("EDITION PERIMETER SEAL", "NO TELEMETRY VERIFICATION STAMP", "GATE SLIDE TO WORKSPACE"),
    ),
    MODEL_ACTIVATION(
        "C06 · LOCAL MODEL ACTIVE", 2600,
        listOf("4-CELL MMAP MATRIX CHARGE", "BACKEND HANDSHAKE PULSE", "CANTILEVER IGNITION"),
    ),
    MODEL_INSTALL(
        "C08 · MODEL DOWNLOADED", 2400,
        listOf("TRANSFER COMPLETE", "FILE HANDOFF", "READY TO LOAD"),
    ),
    STUDIO_REVEAL(
        "C09 · ARTWORK REVEAL", 2800,
        listOf("STEP-GRID COLLAPSE", "3-BAND SHUTTER", "FRAME LOCK"),
    ),
    CLOUD_CONNECT(
        "C10 · CLOUD CONNECTED", 2200,
        listOf("TLS CHEVRON HANDSHAKE", "PROVIDER RESPONSE", "BADGE IGNITION"),
    ),
    VOICE_ACTIVATION(
        "C11 · VOICE ACTIVE", 2000,
        listOf("COMPOSER STRUCTURAL SPLIT", "ACOUSTIC RETICLE", "RMS METER READY"),
    ),
    ACCENT_WAVE(
        "C12 · ACCENT WAVE", 2400,
        listOf("RADIAL WAVE", "STRUCTURE RECOLOUR", "ACCENT LOCK"),
    ),
    AMOLED_LOCK(
        "C13 · AMOLED ACTIVE", 2600,
        listOf("POWER CASCADE", "PERIMETER RETENTION", "OLED LOCK"),
    ),
    WORKSPACE_INTRO(
        "C14 · WORKSPACE", 2800,
        listOf("HEADER PLANE DOCK", "STREAM ANCHOR", "COMPOSER GRID LOCK"),
    ),
    INSPECTOR_UNFOLD(
        "C15 · PROMPT X-RAY", 2200,
        listOf("3-STRATA PEEL", "TOKEN BOUNDARY", "INSPECTOR LOCK"),
    ),
    VISION_PAIR(
        "C16 · VISION PAIRED", 2000,
        listOf("BASE + PROJECTOR ALIGN", "CONDUIT LOCK", "MULTIMODAL READY"),
    ),
    FALLBACK(
        "C17 · CPU FALLBACK", 2200,
        listOf("PRESSURE WAVE", "GPU → CPU RE-ANCHOR", "INFERENCE PRESERVED"),
    ),
    LORE_LOCK(
        "C18 · WORLD LOCK", 2000,
        listOf("CHARACTER FAN-OUT", "CARD PERIMETER SEAL", "LORE INJECTION"),
    ),
    DIAGNOSTICS_SEAL(
        "C19 · TRACE SEALED", 2200,
        listOf("LOG FREEZE", "CREDENTIAL REDACTION", "SAFE EXPORT"),
    ),
    SAFE_MODE(
        "C20 · SAFE MODE", 1800,
        listOf("PERIMETER SCAN", "VULKAN DISABLED", "WORKSPACE RESTORED"),
    ),
}

@Composable
fun V4EventCinematic(event: V4CineEvent?, onFinished: () -> Unit) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val active = event ?: return
    val duration = motion.cinematicDuration(active.durationMs)
    val anim = remember(active) { Animatable(0f) }
    var finished by remember(active) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }

    fun finish() {
        if (!finished) {
            finished = true
            onFinished()
        }
    }

    LaunchedEffect(active) {
        if (duration <= 0) {
            finish()
        } else {
            anim.snapTo(0f)
            anim.animateTo(1f, tween(duration, easing = LinearEasing))
            finish()
        }
    }

    // The label only invalidates when the visible beat changes; the raw clock is
    // read inside the Canvas lambda so 60 fps updates stay in the draw phase.
    val beat by remember(active) {
        derivedStateOf {
            active.beats[
                (anim.value * active.beats.size).toInt().coerceIn(0, active.beats.lastIndex)
            ]
        }
    }
    val measurer = rememberTextMeasurer()

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = "Dismiss transition",
            ) { finish() }
            .statusBarsPadding(),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawEvent(active, anim.value, palette, measurer)
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                active.label,
                style = V4Type.titleSm,
                color = palette.onSurface,
            )
            Text(
                beat,
                style = V4Type.monoSm.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
                color = v4StatusInk(palette, V4Tone.PRIMARY),
            )
            Text(
                "ENGINE WORK CONTINUES INDEPENDENTLY",
                style = V4Type.monoSm.copy(fontSize = 8.sp),
                color = palette.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
        }
    }
}

private fun DrawScope.drawEvent(event: V4CineEvent, p: Float, palette: V4Palette, measurer: TextMeasurer) {
    val w = size.width
    val h = size.height
    val ink = palette.onSurface
    val accent = palette.primary
    val muted = palette.onSurfaceVariant
    val ease = p * p * (3f - 2f * p)

    // Every choreography keeps the same frame: a perimeter that draws in, the
    // event-specific geometry inside it, and a seal at the end. This reads as one
    // system rather than sixteen unrelated effects.
    val perimeter = ease.coerceIn(0f, 1f)
    drawPerimeter(w, h, perimeter, muted.copy(alpha = 0.35f))

    when (event) {
        V4CineEvent.ONBOARDING -> {
            val seal = phase(p, 0f, 0.35f)
            val stamp = phase(p, 0.35f, 0.70f)
            val slide = phase(p, 0.70f, 1f)
            val panelW = (w - 72.dp.toPx()) / 2f
            val panelH = h * 0.34f
            val top = h * 0.22f
            val leftOffset = Offset(24.dp.toPx() - slide * w * 0.5f, top)
            val rightOffset = Offset(48.dp.toPx() + panelW - slide * w * 0.5f, top)
            val panelSize = Size(panelW, panelH)
            drawRect(
                color = accent.copy(alpha = 0.10f + 0.12f * seal),
                topLeft = leftOffset,
                size = panelSize,
            )
            drawRect(
                color = ink.copy(alpha = 0.04f),
                topLeft = rightOffset,
                size = panelSize,
            )
            drawBoxLabel(measurer, "OFFLINE ENGINE", leftOffset, panelSize, ink.copy(alpha = 0.85f * (1f - slide * 0.6f)))
            drawBoxLabel(measurer, "WORKSPACE", rightOffset, panelSize, muted.copy(alpha = 0.9f * (1f - slide * 0.6f)))
            drawLine(accent, Offset(24.dp.toPx(), top), Offset(24.dp.toPx() + panelW * seal, top), 2.dp.toPx())
            drawLine(accent, Offset(w - 24.dp.toPx(), top), Offset(w - 24.dp.toPx() - panelW * seal, top), 2.dp.toPx())
            if (stamp > 0f) {
                val s = 0.6f + 0.4f * stamp
                val stampTopLeft = Offset(w / 2f - 110.dp.toPx() * s, h * 0.62f)
                val stampSize = Size(220.dp.toPx() * s, 34.dp.toPx())
                drawRect(
                    color = ink,
                    topLeft = stampTopLeft,
                    size = stampSize,
                    style = Stroke(2.dp.toPx()),
                )
                drawBoxLabel(measurer, "LITTLEBIT WORKSPACE", stampTopLeft, stampSize, ink.copy(alpha = stamp))
            }
        }

        V4CineEvent.MODEL_INSTALL -> {
            // C08 reflects a completed transfer only. Nothing here claims a hash
            // verification, because the downloader does not perform one.
            val fill = phase(p, 0f, 0.55f)
            val land = phase(p, 0.55f, 0.82f)
            val seal = phase(p, 0.82f, 1f)
            val left = w * 0.16f
            val width = w * 0.68f
            val top = h * 0.34f
            drawRect(ink.copy(alpha = 0.06f), Offset(left, top), Size(width, 12.dp.toPx()))
            drawRect(accent, Offset(left, top), Size(width * fill, 12.dp.toPx()))
            val gap = 8.dp.toPx()
            val cellW = (width - gap * 3f) / 4f
            val rowTop = top + 34.dp.toPx()
            val rowHeight = 54.dp.toPx() * (0.5f + land * 0.5f)
            for (index in 0 until 4) {
                val lit = phase(p, 0.55f + index * 0.05f, 0.72f + index * 0.05f)
                drawRect(
                    ink.copy(alpha = 0.05f + 0.09f * lit),
                    Offset(left + index * (cellW + gap), rowTop),
                    Size(cellW, rowHeight),
                )
            }
            if (land > 0.25f) {
                drawBoxLabel(measurer, "MODEL DOWNLOADED", Offset(left, rowTop), Size(width, rowHeight), ink.copy(alpha = land))
            }
            drawLine(accent, Offset(left, h * 0.62f), Offset(left + width * seal, h * 0.62f), 2.dp.toPx())
        }

        V4CineEvent.MODEL_ACTIVATION -> {
            val charge = phase(p, 0f, 0.35f)
            val pulse = phase(p, 0.35f, 0.70f)
            val lit = phase(p, 0.70f, 1f)
            val cell = 26.dp.toPx()
            val gap = 6.dp.toPx()
            val total = cell * 4 + gap * 3
            val left = w / 2f - total / 2f
            for (i in 0 until 4) {
                val filled = charge * 4f > i
                drawRect(
                    if (filled) accent else palette.surfaceHigh,
                    Offset(left + i * (cell + gap), h * 0.42f),
                    Size(cell, cell),
                )
            }
            if (pulse > 0f) {
                val y = h * 0.42f + cell + 20.dp.toPx()
                drawLine(accent, Offset(left, y), Offset(left + total * pulse, y), 2.dp.toPx())
            }
            if (lit > 0f) {
                val boxTopLeft = Offset(w / 2f - 90.dp.toPx(), h * 0.58f)
                val boxSize = Size(180.dp.toPx(), 30.dp.toPx())
                drawRect(accent.copy(alpha = 0.18f * lit), boxTopLeft, boxSize)
                drawRect(accent, boxTopLeft, Size(180.dp.toPx() * lit, 2.dp.toPx()))
                drawBoxLabel(measurer, "MODEL ACTIVE", boxTopLeft, boxSize, ink.copy(alpha = lit))
            }
        }

        V4CineEvent.STUDIO_REVEAL -> {
            val collapse = phase(p, 0f, 0.35f)
            val shutter = phase(p, 0.35f, 0.75f)
            val lock = phase(p, 0.75f, 1f)
            val frameTop = h * 0.26f
            val frameH = h * 0.42f
            val step = 24.dp.toPx()
            var x = w * 0.12f + step
            while (x < w * 0.88f) {
                drawLine(
                    muted.copy(alpha = 0.18f * (1f - collapse)),
                    Offset(x, frameTop),
                    Offset(x, frameTop + frameH),
                    1.dp.toPx(),
                )
                x += step
            }
            var y = frameTop + step
            while (y < frameTop + frameH) {
                drawLine(
                    muted.copy(alpha = 0.18f * (1f - collapse)),
                    Offset(w * 0.12f, y),
                    Offset(w * 0.88f, y),
                    1.dp.toPx(),
                )
                y += step
            }
            val bandW = (w * 0.76f) / 3f
            for (i in 0 until 3) {
                val visible = (shutter * 3f - i).coerceIn(0f, 1f)
                drawRect(
                    accent.copy(alpha = 0.10f + 0.06f * visible),
                    Offset(w * 0.12f + i * bandW, frameTop + frameH * (1f - visible)),
                    Size(bandW - 2.dp.toPx(), frameH * visible),
                )
            }
            val frameTopLeft = Offset(w * 0.12f, frameTop)
            val frameSize = Size(w * 0.76f, frameH)
            drawRect(ink.copy(alpha = lock * 0.9f), frameTopLeft, frameSize, style = Stroke(1.dp.toPx()))
            if (shutter > 0.2f) {
                drawBoxLabel(measurer, "IMAGE STUDIO", frameTopLeft, frameSize, ink.copy(alpha = shutter.coerceIn(0.4f, 1f)))
            }
        }

        V4CineEvent.CLOUD_CONNECT -> {
            val chevron = phase(p, 0f, 0.35f)
            val wave = phase(p, 0.35f, 0.75f)
            val badge = phase(p, 0.75f, 1f)
            val cy = h * 0.42f
            for (i in 0 until 3) {
                val start = w * 0.24f + i * 30.dp.toPx()
                val draw = (chevron * 3f - i).coerceIn(0f, 1f)
                drawLine(
                    accent,
                    Offset(start, cy - 14.dp.toPx()),
                    Offset(start + 14.dp.toPx() + i * 4.dp.toPx(), cy),
                    2.dp.toPx(),
                    alpha = draw,
                )
                drawLine(
                    accent,
                    Offset(start + 14.dp.toPx() + i * 4.dp.toPx(), cy),
                    Offset(start, cy + 14.dp.toPx()),
                    2.dp.toPx(),
                    alpha = draw,
                )
            }
            if (wave > 0f) {
                var x = w * 0.24f
                while (x < w * 0.24f + w * 0.44f * wave) {
                    drawCircle(accent, 2.dp.toPx(), Offset(x, cy + 34.dp.toPx()), alpha = 0.8f)
                    x += 10.dp.toPx()
                }
            }
            if (badge > 0f) {
                val badgeTopLeft = Offset(w * 0.56f, cy - 14.dp.toPx())
                val badgeSize = Size(112.dp.toPx(), 28.dp.toPx())
                drawRect(accent.copy(alpha = badge), badgeTopLeft, badgeSize)
                drawBoxLabel(measurer, "CLOUD API", badgeTopLeft, badgeSize, palette.onPrimary.copy(alpha = badge))
            }
        }

        V4CineEvent.VOICE_ACTIVATION -> {
            val split = phase(p, 0f, 0.35f)
            val reticle = phase(p, 0.35f, 0.70f)
            val bars = phase(p, 0.70f, 1f)
            val c = Offset(w / 2f, h * 0.42f)
            drawLine(
                accent,
                Offset(w / 2f - 80.dp.toPx() * split, h * 0.58f),
                Offset(w / 2f - 12.dp.toPx() * split, h * 0.58f),
                2.dp.toPx(),
            )
            drawLine(
                accent,
                Offset(w / 2f + 12.dp.toPx() * split, h * 0.58f),
                Offset(w / 2f + 80.dp.toPx() * split, h * 0.58f),
                2.dp.toPx(),
            )
            if (reticle > 0f) {
                drawCircle(
                    accent,
                    (24.dp.toPx() + 60.dp.toPx() * reticle),
                    c,
                    style = Stroke(1.dp.toPx() + 2.dp.toPx() * reticle),
                    alpha = 1f - reticle * 0.55f,
                )
                drawCircle(accent, 4.dp.toPx(), c)
            }
            if (bars > 0f) {
                for (i in 0 until 5) {
                    val bh = 8.dp.toPx() + (18.dp.toPx() * bars) * (0.4f + 0.6f * abs(sin(i * 1.3f + p * 6f)))
                    drawRect(
                        accent,
                        Offset(c.x - 34.dp.toPx() + i * 15.dp.toPx(), c.y + 90.dp.toPx() - bh),
                        Size(3.dp.toPx(), bh),
                    )
                }
            }
        }

        V4CineEvent.ACCENT_WAVE -> {
            val c = Offset(w * 0.5f, h * 0.40f)
            val wave = phase(p, 0f, 0.40f)
            val colour = phase(p, 0.40f, 0.80f)
            val lock = phase(p, 0.80f, 1f)
            if (wave > 0f) {
                drawCircle(
                    accent.copy(alpha = 0.35f * (1f - wave)),
                    (20.dp.toPx() + 220.dp.toPx() * wave),
                    c,
                    style = Stroke(2.dp.toPx()),
                )
            }
            if (colour > 0f) {
                val count = 6
                for (i in 0 until count) {
                    val x = w * 0.2f + i * ((w * 0.6f) / (count - 1))
                    drawRect(
                        if (colour * count > i) accent else palette.surfaceHigh,
                        Offset(x - 8.dp.toPx(), h * 0.52f),
                        Size(16.dp.toPx(), 16.dp.toPx()),
                    )
                }
            }
            if (lock > 0f) {
                drawLine(ink, Offset(w * 0.2f, h * 0.60f), Offset(w * 0.2f + w * 0.6f * lock, h * 0.60f), 2.dp.toPx())
            }
        }

        V4CineEvent.AMOLED_LOCK -> {
            val cascade = phase(p, 0f, 0.40f)
            val perimeterLock = phase(p, 0.40f, 0.80f)
            val lock = phase(p, 0.80f, 1f)
            drawRect(
                Color.Black.copy(alpha = cascade),
                Offset(0f, 0f),
                Size(w, h),
            )
            drawRect(
                accent.copy(alpha = 0.85f),
                Offset(20.dp.toPx(), h * 0.28f),
                Size(2.dp.toPx(), h * 0.36f * perimeterLock),
            )
            drawRect(
                accent.copy(alpha = 0.85f),
                Offset(w - 22.dp.toPx(), h * 0.28f),
                Size(2.dp.toPx(), h * 0.36f * perimeterLock),
            )
            if (perimeterLock > 0.2f) {
                val frameTopLeft = Offset(24.dp.toPx(), h * 0.34f)
                val frameSize = Size(w - 48.dp.toPx(), 48.dp.toPx())
                drawBoxLabel(
                    measurer,
                    "AMOLED PURE BLACK",
                    frameTopLeft,
                    frameSize,
                    Color(0xFFF4F4F0).copy(alpha = perimeterLock),
                )
            }
            if (lock > 0f) {
                drawRect(
                    Color.White.copy(alpha = 0.06f * lock),
                    Offset(w * 0.22f, h * 0.44f),
                    Size(w * 0.56f, 2.dp.toPx()),
                )
            }
        }

        V4CineEvent.WORKSPACE_INTRO -> {
            val header = phase(p, 0f, 0.35f)
            val stream = phase(p, 0.35f, 0.70f)
            val composer = phase(p, 0.70f, 1f)
            val left = w * 0.10f
            val width = w * 0.80f
            val headerY = h * 0.22f - (1f - header.coerceAtMost(1f)) * 18.dp.toPx()
            val headerSize = Size(width, 44.dp.toPx())
            drawRect(ink.copy(alpha = 0.05f + 0.05f * header), Offset(left, headerY), headerSize)
            drawRect(accent, Offset(left, headerY), Size(width * header, 2.dp.toPx()))
            if (header > 0.3f) {
                drawBoxLabel(measurer, "HEADER CONTROLS", Offset(left, headerY), headerSize, ink.copy(alpha = header))
            }
            if (stream > 0f) {
                val streamTopLeft = Offset(left, headerY + 70.dp.toPx())
                val streamSize = Size(width, h * 0.28f * stream)
                drawRect(ink.copy(alpha = 0.03f), streamTopLeft, streamSize)
                for (i in 0 until 3) {
                    drawLine(
                        muted.copy(alpha = 0.35f * stream),
                        Offset(left + 14.dp.toPx(), headerY + 86.dp.toPx() + i * 22.dp.toPx()),
                        Offset(left + width * (0.4f + 0.15f * i) * stream, headerY + 86.dp.toPx() + i * 22.dp.toPx()),
                        1.dp.toPx(),
                    )
                }
                if (stream > 0.35f) {
                    drawBoxLabel(measurer, "CONVERSATION WORKSPACE", streamTopLeft, streamSize, ink.copy(alpha = stream))
                }
            }
            if (composer > 0f) {
                val y = h * 0.68f
                val composerSize = Size(width, 46.dp.toPx())
                drawRect(ink.copy(alpha = 0.06f), Offset(left, y), composerSize)
                drawRect(accent, Offset(left, y), Size(width * composer, 2.dp.toPx()))
                if (composer > 0.3f) {
                    drawBoxLabel(measurer, "MESSAGE COMPOSER", Offset(left, y), composerSize, ink.copy(alpha = composer))
                }
            }
        }

        V4CineEvent.INSPECTOR_UNFOLD -> {
            val peel = phase(p, 0f, 0.40f)
            val boundary = phase(p, 0.40f, 0.80f)
            val lock = phase(p, 0.80f, 1f)
            val strataLabels = listOf("PROMPT INSPECTOR", "SYSTEM PROMPT", "MEMORY & LORE")
            for (i in 0 until 3) {
                val offset = (1f - peel) * 18.dp.toPx() * (i + 1)
                val boxTopLeft = Offset(w * 0.12f + offset, h * 0.24f + i * 38.dp.toPx())
                val boxSize = Size((w * 0.76f - offset * 2f).coerceAtLeast(1f), 32.dp.toPx())
                drawRect(
                    if (i == 0) accent.copy(alpha = 0.16f) else ink.copy(alpha = 0.04f + 0.02f * i),
                    boxTopLeft,
                    boxSize,
                )
                drawRect(
                    muted.copy(alpha = 0.25f * lock),
                    boxTopLeft,
                    boxSize,
                    style = Stroke(1.dp.toPx()),
                )
                if (peel > 0.35f) {
                    drawBoxLabel(measurer, strataLabels[i], boxTopLeft, boxSize, ink.copy(alpha = peel))
                }
            }
            if (boundary > 0f) {
                var x = w * 0.12f
                while (x < w * 0.12f + w * 0.76f * boundary) {
                    drawLine(muted, Offset(x, h * 0.50f), Offset(x, h * 0.50f + 10.dp.toPx()), 1.dp.toPx())
                    x += 8.dp.toPx()
                }
            }
        }

        V4CineEvent.VISION_PAIR -> {
            val align = phase(p, 0f, 0.40f)
            val conduit = phase(p, 0.40f, 0.80f)
            val ready = phase(p, 0.80f, 1f)
            val boxW = w * 0.24f
            val boxH = 52.dp.toPx()
            val leftX = w * 0.14f + (1f - align) * 10.dp.toPx()
            val rightX = w * 0.62f - (1f - align) * 10.dp.toPx()
            val y = h * 0.30f
            drawRect(ink.copy(alpha = 0.08f), Offset(leftX, y), Size(boxW, boxH))
            drawRect(ink.copy(alpha = 0.08f), Offset(rightX, y), Size(boxW, boxH))
            drawBoxLabel(measurer, "MODEL", Offset(leftX, y), Size(boxW, boxH), ink.copy(alpha = 0.9f))
            drawBoxLabel(measurer, "MMPROJ", Offset(rightX, y), Size(boxW, boxH), ink.copy(alpha = 0.9f))
            val effect = if (conduit >= 1f) null else PathEffect.dashPathEffect(floatArrayOf(8f, 8f), conduit * -40f)
            drawLine(
                if (ready > 0f) accent else muted,
                Offset(leftX + boxW, y + boxH / 2f),
                Offset(rightX, y + boxH / 2f),
                2.dp.toPx(),
                pathEffect = effect,
                alpha = 0.4f + 0.6f * conduit,
            )
            if (ready > 0f) {
                val readyTopLeft = Offset(w * 0.28f, h * 0.54f)
                val readySize = Size(w * 0.44f, 28.dp.toPx())
                drawRect(accent.copy(alpha = 0.14f * ready), readyTopLeft, readySize)
                drawRect(accent, readyTopLeft, Size(readySize.width * ready, 2.dp.toPx()))
                drawBoxLabel(measurer, "VISION PAIRED", readyTopLeft, readySize, ink.copy(alpha = ready))
            }
        }

        V4CineEvent.FALLBACK -> {
            val pressure = phase(p, 0f, 0.35f)
            val contract = phase(p, 0.35f, 0.75f)
            val preserve = phase(p, 0.75f, 1f)
            for (i in 0 until 6) {
                val barH = (40.dp.toPx() - i * 4.dp.toPx()) * (1f - contract * 0.75f)
                drawRect(
                    if (pressure > 0.4f) palette.warning.copy(alpha = 0.55f + 0.35f * pressure) else accent,
                    Offset(w * 0.16f + i * 18.dp.toPx(), h * 0.40f - barH),
                    Size(8.dp.toPx(), barH),
                )
            }
            if (contract > 0f) {
                for (i in 0 until 4) {
                    drawLine(
                        ink.copy(alpha = 0.55f * contract),
                        Offset(w * 0.50f + i * 16.dp.toPx(), h * 0.34f),
                        Offset(w * 0.50f + i * 16.dp.toPx(), h * 0.34f + 60.dp.toPx() * contract),
                        2.dp.toPx(),
                    )
                }
            }
            if (preserve > 0f) {
                val fbTopLeft = Offset(w * 0.14f, h * 0.52f)
                val fbSize = Size(w * 0.72f, 28.dp.toPx())
                drawRect(ink.copy(alpha = 0.08f * preserve), fbTopLeft, fbSize)
                drawRect(accent, fbTopLeft, Size(fbSize.width * preserve, 2.dp.toPx()))
                drawBoxLabel(measurer, "CPU FALLBACK ACTIVE", fbTopLeft, fbSize, ink.copy(alpha = preserve))
            }
        }

        V4CineEvent.LORE_LOCK -> {
            val fan = phase(p, 0f, 0.40f)
            val seal = phase(p, 0.40f, 0.80f)
            val inject = phase(p, 0.80f, 1f)
            val cardW = 128.dp.toPx()
            val cardH = 110.dp.toPx()
            for (i in 0 until 4) {
                val spread = (i - 1.5f) * 20.dp.toPx() * fan
                drawRect(
                    ink.copy(alpha = 0.04f + 0.02f * i),
                    Offset(w / 2f - cardW / 2f + spread, h * 0.28f + i * 6.dp.toPx()),
                    Size(cardW, cardH),
                )
            }
            val centerTopLeft = Offset(w / 2f - cardW / 2f, h * 0.28f)
            val centerSize = Size(cardW, cardH)
            if (seal > 0f) {
                drawRect(
                    accent,
                    centerTopLeft,
                    centerSize,
                    style = Stroke(2.dp.toPx()),
                    alpha = seal,
                )
            }
            drawBoxLabel(measurer, "LOREBOOK ACTIVE", centerTopLeft, centerSize, ink.copy(alpha = 0.9f))
            if (inject > 0f) {
                var y = h * 0.52f
                while (y < h * 0.52f + 40.dp.toPx()) {
                    drawLine(accent.copy(alpha = 0.7f), Offset(w * 0.14f, y), Offset(w * 0.14f + 60.dp.toPx() * inject, y), 1.dp.toPx())
                    y += 6.dp.toPx()
                }
            }
        }

        V4CineEvent.DIAGNOSTICS_SEAL -> {
            val freeze = phase(p, 0f, 0.35f)
            val sweep = phase(p, 0.35f, 0.75f)
            val seal = phase(p, 0.75f, 1f)
            var y = h * 0.22f
            while (y < h * 0.62f) {
                drawRect(
                    muted.copy(alpha = 0.18f * (1f - freeze * 0.6f)),
                    Offset(w * 0.14f, y),
                    Size(w * (0.3f + 0.35f * abs(cos(y * 0.1f))), 2.dp.toPx()),
                )
                y += 10.dp.toPx()
            }
            if (sweep > 0f) {
                drawRect(
                    accent.copy(alpha = 0.18f),
                    Offset(w * 0.10f + (w * 0.80f) * sweep, h * 0.18f),
                    Size(30.dp.toPx(), h * 0.50f),
                )
            }
            if (seal > 0f) {
                val sealW = 148.dp.toPx()
                val sealH = 28.dp.toPx()
                val sealTopLeft = Offset(w / 2f - sealW / 2f, h * 0.46f)
                drawRect(
                    v4StatusInk(palette, V4Tone.SUCCESS).copy(alpha = seal),
                    sealTopLeft,
                    Size(sealW * seal, sealH),
                )
                drawBoxLabel(measurer, "TRACE SEALED", sealTopLeft, Size(sealW, sealH), palette.onStatusFill.copy(alpha = seal))
            }
        }

        V4CineEvent.SAFE_MODE -> {
            val scan = phase(p, 0f, 0.40f)
            val toggle = phase(p, 0.40f, 0.80f)
            val restore = phase(p, 0.80f, 1f)
            val rectTop = h * 0.26f
            val rectH = h * 0.34f
            val boxTopLeft = Offset(w * 0.12f, rectTop)
            val boxSize = Size((w * 0.76f * scan).coerceAtLeast(1f), rectH)
            drawRect(
                v4StatusInk(palette, V4Tone.WARNING).copy(alpha = 0.45f + 0.25f * scan),
                boxTopLeft,
                boxSize,
                style = Stroke(1.dp.toPx()),
            )
            if (scan > 0.3f) {
                drawBoxLabel(
                    measurer,
                    "SAFE MODE · CPU",
                    boxTopLeft,
                    Size(boxSize.width, rectH * 0.55f),
                    ink.copy(alpha = scan),
                )
            }
            if (toggle > 0f) {
                drawRect(
                    palette.surfaceHigh,
                    Offset(w / 2f - 30.dp.toPx(), h * 0.50f),
                    Size(60.dp.toPx(), 26.dp.toPx()),
                )
                drawRect(
                    accent,
                    Offset(w / 2f - 28.dp.toPx() + toggle * 30.dp.toPx(), h * 0.50f + 2.dp.toPx()),
                    Size(26.dp.toPx(), 22.dp.toPx()),
                )
            }
            if (restore > 0f) {
                drawLine(accent, Offset(w * 0.16f, h * 0.64f), Offset(w * 0.16f + w * 0.68f * restore, h * 0.64f), 2.dp.toPx())
            }
        }
    }
}

private fun DrawScope.drawBoxLabel(
    measurer: TextMeasurer,
    text: String,
    topLeft: Offset,
    boxSize: Size,
    color: Color,
) {
    if (boxSize.width < 24f || boxSize.height < 14f) return
    val layout = measurer.measure(
        text = text,
        style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.7.sp, color = color),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = (boxSize.width - 10.dp.toPx()).toInt().coerceAtLeast(1)),
    )
    val dx = (boxSize.width - layout.size.width) / 2f
    val dy = (boxSize.height - layout.size.height) / 2f
    drawText(layout, topLeft = Offset(topLeft.x + dx, topLeft.y + dy))
}

private fun DrawScope.drawPerimeter(w: Float, h: Float, progress: Float, color: Color) {
    val left = 20.dp.toPx()
    val top = 20.dp.toPx()
    val width = (w - 40.dp.toPx()) * progress
    val height = (h - 40.dp.toPx()) * progress
    drawRect(color, Offset(left, top), Size(width, 1.dp.toPx()))
    drawRect(color, Offset(left, top), Size(1.dp.toPx(), height))
    drawRect(color, Offset(w - left - width, h - top - 1.dp.toPx()), Size(width, 1.dp.toPx()))
    drawRect(color, Offset(w - left - 1.dp.toPx(), h - top - height), Size(1.dp.toPx(), height))
}

/** A sub-interval of `0..1`, eased at both ends; never returns outside `0..1`. */
private fun phase(progress: Float, start: Float, end: Float): Float {
    if (end <= start) return if (progress >= end) 1f else 0f
    val t = (progress - start) / (end - start)
    return t.coerceIn(0f, 1f)
}
