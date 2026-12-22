package com.solson.core.resources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimMemoryClassifierTest {

    @Test
    fun `classifies all recognized Android trim memory constants accurately`() {
        assertEquals(MemoryPressureLevel.RUNNING_MODERATE, TrimMemoryClassifier.classify(5))
        assertEquals(MemoryPressureLevel.RUNNING_LOW, TrimMemoryClassifier.classify(10))
        assertEquals(MemoryPressureLevel.RUNNING_CRITICAL, TrimMemoryClassifier.classify(15))
        assertEquals(MemoryPressureLevel.UI_HIDDEN, TrimMemoryClassifier.classify(20))
        assertEquals(MemoryPressureLevel.BACKGROUND, TrimMemoryClassifier.classify(40))
        assertEquals(MemoryPressureLevel.BACKGROUND_MODERATE, TrimMemoryClassifier.classify(60))
        assertEquals(MemoryPressureLevel.BACKGROUND_COMPLETE, TrimMemoryClassifier.classify(80))
    }

    @Test
    fun `treats UI_HIDDEN 20 as non-pressure despite higher numeric value than RUNNING_CRITICAL 15`() {
        val uiHidden = TrimMemoryClassifier.classify(TrimMemoryClassifier.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(MemoryPressureLevel.UI_HIDDEN, uiHidden)
        assertFalse(uiHidden.isMemoryPressure)
        assertFalse(uiHidden.shouldPreferDegradedParams)
        assertFalse(uiHidden.shouldTrimIdleModel)
        assertFalse(uiHidden.shouldRejectNewHeavyTask)
        assertFalse(uiHidden.shouldAbortActiveGeneration)

        val runningCritical = TrimMemoryClassifier.classify(TrimMemoryClassifier.TRIM_MEMORY_RUNNING_CRITICAL)
        assertTrue(runningCritical.isMemoryPressure)
        assertTrue(runningCritical.shouldPreferDegradedParams)
        assertTrue(runningCritical.shouldTrimIdleModel)
        assertTrue(runningCritical.shouldRejectNewHeavyTask)
        assertTrue(runningCritical.shouldAbortActiveGeneration)
    }

    @Test
    fun `maps unknown, negative, and boundary integer values deterministically to UNKNOWN`() {
        val unrecognized = listOf(
            Int.MIN_VALUE,
            -1,
            0,
            4,
            6,
            9,
            11,
            14,
            16,
            19,
            21,
            39,
            41,
            59,
            61,
            79,
            81,
            999,
            Int.MAX_VALUE
        )
        for (code in unrecognized) {
            val classified = TrimMemoryClassifier.classify(code)
            assertEquals("Expected UNKNOWN for code=$code", MemoryPressureLevel.UNKNOWN, classified)
            assertFalse(classified.isMemoryPressure)
            assertFalse(classified.shouldPreferDegradedParams)
            assertFalse(classified.shouldTrimIdleModel)
            assertFalse(classified.shouldRejectNewHeavyTask)
            assertFalse(classified.shouldAbortActiveGeneration)
        }
    }

    @Test
    fun `verifies decision flags match severity across all pressure levels`() {
        val runningModerate = MemoryPressureLevel.RUNNING_MODERATE
        assertTrue(runningModerate.isMemoryPressure)
        assertTrue(runningModerate.shouldPreferDegradedParams)
        assertFalse(runningModerate.shouldTrimIdleModel)
        assertFalse(runningModerate.shouldRejectNewHeavyTask)
        assertFalse(runningModerate.shouldAbortActiveGeneration)

        val runningLow = MemoryPressureLevel.RUNNING_LOW
        assertTrue(runningLow.isMemoryPressure)
        assertTrue(runningLow.shouldPreferDegradedParams)
        assertTrue(runningLow.shouldTrimIdleModel)
        assertFalse(runningLow.shouldRejectNewHeavyTask)
        assertFalse(runningLow.shouldAbortActiveGeneration)

        val background = MemoryPressureLevel.BACKGROUND
        assertTrue(background.isMemoryPressure)
        assertTrue(background.shouldPreferDegradedParams)
        assertFalse(background.shouldTrimIdleModel)
        assertFalse(background.shouldRejectNewHeavyTask)
        assertFalse(background.shouldAbortActiveGeneration)

        val bgModerate = MemoryPressureLevel.BACKGROUND_MODERATE
        assertTrue(bgModerate.isMemoryPressure)
        assertTrue(bgModerate.shouldPreferDegradedParams)
        assertTrue(bgModerate.shouldTrimIdleModel)
        assertTrue(bgModerate.shouldRejectNewHeavyTask)
        assertFalse(bgModerate.shouldAbortActiveGeneration)

        val bgComplete = MemoryPressureLevel.BACKGROUND_COMPLETE
        assertTrue(bgComplete.isMemoryPressure)
        assertTrue(bgComplete.shouldPreferDegradedParams)
        assertTrue(bgComplete.shouldTrimIdleModel)
        assertTrue(bgComplete.shouldRejectNewHeavyTask)
        assertTrue(bgComplete.shouldAbortActiveGeneration)
    }

    @Test
    fun `equal severity ranks share identical protection flags`() {
        val grouped = MemoryPressureLevel.entries.groupBy { it.severityRank }
        for ((rank, levels) in grouped) {
            val expected = levels.first()
            for (level in levels) {
                assertEquals("rank=$rank isMemoryPressure mismatch for $level", expected.isMemoryPressure, level.isMemoryPressure)
                assertEquals("rank=$rank shouldPreferDegradedParams mismatch for $level", expected.shouldPreferDegradedParams, level.shouldPreferDegradedParams)
                assertEquals("rank=$rank shouldTrimIdleModel mismatch for $level", expected.shouldTrimIdleModel, level.shouldTrimIdleModel)
                assertEquals("rank=$rank shouldRejectNewHeavyTask mismatch for $level", expected.shouldRejectNewHeavyTask, level.shouldRejectNewHeavyTask)
                assertEquals("rank=$rank shouldAbortActiveGeneration mismatch for $level", expected.shouldAbortActiveGeneration, level.shouldAbortActiveGeneration)
            }
        }
    }

    @Test
    fun `higher severity ranks preserve all protection flags of lower pressure ranks`() {
        for (lower in MemoryPressureLevel.entries) {
            for (higher in MemoryPressureLevel.entries) {
                if (lower.isMemoryPressure && higher.severityRank > lower.severityRank) {
                    if (lower.isMemoryPressure) assertTrue(higher.isMemoryPressure)
                    if (lower.shouldPreferDegradedParams) assertTrue(higher.shouldPreferDegradedParams)
                    if (lower.shouldTrimIdleModel) assertTrue(higher.shouldTrimIdleModel)
                    if (lower.shouldRejectNewHeavyTask) assertTrue(higher.shouldRejectNewHeavyTask)
                    if (lower.shouldAbortActiveGeneration) assertTrue(higher.shouldAbortActiveGeneration)
                }
            }
        }
    }

    @Test
    fun `nextActiveLevel enforces no-op UNKNOWN and NONE, protects active pressure from UI_HIDDEN, and never downgrades`() {
        for (current in MemoryPressureLevel.entries) {
            assertEquals(current, MemoryPressureLevel.nextActiveLevel(current, MemoryPressureLevel.UNKNOWN))
            assertEquals(current, MemoryPressureLevel.nextActiveLevel(current, MemoryPressureLevel.NONE))

            for (incoming in MemoryPressureLevel.entries) {
                if (incoming == MemoryPressureLevel.UNKNOWN || incoming == MemoryPressureLevel.NONE) continue
                val expected = if (incoming.severityRank > current.severityRank) incoming else current
                assertEquals(
                    "Transition $current -> $incoming",
                    expected,
                    MemoryPressureLevel.nextActiveLevel(current, incoming)
                )
            }

            if (current.isMemoryPressure) {
                assertEquals(current, MemoryPressureLevel.nextActiveLevel(current, MemoryPressureLevel.UI_HIDDEN))
            }
        }
        assertEquals(
            MemoryPressureLevel.UI_HIDDEN,
            MemoryPressureLevel.nextActiveLevel(MemoryPressureLevel.NONE, MemoryPressureLevel.UI_HIDDEN)
        )
    }
}
