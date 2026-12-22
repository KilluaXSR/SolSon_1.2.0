package com.solson.experience.fiber.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class FiberTypography(
    val displayHero: TextStyle,
    val titlePage: TextStyle,
    val titleSection: TextStyle,
    val bodyEditorial: TextStyle,
    val bodyCompact: TextStyle,
    val labelControl: TextStyle,
    val captionMicro: TextStyle,
    val monoTelemetry: TextStyle,
    val monoCode: TextStyle
)

fun fiberTypography(isArabic: Boolean): FiberTypography {
    val trackingTight = if (isArabic) 0.sp else (-0.4).sp
    val trackingNormal = if (isArabic) 0.sp else (-0.1).sp
    val trackingWide = if (isArabic) 0.sp else 0.7.sp
    val bodyLineHeight = if (isArabic) 26.sp else 23.sp

    return FiberTypography(
        displayHero = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 27.sp,
            lineHeight = if (isArabic) 38.sp else 33.sp,
            letterSpacing = trackingTight
        ),
        titlePage = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            lineHeight = if (isArabic) 26.sp else 23.sp,
            letterSpacing = trackingNormal
        ),
        titleSection = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = if (isArabic) 22.sp else 19.sp,
            letterSpacing = trackingWide
        ),
        bodyEditorial = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 15.5.sp,
            lineHeight = bodyLineHeight,
            letterSpacing = 0.sp
        ),
        bodyCompact = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 13.5.sp,
            lineHeight = if (isArabic) 22.sp else 19.sp,
            letterSpacing = 0.sp
        ),
        labelControl = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = if (isArabic) 20.sp else 17.sp,
            letterSpacing = if (isArabic) 0.sp else 0.15.sp
        ),
        captionMicro = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp,
            lineHeight = if (isArabic) 17.sp else 15.sp,
            letterSpacing = if (isArabic) 0.sp else 0.25.sp
        ),
        monoTelemetry = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum"
        ),
        monoCode = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            letterSpacing = 0.sp
        )
    )
}

val LocalFiberTypography = staticCompositionLocalOf { fiberTypography(isArabic = false) }
