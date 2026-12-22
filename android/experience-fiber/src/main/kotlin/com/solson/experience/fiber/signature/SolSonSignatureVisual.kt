package com.solson.experience.fiber.signature

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.solson.experience.fiber.theme.FiberMotion
import com.solson.experience.fiber.theme.FiberRenderTier
import com.solson.experience.fiber.theme.LocalFiberPalette
import com.solson.experience.fiber.theme.LocalFiberRenderTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * SolSon Signature Visual — adaptive ribbed metallic titanium sphere with
 * controlled thin-film iridescent dispersion (inspired by reference 06417fc0).
 *
 * Distinct from any standalone brand logo.
 */
@Composable
fun SolSonSignatureVisual(
    modifier: Modifier = Modifier,
    size: Dp = 186.dp,
    docked: Boolean = false
) {
    val palette = LocalFiberPalette.current
    val renderTier = LocalFiberRenderTier.current
    val density = LocalDensity.current
    val useAgsl = renderTier == FiberRenderTier.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !docked

    val driftSeconds = if (renderTier == FiberRenderTier.FULL && !docked) {
        val transition = rememberInfiniteTransition(label = "signatureOpticalDrift")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = FiberMotion.DRIFT_PERIOD_MS / 1000f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = FiberMotion.DRIFT_PERIOD_MS,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Restart
            ),
            label = "signaturePhase"
        )
        phase
    } else {
        0f
    }

    val agslRenderer = if (useAgsl) {
        remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SignatureAgslRenderer()
            } else {
                null
            }
        }
    } else {
        null
    }

    DisposableEffect(agslRenderer) {
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                agslRenderer?.release()
            }
        }
    }

    val targetPx = remember(size, density, renderTier, docked) {
        val raw = with(density) { size.toPx().toInt() }
        val maxCap = when {
            docked -> 112
            renderTier == FiberRenderTier.CONSERVATIVE -> 192
            renderTier == FiberRenderTier.BALANCED -> 256
            else -> 320
        }
        raw.coerceIn(96, maxCap)
    }

    val cacheKey = "${palette.isDark}_${targetPx}"
    var bitmap by remember(cacheKey) { mutableStateOf<Bitmap?>(SignatureCacheManager.get(cacheKey)) }

    LaunchedEffect(cacheKey, renderTier, useAgsl) {
        if (renderTier == FiberRenderTier.SUSPENDED || useAgsl) {
            return@LaunchedEffect
        }
        val cached = SignatureCacheManager.get(cacheKey)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        if (!SignatureCacheManager.tryBeginGeneration()) {
            return@LaunchedEffect
        }
        val gen = SignatureCacheManager.currentGeneration()
        try {
            val rendered = withContext(Dispatchers.Default) {
                SignatureBitmapRenderer.render(
                    sizePx = targetPx,
                    isDark = palette.isDark,
                    phaseRadians = 0f
                )
            }
            if (SignatureCacheManager.putIfCurrent(cacheKey, rendered, gen)) {
                bitmap = rendered
            }
        } finally {
            SignatureCacheManager.finishGeneration()
        }
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = this.size.minDimension * if (docked) 0.44f else 0.41f
            val centerPt = Offset(this.size.width / 2f, this.size.height / 2f)

            // Ambient optical halo behind sphere (suppressed in suspended tier)
            if (!docked && renderTier != FiberRenderTier.SUSPENDED) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.dispersionCyan.copy(alpha = if (palette.isDark) 0.14f else 0.12f),
                            palette.dispersionAmber.copy(alpha = if (palette.isDark) 0.06f else 0.05f),
                            Color.Transparent
                        ),
                        center = centerPt,
                        radius = radius * 1.48f
                    ),
                    radius = radius * 1.48f,
                    center = centerPt
                )
            }

            // Watchmaker hairline N/E/S/W calibration ring (hero mode only)
            if (!docked) {
                val ringRadius = radius * 1.14f
                drawCircle(
                    color = palette.dividerHairline,
                    radius = ringRadius,
                    center = centerPt,
                    style = Stroke(width = 1.dp.toPx())
                )
                for (i in 0 until 4) {
                    val angle = i * (PI / 2.0)
                    val innerR = ringRadius - 4.dp.toPx()
                    val outerR = ringRadius + 4.dp.toPx()
                    drawLine(
                        color = palette.inkTertiary.copy(alpha = 0.65f),
                        start = Offset(
                            centerPt.x + (cos(angle) * innerR).toFloat(),
                            centerPt.y + (sin(angle) * innerR).toFloat()
                        ),
                        end = Offset(
                            centerPt.x + (cos(angle) * outerR).toFloat(),
                            centerPt.y + (sin(angle) * outerR).toFloat()
                        ),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }

            // Primary sphere render path: AGSL (API 33+ FULL) -> Cached Bitmap -> Suspended Vector
            val agslPaint = if (useAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                agslRenderer?.prepare(
                    width = this.size.width,
                    height = this.size.height,
                    timeSeconds = driftSeconds,
                    isDark = palette.isDark
                )
            } else {
                null
            }

            if (agslPaint != null) {
                drawContext.canvas.nativeCanvas.drawRect(
                    0f,
                    0f,
                    this.size.width,
                    this.size.height,
                    agslPaint
                )
            } else if (bitmap != null && renderTier != FiberRenderTier.SUSPENDED) {
                val img = bitmap!!.asImageBitmap()
                val drawSize = (radius * 2f).toInt().coerceAtLeast(1)
                val offset = androidx.compose.ui.unit.IntOffset(
                    x = ((this.size.width - drawSize) / 2f).toInt(),
                    y = ((this.size.height - drawSize) / 2f).toInt()
                )
                drawImage(
                    image = img,
                    dstOffset = offset,
                    dstSize = IntSize(drawSize, drawSize)
                )
            } else {
                // Lightweight zero-allocation fallback during memory pressure
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            palette.dispersionCyan.copy(alpha = 0.6f),
                            palette.dispersionPearl,
                            palette.dispersionAmber.copy(alpha = 0.55f),
                            palette.dispersionViolet.copy(alpha = 0.55f),
                            palette.dispersionCyan.copy(alpha = 0.6f)
                        ),
                        center = centerPt
                    ),
                    radius = radius,
                    center = centerPt,
                    style = Stroke(width = if (docked) 2.dp.toPx() else 2.5.dp.toPx())
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.specularTopEdge,
                            palette.m2Plate.copy(alpha = 0.85f)
                        ),
                        center = Offset(centerPt.x - radius * 0.28f, centerPt.y - radius * 0.28f),
                        radius = radius * 1.1f
                    ),
                    radius = radius * 0.86f,
                    center = centerPt
                )
            }
        }
    }
}
