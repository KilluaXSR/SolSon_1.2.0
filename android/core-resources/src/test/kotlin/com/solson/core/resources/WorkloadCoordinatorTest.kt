package com.solson.core.resources

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkloadCoordinatorTest {

    private fun managerWith(snapshots: List<MemorySnapshot>): ResourceBudgetManager {
        var idx = 0
        val provider = MemorySnapshotProvider { label ->
            val snap = snapshots[idx.coerceAtMost(snapshots.lastIndex)]
            idx += 1
            snap.copy(sourceLabel = label)
        }
        return ResourceBudgetManager(provider)
    }

    @Test
    fun `runExclusive returns Busy when another heavy workload holds the lock`() = runTest {
        val manager = managerWith(listOf(MemorySnapshot(availMemMb = 2400L, totalMemMb = 4096L)))
        val coordinator = WorkloadCoordinator(manager)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val firstJob = async {
            coordinator.runExclusive(
                kind = ActiveWorkloadKind.TEXT_INFERENCE,
                requirement = TaskRequirement(taskId = "llm", requiredPeakMb = 500L),
                isLlmLoaded = { false },
                unloadLlm = { true }
            ) {
                started.complete(Unit)
                release.await()
                "first_done"
            }
        }

        started.await()
        assertEquals(ActiveWorkloadKind.TEXT_INFERENCE, coordinator.activeWorkload.value)

        val secondResult = coordinator.runExclusive(
            kind = ActiveWorkloadKind.IMAGE_GENERATION,
            requirement = TaskRequirement(taskId = "img", requiredPeakMb = 500L),
            isLlmLoaded = { false },
            unloadLlm = { true },
            waitIfBusy = false
        ) {
            "should_not_run"
        }

        assertTrue(secondResult is CoordinatedResult.Busy)
        assertEquals(
            ActiveWorkloadKind.TEXT_INFERENCE,
            (secondResult as CoordinatedResult.Busy).currentWorkload
        )

        release.complete(Unit)
        val firstResult = firstJob.await()
        assertTrue(firstResult is CoordinatedResult.Executed)
        assertEquals("first_done", (firstResult as CoordinatedResult.Executed).value)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test
    fun `runExclusive unloads LLM first and re-measures before allowing exclusive task`() = runTest {
        val events = mutableListOf<String>()
        var llmLoaded = true
        val manager = managerWith(
            listOf(
                MemorySnapshot(availMemMb = 1000L, totalMemMb = 4096L),
                MemorySnapshot(availMemMb = 2500L, totalMemMb = 4096L)
            )
        )
        val coordinator = WorkloadCoordinator(manager)

        val result = coordinator.runExclusive(
            kind = ActiveWorkloadKind.IMAGE_GENERATION,
            requirement = TaskRequirement(
                taskId = "imggen",
                requiredPeakMb = 900L,
                requiresExclusiveEngine = true
            ),
            isLlmLoaded = { llmLoaded },
            unloadLlm = {
                events += "unload"
                llmLoaded = false
                true
            }
        ) { decision ->
            events += "execute"
            assertTrue(decision.unloadedLlm)
            assertEquals("post_unload", decision.snapshot.sourceLabel)
            42
        }

        assertEquals(listOf("unload", "execute"), events)
        assertTrue(result is CoordinatedResult.Executed)
        assertEquals(42, (result as CoordinatedResult.Executed).value)
        assertFalse(llmLoaded)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test
    fun `runExclusive returns BudgetRejected and resets workload to IDLE when memory is insufficient`() = runTest {
        val manager = managerWith(listOf(MemorySnapshot(availMemMb = 700L, totalMemMb = 4096L)))
        val coordinator = WorkloadCoordinator(manager)
        var executed = false

        val result = coordinator.runExclusive(
            kind = ActiveWorkloadKind.IMAGE_GENERATION,
            requirement = TaskRequirement(taskId = "heavy_img", requiredPeakMb = 1500L),
            isLlmLoaded = { false },
            unloadLlm = { true }
        ) {
            executed = true
        }

        assertFalse(executed)
        assertTrue(result is CoordinatedResult.BudgetRejected)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test
    fun `runExclusive resets workload to IDLE when block throws an exception`() = runTest {
        val manager = managerWith(listOf(MemorySnapshot(availMemMb = 2400L, totalMemMb = 4096L)))
        val coordinator = WorkloadCoordinator(manager)
        var threw = false

        try {
            coordinator.runExclusive(
                kind = ActiveWorkloadKind.IMAGE_EDIT,
                requirement = TaskRequirement(taskId = "edit", requiredPeakMb = 256L),
                isLlmLoaded = { false },
                unloadLlm = { true }
            ) {
                assertEquals(ActiveWorkloadKind.IMAGE_EDIT, coordinator.activeWorkload.value)
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }

        assertTrue(threw)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test
    fun `runWithBudget executes sequentially and restores IDLE`() = runTest {
        val manager = managerWith(listOf(MemorySnapshot(availMemMb = 2200L, totalMemMb = 4096L)))
        val coordinator = WorkloadCoordinator(manager)

        val result = coordinator.runWithBudget(
            kind = ActiveWorkloadKind.IMAGE_EDIT,
            requirement = TaskRequirement(taskId = "bitmap_edit", requiredPeakMb = 128L),
            isLlmLoaded = { false },
            unloadLlm = { true }
        ) {
            assertEquals(ActiveWorkloadKind.IMAGE_EDIT, coordinator.activeWorkload.value)
            "saved"
        }

        assertTrue(result is CoordinatedResult.Executed)
        assertEquals("saved", (result as CoordinatedResult.Executed).value)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test
    fun `vision inference blocks concurrent OCR extraction until released`() = runTest {
        var llmLoaded = true
        val manager = managerWith(
            listOf(
                MemorySnapshot(availMemMb = 1200L, totalMemMb = 4096L),
                MemorySnapshot(availMemMb = 2400L, totalMemMb = 4096L)
            )
        )
        val coordinator = WorkloadCoordinator(manager)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val visionJob = async {
            coordinator.runExclusive(
                kind = ActiveWorkloadKind.VISION_INFERENCE,
                requirement = TaskRequirement(
                    taskId = "vision_vqa",
                    requiredPeakMb = 900L,
                    requiresExclusiveEngine = true
                ),
                isLlmLoaded = { llmLoaded },
                unloadLlm = {
                    llmLoaded = false
                    true
                }
            ) {
                entered.complete(Unit)
                release.await()
                "vision_ok"
            }
        }

        entered.await()
        assertFalse(llmLoaded)
        assertEquals(ActiveWorkloadKind.VISION_INFERENCE, coordinator.activeWorkload.value)

        val ocrAttempt = coordinator.runExclusive(
            kind = ActiveWorkloadKind.OCR_EXTRACTION,
            requirement = TaskRequirement(taskId = "ocr", requiredPeakMb = 256L),
            isLlmLoaded = { false },
            unloadLlm = { true },
            waitIfBusy = false
        ) {
            "should_not_run"
        }

        assertTrue(ocrAttempt is CoordinatedResult.Busy)
        assertEquals(
            ActiveWorkloadKind.VISION_INFERENCE,
            (ocrAttempt as CoordinatedResult.Busy).currentWorkload
        )

        release.complete(Unit)
        val visionDone = visionJob.await()
        assertTrue(visionDone is CoordinatedResult.Executed)
        assertEquals("vision_ok", (visionDone as CoordinatedResult.Executed).value)
        assertEquals(ActiveWorkloadKind.IDLE, coordinator.activeWorkload.value)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `runWithBudget rejects IDLE workload kind`() = runTest {
        val manager = ResourceBudgetManager(
            snapshotProvider = MemorySnapshotProvider { label ->
                MemorySnapshot(
                    totalMemMb = 4096L,
                    availMemMb = 2500L,
                    thresholdMb = 200L,
                    lowMemory = false,
                    pressureLevel = MemoryPressureLevel.NORMAL,
                    sourceLabel = label
                )
            }
        )
        val coordinator = WorkloadCoordinator(manager)
        coordinator.runWithBudget(
            kind = ActiveWorkloadKind.IDLE,
            requirement = TaskRequirement(taskId = "bad_idle", requiredPeakMb = 128L),
            isLlmLoaded = { false },
            unloadLlm = { true }
        ) {
            "unreachable"
        }
    }
}
