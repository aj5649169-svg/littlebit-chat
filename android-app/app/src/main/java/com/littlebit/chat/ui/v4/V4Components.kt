package com.littlebit.chat.ui.v4

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.rememberV4Sweep
import com.littlebit.chat.ui.v4.motion.v4PressOffset
import com.littlebit.chat.ui.v4.motion.v4RuleDraw
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer

/**
 * v4 component library.
 *
 * Every control here is a precision-machined slab: `2dp` outline frames for
 * active structure, `1dp` hairlines for quiet separation, `4dp` corners on
 * interactive surfaces, `0dp` on progress tracks and full-bleed bands, and a
 * minimum `48dp` hit area. No shadows, no blur, no glass.
 *
 * The components take colour only from [LocalV4Palette] and timing only from
 * [LocalV4Motion], so both palettes and every motion level are handled by
 * construction rather than by per-screen conditionals.
 */

enum class V4Frame { FLAT, STRONG, PRIMARY, WARNING, ERROR, DEEP }

enum class V4Tone { NEUTRAL, PRIMARY, SUCCESS, WARNING, ERROR }

enum class V4ButtonVariant { PRIMARY, SECONDARY, OUTLINE, ERROR }

private val SlabShape = RoundedCornerShape(4.dp)
private val SheetShape = RoundedCornerShape(8.dp)

@Composable
private fun frameColors(frame: V4Frame): Pair<Color, Color> {
    val p = LocalV4Palette.current
    return when (frame) {
        V4Frame.FLAT -> p.surfaceLow to p.outlineVariant
        V4Frame.STRONG -> p.surfaceLowest to p.outline
        V4Frame.PRIMARY -> p.primaryContainer to p.primary
        V4Frame.WARNING -> p.surfaceLowest to p.warning
        V4Frame.ERROR -> p.surfaceLowest to p.error
        V4Frame.DEEP -> p.surfaceLowest to p.outlineVariant
    }
}

/**
 * Architectural card. [onClick] adds the press step from A142 and the
 * semantics role, so a tappable slab is never a bare clickable box.
 */
@Composable
fun V4Slab(
    modifier: Modifier = Modifier,
    frame: V4Frame = V4Frame.FLAT,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val (fill, stroke) = frameColors(frame)
    val width = if (frame == V4Frame.STRONG || frame == V4Frame.PRIMARY) 2.dp else 1.dp
    val interaction = remember { MutableInteractionSource() }
    var base = modifier
        .background(fill, SlabShape)
        .border(width, stroke, SlabShape)
    if (onClick != null) {
        base = base
            .v4PressOffset(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
    }
    Column(modifier = base.padding(contentPadding), content = content)
}

@Composable
fun V4Divider(modifier: Modifier = Modifier, color: Color = LocalV4Palette.current.outlineVariant) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
fun V4SectionRule(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title.uppercase(),
                style = V4Type.control,
                color = p.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            trailing?.invoke()
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(p.outline)
                .v4RuleDraw(),
        )
    }
}

/**
 * Primary/outline/error button. `48dp` tall, square-mitered 2dp frame, and the
 * A142 `(+2dp,+2dp)` press step with a spring return.
 */
@Composable
fun V4Button(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: V4ButtonVariant = V4ButtonVariant.PRIMARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    compact: Boolean = false,
) {
    val p = LocalV4Palette.current
    val fill = when (variant) {
        V4ButtonVariant.PRIMARY -> p.primary
        V4ButtonVariant.SECONDARY -> p.secondary
        V4ButtonVariant.OUTLINE -> p.surfaceLowest
        V4ButtonVariant.ERROR -> p.error
    }
    val ink = when (variant) {
        V4ButtonVariant.PRIMARY -> p.onPrimary
        V4ButtonVariant.SECONDARY -> p.onSecondary
        V4ButtonVariant.OUTLINE -> p.onSurface
        V4ButtonVariant.ERROR -> p.onError
    }
    val interaction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.45f
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 40.dp else 48.dp)
            .v4PressOffset(interaction)
            .background(fill.copy(alpha = fill.alpha * alpha), SlabShape)
            .border(2.dp, if (variant == V4ButtonVariant.OUTLINE) p.outline else p.outline.copy(alpha = alpha), SlabShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink.copy(alpha = alpha), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text.uppercase(),
            style = V4Type.control.copy(fontSize = if (compact) 11.sp else 12.sp),
            color = ink.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Icon action with a guaranteed 48dp target and a stateful polarity frame. */
@Composable
fun V4IconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    target: Dp = 48.dp,
    iconSize: Dp = 20.dp,
) {
    val p = LocalV4Palette.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(target)
            .v4PressOffset(interaction)
            .background(if (selected) p.primary else Color.Transparent, SlabShape)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) p.outline else p.outlineVariant,
                SlabShape,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = when {
                !enabled -> p.onSurfaceVariant.copy(alpha = 0.4f)
                selected -> p.onPrimary
                else -> p.onSurface
            },
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Selection chip: instant polarity inversion on tap (A14/A73), `36dp` visual
 * body inside a `48dp` touch target.
 */
@Composable
fun V4Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val p = LocalV4Palette.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .v4PressOffset(interaction, distance = 1.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onClick = onClick,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .background(if (selected) p.primary else p.surfaceLowest, SlabShape)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) p.outline else p.outlineVariant,
                    SlabShape,
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = when {
                !enabled -> p.onSurfaceVariant.copy(alpha = 0.45f)
                selected -> p.onPrimary
                else -> p.onSurface
            }
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = text.uppercase(),
                style = V4Type.control.copy(fontSize = 11.sp),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun V4Badge(text: String, tone: V4Tone = V4Tone.NEUTRAL, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    val (fill, ink) = when (tone) {
        V4Tone.NEUTRAL -> p.surfaceHigh to p.onSurface
        V4Tone.PRIMARY -> p.primary to p.onPrimary
        V4Tone.SUCCESS -> p.success to p.onStatusFill
        V4Tone.WARNING -> p.warning to p.onStatusFill
        V4Tone.ERROR -> p.error to p.onError
    }
    Row(
        modifier = modifier
            .background(fill, RoundedCornerShape(2.dp))
            .border(1.dp, if (tone == V4Tone.NEUTRAL) p.outlineVariant else fill, RoundedCornerShape(2.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.uppercase(),
            style = V4Type.control.copy(fontSize = 10.sp, fontWeight = FontWeight.W700),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A116 "Rectangular Switch Snap": `44x24` sharp 2dp track with an `18dp` square
 * thumb translating `20dp`, 120 ms structural easing.
 */
@Composable
fun V4Toggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
) {
    val p = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val travel by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = if (motion.reduced) tween(0) else tween(motion.duration(120), easing = V4Ease.Struct),
        label = "v4-toggle",
    )
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 24.dp)
                .background(if (checked) p.primary else p.surfaceHigh, RoundedCornerShape(2.dp))
                .border(2.dp, if (enabled) p.outline else p.outlineVariant, RoundedCornerShape(2.dp))
                .padding(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .padding(start = travel)
                    .size(16.dp)
                    .background(if (checked) p.onPrimary else p.onSurface, RoundedCornerShape(0.dp)),
            )
        }
        if (label != null) {
            Spacer(Modifier.width(10.dp))
            Text(label, style = V4Type.bodyMd, color = p.onSurface)
        }
    }
}

/** Rectangular segmented control (A118). */
@Composable
fun V4Segmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalV4Palette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .border(2.dp, p.outline, SlabShape),
    ) {
        options.forEachIndexed { index, option ->
            val active = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .background(if (active) p.primary else p.surfaceLowest)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.uppercase(),
                    style = V4Type.control.copy(fontSize = 10.sp),
                    color = if (active) p.onPrimary else p.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Input slab. `48dp` minimum, `surface-container-lowest` fill, and a `2dp`
 * primary frame on focus. [masked] is the A09 credential contract: the value is
 * transformed to bullets and never rendered in plaintext.
 */
@Composable
fun V4Field(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    mono: Boolean = false,
    masked: Boolean = false,
    singleLine: Boolean = false,
    minHeight: Dp = 48.dp,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
) {
    val p = LocalV4Palette.current
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                label.uppercase(),
                style = V4Type.control.copy(fontSize = 10.sp),
                color = p.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = (if (mono) V4Type.monoMd else V4Type.bodyMd).copy(color = p.onSurface),
            cursorBrush = SolidColor(p.primary),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            visualTransformation = if (masked) PasswordVisualTransformation('•') else VisualTransformation.None,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = minHeight)
                        .background(p.surfaceLowest, SlabShape)
                        .border(
                            if (focused) 2.dp else 1.dp,
                            if (focused) p.primary else p.outlineVariant,
                            SlabShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            placeholder,
                            style = (if (mono) V4Type.monoMd else V4Type.bodyMd),
                            color = p.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = if (singleLine) 1 else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

/** Screen title strip: Syne title, monospace edition line, 2dp bottom rule. */
@Composable
fun V4ScreenHeader(
    title: String,
    subtitle: String? = null,
    onMenu: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalV4Palette.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(p.surfaceHigh)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onMenu != null) {
                V4IconButton(LbIcons.Menu, "Workspace navigation", onMenu)
            }
            if (onBack != null) {
                V4IconButton(LbIcons.Back, "Back", onBack)
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    title.uppercase(),
                    style = V4Type.titleMd,
                    color = p.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle.uppercase(),
                        style = V4Type.monoSm.copy(fontSize = 10.sp),
                        color = p.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                content = actions,
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(2.dp).background(p.outline))
}

@Composable
fun V4Telemetry(label: String, value: String, modifier: Modifier = Modifier, tone: V4Tone = V4Tone.NEUTRAL) {
    val p = LocalV4Palette.current
    val ink = when (tone) {
        V4Tone.WARNING -> p.warning
        V4Tone.ERROR -> p.error
        V4Tone.SUCCESS -> p.success
        V4Tone.PRIMARY -> p.primary
        V4Tone.NEUTRAL -> p.onSurface
    }
    Column(modifier) {
        Text(
            label.uppercase(),
            style = V4Type.monoSm.copy(fontSize = 9.sp),
            color = p.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            value,
            style = V4Type.monoSm.copy(fontWeight = FontWeight.W600),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Progress track. [fraction] is either a measured value in `0f..1f`, or null
 * for "no reliable measurement" — in which case an indeterminate decorative
 * sweep may run, but no percentage is printed. Elapsed time is never converted
 * into an invented completion figure.
 */
@Composable
fun V4ProgressTrack(
    fraction: Float?,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    height: Dp = 6.dp,
) {
    val p = LocalV4Palette.current
    val sweep = rememberV4Sweep(active = active && fraction == null, durationMs = 1000)
    val target = (fraction ?: 0f).coerceIn(0f, 1f)
    val measured by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(250, easing = V4Ease.Linear),
        label = "v4-progress",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(p.surfaceHigh)
            .border(1.dp, p.outline, RoundedCornerShape(0.dp)),
    ) {
        if (fraction != null) {
            Box(
                Modifier
                    .fillMaxWidth(measured)
                    .height(height)
                    .background(p.primary),
            )
        } else if (active) {
            Box(
                Modifier
                    .fillMaxWidth(0.34f)
                    .height(height)
                    .graphicsLayer {
                        translationX = (sweep * 2.2f - 0.34f) * size.width
                    }
                    .background(p.primary),
            )
        }
    }
}

/** A56 "Architectural Step Bars": three bars on the UI clock, never on JNI. */
@Composable
fun V4ProcessingBars(active: Boolean, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    Row(
        modifier = modifier.height(22.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (index in 0 until 3) {
            val phase = rememberV4Sweep(active = active, durationMs = 1100 + index * 60)
            val wave = if (active) {
                val shifted = (phase + index * 0.18f) % 1f
                val triangle = 1f - kotlin.math.abs(shifted * 2f - 1f)
                0.35f + triangle * 0.65f
            } else {
                0.35f
            }
            Box(
                Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .graphicsLayer {
                        scaleY = wave
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .background(p.primary),
            )
        }
    }
}

/** A57 "Model Loading Matrix": four cells filled from real mmap progress. */
@Composable
fun V4StepMatrix(filledCells: Int, totalCells: Int = 4, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (index in 0 until totalCells) {
            Box(
                Modifier
                    .width(14.dp)
                    .height(10.dp)
                    .background(if (index < filledCells) p.primary else p.surfaceHigh)
                    .border(1.dp, p.outlineVariant, RoundedCornerShape(0.dp)),
            )
        }
    }
}

/**
 * A107/A108 voice meter. [rms] is a real amplitude in `0f..1f`; null renders
 * the idle rule because no measured level was available. No synthetic waveform
 * is ever drawn.
 */
@Composable
fun V4RmsMeter(rms: Float?, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    if (rms == null) {
        Box(
            modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(p.outlineVariant),
        )
        return
    }
    Row(
        modifier = modifier.height(22.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val levels = listOf(0.55f, 0.85f, 1f, 0.72f, 0.45f)
        levels.forEach { weight ->
            Box(
                Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .graphicsLayer {
                        scaleY = (rms * weight).coerceIn(0.08f, 1f)
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .background(p.primary),
            )
        }
    }
}

/** Empty state: one anchor, one sentence, one action. */
@Composable
fun V4EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CantileverSliceBadge(size = 34.dp, tint = p.onSurfaceVariant, boltColor = p.primary)
        Spacer(Modifier.height(14.dp))
        Text(title.uppercase(), style = V4Type.titleMd, color = p.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = V4Type.bodyMd, color = p.onSurfaceVariant, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            V4Button(actionLabel, onAction, variant = V4ButtonVariant.OUTLINE)
        }
    }
}

/** Inline, non-modal error module (A55/A132). Always carries a real action. */
@Composable
fun V4ErrorModule(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    val p = LocalV4Palette.current
    Column(
        modifier
            .fillMaxWidth()
            .background(p.surfaceLowest, SlabShape)
            .border(2.dp, p.error, SlabShape)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(LbIcons.Warning, contentDescription = null, tint = p.error, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(title.uppercase(), style = V4Type.control.copy(fontSize = 11.sp), color = p.error)
        }
        Spacer(Modifier.height(6.dp))
        Text(message, style = V4Type.bodySm, color = p.onSurface)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

/** Sheet surface used by editors and pickers: 8dp corners, 2dp frame. */
@Composable
fun V4SheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalV4Palette.current
    Column(
        modifier
            .fillMaxWidth()
            .background(p.surface, SheetShape)
            .border(2.dp, p.outline, SheetShape)
            .padding(16.dp),
        content = content,
    )
}
