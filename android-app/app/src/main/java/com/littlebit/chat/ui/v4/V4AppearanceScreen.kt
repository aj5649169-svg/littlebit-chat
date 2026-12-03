package com.littlebit.chat.ui.v4

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type
import com.littlebit.chat.ui.v4.motion.CinematicMode
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.MotionQuality
import com.littlebit.chat.ui.v4.motion.V4Ease
import kotlinx.coroutines.launch

/**
 * Appearance and motion (screen 8 of the eleven).
 *
 * The theme buttons are the real C01/C02 triggers: they hand the touch origin
 * to the shell's single cinematic owner. The two motion controls are the
 * persisted preferences; the effective policy shown below them is derived from
 * the OS animator scale, power saver and thermal state.
 *
 * The System Prompt editor is the A120 fix: it lives in its own dialog body with
 * `imePadding()` and a scroll container, so the cursor and the SAVE action stay
 * above the keyboard.
 */
@Composable
fun V4AppearanceScreen(
    settings: SettingsStore,
    onRequestTheme: (targetDark: Boolean, origin: Offset) -> Unit,
    onBack: () -> Unit,
    onOpenEngineSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val palette = LocalV4Palette.current
    val motion = LocalV4Motion.current
    var promptOpen by remember { mutableStateOf(false) }
    var previewFlip by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    val preview = remember { Animatable(0f) }

    Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding()) {
        V4ScreenHeader(
            title = "Settings",
            subtitle = "appearance · motion · prompt",
            onBack = onBack,
            actions = { V4Chip("ENGINE →", selected = false, onClick = onOpenEngineSettings) },
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            V4SectionRule("Theme edition")
            V4Slab(frame = V4Frame.STRONG) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (palette.isDark) "MONOLITH VOLT" else "CONSTRUCTIVIST GRID",
                        style = V4Type.titleSm,
                        color = palette.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    V4Badge(if (settings.theme == "System") "SYSTEM" else "MANUAL")
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    V4Button(
                        "CONSTRUCTIVIST",
                        onClick = { onRequestTheme(false, Offset.Zero) },
                        variant = if (!palette.isDark) V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    V4Button(
                        "MONOLITH VOLT",
                        onClick = { onRequestTheme(true, Offset.Zero) },
                        variant = if (palette.isDark) V4ButtonVariant.PRIMARY else V4ButtonVariant.OUTLINE,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "C01 / C02 · 5.0 s touch-origin reconstruction — skippable, never delays engine work",
                    style = V4Type.monoSm.copy(fontSize = 9.sp),
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                V4Segmented(
                    options = CinematicMode.entries.map { it.label },
                    selectedIndex = CinematicMode.byLabel(settings.v4Cinematics).ordinal,
                    onSelect = { index ->
                        settings.v4Cinematics = CinematicMode.entries[index].label
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("AMOLED pure black", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            "Monolith Volt surfaces step to #000000",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    V4Toggle(
                        checked = settings.theme == "AMOLED Pure Black",
                        onCheckedChange = { enabled ->
                            settings.theme = if (enabled) "AMOLED Pure Black" else "Dark"
                        },
                    )
                }
            }

            V4SectionRule("Microinteraction quality")
            V4Slab(frame = V4Frame.STRONG) {
                V4Segmented(
                    options = MotionQuality.entries.map { it.label },
                    selectedIndex = MotionQuality.byLabel(settings.v4MotionQuality).ordinal,
                    onSelect = { index ->
                        settings.v4MotionQuality = MotionQuality.entries[index].label
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Effective: ${if (motion.reduced) "REDUCED (instant state changes)" else "scale ${motion.microScale}"} · " +
                        "OS animations ${if (motion.systemAnimationsDisabled) "off" else "on"} · " +
                        "device pressure ${if (motion.heavyLoad) "high" else "nominal"}",
                    style = V4Type.monoSm.copy(fontSize = 10.sp),
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                // A129: the sample block demonstrates the selected timing.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .background(palette.surfaceLow, RoundedCornerShape(2.dp))
                        .border(1.dp, palette.outlineVariant, RoundedCornerShape(2.dp))
                        .padding(4.dp),
                ) {
                    Box(
                        Modifier
                            .width(48.dp)
                            .height(26.dp)
                            .graphicsLayer {
                                translationX = preview.value * (size.width - 48.dp.toPx())
                            }
                            .background(palette.primary),
                    )
                }
                Spacer(Modifier.height(6.dp))
                V4Button(
                    "RUN PREVIEW",
                    onClick = {
                        scope.launch {
                            val duration = motion.duration(320)
                            if (duration == 0) {
                                preview.snapTo(if (preview.value > 0.5f) 0f else 1f)
                            } else {
                                preview.animateTo(if (preview.value > 0.5f) 0f else 1f, tween(duration, easing = V4Ease.Struct))
                            }
                            previewFlip = preview.value
                        }
                    },
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sensor parallax", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            "Opt-in ±3° cover tilt; disabled during inference and power saving",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    V4Toggle(
                        checked = settings.v4SensorMotion,
                        onCheckedChange = { settings.v4SensorMotion = it },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Haptics", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            "Threshold ticks only · follows the system setting",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    V4Toggle(checked = settings.haptics, onCheckedChange = { settings.haptics = it })
                }
            }

            V4SectionRule("Reading")
            V4Slab(frame = V4Frame.FLAT) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Message text", style = V4Type.bodyMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                    V4Chip("−", selected = false, onClick = { settings.font = (settings.font - 1).coerceIn(11, 26) })
                    Text(
                        "${settings.font} pt",
                        style = V4Type.monoSm,
                        color = palette.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    V4Chip("+", selected = false, onClick = { settings.font = (settings.font + 1).coerceIn(11, 26) })
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Space Grotesk body, Syne headings, JetBrains Mono telemetry. The system font scale still applies on top.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
            }

            V4SectionRule("Prompt & tools")
            V4Slab(
                frame = V4Frame.FLAT,
                onClick = { promptOpen = true },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("System prompt", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            "IME-safe editor · ${settings.systemPrompt.length} chars",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Text("EDIT →", style = V4Type.control.copy(fontSize = 10.sp), color = palette.primary)
                }
            }
            V4Slab(frame = V4Frame.FLAT, onClick = onOpenDiagnostics) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Diagnostics", style = V4Type.bodyMd, color = palette.onSurface)
                        Text(
                            "Redacted trace · export · clear",
                            style = V4Type.monoSm.copy(fontSize = 9.sp),
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Text("OPEN →", style = V4Type.control.copy(fontSize = 10.sp), color = palette.primary)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (promptOpen) {
        SystemPromptEditor(
            initial = settings.systemPrompt,
            onDismiss = { promptOpen = false },
            onSave = { text ->
                settings.systemPrompt = text
                promptOpen = false
            },
        )
    }
}

/**
 * A120: the editor is a full-height sheet inside a dialog with `imePadding()`.
 * The text field is inside the scroll container, so the caret is never covered
 * and SAVE stays reachable with the keyboard open.
 */
@Composable
private fun SystemPromptEditor(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val palette = LocalV4Palette.current
    var draft by remember(initial) { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .imePadding(),
        ) {
            V4SheetSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("SYSTEM PROMPT", style = V4Type.titleMd, color = palette.onSurface, modifier = Modifier.weight(1f))
                    V4Chip("CANCEL", selected = false, onClick = onDismiss)
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    V4Field(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = 160.dp,
                        placeholder = "You are LittleBit…",
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${draft.length} chars · saved locally",
                        style = V4Type.monoSm.copy(fontSize = 9.sp),
                        color = palette.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    V4Button("SAVE", { onSave(draft) }, compact = true, enabled = draft.isNotBlank())
                }
            }
        }
    }
}
