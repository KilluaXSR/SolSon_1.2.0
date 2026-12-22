package com.solson.core.resources

/**
 * Semantic classification of Android ComponentCallbacks2.TRIM_MEMORY_* levels.
 *
 * Avoids numeric range comparisons on raw Android trim constants because
 * TRIM_MEMORY_UI_HIDDEN (20) is numerically higher than RUNNING_CRITICAL (15),
 * RUNNING_LOW (10), and RUNNING_MODERATE (5) while NOT representing memory pressure.
 */
enum class MemoryPressureLevel(
    val severityRank: Int,
    val isMemoryPressure: Boolean,
    val shouldPreferDegradedParams: Boolean,
    val shouldTrimIdleModel: Boolean,
    val shouldRejectNewHeavyTask: Boolean,
    val shouldAbortActiveGeneration: Boolean
) {
    UNKNOWN(
        severityRank = 0,
        isMemoryPressure = false,
        shouldPreferDegradedParams = false,
        shouldTrimIdleModel = false,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    NONE(
        severityRank = 0,
        isMemoryPressure = false,
        shouldPreferDegradedParams = false,
        shouldTrimIdleModel = false,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    UI_HIDDEN(
        severityRank = 1,
        isMemoryPressure = false,
        shouldPreferDegradedParams = false,
        shouldTrimIdleModel = false,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    RUNNING_MODERATE(
        severityRank = 2,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = false,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    RUNNING_LOW(
        severityRank = 3,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = true,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    RUNNING_CRITICAL(
        severityRank = 5,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = true,
        shouldRejectNewHeavyTask = true,
        shouldAbortActiveGeneration = true
    ),
    BACKGROUND(
        severityRank = 2,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = false,
        shouldRejectNewHeavyTask = false,
        shouldAbortActiveGeneration = false
    ),
    BACKGROUND_MODERATE(
        severityRank = 4,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = true,
        shouldRejectNewHeavyTask = true,
        shouldAbortActiveGeneration = false
    ),
    BACKGROUND_COMPLETE(
        severityRank = 5,
        isMemoryPressure = true,
        shouldPreferDegradedParams = true,
        shouldTrimIdleModel = true,
        shouldRejectNewHeavyTask = true,
        shouldAbortActiveGeneration = true
    );

    companion object {
        fun nextActiveLevel(
            current: MemoryPressureLevel,
            incoming: MemoryPressureLevel
        ): MemoryPressureLevel {
            if (incoming == UNKNOWN || incoming == NONE) return current
            return if (incoming.severityRank > current.severityRank) incoming else current
        }
    }
}

/**
 * Pure-JVM classifier mapping Android ComponentCallbacks2.TRIM_MEMORY_* integers
 * to semantic [MemoryPressureLevel] values via exact matching.
 *
 * Unknown or unsupported codes deterministically map to [MemoryPressureLevel.UNKNOWN]
 * so unrecognised values neither trigger destructive aborts nor clear active pressure.
 */
object TrimMemoryClassifier {
    const val TRIM_MEMORY_RUNNING_MODERATE: Int = 5
    const val TRIM_MEMORY_RUNNING_LOW: Int = 10
    const val TRIM_MEMORY_RUNNING_CRITICAL: Int = 15
    const val TRIM_MEMORY_UI_HIDDEN: Int = 20
    const val TRIM_MEMORY_BACKGROUND: Int = 40
    const val TRIM_MEMORY_MODERATE: Int = 60
    const val TRIM_MEMORY_COMPLETE: Int = 80

    fun classify(level: Int): MemoryPressureLevel = when (level) {
        TRIM_MEMORY_RUNNING_MODERATE -> MemoryPressureLevel.RUNNING_MODERATE
        TRIM_MEMORY_RUNNING_LOW -> MemoryPressureLevel.RUNNING_LOW
        TRIM_MEMORY_RUNNING_CRITICAL -> MemoryPressureLevel.RUNNING_CRITICAL
        TRIM_MEMORY_UI_HIDDEN -> MemoryPressureLevel.UI_HIDDEN
        TRIM_MEMORY_BACKGROUND -> MemoryPressureLevel.BACKGROUND
        TRIM_MEMORY_MODERATE -> MemoryPressureLevel.BACKGROUND_MODERATE
        TRIM_MEMORY_COMPLETE -> MemoryPressureLevel.BACKGROUND_COMPLETE
        else -> MemoryPressureLevel.UNKNOWN
    }
}
