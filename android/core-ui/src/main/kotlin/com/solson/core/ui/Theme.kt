package com.solson.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.solson.core.model.AppThemeMode

@Immutable
data class SolSonMetallicPalette(
    val isDark: Boolean,
    val backgroundCanvas: Color,
    val platePrimary: Color,
    val plateSecondary: Color,
    val plateElevated: Color,
    val hairlineBorder: Color,
    val chromeHighlight: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val accentSilver: Color,
    val dangerInk: Color,
    val successInk: Color,
    val warningInk: Color,
    val brushedCardBrush: Brush,
    val userBubbleBackground: Color,
    val userBubbleInk: Color
)

private val DarkMetallicPalette = SolSonMetallicPalette(
    isDark = true,
    backgroundCanvas = Color(0xFF0A0B0D),
    platePrimary = Color(0xFF121418),
    plateSecondary = Color(0xFF1A1D23),
    plateElevated = Color(0xFF22262E),
    hairlineBorder = Color(0xFF2E343E),
    chromeHighlight = Color(0xFFC8D0DA),
    inkPrimary = Color(0xFFF3F5F7),
    inkSecondary = Color(0xFFA0A8B3),
    accentSilver = Color(0xFFDCE2E9),
    dangerInk = Color(0xFFE57373),
    successInk = Color(0xFF81C784),
    warningInk = Color(0xFFFFB74D),
    brushedCardBrush = Brush.linearGradient(
        colors = listOf(Color(0xFF16191E), Color(0xFF111317), Color(0xFF1C2026))
    ),
    userBubbleBackground = Color(0xFFEAECEF),
    userBubbleInk = Color(0xFF0D0F12)
)

private val LightMetallicPalette = SolSonMetallicPalette(
    isDark = false,
    backgroundCanvas = Color(0xFFF3F4F6),
    platePrimary = Color(0xFFFFFFFF),
    plateSecondary = Color(0xFFE9ECEF),
    plateElevated = Color(0xFFDFE4EA),
    hairlineBorder = Color(0xFFC9D0D9),
    chromeHighlight = Color(0xFF4F5661),
    inkPrimary = Color(0xFF111317),
    inkSecondary = Color(0xFF535B66),
    accentSilver = Color(0xFF242830),
    dangerInk = Color(0xFFC62828),
    successInk = Color(0xFF2E7D32),
    warningInk = Color(0xFFEF6C00),
    brushedCardBrush = Brush.linearGradient(
        colors = listOf(Color(0xFFFFFFFF), Color(0xFFF4F6F8), Color(0xFFEAECEF))
    ),
    userBubbleBackground = Color(0xFF16181D),
    userBubbleInk = Color(0xFFF8F9FA)
)

private val SolSonDarkColorScheme = darkColorScheme(
    primary = Color(0xFFE4E8EE),
    onPrimary = Color(0xFF0D0F12),
    secondary = Color(0xFFAEB6C2),
    onSecondary = Color(0xFF121418),
    background = Color(0xFF0A0B0D),
    onBackground = Color(0xFFF3F5F7),
    surface = Color(0xFF121418),
    onSurface = Color(0xFFF3F5F7),
    surfaceVariant = Color(0xFF1A1D23),
    onSurfaceVariant = Color(0xFFA0A8B3),
    outline = Color(0xFF2E343E),
    error = Color(0xFFE57373),
    onError = Color(0xFF1A0707)
)

private val SolSonLightColorScheme = lightColorScheme(
    primary = Color(0xFF16181D),
    onPrimary = Color(0xFFF8F9FA),
    secondary = Color(0xFF525A66),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF3F4F6),
    onBackground = Color(0xFF111317),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111317),
    surfaceVariant = Color(0xFFE9ECEF),
    onSurfaceVariant = Color(0xFF535B66),
    outline = Color(0xFFC9D0D9),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF)
)

val SolSonTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

val LocalSolSonPalette = staticCompositionLocalOf { DarkMetallicPalette }

@Composable
fun SolSonTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (dark) DarkMetallicPalette else LightMetallicPalette
    val colorScheme = if (dark) SolSonDarkColorScheme else SolSonLightColorScheme

    CompositionLocalProvider(LocalSolSonPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SolSonTypography,
            content = content
        )
    }
}
