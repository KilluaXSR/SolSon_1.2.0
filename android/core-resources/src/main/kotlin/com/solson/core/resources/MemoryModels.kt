package com.solson.core.resources

enum class DeviceTier {
    LOW_4GB,
    MID_6GB,
    HIGH_8GB_PLUS
}

/**
 * Independent process memory measurements.
 *
 * These metrics overlap in Linux/Android accounting and MUST stay separate;
 * they are never summed together or added to [MemorySnapshot.availMemMb].
 */
data class ProcessFootprintSnapshot(
    val jvmUsedMb: Long = 0L,
    val nativeHeapAllocatedMb: Long = 0L,
    val vmRssMb: Long? = null,
    val totalPssMb: Long? = null
) {
    fun sanitized(): ProcessFootprintSnapshot = ProcessFootprintSnapshot(
        jvmUsedMb = jvmUsedMb.coerceAtLeast(0L),
        nativeHeapAllocatedMb = nativeHeapAllocatedMb.coerceAtLeast(0L),
        vmRssMb = vmRssMb?.coerceAtLeast(0L),
        totalPssMb = totalPssMb?.coerceAtLeast(0L)
    )
}

data class MemorySnapshot(
    val availMemMb: Long,
    val totalMemMb: Long,
    val thresholdMb: Long = 0L,
    val lowMemory: Boolean = false,
    val pressureLevel: MemoryPressureLevel = MemoryPressureLevel.NONE,
    val processFootprint: ProcessFootprintSnapshot = ProcessFootprintSnapshot(),
    val capturedAtEpochMs: Long = 0L,
    val sourceLabel: String = "system"
) {
    fun sanitized(): MemorySnapshot {
        val safeTotal = totalMemMb.coerceAtLeast(0L)
        val safeAvail = if (safeTotal > 0L) {
            availMemMb.coerceIn(0L, safeTotal)
        } else {
            0L
        }
        return MemorySnapshot(
            availMemMb = safeAvail,
            totalMemMb = safeTotal,
            thresholdMb = thresholdMb.coerceAtLeast(0L),
            lowMemory = lowMemory,
            pressureLevel = pressureLevel,
            processFootprint = processFootprint.sanitized(),
            capturedAtEpochMs = capturedAtEpochMs.coerceAtLeast(0L),
            sourceLabel = sourceLabel
        )
    }
}

fun interface MemorySnapshotProvider {
    fun capture(sourceLabel: String): MemorySnapshot
}

data class ResourceBudgetPolicy(
    val maxBudgetRatio: Double = 0.80,
    val systemReserveRatio: Double = 0.15,
    val minSystemReserveMb: Long = 512L
) {
    init {
        require(maxBudgetRatio.isFinite() && maxBudgetRatio > 0.0 && maxBudgetRatio <= 0.80) {
            "maxBudgetRatio must be finite and within (0.0, 0.80], was $maxBudgetRatio"
        }
        require(systemReserveRatio.isFinite() && systemReserveRatio in 0.0..0.90) {
            "systemReserveRatio must be finite and within [0.0, 0.90], was $systemReserveRatio"
        }
        require(minSystemReserveMb >= 0L) {
            "minSystemReserveMb must be >= 0, was $minSystemReserveMb"
        }
    }
}

data class BudgetCalculation(
    val deviceTier: DeviceTier,
    val totalMemMb: Long,
    val availMemMb: Long,
    val systemReserveMb: Long,
    val safeUsableBudgetMb: Long,
    val taskCeilingMb: Long,
    val maxBudgetRatio: Double
)

data class TaskRequirement(
    val taskId: String,
    val requiredPeakMb: Long,
    val degradedPeakMb: Long? = null,
    val requiresExclusiveEngine: Boolean = false,
    val label: String = taskId
)

enum class BudgetRejectionReason {
    INVALID_REQUIREMENT,
    LOW_MEMORY_FLAG,
    CRITICAL_PRESSURE,
    ZERO_USABLE_BUDGET,
    EXCEEDS_SAFE_CEILING,
    EXCEEDS_DEGRADED_CEILING,
    UNLOAD_FAILED
}

sealed interface BudgetDecision {
    val calculation: BudgetCalculation
    val snapshot: MemorySnapshot
    val unloadedLlm: Boolean

    data class Allowed(
        override val calculation: BudgetCalculation,
        override val snapshot: MemorySnapshot,
        override val unloadedLlm: Boolean = false
    ) : BudgetDecision

    data class AllowedDegraded(
        override val calculation: BudgetCalculation,
        override val snapshot: MemorySnapshot,
        val targetPeakMb: Long,
        val reason: String,
        override val unloadedLlm: Boolean = false
    ) : BudgetDecision

    data class Rejected(
        override val calculation: BudgetCalculation,
        override val snapshot: MemorySnapshot,
        val reason: BudgetRejectionReason,
        override val unloadedLlm: Boolean = false
    ) : BudgetDecision
}
