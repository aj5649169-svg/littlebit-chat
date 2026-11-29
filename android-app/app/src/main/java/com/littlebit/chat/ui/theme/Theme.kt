package com.littlebit.chat.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.littlebit.chat.data.SettingsStore

val LocalHapticsEnabled = compositionLocalOf { true }

/** True when motion would delay or disturb the user; every animated surface checks it. */
val LocalReduceMotion = compositionLocalOf { false }

/**
 * LittleBit "Obsidian-Amber" tokens.
 *
 * A dark-first, warm-lit palette: one amber accent doing real work on calm
 * layered surfaces. Screens read these through [MaterialTheme.colorScheme], so
 * the swatches and the AMOLED option re-tint everything together.
 */
object ObsidianAmber {
    /** Canvas behind everything; AMOLED swaps in pure black. */
    val canvasDark = Color(0xFF0B0C10)
    val canvasAmoled = Color(0xFF000000)
    val cardDark = Color(0xFF14161D)
    val pillDark = Color(0xFF1B1E28)
    val cardAmoled = Color(0xFF0E0E11)
    val pillAmoled = Color(0xFF17171C)

    /** Hairline outlines replace shadows on cards and floating pills. */
    val hairline = Color.White.copy(alpha = 0.06f)
    val pillHighlight = Color.White.copy(alpha = 0.08f)

    val primary = Color(0xFFF59E0B)
    val glow = Color(0xFFFBBF24)
    val onAccent = Color(0xFF111216)

    val textPrimary = Color(0xFFF3F4F6)
    val textSecondary = Color(0xFF9CA3AF)
    val textMuted = Color(0xFF6B7280)

    val success = Color(0xFF34D399)
    val warning = Color(0xFFFBBF24)
    val error = Color(0xFFF87171)

    /** Badge hue for experimental options; never the brand accent. */
    val experimental = Color(0xFF7C8CF8)

    /** Warm light counterpart: never a pure-white canvas; Amber >= 4.5:1 vs white onPrimary. */
    val canvasLight = Color(0xFFFAF9F6)
    val cardLight = Color(0xFFFFFFFF)
    val pillLight = Color(0xFFF3F1EC)
    val hairlineLight = Color(0xFFE7E5E4)
    val accentLight = Color(0xFFB45309)
    val textPrimaryLight = Color(0xFF1C1D22)
    val textSecondaryLight = Color(0xFF5F6368)
}

/** One accent swatch: the dark tone, its luminous glow and the light-theme tone. */
private data class AccentSwatch(val dark: Color, val glow: Color, val light: Color)

/**
 * Amber is the first impression; the other swatches stay available and re-tint
 * the logo, glow and active-row highlight together.
 */
private fun swatchFor(name: String): AccentSwatch = when (name) {
    "Emerald" -> AccentSwatch(Color(0xFF34D399), Color(0xFF6EE7B7), Color(0xFF047857))
    "Ocean Blue" -> AccentSwatch(Color(0xFF6366F1), Color(0xFF818CF8), Color(0xFF4338CA))
    "Violet" -> AccentSwatch(Color(0xFFA78BFA), Color(0xFFC4B5FD), Color(0xFF6D28D9))
    "Rose" -> AccentSwatch(Color(0xFFFB7185), Color(0xFFFDA4AF), Color(0xFFBE123C))
    else -> AccentSwatch(ObsidianAmber.primary, ObsidianAmber.glow, ObsidianAmber.accentLight)
}

@Composable
fun LittleBitTheme(settings: SettingsStore, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        "System" -> isSystemInDarkTheme()
        "Light" -> false
        else -> true
    }
    val black = settings.theme == "AMOLED Pure Black"
    val swatch = swatchFor(settings.accent)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val accent = if (dark) swatch.dark else swatch.light
    val paper = when {
        black -> ObsidianAmber.canvasAmoled
        dark -> ObsidianAmber.canvasDark
        else -> ObsidianAmber.canvasLight
    }
    val card = when {
        black -> ObsidianAmber.cardAmoled
        dark -> ObsidianAmber.cardDark
        else -> ObsidianAmber.cardLight
    }
    val pill = when {
        black -> ObsidianAmber.pillAmoled
        dark -> ObsidianAmber.pillDark
        else -> ObsidianAmber.pillLight
    }
    val edge = if (dark) ObsidianAmber.hairline.compositeOver(card) else ObsidianAmber.hairlineLight
    val ink = if (dark) ObsidianAmber.textPrimary else ObsidianAmber.textPrimaryLight
    val muted = if (dark) ObsidianAmber.textSecondary else ObsidianAmber.textSecondaryLight
    val tint = accent.copy(alpha = if (dark) .14f else .12f).compositeOver(card)
    val colors = base.copy(
        primary = accent,
        secondary = if (dark) swatch.glow else accent,
        tertiary = ObsidianAmber.success,
        onPrimary = if (dark) ObsidianAmber.onAccent else Color.White,
        primaryContainer = tint, onPrimaryContainer = ink,
        secondaryContainer = tint, onSecondaryContainer = ink,
        background = paper, onBackground = ink,
        surface = paper, onSurface = ink, onSurfaceVariant = muted,
        surfaceContainerLowest = paper, surfaceContainerLow = card, surfaceContainer = card,
        surfaceContainerHigh = card, surfaceContainerHighest = card,
        surfaceVariant = pill, outlineVariant = edge,
        outline = muted.copy(alpha = .45f),
        error = if (dark) ObsidianAmber.error else Color(0xFFDC2626),
    )
    val context = LocalContext.current
    // The system animator scale is the user's own "reduce motion" switch; treat a
    // zero duration scale as a request for instant state changes and observe changes live.
    fun readAnimatorScale(): Float = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }.getOrDefault(1f)

    var animatorScale by remember(context) { mutableFloatStateOf(readAnimatorScale()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val uri = android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                animatorScale = readAnimatorScale()
            }
        }
        runCatching { resolver.registerContentObserver(uri, false, observer) }
        animatorScale = readAnimatorScale()
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    val typography = Typography()
    val body = settings.font.sp
    CompositionLocalProvider(
        LocalHapticsEnabled provides settings.haptics,
        LocalReduceMotion provides (settings.reduceMotion || animatorScale == 0f),
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography.copy(
                displaySmall = typography.displaySmall.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                ),
                headlineMedium = typography.headlineMedium.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                ),
                headlineSmall = typography.headlineSmall.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                ),
                labelSmall = typography.labelSmall.copy(letterSpacing = .45.sp),
                bodyLarge = typography.bodyLarge.copy(
                    fontSize = body,
                    lineHeight = (settings.font * 1.55f).sp,
                ),
            ),
            content = content,
        )
    }
}
