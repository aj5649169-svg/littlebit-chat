package com.littlebit.chat.ui.theme

import android.app.Activity
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.littlebit.chat.data.SettingsStore
import com.littlebit.chat.ui.v4.motion.LocalV4Motion
import com.littlebit.chat.ui.v4.motion.V4MotionPolicy
import com.littlebit.chat.ui.v4.motion.rememberV4MotionPolicy

val LocalHapticsEnabled = compositionLocalOf { true }

/** True when motion would delay or disturb the user; every animated surface checks it. */
val LocalReduceMotion = compositionLocalOf { false }

/**
 * Raw token values for v4.0.0 "Architectural Brutalism".
 *
 * Held as plain `Int` ARGB so the palette maths (contrast checks, the C01/C02
 * colour interpolation targets) stay pure Kotlin and unit-testable off-device.
 */
object V4Hex {
    // Constructivist Grid (light) — drafting steel, technical ink, signal crimson.
    const val LightPrimary = 0xFFC81E00.toInt()
    const val LightOnPrimary = 0xFFF7F8F9.toInt()
    const val LightPrimaryContainer = 0xFFFFD9D1.toInt()
    const val LightOnPrimaryContainer = 0xFF0A0A0A.toInt()
    const val LightSecondary = 0xFF0A0A0A.toInt()
    const val LightOnSecondary = 0xFFF7F8F9.toInt()
    const val LightTertiary = 0xFF002BFF.toInt()
    const val LightBackground = 0xFFE2E4E6.toInt()
    const val LightSurfaceLowest = 0xFFF7F8F9.toInt()
    const val LightSurfaceLow = 0xFFECEEEF.toInt()
    const val LightSurfaceHigh = 0xFFD6D9DD.toInt()
    const val LightOnSurface = 0xFF0A0A0A.toInt()
    const val LightOnSurfaceVariant = 0xFF4A4D52.toInt()
    const val LightOutline = 0xFF0A0A0A.toInt()
    const val LightOutlineVariant = 0xFF4A4D52.toInt()
    const val LightSuccess = 0xFF1F6E4A.toInt()
    const val LightWarning = 0xFF9A5B13.toInt()
    const val LightError = 0xFFBA1A1A.toInt()

    // Monolith Volt (dark) — matte obsidian, acid volt instrumentation.
    const val DarkPrimary = 0xFFD9FF00.toInt()
    const val DarkOnPrimary = 0xFF0B0B0C.toInt()
    const val DarkPrimaryContainer = 0xFF2A3008.toInt()
    const val DarkOnPrimaryContainer = 0xFFD9FF00.toInt()
    const val DarkSecondary = 0xFFF4F4F0.toInt()
    const val DarkOnSecondary = 0xFF0B0B0C.toInt()
    const val DarkTertiary = 0xFF80D0F8.toInt()
    const val DarkBackground = 0xFF0B0B0C.toInt()
    const val DarkSurfaceLowest = 0xFF080809.toInt()
    const val DarkSurfaceLow = 0xFF141416.toInt()
    const val DarkSurfaceHigh = 0xFF1D1D20.toInt()
    const val DarkOnSurface = 0xFFF4F4F0.toInt()
    const val DarkOnSurfaceVariant = 0xFF8E8E96.toInt()
    const val DarkOutline = 0xFFF4F4F0.toInt()
    const val DarkOutlineVariant = 0xFF2E2E33.toInt()
    const val DarkSuccess = 0xFF1F6E4A.toInt()
    const val DarkWarning = 0xFF9A5B13.toInt()
    const val DarkError = 0xFFC41E1A.toInt()

    // AMOLED override — only the surface ladder changes.
    const val AmoledBackground = 0xFF000000.toInt()
    const val AmoledSurfaceLowest = 0xFF000000.toInt()
    const val AmoledSurfaceLow = 0xFF080809.toInt()
    const val AmoledSurfaceHigh = 0xFF141416.toInt()

    // Optional accent swatches (A123 / C12). The canonical accent is always
    // Signal (crimson / volt); the alternates keep the same contrast contract.
    const val BlueprintLight = 0xFF002BFF.toInt()
    const val BlueprintDark = 0xFF80D0F8.toInt()
    const val GraphiteLight = 0xFF0A0A0A.toInt()
    const val GraphiteDark = 0xFFF4F4F0.toInt()
    const val EmberLight = 0xFF8A4B00.toInt()
    const val EmberDark = 0xFFFFB020.toInt()
}

/** The complete semantic role set both palettes share. */
@androidx.compose.runtime.Immutable
data class V4Palette(
    val isDark: Boolean,
    val amoled: Boolean,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val tertiary: Color,
    val background: Color,
    val surface: Color,
    val surfaceLowest: Color,
    val surfaceLow: Color,
    val surfaceHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
) {
    /** Text/icon colour that reads on an [error] fill. */
    val onError: Color get() = Color(0xFFFFFFFF)
    /** Text/icon colour that reads on a [success] or [warning] fill. */
    val onStatusFill: Color get() = Color(0xFFFFFFFF)
}

/** Constructivist Grid: drafting steel canvas, crimson structural accent. */
fun constructivistPalette(): V4Palette = V4Palette(
    isDark = false,
    amoled = false,
    primary = Color(V4Hex.LightPrimary),
    onPrimary = Color(V4Hex.LightOnPrimary),
    primaryContainer = Color(V4Hex.LightPrimaryContainer),
    onPrimaryContainer = Color(V4Hex.LightOnPrimaryContainer),
    secondary = Color(V4Hex.LightSecondary),
    onSecondary = Color(V4Hex.LightOnSecondary),
    tertiary = Color(V4Hex.LightTertiary),
    background = Color(V4Hex.LightBackground),
    surface = Color(V4Hex.LightBackground),
    surfaceLowest = Color(V4Hex.LightSurfaceLowest),
    surfaceLow = Color(V4Hex.LightSurfaceLow),
    surfaceHigh = Color(V4Hex.LightSurfaceHigh),
    onSurface = Color(V4Hex.LightOnSurface),
    onSurfaceVariant = Color(V4Hex.LightOnSurfaceVariant),
    outline = Color(V4Hex.LightOutline),
    outlineVariant = Color(V4Hex.LightOutlineVariant),
    success = Color(V4Hex.LightSuccess),
    warning = Color(V4Hex.LightWarning),
    error = Color(V4Hex.LightError),
)

/** Monolith Volt: obsidian canvas, acid volt structural accent. */
fun monolithVoltPalette(amoled: Boolean = false): V4Palette = V4Palette(
    isDark = true,
    amoled = amoled,
    primary = Color(V4Hex.DarkPrimary),
    onPrimary = Color(V4Hex.DarkOnPrimary),
    primaryContainer = Color(V4Hex.DarkPrimaryContainer),
    onPrimaryContainer = Color(V4Hex.DarkOnPrimaryContainer),
    secondary = Color(V4Hex.DarkSecondary),
    onSecondary = Color(V4Hex.DarkOnSecondary),
    tertiary = Color(V4Hex.DarkTertiary),
    background = Color(if (amoled) V4Hex.AmoledBackground else V4Hex.DarkBackground),
    surface = Color(if (amoled) V4Hex.AmoledBackground else V4Hex.DarkBackground),
    surfaceLowest = Color(if (amoled) V4Hex.AmoledSurfaceLowest else V4Hex.DarkSurfaceLowest),
    surfaceLow = Color(if (amoled) V4Hex.AmoledSurfaceLow else V4Hex.DarkSurfaceLow),
    surfaceHigh = Color(if (amoled) V4Hex.AmoledSurfaceHigh else V4Hex.DarkSurfaceHigh),
    onSurface = Color(V4Hex.DarkOnSurface),
    onSurfaceVariant = Color(V4Hex.DarkOnSurfaceVariant),
    outline = Color(V4Hex.DarkOutline),
    outlineVariant = Color(V4Hex.DarkOutlineVariant),
    success = Color(V4Hex.DarkSuccess),
    warning = Color(V4Hex.DarkWarning),
    error = Color(V4Hex.DarkError),
)

/** The active palette, read by every v4 component. */
val LocalV4Palette = staticCompositionLocalOf { monolithVoltPalette() }

/** Effective (not persisted) motion policy for this frame. */


/**
 * Legacy colour object, re-pointed at the v4 token values.
 *
 * The v3 screens still reference these names directly; remapping them at the
 * source means no screen can render an amber accent or a rounded obsidian card
 * while its layout is migrated.
 */
object ObsidianAmber {
    val canvasDark = Color(V4Hex.DarkBackground)
    val canvasAmoled = Color(V4Hex.AmoledBackground)
    val cardDark = Color(V4Hex.DarkSurfaceLow)
    val pillDark = Color(V4Hex.DarkSurfaceHigh)
    val cardAmoled = Color(V4Hex.AmoledSurfaceLow)
    val pillAmoled = Color(V4Hex.AmoledSurfaceHigh)

    val hairline = Color(V4Hex.DarkOutlineVariant)
    val outlineSubtle = Color(V4Hex.DarkOutlineVariant)
    val pillHighlight = Color.White.copy(alpha = 0.06f)

    val primary = Color(V4Hex.DarkPrimary)
    val glow = Color(V4Hex.DarkOnSurface)
    val primaryContainer = Color(V4Hex.DarkPrimaryContainer)
    val onPrimaryContainer = Color(V4Hex.DarkOnPrimaryContainer)
    val onAccent = Color(V4Hex.DarkOnPrimary)

    val textPrimary = Color(V4Hex.DarkOnSurface)
    val textSecondary = Color(V4Hex.DarkOnSurfaceVariant)
    val textMuted = Color(V4Hex.DarkOnSurfaceVariant)

    val success = Color(V4Hex.DarkSuccess)
    val successBright = Color(0xFF2E8B62)
    val successContainer = Color(0xFF0C2A1E)
    val warning = Color(V4Hex.DarkWarning)
    val error = Color(V4Hex.DarkError)

    /** Blueprint blue replaces the former decorative violet. */
    val experimental = Color(V4Hex.DarkTertiary)

    val canvasLight = Color(V4Hex.LightBackground)
    val cardLight = Color(V4Hex.LightSurfaceLowest)
    val pillLight = Color(V4Hex.LightSurfaceLow)
    val hairlineLight = Color(V4Hex.LightSurfaceHigh)
    val accentLight = Color(V4Hex.LightPrimary)
    val textPrimaryLight = Color(V4Hex.LightOnSurface)
    val textSecondaryLight = Color(V4Hex.LightOnSurfaceVariant)
}

/**
 * v4 geometry: 4dp for interactive controls and slabs, 8dp for modal sheets,
 * 0dp for full-bleed bands. Pills are gone; the name survives so v3 call sites
 * keep compiling while they are migrated.
 */
object CrispShapes {
    val badge = RoundedCornerShape(2.dp)
    val card = RoundedCornerShape(4.dp)
    val studio = RoundedCornerShape(4.dp)
    val sheet = RoundedCornerShape(8.dp)
    val pill = RoundedCornerShape(4.dp)
}

/** v4 duration and easing tokens. The A-series tables in the design system use these. */
object CrispMotion {
    const val STATE_CHANGE_MS = 120
    const val SURFACE_ENTER_MS = 200
    const val SURFACE_EXIT_MS = 150
    val enter: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val exit: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    val structural: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val linear: Easing = LinearEasing
}

/** Every telemetry readout is tabular monospace, per the design system. */
val MonoTelemetry = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
)

/** Material 3 shape bridge: only [Shapes] slots the legacy screens actually use. */
private val V4MaterialShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

private fun accentOverride(name: String, dark: Boolean): Color? = when (name) {
    "Blueprint" -> Color(if (dark) V4Hex.BlueprintDark else V4Hex.BlueprintLight)
    "Graphite" -> Color(if (dark) V4Hex.GraphiteDark else V4Hex.GraphiteLight)
    "Ember" -> Color(if (dark) V4Hex.EmberDark else V4Hex.EmberLight)
    else -> null
}

/**
 * Resolves the persisted appearance preference into a palette.
 *
 * v3 stored `System` / `Light` / `Dark` / `AMOLED Pure Black`; v4 adds the two
 * named editions. Every legacy value keeps its meaning, so an upgrade never
 * resets the user's choice, and `System` still follows the platform.
 */
fun resolveV4Palette(theme: String, accent: String, systemDark: Boolean): V4Palette {
    val dark = when (theme) {
        "Constructivist" -> false
        "Monolith Volt", "Monolith Volt AMOLED" -> true
        "Light" -> false
        "Dark", "AMOLED Pure Black" -> true
        else -> systemDark
    }
    val amoled = theme == "AMOLED Pure Black" || theme == "Monolith Volt AMOLED"
    val base = if (dark) monolithVoltPalette(amoled) else constructivistPalette()
    val override = accentOverride(accent, dark) ?: return base
    return base.copy(
        primary = override,
        primaryContainer = if (dark) base.surfaceHigh else base.primaryContainer,
        onPrimary = base.onPrimary,
    )
}

private fun V4Palette.toColorScheme() = if (isDark) {
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        tertiary = tertiary,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surfaceLow,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHigh,
        surfaceBright = surfaceHigh,
        surfaceDim = surfaceLowest,
        outline = outline,
        outlineVariant = outlineVariant,
        error = error,
        onError = onError,
    )
} else {
    lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        tertiary = tertiary,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surfaceLow,
        surfaceContainerHigh = surfaceHigh,
        surfaceContainerHighest = surfaceHigh,
        surfaceBright = surfaceLowest,
        surfaceDim = surfaceHigh,
        outline = outline,
        outlineVariant = outlineVariant,
        error = error,
        onError = onError,
    )
}

/**
 * The single v4 presentation entry point.
 *
 * It owns tokens, typography, geometry, the motion policy and the system-bar
 * appearance, and nothing else: model lifetime, conversations and operation
 * ownership stay in [com.littlebit.chat.ui.ChatViewModel] so a theme change can
 * never recreate an engine session.
 */
@Composable
fun LittleBitTheme(
    settings: SettingsStore,
    inferenceActive: Boolean = false,
    imageActive: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val palette = resolveV4Palette(settings.theme, settings.accent, systemDark)
    val motion = rememberV4MotionPolicy(settings, inferenceActive, imageActive)
    val typography = V4Type.typography(bodySizeSp = settings.font)
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !palette.isDark
            controller.isAppearanceLightNavigationBars = !palette.isDark
        }
    }
    CompositionLocalProvider(
        LocalHapticsEnabled provides (settings.haptics && !motion.reduced),
        LocalReduceMotion provides motion.reduced,
        LocalV4Palette provides palette,
        LocalV4Motion provides motion,
    ) {
        MaterialTheme(
            colorScheme = palette.toColorScheme(),
            typography = typography,
            shapes = V4MaterialShapes,
            content = content,
        )
    }
}

/**
 * Reads the platform "remove animations" switch and keeps it live.
 *
 * A zero animator duration scale is the user's own reduced-motion request, so
 * every v4 transition becomes an instant state change while the preference
 * itself is untouched.
 */
@Composable
fun rememberSystemAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    fun read(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    var disabled by remember(context) { mutableFloatStateOf(if (read()) 1f else 0f) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val uri = android.provider.Settings.Global.getUriFor(
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
        )
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper()),
        ) {
            override fun onChange(selfChange: Boolean) {
                disabled = if (read()) 1f else 0f
            }
        }
        runCatching { resolver.registerContentObserver(uri, false, observer) }
        disabled = if (read()) 1f else 0f
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    return disabled == 1f
}
