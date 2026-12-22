package com.solson.experience.fiber.theme

import android.os.Build
import androidx.compose.runtime.staticCompositionLocalOf
import com.solson.core.experience.api.ExperienceRuntimeSignal
import com.solson.core.resources.MemoryPressureLevel

enum class FiberRenderTier {
    FULL,
    BALANCED,
    CONSERVATIVE,
    SUSPENDED
}

/**
 * Mutually exclusive render tier resolver honoring Android memory pressure,
 * active inference load, device API level, and system animator scale.
 */
object FiberRenderTierResolver {
    fun resolve(
        signal: ExperienceRuntimeSignal,
        sdkInt: Int = Build.VERSION.SDK_INT,
        motionEnabled: Boolean = true
    ): FiberRenderTier {
        val level = signal.pressureLevel
        if (
            signal.lowMemoryCallbackActive ||
            level == MemoryPressureLevel.RUNNING_LOW ||
            level == MemoryPressureLevel.RUNNING_CRITICAL ||
            level == MemoryPressureLevel.BACKGROUND_MODERATE ||
            level == MemoryPressureLevel.BACKGROUND_COMPLETE
        ) {
            return FiberRenderTier.SUSPENDED
        }

        if (
            level == MemoryPressureLevel.UI_HIDDEN ||
            level == MemoryPressureLevel.RUNNING_MODERATE ||
            level == MemoryPressureLevel.BACKGROUND
        ) {
            return FiberRenderTier.CONSERVATIVE
        }

        if (signal.isInferenceBusy || !motionEnabled || sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return FiberRenderTier.BALANCED
        }

        return FiberRenderTier.FULL
    }
}

val LocalFiberRenderTier = staticCompositionLocalOf { FiberRenderTier.BALANCED }
