package com.solson.experience.fiber.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Fiber Material System (M0–M5):
 * Dark = Obsidian Titanium
 * Light = Anodized Ceramic
 *
 * Iridescent dispersion stops are strictly restrained to the Signature Visual
 * and optical beam effects, inspired by reference 06417fc0.
 */
@Immutable
data class FiberPalette(
    val isDark: Boolean,
    val m0Canvas: Color,
    val m1Inset: Color,
    val m2Plate: Color,
    val m3FloatingGlass: Color,
    val m4ElevatedSheet: Color,
    val m5FocusRim: Color,
    val specularTopEdge: Color,
    val shadowEdge: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val inkOnAnchor: Color,
    val anchorSurface: Color,
    val datumRail: Color,
    val dividerHairline: Color,
    val codeWell: Color,
    val dispersionCyan: Color,
    val dispersionPearl: Color,
    val dispersionAmber: Color,
    val dispersionViolet: Color,
    val statusReady: Color,
    val statusReadySurface: Color,
    val statusWarn: Color,
    val statusWarnSurface: Color,
    val statusDanger: Color,
    val statusDangerSurface: Color,
    val scrim: Color
)

val FiberDarkPalette = FiberPalette(
    isDark = true,
    m0Canvas = Color(0xFF07080B),
    m1Inset = Color(0xFF0D0F14),
    m2Plate = Color(0xFF14171E),
    m3FloatingGlass = Color(0xE8171B23),
    m4ElevatedSheet = Color(0xFF1D222C),
    m5FocusRim = Color(0xFFAEBCCB),
    specularTopEdge = Color(0x38F2F6FA),
    shadowEdge = Color(0x66000000),
    inkPrimary = Color(0xFFF1F4F8),
    inkSecondary = Color(0xFF9EA8B6),
    inkTertiary = Color(0xFF6B7584),
    inkOnAnchor = Color(0xFF0B0D11),
    anchorSurface = Color(0xFFE7ECF2),
    datumRail = Color(0xFF2B323E),
    dividerHairline = Color(0x1EE5ECF4),
    codeWell = Color(0xFF0B0D12),
    dispersionCyan = Color(0xFF9AC9EE),
    dispersionPearl = Color(0xFFE9EEF4),
    dispersionAmber = Color(0xFFE3BD96),
    dispersionViolet = Color(0xFF8C91C4),
    statusReady = Color(0xFF63D2A2),
    statusReadySurface = Color(0x1F63D2A2),
    statusWarn = Color(0xFFE5B567),
    statusWarnSurface = Color(0x1FE5B567),
    statusDanger = Color(0xFFE77D84),
    statusDangerSurface = Color(0x22E77D84),
    scrim = Color(0xA6000000)
)

val FiberLightPalette = FiberPalette(
    isDark = false,
    m0Canvas = Color(0xFFEEF0F3),
    m1Inset = Color(0xFFE3E7EC),
    m2Plate = Color(0xFFF9FAFC),
    m3FloatingGlass = Color(0xECF4F6F9),
    m4ElevatedSheet = Color(0xFFFFFFFF),
    m5FocusRim = Color(0xFF475466),
    specularTopEdge = Color(0xCCFFFFFF),
    shadowEdge = Color(0x1A18212E),
    inkPrimary = Color(0xFF10151C),
    inkSecondary = Color(0xFF4E5969),
    inkTertiary = Color(0xFF7B8594),
    inkOnAnchor = Color(0xFFF6F8FA),
    anchorSurface = Color(0xFF161C24),
    datumRail = Color(0xFFCBD2DC),
    dividerHairline = Color(0x1A111824),
    codeWell = Color(0xFFE6EAF0),
    dispersionCyan = Color(0xFF4F88B8),
    dispersionPearl = Color(0xFFDDE4ED),
    dispersionAmber = Color(0xFFB8834D),
    dispersionViolet = Color(0xFF656BA6),
    statusReady = Color(0xFF1B865B),
    statusReadySurface = Color(0x1A1B865B),
    statusWarn = Color(0xFF9F6613),
    statusWarnSurface = Color(0x1A9F6613),
    statusDanger = Color(0xFFB4323B),
    statusDangerSurface = Color(0x1AB4323B),
    scrim = Color(0x660A0E14)
)

val LocalFiberPalette = staticCompositionLocalOf { FiberDarkPalette }
