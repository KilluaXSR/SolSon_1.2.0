package com.solson.core.resources

import kotlin.math.floor

/**
 * Adaptive pre-flight and lifecycle resource budget gate.
 *
 * Key design guarantees:
 * 1. Computes a preventive ceiling of <= 80% of the *safe usable budget* AFTER
 *    subtracting system reserve (NEVER 80% of total RAM).
 * 2. NEVER adds an estimated LLM model size to [MemorySnapshot.availMemMb] prior
 *    to unloading, avoiding double counting. When unloading is required, it
 *    unloads FIRST, captures a brand new [MemorySnapshot], and evaluates solely
 *    against that fresh reading.
 * 3. Keeps RSS, PSS, native heap, and JVM heap strictly separated; overlapping
 *    process metrics are never summed into budget availability.
 * 4. Uses semantic [MemoryPressureLevel] classification instead of comparing raw
 *    Android trim integers with >=.
 */
class ResourceBudgetManager(
    private val snapshotProvider: MemorySnapshotProvider,
    val policy: ResourceBudgetPolicy = ResourceBudgetPolicy()
) {

    fun captureSnapshot(sourceLabel: String = "system"): MemorySnapshot =
        snapshotProvider.capture(sourceLabel).sanitized()

    fun classifyDeviceTier(totalMemMb: Long): DeviceTier {
        val safeTotal = totalMemMb.coerceAtLeast(0L)
        return when {
            safeTotal < 5120L -> DeviceTier.LOW_4GB
            safeTotal < 7168L -> DeviceTier.MID_6GB
            else -> DeviceTier.HIGH_8GB_PLUS
        }
    }

    fun calculateBudget(snapshot: MemorySnapshot): BudgetCalculation {
        val clean = snapshot.sanitized()
        val proportionalReserveMb = floor(clean.totalMemMb * policy.systemReserveRatio).toLong()
        val systemReserveMb = maxOf(
            clean.thresholdMb,
            proportionalReserveMb,
            policy.minSystemReserveMb
        )
        val safeUsableBudgetMb = (clean.availMemMb - systemReserveMb).coerceAtLeast(0L)
        val taskCeilingMb = floor(safeUsableBudgetMb * policy.maxBudgetRatio).toLong()

        return BudgetCalculation(
            deviceTier = classifyDeviceTier(clean.totalMemMb),
            totalMemMb = clean.totalMemMb,
            availMemMb = clean.availMemMb,
            systemReserveMb = systemReserveMb,
            safeUsableBudgetMb = safeUsableBudgetMb,
            taskCeilingMb = taskCeilingMb,
            maxBudgetRatio = policy.maxBudgetRatio
        )
    }

    fun evaluate(
        snapshot: MemorySnapshot,
        requirement: TaskRequirement,
        unloadedLlm: Boolean = false
    ): BudgetDecision {
        val clean = snapshot.sanitized()
        val calculation = calculateBudget(clean)

        if (requirement.requiredPeakMb <= 0L) {
            return BudgetDecision.Rejected(
                calculation = calculation,
                snapshot = clean,
                reason = BudgetRejectionReason.INVALID_REQUIREMENT,
                unloadedLlm = unloadedLlm
            )
        }

        if (clean.lowMemory) {
            return BudgetDecision.Rejected(
                calculation = calculation,
                snapshot = clean,
                reason = BudgetRejectionReason.LOW_MEMORY_FLAG,
                unloadedLlm = unloadedLlm
            )
        }

        if (clean.pressureLevel.shouldRejectNewHeavyTask) {
            return BudgetDecision.Rejected(
                calculation = calculation,
                snapshot = clean,
                reason = BudgetRejectionReason.CRITICAL_PRESSURE,
                unloadedLlm = unloadedLlm
            )
        }

        if (calculation.safeUsableBudgetMb <= 0L || calculation.taskCeilingMb <= 0L) {
            return BudgetDecision.Rejected(
                calculation = calculation,
                snapshot = clean,
                reason = BudgetRejectionReason.ZERO_USABLE_BUDGET,
                unloadedLlm = unloadedLlm
            )
        }

        val degradedPeak = requirement.degradedPeakMb?.takeIf { it > 0L && it < requirement.requiredPeakMb }

        if (clean.pressureLevel.shouldPreferDegradedParams && degradedPeak != null) {
            return if (degradedPeak <= calculation.taskCeilingMb) {
                BudgetDecision.AllowedDegraded(
                    calculation = calculation,
                    snapshot = clean,
                    targetPeakMb = degradedPeak,
                    reason = "memory_pressure_${clean.pressureLevel.name.lowercase()}",
                    unloadedLlm = unloadedLlm
                )
            } else {
                BudgetDecision.Rejected(
                    calculation = calculation,
                    snapshot = clean,
                    reason = BudgetRejectionReason.EXCEEDS_DEGRADED_CEILING,
                    unloadedLlm = unloadedLlm
                )
            }
        }

        if (requirement.requiredPeakMb <= calculation.taskCeilingMb) {
            return BudgetDecision.Allowed(
                calculation = calculation,
                snapshot = clean,
                unloadedLlm = unloadedLlm
            )
        }

        if (degradedPeak != null) {
            return if (degradedPeak <= calculation.taskCeilingMb) {
                BudgetDecision.AllowedDegraded(
                    calculation = calculation,
                    snapshot = clean,
                    targetPeakMb = degradedPeak,
                    reason = "safe_ceiling_limit",
                    unloadedLlm = unloadedLlm
                )
            } else {
                BudgetDecision.Rejected(
                    calculation = calculation,
                    snapshot = clean,
                    reason = BudgetRejectionReason.EXCEEDS_DEGRADED_CEILING,
                    unloadedLlm = unloadedLlm
                )
            }
        }

        return BudgetDecision.Rejected(
            calculation = calculation,
            snapshot = clean,
            reason = BudgetRejectionReason.EXCEEDS_SAFE_CEILING,
            unloadedLlm = unloadedLlm
        )
    }

    /**
     * Evaluates a heavy task with strict unload-first, re-measure-second ordering.
     *
     * Does NOT estimate or add reclaimed LLM bytes to [MemorySnapshot.availMemMb].
     * When [TaskRequirement.requiresExclusiveEngine] is true (or when
     * [allowUnloadOnPressure] is true and the initial reading is insufficient),
     * [unloadLlm] runs FIRST, then a brand new [MemorySnapshot] is captured and
     * used exclusively for the final [BudgetDecision].
     */
    suspend fun evaluateAfterUnloadIfNeeded(
        requirement: TaskRequirement,
        isLlmLoaded: () -> Boolean,
        unloadLlm: suspend () -> Boolean,
        allowUnloadOnPressure: Boolean = true
    ): BudgetDecision {
        val initialSnapshot = captureSnapshot(sourceLabel = "preflight")
        val llmCurrentlyLoaded = isLlmLoaded()

        if (requirement.requiresExclusiveEngine && llmCurrentlyLoaded) {
            val unloaded = unloadLlm()
            val postUnloadSnapshot = captureSnapshot(sourceLabel = "post_unload")
            if (!unloaded) {
                return BudgetDecision.Rejected(
                    calculation = calculateBudget(postUnloadSnapshot),
                    snapshot = postUnloadSnapshot,
                    reason = BudgetRejectionReason.UNLOAD_FAILED,
                    unloadedLlm = false
                )
            }
            return evaluate(
                snapshot = postUnloadSnapshot,
                requirement = requirement,
                unloadedLlm = true
            )
        }

        val initialDecision = evaluate(initialSnapshot, requirement, unloadedLlm = false)
        val shouldTryUnload = allowUnloadOnPressure &&
            llmCurrentlyLoaded &&
            initialDecision is BudgetDecision.Rejected &&
            initialDecision.reason in UNLOADABLE_REJECTION_REASONS

        if (!shouldTryUnload) {
            return initialDecision
        }

        val unloaded = unloadLlm()
        val postUnloadSnapshot = captureSnapshot(sourceLabel = "post_unload")
        if (!unloaded) {
            return BudgetDecision.Rejected(
                calculation = calculateBudget(postUnloadSnapshot),
                snapshot = postUnloadSnapshot,
                reason = BudgetRejectionReason.UNLOAD_FAILED,
                unloadedLlm = false
            )
        }
        return evaluate(
            snapshot = postUnloadSnapshot,
            requirement = requirement,
            unloadedLlm = true
        )
    }

    /**
     * Conservative working-set estimator for llama.cpp GGUF loading.
     * Because weights are memory-mapped (mmap), pages can be reclaimed by the kernel;
     * this estimate accounts for a conservative active working portion plus KV cache
     * and compute buffers without assuming the entire file is pinned in anon RAM.
     */
    fun estimateLlmWorkingPeakMb(
        fileSizeMb: Long,
        nContext: Int,
        nBatch: Int
    ): Long {
        val safeFileMb = fileSizeMb.coerceAtLeast(0L)
        val safeCtx = nContext.coerceAtLeast(256)
        val safeBatch = nBatch.coerceAtLeast(32)
        val activeWeightsMb = floor(safeFileMb * 0.65).toLong()
        val kvApproxMb = (safeCtx / 32L).coerceAtLeast(16L)
        val computeBuffersMb = (96L + (safeBatch / 16L)).coerceAtLeast(96L)
        return (activeWeightsMb + kvApproxMb + computeBuffersMb).coerceAtLeast(128L)
    }

    private companion object {
        val UNLOADABLE_REJECTION_REASONS = setOf(
            BudgetRejectionReason.ZERO_USABLE_BUDGET,
            BudgetRejectionReason.EXCEEDS_SAFE_CEILING,
            BudgetRejectionReason.EXCEEDS_DEGRADED_CEILING,
            BudgetRejectionReason.LOW_MEMORY_FLAG
        )
    }
}
