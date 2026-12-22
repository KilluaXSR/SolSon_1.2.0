package com.solson.core.resources

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceBudgetManagerTest {

    private fun managerWith(
        snapshots: List<MemorySnapshot>,
        policy: ResourceBudgetPolicy = ResourceBudgetPolicy()
    ): Pair<ResourceBudgetManager, MutableList<String>> {
        var index = 0
        val capturedLabels = mutableListOf<String>()
        val provider = MemorySnapshotProvider { label ->
            capturedLabels += label
            val snap = snapshots[index.coerceAtMost(snapshots.lastIndex)]
            index += 1
            snap.copy(sourceLabel = label)
        }
        return ResourceBudgetManager(provider, policy) to capturedLabels
    }

    @Test
    fun `classifies device tiers across exact RAM boundaries`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L)))

        assertEquals(DeviceTier.LOW_4GB, manager.classifyDeviceTier(-100L))
        assertEquals(DeviceTier.LOW_4GB, manager.classifyDeviceTier(0L))
        assertEquals(DeviceTier.LOW_4GB, manager.classifyDeviceTier(3072L))
        assertEquals(DeviceTier.LOW_4GB, manager.classifyDeviceTier(4096L))
        assertEquals(DeviceTier.LOW_4GB, manager.classifyDeviceTier(5119L))
        assertEquals(DeviceTier.MID_6GB, manager.classifyDeviceTier(5120L))
        assertEquals(DeviceTier.MID_6GB, manager.classifyDeviceTier(6144L))
        assertEquals(DeviceTier.MID_6GB, manager.classifyDeviceTier(7167L))
        assertEquals(DeviceTier.HIGH_8GB_PLUS, manager.classifyDeviceTier(7168L))
        assertEquals(DeviceTier.HIGH_8GB_PLUS, manager.classifyDeviceTier(8192L))
    }

    @Test
    fun `calculates safe 80 percent ceiling after subtracting largest system reserve term`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 1800L, totalMemMb = 4096L)))

        // Proportional reserve wins: floor(4096 * 0.15) = 614 MB > 512 MB > 200 MB
        val propCalc = manager.calculateBudget(
            MemorySnapshot(
                availMemMb = 1800L,
                totalMemMb = 4096L,
                thresholdMb = 200L,
                processFootprint = ProcessFootprintSnapshot(
                    jvmUsedMb = 120L,
                    nativeHeapAllocatedMb = 300L,
                    vmRssMb = 450L,
                    totalPssMb = 420L
                )
            )
        )
        assertEquals(614L, propCalc.systemReserveMb)
        assertEquals(1186L, propCalc.safeUsableBudgetMb)
        assertEquals(948L, propCalc.taskCeilingMb) // floor(1186 * 0.80), NOT 80% of 4096

        // Minimum reserve floor wins: 512 MB > floor(3072 * 0.15)=460 > 128 MB
        val minCalc = manager.calculateBudget(
            MemorySnapshot(availMemMb = 1200L, totalMemMb = 3072L, thresholdMb = 128L)
        )
        assertEquals(512L, minCalc.systemReserveMb)
        assertEquals(688L, minCalc.safeUsableBudgetMb)
        assertEquals(550L, minCalc.taskCeilingMb)

        // OS threshold wins: 900 MB > 614 MB > 512 MB
        val thresholdCalc = manager.calculateBudget(
            MemorySnapshot(availMemMb = 1500L, totalMemMb = 4096L, thresholdMb = 900L)
        )
        assertEquals(900L, thresholdCalc.systemReserveMb)
        assertEquals(600L, thresholdCalc.safeUsableBudgetMb)
        assertEquals(480L, thresholdCalc.taskCeilingMb)
    }

    @Test
    fun `sanitizes negative values and clamps availMemMb to totalMemMb`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 0L, totalMemMb = 0L)))
        val snapped = manager.captureSnapshot("check")
        assertEquals(0L, snapped.availMemMb)

        val clamped = MemorySnapshot(
            availMemMb = 9999L,
            totalMemMb = 4096L,
            thresholdMb = -50L,
            processFootprint = ProcessFootprintSnapshot(
                jvmUsedMb = -1L,
                nativeHeapAllocatedMb = -2L,
                vmRssMb = -3L,
                totalPssMb = -4L
            ),
            capturedAtEpochMs = -10L
        ).sanitized()

        assertEquals(4096L, clamped.availMemMb)
        assertEquals(0L, clamped.thresholdMb)
        assertEquals(0L, clamped.capturedAtEpochMs)
        assertEquals(0L, clamped.processFootprint.jvmUsedMb)
        assertEquals(0L, clamped.processFootprint.nativeHeapAllocatedMb)
        assertEquals(0L, clamped.processFootprint.vmRssMb)
        assertEquals(0L, clamped.processFootprint.totalPssMb)

        val zeroTotal = MemorySnapshot(availMemMb = 2048L, totalMemMb = 0L).sanitized()
        assertEquals(0L, zeroTotal.totalMemMb)
        assertEquals(0L, zeroTotal.availMemMb)

        val negativeTotal = MemorySnapshot(availMemMb = 2048L, totalMemMb = -512L).sanitized()
        assertEquals(0L, negativeTotal.totalMemMb)
        assertEquals(0L, negativeTotal.availMemMb)

        val zeroTotalCalc = manager.calculateBudget(MemorySnapshot(availMemMb = 2048L, totalMemMb = -512L))
        assertEquals(0L, zeroTotalCalc.safeUsableBudgetMb)
        assertEquals(0L, zeroTotalCalc.taskCeilingMb)
    }

    @Test
    fun `policy enforces ratio and reserve boundaries`() {
        val maxAllowed = ResourceBudgetPolicy(
            maxBudgetRatio = 0.80,
            systemReserveRatio = 0.0,
            minSystemReserveMb = 0L
        )
        assertEquals(0.80, maxAllowed.maxBudgetRatio, 0.0)
        assertEquals(0.0, maxAllowed.systemReserveRatio, 0.0)
        assertEquals(0L, maxAllowed.minSystemReserveMb)

        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(maxBudgetRatio = 0.81) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(maxBudgetRatio = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(maxBudgetRatio = -0.1) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(maxBudgetRatio = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(maxBudgetRatio = Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(systemReserveRatio = -0.01) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(systemReserveRatio = 0.91) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(systemReserveRatio = Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { ResourceBudgetPolicy(minSystemReserveMb = -1L) }
    }

    @Test
    fun `evaluates ceiling boundaries, invalid requirements, lowMemory, and critical pressure`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 1800L, totalMemMb = 4096L)))
        // reserve=614, usable=1186, ceiling=948
        val healthy = MemorySnapshot(availMemMb = 1800L, totalMemMb = 4096L, thresholdMb = 200L)

        val exactFit = manager.evaluate(healthy, TaskRequirement("t1", requiredPeakMb = 948L))
        assertTrue(exactFit is BudgetDecision.Allowed)

        val oneOver = manager.evaluate(healthy, TaskRequirement("t2", requiredPeakMb = 949L))
        assertTrue(oneOver is BudgetDecision.Rejected)
        assertEquals(BudgetRejectionReason.EXCEEDS_SAFE_CEILING, (oneOver as BudgetDecision.Rejected).reason)

        val invalidZero = manager.evaluate(healthy, TaskRequirement("t3", requiredPeakMb = 0L))
        assertEquals(BudgetRejectionReason.INVALID_REQUIREMENT, (invalidZero as BudgetDecision.Rejected).reason)

        val invalidNeg = manager.evaluate(healthy, TaskRequirement("t4", requiredPeakMb = -10L))
        assertEquals(BudgetRejectionReason.INVALID_REQUIREMENT, (invalidNeg as BudgetDecision.Rejected).reason)

        val lowMem = manager.evaluate(
            healthy.copy(lowMemory = true),
            TaskRequirement("t5", requiredPeakMb = 100L)
        )
        assertEquals(BudgetRejectionReason.LOW_MEMORY_FLAG, (lowMem as BudgetDecision.Rejected).reason)

        val critical = manager.evaluate(
            healthy.copy(pressureLevel = MemoryPressureLevel.RUNNING_CRITICAL),
            TaskRequirement("t6", requiredPeakMb = 100L, degradedPeakMb = 50L)
        )
        assertEquals(BudgetRejectionReason.CRITICAL_PRESSURE, (critical as BudgetDecision.Rejected).reason)

        val zeroUsable = manager.evaluate(
            MemorySnapshot(availMemMb = 614L, totalMemMb = 4096L),
            TaskRequirement("t7", requiredPeakMb = 64L)
        )
        assertEquals(BudgetRejectionReason.ZERO_USABLE_BUDGET, (zeroUsable as BudgetDecision.Rejected).reason)
    }

    @Test
    fun `falls back to degraded params under safe limit or moderate pressure, ignores UI_HIDDEN`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 1800L, totalMemMb = 4096L)))
        val base = MemorySnapshot(availMemMb = 1800L, totalMemMb = 4096L) // ceiling = 948

        val uiHidden = manager.evaluate(
            base.copy(pressureLevel = MemoryPressureLevel.UI_HIDDEN),
            TaskRequirement("uih", requiredPeakMb = 500L, degradedPeakMb = 250L)
        )
        assertTrue(uiHidden is BudgetDecision.Allowed)

        val degradedOnCeiling = manager.evaluate(
            base,
            TaskRequirement("deg1", requiredPeakMb = 1100L, degradedPeakMb = 700L)
        )
        assertTrue(degradedOnCeiling is BudgetDecision.AllowedDegraded)
        assertEquals(700L, (degradedOnCeiling as BudgetDecision.AllowedDegraded).targetPeakMb)
        assertEquals("safe_ceiling_limit", degradedOnCeiling.reason)

        val rejectedDegraded = manager.evaluate(
            base,
            TaskRequirement("deg2", requiredPeakMb = 1200L, degradedPeakMb = 950L)
        )
        assertEquals(
            BudgetRejectionReason.EXCEEDS_DEGRADED_CEILING,
            (rejectedDegraded as BudgetDecision.Rejected).reason
        )

        val degradedOnPressure = manager.evaluate(
            base.copy(pressureLevel = MemoryPressureLevel.RUNNING_LOW),
            TaskRequirement("deg3", requiredPeakMb = 600L, degradedPeakMb = 300L)
        )
        assertTrue(degradedOnPressure is BudgetDecision.AllowedDegraded)
        assertEquals(300L, (degradedOnPressure as BudgetDecision.AllowedDegraded).targetPeakMb)
        assertEquals("memory_pressure_running_low", degradedOnPressure.reason)

        // degradedPeakMb >= requiredPeakMb is ignored as invalid fallback
        val ignoredDegraded = manager.evaluate(
            base,
            TaskRequirement("deg4", requiredPeakMb = 1100L, degradedPeakMb = 1100L)
        )
        assertEquals(
            BudgetRejectionReason.EXCEEDS_SAFE_CEILING,
            (ignoredDegraded as BudgetDecision.Rejected).reason
        )
    }

    @Test
    fun `evaluateAfterUnloadIfNeeded unloads first and re-measures without double counting`() = runTest {
        val preUnload = MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L) // ceiling = 308
        val postUnloadInsufficient = MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L) // still 308
        val (managerNoGain, labelsNoGain) = managerWith(listOf(preUnload, postUnloadInsufficient))

        var unloadCalls = 0
        val stillRejected = managerNoGain.evaluateAfterUnloadIfNeeded(
            requirement = TaskRequirement("img", requiredPeakMb = 500L, requiresExclusiveEngine = true),
            isLlmLoaded = { true },
            unloadLlm = {
                unloadCalls += 1
                true
            }
        )
        assertEquals(1, unloadCalls)
        assertEquals(listOf("preflight", "post_unload"), labelsNoGain)
        assertTrue(stillRejected is BudgetDecision.Rejected)
        assertTrue(stillRejected.unloadedLlm)
        assertEquals(BudgetRejectionReason.EXCEEDS_SAFE_CEILING, (stillRejected as BudgetDecision.Rejected).reason)

        val postUnloadHealthy = MemorySnapshot(availMemMb = 1700L, totalMemMb = 4096L) // ceiling = 868
        val (managerGain, labelsGain) = managerWith(listOf(preUnload, postUnloadHealthy))
        val allowedAfterUnload = managerGain.evaluateAfterUnloadIfNeeded(
            requirement = TaskRequirement("img", requiredPeakMb = 700L, requiresExclusiveEngine = false),
            isLlmLoaded = { true },
            unloadLlm = { true },
            allowUnloadOnPressure = true
        )
        assertEquals(listOf("preflight", "post_unload"), labelsGain)
        assertTrue(allowedAfterUnload is BudgetDecision.Allowed)
        assertTrue(allowedAfterUnload.unloadedLlm)
        assertEquals("post_unload", allowedAfterUnload.snapshot.sourceLabel)
    }

    @Test
    fun `evaluateAfterUnloadIfNeeded handles unload failure, critical pressure, and disabled unload`() = runTest {
        val tight = MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L)
        val (managerFail, _) = managerWith(listOf(tight, tight))

        val failedUnload = managerFail.evaluateAfterUnloadIfNeeded(
            requirement = TaskRequirement("img", requiredPeakMb = 700L, requiresExclusiveEngine = true),
            isLlmLoaded = { true },
            unloadLlm = { false }
        )
        assertEquals(BudgetRejectionReason.UNLOAD_FAILED, (failedUnload as BudgetDecision.Rejected).reason)
        assertFalse(failedUnload.unloadedLlm)

        var criticalUnloadCalls = 0
        val (managerCritical, _) = managerWith(
            listOf(tight.copy(pressureLevel = MemoryPressureLevel.RUNNING_CRITICAL))
        )
        val criticalDecision = managerCritical.evaluateAfterUnloadIfNeeded(
            requirement = TaskRequirement("img", requiredPeakMb = 200L),
            isLlmLoaded = { true },
            unloadLlm = {
                criticalUnloadCalls += 1
                true
            }
        )
        assertEquals(0, criticalUnloadCalls)
        assertEquals(BudgetRejectionReason.CRITICAL_PRESSURE, (criticalDecision as BudgetDecision.Rejected).reason)

        var disabledUnloadCalls = 0
        val (managerDisabled, _) = managerWith(listOf(tight))
        val disabledDecision = managerDisabled.evaluateAfterUnloadIfNeeded(
            requirement = TaskRequirement("img", requiredPeakMb = 700L),
            isLlmLoaded = { true },
            unloadLlm = {
                disabledUnloadCalls += 1
                true
            },
            allowUnloadOnPressure = false
        )
        assertEquals(0, disabledUnloadCalls)
        assertEquals(BudgetRejectionReason.EXCEEDS_SAFE_CEILING, (disabledDecision as BudgetDecision.Rejected).reason)
    }

    @Test
    fun `estimateLlmWorkingPeakMb scales monotonically and clamps small inputs`() {
        val (manager, _) = managerWith(listOf(MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L)))
        val floorEst = manager.estimateLlmWorkingPeakMb(fileSizeMb = -5L, nContext = 64, nBatch = 8)
        assertEquals(128L, floorEst)

        val small = manager.estimateLlmWorkingPeakMb(fileSizeMb = 400L, nContext = 2048, nBatch = 256)
        val larger = manager.estimateLlmWorkingPeakMb(fileSizeMb = 800L, nContext = 4096, nBatch = 512)
        assertEquals(436L, small) // floor(400*0.65)=260 + 2048/32=64 + 96+256/16=112
        assertTrue(larger > small)
    }
}
