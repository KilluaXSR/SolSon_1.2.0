package com.solson.experience.fiber.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

object FiberMotion {
    val PrecisionEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val OpticalOutEasing = CubicBezierEasing(0.16f, 1.0f, 0.3f, 1.0f)

    fun <T> snapSpring() = spring<T>(
        dampingRatio = 0.86f,
        stiffness = 620f
    )

    fun <T> instrumentSpring() = spring<T>(
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMedium
    )

    fun <T> glideSpring() = spring<T>(
        dampingRatio = 0.90f,
        stiffness = Spring.StiffnessMediumLow
    )

    const val DRIFT_PERIOD_MS = 14_000
    const val PHASE_BEAM_PERIOD_MS = 2_400
}

@Composable
fun rememberMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale > 0f
        } catch (_: Throwable) {
            true
        }
    }
}
