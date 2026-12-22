package com.solson.experience.fiber.primitives

import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.solson.experience.fiber.theme.LocalFiberPalette

/**
 * Machined metallic plate (M2) with RTL-mirrored directional specular edge (225 deg LTR <-> 315 deg RTL).
 */
fun Modifier.fiberPlate(
    cornerRadius: Dp = 14.dp,
    elevated: Boolean = false,
    accentRim: Color? = null
): Modifier = composed {
    val palette = LocalFiberPalette.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fillBase = if (elevated) palette.m4ElevatedSheet else palette.m2Plate
    val topHighlight = palette.specularTopEdge
    val shadowRim = palette.shadowEdge
    val rimColor = accentRim ?: palette.dividerHairline

    drawWithCache {
        val radiusPx = cornerRadius.toPx()
        val strokePx = 1.dp.toPx()
        val startOffset = if (isRtl) Offset(size.width, 0f) else Offset(0f, 0f)
        val endOffset = if (isRtl) Offset(0f, size.height) else Offset(size.width, size.height)
        val sheenBrush = Brush.linearGradient(
            colors = listOf(
                topHighlight.copy(alpha = if (palette.isDark) 0.08f else 0.35f),
                Color.Transparent,
                shadowRim.copy(alpha = if (palette.isDark) 0.16f else 0.05f)
            ),
            start = startOffset,
            end = endOffset
        )
        val rimBrush = if (accentRim != null) {
            Brush.linearGradient(
                colors = listOf(accentRim.copy(alpha = 0.85f), accentRim.copy(alpha = 0.35f)),
                start = startOffset,
                end = endOffset
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    topHighlight,
                    rimColor,
                    shadowRim.copy(alpha = 0.45f)
                ),
                start = startOffset,
                end = endOffset
            )
        }
        onDrawBehind {
            val cr = CornerRadius(radiusPx, radiusPx)
            drawRoundRect(color = fillBase, cornerRadius = cr)
            drawRoundRect(brush = sheenBrush, cornerRadius = cr)
            drawRoundRect(
                brush = rimBrush,
                topLeft = Offset(strokePx / 2f, strokePx / 2f),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f)
                ),
                cornerRadius = cr,
                style = Stroke(width = strokePx)
            )
        }
    }
}

/**
 * Recessed optical well (M1) used for input fields, code blocks, and telemetry beds.
 */
fun Modifier.fiberRecessedWell(
    cornerRadius: Dp = 12.dp,
    focused: Boolean = false
): Modifier = composed {
    val palette = LocalFiberPalette.current
    val rimColor = if (focused) palette.m5FocusRim else palette.dividerHairline

    drawWithCache {
        val radiusPx = cornerRadius.toPx()
        val strokePx = if (focused) 1.25.dp.toPx() else 1.dp.toPx()
        val innerShadow = Brush.verticalGradient(
            colors = listOf(
                palette.shadowEdge.copy(alpha = if (palette.isDark) 0.32f else 0.12f),
                Color.Transparent
            ),
            startY = 0f,
            endY = size.height.coerceAtLeast(1f) * 0.25f
        )
        onDrawBehind {
            val cr = CornerRadius(radiusPx, radiusPx)
            drawRoundRect(color = palette.m1Inset, cornerRadius = cr)
            drawRoundRect(brush = innerShadow, cornerRadius = cr)
            drawRoundRect(
                color = rimColor,
                topLeft = Offset(strokePx / 2f, strokePx / 2f),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f)
                ),
                cornerRadius = cr,
                style = Stroke(width = strokePx)
            )
        }
    }
}

/**
 * Smoked-sapphire / anodized-ceramic floating bar (M3).
 */
fun Modifier.fiberGlassBar(
    cornerRadius: Dp = 20.dp
): Modifier = composed {
    val palette = LocalFiberPalette.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    drawWithCache {
        val radiusPx = cornerRadius.toPx()
        val strokePx = 1.dp.toPx()
        val rimBrush = Brush.linearGradient(
            colors = listOf(
                palette.specularTopEdge,
                palette.dividerHairline,
                palette.dispersionCyan.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
            ),
            start = if (isRtl) Offset(size.width, 0f) else Offset.Zero,
            end = if (isRtl) Offset(0f, size.height) else Offset(size.width, size.height)
        )
        onDrawBehind {
            val cr = CornerRadius(radiusPx, radiusPx)
            drawRoundRect(color = palette.m3FloatingGlass, cornerRadius = cr)
            drawRoundRect(
                brush = rimBrush,
                topLeft = Offset(strokePx / 2f, strokePx / 2f),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f)
                ),
                cornerRadius = cr,
                style = Stroke(width = strokePx)
            )
        }
    }
}

/**
 * Vertical editorial datum rail anchored on the reading start side (mirrors in RTL).
 */
fun Modifier.fiberDatumRail(
    active: Boolean = false
): Modifier = composed {
    val palette = LocalFiberPalette.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    drawWithCache {
        val railWidth = if (active) 2.dp.toPx() else 1.25.dp.toPx()
        val x = if (isRtl) size.width - railWidth / 2f else railWidth / 2f
        val brush = if (active) {
            Brush.verticalGradient(
                colors = listOf(
                    palette.dispersionCyan,
                    palette.dispersionPearl,
                    palette.dispersionAmber.copy(alpha = 0.7f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    palette.datumRail.copy(alpha = 0.85f),
                    palette.datumRail.copy(alpha = 0.35f)
                )
            )
        }
        onDrawBehind {
            drawLine(
                brush = brush,
                start = Offset(x, 4.dp.toPx()),
                end = Offset(x, (size.height - 4.dp.toPx()).coerceAtLeast(4.dp.toPx())),
                strokeWidth = railWidth
            )
        }
    }
}
