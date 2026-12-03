@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.littlebit.chat.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.littlebit.chat.R

/**
 * The v4 typography system.
 *
 * All three families ship inside `res/font/` as variable TrueType files with
 * their SIL OFL 1.1 notices in `docs/licensing/fonts/`. Nothing is fetched at
 * runtime, so the offline edition renders identically with the network off.
 *
 * Weights are selected through the variable `wght` axis rather than synthetic
 * emboldening, which keeps Syne 800 architectural instead of smeared and keeps
 * JetBrains Mono digits tabular for telemetry.
 */
object V4Type {

    private fun family(resId: Int, vararg weights: Int): FontFamily = FontFamily(
        *weights.map { weight ->
            Font(
                resId = resId,
                weight = FontWeight(weight),
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
            )
        }.toTypedArray(),
    )

    /** Display / headline / title. */
    val Syne: FontFamily = family(R.font.syne_variable, 700, 800)

    /** Interface / body. */
    val SpaceGrotesk: FontFamily = family(R.font.space_grotesk_variable, 400, 500, 700)

    /** Technical / telemetry / code. */
    val JetBrainsMono: FontFamily = family(R.font.jetbrains_mono_variable, 500, 600, 700)

    val displayLg = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W800,
        fontSize = 40.sp, lineHeight = 42.sp, letterSpacing = (-0.75).sp,
    )
    val displayLgMobile = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W800,
        fontSize = 28.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp,
    )
    val headlineLg = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W800,
        fontSize = 24.sp, lineHeight = 26.sp, letterSpacing = (-0.25).sp,
    )
    val headlineMd = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W700,
        fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.15).sp,
    )
    val titleMd = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W700,
        fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = 0.sp,
    )
    val titleSm = TextStyle(
        fontFamily = Syne, fontWeight = FontWeight.W700,
        fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.1.sp,
    )
    val bodyLg = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.W400,
        fontSize = 16.sp, lineHeight = 24.sp,
    )
    val bodyMd = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.W400,
        fontSize = 14.sp, lineHeight = 20.sp,
    )
    val bodySm = TextStyle(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.W400,
        fontSize = 12.sp, lineHeight = 16.sp,
    )
    val labelLg = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.W600,
        fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.25.sp,
    )
    val labelMd = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.W600,
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp,
    )
    val monoMd = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.W500,
        fontSize = 13.sp, lineHeight = 18.sp,
    )
    val monoSm = TextStyle(
        fontFamily = JetBrainsMono, fontWeight = FontWeight.W500,
        fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 0.2.sp,
        fontFeatureSettings = "tnum",
    )

    /** Uppercase control label used by buttons, chips and badges. */
    val control = labelMd.copy(fontWeight = FontWeight.W700, letterSpacing = 0.6.sp)

    /**
     * Maps the token scale onto Material 3's typography slots.
     *
     * [bodySizeSp] stays wired to the existing chat font preference, so a user
     * who already enlarged message text keeps that size across the rebuild.
     */
    fun typography(bodySizeSp: Int): Typography {
        val body = bodySizeSp.coerceIn(11, 26).sp
        return Typography(
            displayLarge = displayLg,
            displayMedium = displayLgMobile,
            displaySmall = headlineLg,
            headlineLarge = headlineLg,
            headlineMedium = headlineMd,
            headlineSmall = headlineMd,
            titleLarge = headlineMd,
            titleMedium = titleMd,
            titleSmall = titleSm,
            bodyLarge = bodyLg.copy(fontSize = body, lineHeight = (bodySizeSp * 1.5f).sp),
            bodyMedium = bodyMd.copy(fontSize = (bodySizeSp - 1).sp, lineHeight = (bodySizeSp * 1.35f).sp),
            bodySmall = bodySm,
            labelLarge = labelLg,
            labelMedium = labelMd,
            labelSmall = monoSm,
        )
    }
}
