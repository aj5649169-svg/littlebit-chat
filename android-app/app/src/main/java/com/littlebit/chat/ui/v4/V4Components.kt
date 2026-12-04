package com.littlebit.chat.ui.v4

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import com.littlebit.chat.ui.theme.V4Palette
import com.littlebit.chat.ui.theme.V4Type
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4Ease
import com.littlebit.chat.ui.v4.motion.rememberV4Haptics
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.littlebit.chat.ui.v4.motion.rememberV4Sweep
import com.littlebit.chat.ui.v4.motion.v4PressOffset
import com.littlebit.chat.ui.v4.motion.v4RuleDraw
import com.littlebit.chat.ui.v4.motion.v4StaggerEnter

/**
 * v4 component library — "structure without cages".
 *
 * Architectural Brutalism is carried by alignment, scale, weight, hairlines and
 * the surface ladder, not by wrapping every element in a rectangle. Consequently:
 *
 * - [V4Slab] defaults to [V4Frame.NONE]: a layout group with no fill and no
 *   border. Frames are opt-in and reserved for genuinely framed content
 *   (dialogs, selected rows, error callouts).
 * - Icon buttons, chips, toggles, fields and segmented controls draw no outline
 *   at rest. Selection is a polarity inversion or an underline, never a box.
 * - Separation uses `1dp` hairlines and generous spacing; the `2dp` rules are
 *   reserved for structural anchors (screen header, section heads, composer).
 * - Status colours used as text are derived to stay readable in both palettes
 *   ([v4StatusInk]); the raw token is still used for fills.
 *
 * Colour comes only from [LocalV4Palette] and timing only from [LocalV4Motion],
 * so both palettes and every motion level are handled by construction.
 */

enum class V4Frame { NONE, FLAT, STRONG, PRIMARY, WARNING, ERROR, DEEP }

enum class V4Tone { NEUTRAL, PRIMARY, SUCCESS, WARNING, ERROR }

enum class V4ButtonVariant { PRIMARY, SECONDARY, GHOST, OUTLINE, ERROR }

internal val SlabShape = RoundedCornerShape(3.dp)
private val SheetShape = RoundedCornerShape(6.dp)

/**
 * A status tone as readable text. In the dark palette the raw `success` /
 * `warning` / `error` values are fill colours (3.1:1 – 3.7:1 on obsidian), so
 * the text rendering is lifted toward the foreground until it reads. Light keeps
 * the approved token, which already clears 4.5:1 on drafting steel.
 */
fun v4StatusInk(palette: V4Palette, tone: V4Tone): Color {
    val base = when (tone) {
        V4Tone.NEUTRAL -> palette.onSurface
        V4Tone.PRIMARY -> palette.primary
        V4Tone.SUCCESS -> palette.success
        V4Tone.WARNING -> palette.warning
        V4Tone.ERROR -> palette.error
    }
    // The approved palette stays untouched; only text ink is adjusted. Small
    // 8–10 sp labels need 4.5:1, and two light-mode inks fall short on the
    // background (primary ≈4.45:1, warning ≈4.18:1). Dark status inks are
    // lifted toward the foreground; light primary/warning are darkened by the
    // smallest step that clears the threshold on background and surfaceLow.
    val lift = when {
        palette.isDark && (tone == V4Tone.SUCCESS || tone == V4Tone.WARNING || tone == V4Tone.ERROR) -> 0.62f
        !palette.isDark && (tone == V4Tone.PRIMARY || tone == V4Tone.WARNING) -> 0.16f
        else -> 0f
    }
    return if (lift > 0f) lerp(base, palette.onSurface, lift) else base
}

@Composable
fun v4StatusInk(tone: V4Tone): Color = v4StatusInk(LocalV4Palette.current, tone)

@Composable
private fun frameColors(frame: V4Frame): Pair<Color, Color?> {
    val p = LocalV4Palette.current
    return when (frame) {
        V4Frame.NONE -> Color.Transparent to null
        V4Frame.FLAT -> p.surfaceLow to null
        V4Frame.STRONG -> p.surfaceLowest to null
        V4Frame.PRIMARY -> p.primaryContainer to null
        V4Frame.WARNING -> p.surfaceLow to p.warning
        V4Frame.ERROR -> p.surfaceLow to p.error
        V4Frame.DEEP -> p.surfaceLowest to null
    }
}

/**
 * A grouping surface. With the default [V4Frame.NONE] this is pure layout: no
 * fill, no stroke, no shadow. Use it to group content; use background steps and
 * spacing for hierarchy, and only opt into a frame when the content really is a
 * framed object.
 */
@Composable
fun V4Slab(
    modifier: Modifier = Modifier,
    frame: V4Frame = V4Frame.NONE,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val (fill, stroke) = frameColors(frame)
    val interaction = remember { MutableInteractionSource() }
    var base = modifier
    if (fill != Color.Transparent) base = base.background(fill, SlabShape)
    if (stroke != null) {
        // A framed object gets one leading structural rule, not a cage.
        base = base
            .background(stroke.copy(alpha = 0.07f), SlabShape)
            .border(1.dp, stroke.copy(alpha = 0.55f), SlabShape)
    }
    if (onClick != null) {
        base = base
            .v4PressOffset(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
    }
    Column(modifier = base.padding(contentPadding), content = content)
}

@Composable
fun V4Divider(modifier: Modifier = Modifier, color: Color = LocalV4Palette.current.outlineVariant.copy(alpha = 0.45f)) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/** The one heavy rule in the system: `2dp` for structural anchors. */
@Composable
fun V4StructuralRule(modifier: Modifier = Modifier, color: Color = LocalV4Palette.current.outline) {
    Box(modifier.fillMaxWidth().height(2.dp).background(color))
}

@Composable
fun V4SectionRule(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    Column(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(10.dp).height(2.dp).background(p.primary))
            Spacer(Modifier.width(8.dp))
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
                .height(1.dp)
                .background(p.outlineVariant.copy(alpha = 0.6f))
                .v4RuleDraw(),
        )
    }
}

/**
 * Architectural section container used in Settings, Chat Settings and Advanced
 * Settings: bounded surface with explicit hairline border and leading structural
 * anchor bar so configuration groups read clearly on every surface step.
 */
@Composable
fun V4SettingGroup(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalV4Palette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(p.surfaceLow, SlabShape)
            .border(1.dp, p.outlineVariant.copy(alpha = 0.75f), SlabShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(10.dp).height(2.dp).background(p.primary))
            Spacer(Modifier.width(8.dp))
            Text(
                text = title.uppercase(),
                style = V4Type.control,
                color = p.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (subtitle != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = V4Type.monoSm.copy(fontSize = 9.sp),
                color = p.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/**
 * Primary/outline/ghost button. `48dp` tall, `3dp` corners, the A142 press step.
 * Only OUTLINE draws a stroke; PRIMARY and ERROR are solid polarity blocks.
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
        V4ButtonVariant.SECONDARY -> p.surfaceLow
        V4ButtonVariant.GHOST -> Color.Transparent
        V4ButtonVariant.OUTLINE -> Color.Transparent
        V4ButtonVariant.ERROR -> p.error
    }
    val ink = when (variant) {
        V4ButtonVariant.PRIMARY -> p.onPrimary
        V4ButtonVariant.SECONDARY -> p.onSurface
        V4ButtonVariant.GHOST -> p.primary
        V4ButtonVariant.OUTLINE -> p.onSurface
        V4ButtonVariant.ERROR -> p.onError
    }
    val interaction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.4f
    var base = modifier
        .defaultMinSize(minHeight = if (compact) 40.dp else 48.dp)
        .v4PressOffset(interaction)
    if (fill != Color.Transparent) base = base.background(fill.copy(alpha = alpha), SlabShape)
    if (variant == V4ButtonVariant.OUTLINE) {
        base = base.border(1.dp, p.outline.copy(alpha = 0.7f * alpha), SlabShape)
    }
    Row(
        modifier = base
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 10.dp else 16.dp, vertical = if (compact) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink.copy(alpha = alpha), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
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

/**
 * Icon action with a guaranteed 48dp target; no frame unless selected.
 *
 * A144: holding the control reveals its label as a stamp. The press interaction
 * is observed instead of adding a second gesture detector, so the click keeps
 * working exactly as before. A146: keyboard/D-pad focus draws the 2dp frame.
 */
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
    var focused by remember { mutableStateOf(false) }
    var tooltipVisible by remember { mutableStateOf(false) }
    LaunchedEffect(interaction) {
        // Bind the effect's scope explicitly: `launch` inside the collect lambda
        // would otherwise resolve to an implicit receiver.
        val scope = this
        var hold: Job? = null
        interaction.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press -> {
                    hold?.cancel()
                    hold = scope.launch {
                        delay(550.milliseconds)
                        tooltipVisible = true
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    hold?.cancel()
                    hold = null
                    tooltipVisible = false
                }
                else -> Unit
            }
        }
    }
    Box(
        modifier = modifier
            .size(target)
            .v4PressOffset(interaction)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, p.primary, SlabShape) else Modifier)
            .background(if (selected) p.primary else Color.Transparent, SlabShape)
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
        if (tooltipVisible) {
            Popup(alignment = Alignment.TopCenter) {
                Text(
                    contentDescription.uppercase(),
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = p.background,
                    modifier = Modifier
                        .background(p.onSurface)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Selection chip: at rest it is just a monospace label with generous padding; a
 * selected chip is a solid polarity block (A14/A73) with no outline.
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
    val haptics = rememberV4Haptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .v4PressOffset(interaction, distance = 1.dp)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onClick = {
                    haptics.tick()
                    onClick()
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 32.dp)
                .background(if (selected) p.primary else Color.Transparent, SlabShape)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = when {
                !enabled -> p.onSurfaceVariant.copy(alpha = 0.4f)
                selected -> p.onPrimary
                else -> p.onSurfaceVariant
            }
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = text.uppercase(),
                style = V4Type.control.copy(fontSize = 10.sp),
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
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.uppercase(),
            style = V4Type.control.copy(fontSize = 9.sp, fontWeight = FontWeight.W700),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A116 "Rectangular Switch Snap": sharp track, square thumb, no outline. The
 * track is the state; the frame was never carrying information.
 */
@Composable
fun V4Toggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
    /** Accessibility name when the visible label is a sibling, not this control. */
    semanticsLabel: String? = null,
) {
    val p = LocalV4Palette.current
    val motion = LocalV4Motion.current
    val haptics = rememberV4Haptics()
    val travel by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = if (motion.reduced) tween(0) else tween(motion.duration(120), easing = V4Ease.Struct),
        label = "v4-toggle",
    )
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(
                if (semanticsLabel != null) {
                    Modifier.semantics { contentDescription = semanticsLabel }
                } else {
                    Modifier
                },
            )
            .toggleable(
                value = checked,
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { next ->
                    haptics.confirm()
                    onCheckedChange(next)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 24.dp)
                .background(if (checked) p.primary else p.surfaceHigh, RoundedCornerShape(2.dp))
                .padding(3.dp),
        ) {
            Box(
                modifier = Modifier
                    .padding(start = travel)
                    .size(18.dp)
                    .background(if (checked) p.onPrimary else p.onSurfaceVariant, RoundedCornerShape(1.dp)),
            )
        }
        if (label != null) {
            Spacer(Modifier.width(10.dp))
            Text(label, style = V4Type.bodyMd, color = p.onSurface)
        }
    }
}

/**
 * Rectangular segmented control (A118), rendered as an underlined tab row. The
 * active segment is a `2dp` primary rule plus primary ink — not a filled box.
 */
@Composable
fun V4Segmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalV4Palette.current
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                val active = index == selectedIndex
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = option.uppercase(),
                        style = if (options.size >= 5) {
                            V4Type.control.copy(fontSize = 9.sp, letterSpacing = 0.25.sp)
                        } else {
                            V4Type.control.copy(fontSize = 10.sp)
                        },
                        color = if (active) p.primary else p.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(if (active) 2.dp else 1.dp)
                            .background(if (active) p.primary else p.outlineVariant.copy(alpha = 0.35f)),
                    )
                }
            }
        }
    }
}

/**
 * Input field. `48dp` minimum, transparent body, a single underline that turns
 * primary on focus. No box, so a form reads as a document rather than a grid of
 * controls. [masked] is the A09 credential contract.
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
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    boxed: Boolean = false,
    showUnderline: Boolean = true,
    leadingIcon: ImageVector? = null,
    onClear: (() -> Unit)? = null,
    /** Accessibility name for the editable control itself, not a sibling label. */
    semanticsLabel: String? = null,
) {
    val p = LocalV4Palette.current
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                label.uppercase(),
                style = V4Type.control.copy(fontSize = 9.sp),
                color = p.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = (if (mono) V4Type.monoMd else V4Type.bodyMd).copy(color = p.onSurface),
            cursorBrush = SolidColor(p.primary),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = keyboardActions,
            visualTransformation = if (masked) PasswordVisualTransformation('•') else VisualTransformation.None,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .then(
                    if (semanticsLabel != null) {
                        Modifier.semantics { contentDescription = semanticsLabel }
                    } else {
                        Modifier
                    },
                ),
            decorationBox = { innerTextField ->
                if (boxed) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = minHeight)
                            .background(p.surfaceLowest, SlabShape)
                            .border(
                                width = if (focused) 2.dp else 1.dp,
                                color = if (focused) p.primary else p.outlineVariant.copy(alpha = if (enabled) 0.8f else 0.3f),
                                shape = SlabShape,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (leadingIcon != null) {
                            Icon(
                                leadingIcon,
                                contentDescription = null,
                                tint = if (focused) p.primary else p.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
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
                        if (onClear != null && value.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clickable(role = Role.Button, onClick = onClear)
                                    .semantics { contentDescription = "Clear text" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    LbIcons.Close,
                                    contentDescription = null,
                                    tint = p.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = minHeight)
                                .padding(horizontal = 2.dp, vertical = 10.dp),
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
                        if (showUnderline) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(if (focused) 2.dp else 1.dp)
                                    .background(if (focused) p.primary else p.outlineVariant.copy(alpha = if (enabled) 0.6f else 0.25f)),
                            )
                        }
                    }
                }
            },
        )
    }
}

/** Screen title strip: Syne title, monospace edition line, one hairline. */
@Composable
fun V4ScreenHeader(
    title: String,
    subtitle: String? = null,
    onMenu: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** A53: hides the subtitle once the content behind the header is scrolled. */
    compact: Boolean = false,
) {
    val p = LocalV4Palette.current
    // A147: at large system font scales the subtitle is allowed a second line and
    // the header reflows its height instead of clipping the text.
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    // The subtitle can change height (compact, large font scale). Under reduced
    // motion that reflow is immediate instead of the default spring.
    val reducedMotion = LocalV4Motion.current.reduced
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (reducedMotion) Modifier else Modifier.animateContentSize()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (onMenu != null || onBack != null) 4.dp else 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onMenu != null) {
                V4IconButton(LbIcons.Menu, "Workspace navigation", onMenu)
            }
            if (onBack != null) {
                V4IconButton(LbIcons.Back, "Back", onBack)
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = if (onMenu != null || onBack != null) 4.dp else 0.dp, top = 10.dp, bottom = 8.dp),
            ) {
                Text(
                    title.uppercase(),
                    style = V4Type.titleMd,
                    color = p.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null && !compact) {
                    Text(
                        subtitle.uppercase(),
                        style = V4Type.monoSm.copy(fontSize = 9.sp, letterSpacing = 0.3.sp),
                        color = p.onSurfaceVariant,
                        maxLines = if (fontScale >= 1.3f) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                content = actions,
            )
        }
        V4Divider()
    }
}

@Composable
fun V4Telemetry(label: String, value: String, modifier: Modifier = Modifier, tone: V4Tone = V4Tone.NEUTRAL) {
    val p = LocalV4Palette.current
    Column(modifier) {
        Text(
            label.uppercase(),
            style = V4Type.monoSm.copy(fontSize = 8.sp, letterSpacing = 0.4.sp),
            color = p.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            value,
            style = V4Type.monoSm.copy(fontWeight = FontWeight.W600),
            color = v4StatusInk(p, tone),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Progress track. [fraction] is either a measured value in `0f..1f`, or null for
 * "no reliable measurement" — an indeterminate decorative sweep may then run,
 * but no percentage is printed. Elapsed time never becomes invented progress.
 */
@Composable
fun V4ProgressTrack(
    fraction: Float?,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    height: Dp = 4.dp,
) {
    val p = LocalV4Palette.current
    val sweep = rememberV4Sweep(active = active && fraction == null, durationMs = 1000)
    val target = (fraction ?: 0f).coerceIn(0f, 1f)
    val motion = LocalV4Motion.current
    val measured by animateFloatAsState(
        targetValue = target,
        animationSpec = if (motion.reduced) tween(0) else tween(motion.duration(250), easing = V4Ease.Linear),
        label = "v4-progress",
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(p.surfaceHigh),
    ) {
        if (fraction != null) {
            Box(Modifier.fillMaxWidth(measured).height(height).background(p.primary))
        } else if (active) {
            Box(
                Modifier
                    .fillMaxWidth(0.34f)
                    .height(height)
                    .graphicsLayer { translationX = (sweep.value * 2.2f - 0.34f) * size.width }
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
        modifier = modifier.height(18.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (index in 0 until 3) {
            val phase = rememberV4Sweep(active = active, durationMs = 1100 + index * 60)
            Box(
                Modifier
                    .width(3.dp)
                    .height(18.dp)
                    .graphicsLayer {
                        scaleY = if (active) {
                            val shifted = (phase.value + index * 0.18f) % 1f
                            val triangle = 1f - kotlin.math.abs(shifted * 2f - 1f)
                            0.3f + triangle * 0.7f
                        } else {
                            0.3f
                        }
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .background(p.primary),
            )
        }
    }
}

/** A57 "Model Loading Matrix": four cells filled from real load progress. */
@Composable
fun V4StepMatrix(filledCells: Int, totalCells: Int = 4, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (index in 0 until totalCells) {
            Box(
                Modifier
                    .width(14.dp)
                    .height(10.dp)
                    .background(if (index < filledCells) p.primary else p.surfaceHigh),
            )
        }
    }
}

/**
 * A107/A108 voice meter. [rms] is a real amplitude in `0f..1f`; null renders the
 * idle rule because no measured level is available. No synthetic waveform.
 */
@Composable
fun V4RmsMeter(rms: Float?, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    if (rms == null) {
        Box(modifier.fillMaxWidth().height(2.dp).background(p.outlineVariant.copy(alpha = 0.5f)))
        return
    }
    Row(
        modifier = modifier.height(18.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val levels = listOf(0.55f, 0.85f, 1f, 0.72f, 0.45f)
        levels.forEach { weight ->
            Box(
                Modifier
                    .width(3.dp)
                    .height(18.dp)
                    .graphicsLayer {
                        scaleY = (rms * weight).coerceIn(0.08f, 1f)
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .background(p.primary),
            )
        }
    }
}

/** Empty state: one anchor, one sentence, one action. No frame. */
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
        modifier = modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CantileverSliceBadge(size = 32.dp, tint = p.onSurfaceVariant, boltColor = p.primary)
        Spacer(Modifier.height(16.dp))
        Text(title.uppercase(), style = V4Type.titleMd, color = p.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, style = V4Type.bodyMd, color = p.onSurfaceVariant, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            V4Button(actionLabel, onAction, variant = V4ButtonVariant.OUTLINE)
        }
    }
}

/**
 * Inline, non-modal error module (A55/A132). A `3dp` error rule and a tinted
 * surface carry the state; the message stays in the normal foreground so it is
 * readable in both palettes, and there is always a real action.
 */
@Composable
fun V4ErrorModule(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    val p = LocalV4Palette.current
    Row(
        modifier
            .fillMaxWidth()
            .v4StaggerEnter(0, travelDp = 8f)
            .background(p.surfaceLow, SlabShape),
    ) {
        Box(Modifier.width(3.dp).heightIn(min = 84.dp).background(p.error))
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(LbIcons.Warning, contentDescription = null, tint = v4StatusInk(p, V4Tone.ERROR), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    title.uppercase(),
                    style = V4Type.control.copy(fontSize = 10.sp),
                    color = v4StatusInk(p, V4Tone.ERROR),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(message, style = V4Type.bodySm, color = p.onSurface)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), content = actions)
        }
    }
}

/** Sheet surface used by editors and pickers: tint step + one top rule. */
@Composable
fun V4SheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalV4Palette.current
    val motion = LocalV4Motion.current
    // A145: a dialog locks its frame by settling from 0.95 to 1.0; reduced motion
    // presents it already locked instead of scaling.
    val settle = remember { Animatable(if (motion.reduced) 1f else 0.95f) }
    LaunchedEffect(motion.reduced) {
        if (motion.reduced) {
            settle.snapTo(1f)
        } else {
            settle.animateTo(1f, tween(motion.duration(180), easing = V4Ease.Arch))
        }
    }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(p.outline))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = settle.value
                    scaleY = settle.value
                }
                .background(p.surfaceLowest, SheetShape)
                .padding(16.dp),
            content = content,
        )
    }
}

/** A labelled preference row: title, optional detail, trailing control. */
@Composable
fun V4SettingRow(
    title: String,
    detail: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    control: @Composable (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    var base = modifier.fillMaxWidth().heightIn(min = 48.dp)
    if (onClick != null) base = base.clickable(onClick = onClick)
    Row(
        modifier = base.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = V4Type.bodyMd, color = p.onSurface)
            if (detail != null) {
                Text(
                    detail,
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = p.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (control != null) {
            Spacer(Modifier.width(10.dp))
            control()
        }
    }
}

/** Expandable settings group: the map stays short until a section is opened. */
@Composable
fun V4Expander(
    title: String,
    subtitle: String? = null,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalV4Palette.current
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title.uppercase(), style = V4Type.control.copy(fontSize = 11.sp), color = p.onSurface)
                if (subtitle != null) {
                    Text(subtitle, style = V4Type.bodySm, color = p.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(
                if (expanded) LbIcons.ChevronDown else LbIcons.ChevronRight,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = p.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = if (LocalV4Motion.current.reduced) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (LocalV4Motion.current.reduced) ExitTransition.None else shrinkVertically() + fadeOut(),
        ) {
            Column(Modifier.padding(bottom = 8.dp), content = content)
        }
        V4Divider()
    }
}

/** A compact numeric preference: label, measured value, and a real slider. */
@Composable
fun V4Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    Slider(
        value = value.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.fillMaxWidth().heightIn(min = 40.dp),
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        colors = SliderDefaults.colors(
            thumbColor = p.primary,
            activeTrackColor = p.primary,
            inactiveTrackColor = p.surfaceHigh,
            activeTickColor = p.onPrimary,
            inactiveTickColor = p.outlineVariant,
        ),
    )
}

/** A numeric setting rendered as `label · value` above a slider. */
@Composable
fun V4SliderRow(
    label: String,
    value: Float,
    display: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    detail: String? = null,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val p = LocalV4Palette.current
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = V4Type.bodyMd, color = p.onSurface, modifier = Modifier.weight(1f))
            Text(display, style = V4Type.monoSm, color = p.primary)
        }
        if (detail != null) {
            Text(detail, style = V4Type.monoSm.copy(fontSize = 9.sp), color = p.onSurfaceVariant)
        }
        V4Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
        )
    }
}

/** One cell of the A49 message action grid. */
data class V4GridAction(
    val label: String,
    val icon: ImageVector? = null,
    val tone: V4Tone = V4Tone.NEUTRAL,
    val onClick: () -> Unit,
)

/**
 * A49: per-message actions as a two-column stamp grid in a sheet. Every action
 * keeps its original callback; the grid only replaces the scrolling menu, so
 * each target stays at least 48dp and the label is legible at a glance.
 */
@Composable
fun V4ActionGrid(actions: List<V4GridAction>, onDismiss: () -> Unit) {
    val p = LocalV4Palette.current
    Dialog(onDismissRequest = onDismiss) {
        V4SheetSurface {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "ACTIONS",
                    style = V4Type.control.copy(fontSize = 9.sp, letterSpacing = 1.sp),
                    color = p.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                V4IconButton(LbIcons.Close, "Dismiss actions", onDismiss, iconSize = 14.dp)
            }
            Spacer(Modifier.height(2.dp))
            actions.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { action -> V4GridCell(action, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                V4Divider()
            }
        }
    }
}

@Composable
private fun V4GridCell(action: V4GridAction, modifier: Modifier = Modifier) {
    val p = LocalV4Palette.current
    val haptics = rememberV4Haptics()
    val ink = if (action.tone == V4Tone.ERROR) v4StatusInk(V4Tone.ERROR) else p.onSurface
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clickable {
                haptics.tick()
                action.onClick()
            }
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        action.icon?.let { icon ->
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            action.label.uppercase(),
            style = V4Type.control.copy(fontSize = 10.sp),
            color = ink,
            maxLines = 1,
        )
    }
}
