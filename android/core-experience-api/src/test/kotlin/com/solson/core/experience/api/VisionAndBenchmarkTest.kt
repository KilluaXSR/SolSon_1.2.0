package com.solson.core.experience.api

import com.solson.core.model.KvCacheType
import com.solson.inference.api.BenchmarkResult
import com.solson.inference.api.GenerationResult
import com.solson.inference.api.ModelLoadResult
import com.solson.inference.api.PerformanceAdvisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionAndBenchmarkTest {

    @Test
    fun `vision evaluator returns BACKEND_NOT_LINKED when mtmd missing`() {
        val eval = VisionCompatibilityEvaluator.evaluate(
            backend = VisionBackend.NONE_LINKED,
            spec = LocalVisionCatalog.SMOLVLM_500M_Q4,
            isModelInstalled = true,
            isProjectorInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 1800L
        )
        assertEquals(VisionCompatibility.BACKEND_NOT_LINKED, eval.compatibility)
        assertEquals(0, eval.maxSafeFrames)
    }

    @Test
    fun `vision evaluator rejects text-only model explicitly`() {
        val eval = VisionCompatibilityEvaluator.evaluate(
            backend = VisionBackend.LLAMA_CPP_MTMD,
            spec = LocalVisionCatalog.SMOLVLM_500M_Q4,
            isModelInstalled = true,
            isProjectorInstalled = true,
            totalRamMb = 8192L,
            taskCeilingMb = 4000L,
            isTextOnlyModelSelected = true
        )
        assertEquals(VisionCompatibility.TEXT_ONLY_MODEL_UNSUPPORTED, eval.compatibility)
        assertEquals(0, eval.maxSafeFrames)
    }

    @Test
    fun `vision evaluator enforces missing mmproj projector`() {
        val eval = VisionCompatibilityEvaluator.evaluate(
            backend = VisionBackend.LLAMA_CPP_MTMD,
            spec = LocalVisionCatalog.SMOLVLM_500M_Q4,
            isModelInstalled = true,
            isProjectorInstalled = false,
            totalRamMb = 6144L,
            taskCeilingMb = 2500L
        )
        assertEquals(VisionCompatibility.PROJECTOR_MISSING, eval.compatibility)
        assertEquals(0, eval.maxSafeFrames)
    }

    @Test
    fun `vision evaluator degrades frame count on tight 4GB RAM and rejects insufficient tier`() {
        val degraded = VisionCompatibilityEvaluator.evaluate(
            backend = VisionBackend.LLAMA_CPP_MTMD,
            spec = LocalVisionCatalog.SMOLVLM_500M_Q4,
            isModelInstalled = true,
            isProjectorInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 800L
        )
        assertEquals(VisionCompatibility.READY, degraded.compatibility)
        assertEquals(2, degraded.maxSafeFrames)
        assertTrue(degraded.maxSafeEdgePx <= 320)

        val rejected = VisionCompatibilityEvaluator.evaluate(
            backend = VisionBackend.LLAMA_CPP_MTMD,
            spec = LocalVisionCatalog.QWEN2_5_VL_3B_Q4,
            isModelInstalled = true,
            isProjectorInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 1400L
        )
        assertEquals(VisionCompatibility.INSUFFICIENT_RAM_TIER, rejected.compatibility)
    }

    @Test
    fun `performance advisor builds bounded sweep candidates`() {
        val candidates = PerformanceAdvisor.buildDefaultCandidates(
            modelPath = "/tmp/model.gguf",
            baseContext = 4096
        )
        assertTrue(candidates.isNotEmpty())
        assertTrue(candidates.all { it.nContext in 512..2048 })
        assertTrue(candidates.all { it.nUbatch <= it.nBatch })
    }

    @Test
    fun `performance advisor enforces RSS ceiling and thermal penalty`() {
        val fastOverBudget = BenchmarkResult(
            success = true,
            promptTokensPerSec = 120f,
            generateTokensPerSec = 18f,
            peakRssMb = 2400L,
            thermalStatusLabel = "none",
            configLabel = "over_ram",
            kvCacheType = KvCacheType.F16
        )
        val stableCool = BenchmarkResult(
            success = true,
            promptTokensPerSec = 95f,
            generateTokensPerSec = 12f,
            peakRssMb = 1250L,
            thermalStatusLabel = "none",
            configLabel = "stable_cool",
            kvCacheType = KvCacheType.Q8_0
        )
        val fastHot = BenchmarkResult(
            success = true,
            promptTokensPerSec = 100f,
            generateTokensPerSec = 14f,
            peakRssMb = 1200L,
            thermalStatusLabel = "severe",
            configLabel = "fast_hot",
            kvCacheType = KvCacheType.Q8_0
        )

        val picked = PerformanceAdvisor.selectBestStableCandidate(
            results = listOf(fastOverBudget, stableCool, fastHot),
            maxSafeRssMb = 1600L
        )
        assertNotNull(picked)
        assertEquals("stable_cool", picked!!.configLabel)

        val noneValid = PerformanceAdvisor.selectBestStableCandidate(
            results = listOf(BenchmarkResult(success = false, error = "oom")),
            maxSafeRssMb = 1600L
        )
        assertNull(noneValid)
    }

    @Test
    fun `inference telemetry and image gen phase contracts surface honest status fields`() {
        val load = ModelLoadResult(
            success = true,
            actualContextSize = 1024,
            actualKvCacheType = "f16"
        )
        assertEquals("f16", load.actualKvCacheType)

        val gen = GenerationResult(
            success = true,
            visibleText = "ok",
            ttftMs = 420L,
            promptTruncated = true,
            droppedPromptTokens = 64
        )
        assertEquals(420L, gen.ttftMs)
        assertTrue(gen.promptTruncated)
        assertEquals(64, gen.droppedPromptTokens)

        val bench = BenchmarkResult(
            success = true,
            rssMb = 980L,
            peakRssMb = 1140L,
            actualKvCacheType = "q8_0"
        )
        assertEquals(980L, bench.rssMb)
        assertEquals(1140L, bench.peakRssMb)
        assertEquals("q8_0", bench.actualKvCacheType)

        assertTrue(ImageGenPhase.entries.contains(ImageGenPhase.DIFFUSING))
    }

    @Test
    fun `vision spec exposes optional sha256 fields and tesseract offline ocr backend`() {
        val spec = LocalVisionCatalog.SMOLVLM_500M_Q4
        assertNull(spec.expectedModelSha256)
        assertNull(spec.expectedProjectorSha256)
        assertTrue(OcrBackendKind.entries.contains(OcrBackendKind.TESSERACT_OFFLINE))
        val cap = OcrCapabilityState(
            backend = OcrBackendKind.TESSERACT_OFFLINE,
            isAvailable = true,
            installedLanguages = listOf("ara", "eng"),
            araInstalled = true,
            engInstalled = true
        )
        assertEquals(listOf("ara", "eng"), cap.installedLanguages)
        assertTrue(cap.isAvailable)
    }
}

