package com.solson.core.experience.api

import com.solson.core.model.AppVisualSystem
import com.solson.inference.api.GenerationPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceContractsTest {

    @Test
    fun `chatState isBusy reflects progress state accurately`() {
        assertFalse(ExperienceChatState().isBusy)
        assertTrue(ExperienceChatState(progress = ExperienceProgressState.SearchingWeb).isBusy)
        assertTrue(ExperienceChatState(progress = ExperienceProgressState.LoadingModel).isBusy)
        assertTrue(
            ExperienceChatState(
                progress = ExperienceProgressState.RunningInference(GenerationPhase.GENERATING, 42)
            ).isBusy
        )
    }

    @Test
    fun `settings snapshot defaults to FIBER and exposes no raw API key field`() {
        val snapshot = ExperienceSettingsSnapshot()
        assertEquals(AppVisualSystem.FIBER, snapshot.visualSystem)
        assertFalse(snapshot.braveSearchConfigured)
        val fieldNames = ExperienceSettingsSnapshot::class.java.declaredFields.map { it.name }
        assertFalse(fieldNames.any { it.contains("apiKey", ignoreCase = true) })
    }

    @Test
    fun `markdown parser splits headings, prose, lists, and fenced code blocks`() {
        val sample = """
            # Overview
            Here is a concise explanation.
            - First point
            2. Second step

            ```kotlin
            val state = trimState.get()
            if (state.pending == null) return
            ```
        """.trimIndent()

        val blocks = LightweightMarkdownParser.parse(sample)
        assertEquals(5, blocks.size)
        assertEquals(MessageBlock.Heading(1, "Overview"), blocks[0])
        assertEquals(MessageBlock.Paragraph("Here is a concise explanation."), blocks[1])
        assertEquals(MessageBlock.BulletItem("First point", "•"), blocks[2])
        assertEquals(MessageBlock.BulletItem("Second step", "2."), blocks[3])
        assertEquals(
            MessageBlock.CodeBlock(
                language = "kotlin",
                code = "val state = trimState.get()\nif (state.pending == null) return",
                closed = true
            ),
            blocks[4]
        )
    }

    @Test
    fun `markdown parser handles unclosed streaming code fence cleanly`() {
        val partial = "Intro line\n```python\nprint('hi')"
        val blocks = LightweightMarkdownParser.parse(partial)
        assertEquals(2, blocks.size)
        assertEquals(MessageBlock.Paragraph("Intro line"), blocks[0])
        assertEquals(
            MessageBlock.CodeBlock(language = "python", code = "print('hi')", closed = false),
            blocks[1]
        )
    }

    @Test
    fun `markdown parser preserves Arabic text alongside LTR fenced code`() {
        val arabic = "هذا شرح مختصر:\n```kotlin\nval x = 1\n```"
        val blocks = LightweightMarkdownParser.parse(arabic)
        assertEquals(2, blocks.size)
        assertEquals(MessageBlock.Paragraph("هذا شرح مختصر:"), blocks[0])
        assertEquals(MessageBlock.CodeBlock("kotlin", "val x = 1", true), blocks[1])
    }

    @Test
    fun `inline markdown parser parses bold, italic, code, and safe links only`() {
        val input = "Use **local** *mode* with `mmap`, see [Docs](https://example.com) and [Bad](javascript:alert(1))."
        val segs = LightweightMarkdownParser.parseInline(input)
        assertTrue(segs.contains(InlineSegment.Bold("local")))
        assertTrue(segs.contains(InlineSegment.Italic("mode")))
        assertTrue(segs.contains(InlineSegment.Code("mmap")))
        assertTrue(segs.contains(InlineSegment.Link("Docs", "https://example.com")))
        assertFalse(segs.any { it is InlineSegment.Link && it.url.startsWith("javascript:") })
    }

    @Test
    fun `image edit params accurately detect modifications`() {
        val clean = ImageEditParams()
        assertFalse(clean.isModified)
        assertTrue(clean.copy(brightness = 0.2f).isModified)
        assertTrue(clean.copy(preset = ImageEditPreset.TITANIUM_MONO).isModified)
        assertTrue(clean.copy(rotationQuarterTurns = 1).isModified)
        assertFalse(clean.copy(rotationQuarterTurns = 4).isModified)
    }

    @Test
    fun `image gen compatibility evaluator gates missing backend, missing weights, and 4GB RAM honestly`() {
        val bkTiny = LocalImageGenCatalog.byId(ImageGenModelId.BK_SDM_TINY_INT8)
        val sdxl = LocalImageGenCatalog.byId(ImageGenModelId.SDXL_TURBO_Q4)

        val unlinked = ImageGenCompatibilityEvaluator.evaluate(
            backend = ImageGenRuntimeBackend.NONE_LINKED,
            spec = bkTiny,
            isModelInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 1600L
        )
        assertEquals(ImageGenCompatibility.BACKEND_NOT_LINKED, unlinked.compatibility)

        val notInstalled = ImageGenCompatibilityEvaluator.evaluate(
            backend = ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP,
            spec = bkTiny,
            isModelInstalled = false,
            totalRamMb = 4096L,
            taskCeilingMb = 1600L
        )
        assertEquals(ImageGenCompatibility.MODEL_NOT_INSTALLED, notInstalled.compatibility)

        val sdxlOn4Gb = ImageGenCompatibilityEvaluator.evaluate(
            backend = ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP,
            spec = sdxl,
            isModelInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 2000L
        )
        assertEquals(ImageGenCompatibility.UNSUPPORTED_RAM, sdxlOn4Gb.compatibility)
        assertEquals(0, sdxlOn4Gb.maxSafeDimensionPx)

        val degraded = ImageGenCompatibilityEvaluator.evaluate(
            backend = ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP,
            spec = bkTiny,
            isModelInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 1000L
        )
        assertEquals(ImageGenCompatibility.LIMITED_RESOLUTION_ONLY, degraded.compatibility)
        assertEquals(384, degraded.maxSafeDimensionPx)

        val compatible = ImageGenCompatibilityEvaluator.evaluate(
            backend = ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP,
            spec = bkTiny,
            isModelInstalled = true,
            totalRamMb = 4096L,
            taskCeilingMb = 1300L
        )
        assertEquals(ImageGenCompatibility.COMPATIBLE, compatible.compatibility)
        assertEquals(384, compatible.maxSafeDimensionPx)
    }

    @Test
    fun `image gen state canGenerateNow requires linked backend, compatible model, and idle phase`() {
        assertFalse(ImageGenState().canGenerateNow)
        val ready = ImageGenState(
            backend = ImageGenRuntimeBackend.STABLE_DIFFUSION_CPP,
            compatibility = ImageGenCompatibility.COMPATIBLE,
            phase = ImageGenPhase.IDLE
        )
        assertTrue(ready.canGenerateNow)
        assertFalse(ready.copy(phase = ImageGenPhase.DIFFUSING).canGenerateNow)
        assertFalse(ready.copy(compatibility = ImageGenCompatibility.UNSUPPORTED_RAM).canGenerateNow)
        assertFalse(ready.copy(backend = ImageGenRuntimeBackend.NONE_LINKED).canGenerateNow)
    }

    @Test
    fun `speech error mapper maps standard Android SpeechRecognizer codes accurately`() {
        assertEquals(VoiceErrorKind.PERMISSION_DENIED, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(VoiceErrorKind.AUDIO_ERROR, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_AUDIO))
        assertEquals(VoiceErrorKind.NO_MATCH, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_NO_MATCH))
        assertEquals(VoiceErrorKind.NO_MATCH, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_SPEECH_TIMEOUT))
        assertEquals(VoiceErrorKind.NETWORK_REQUIRED, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_NETWORK))
        assertEquals(VoiceErrorKind.NETWORK_REQUIRED, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_NETWORK_TIMEOUT))
        assertEquals(VoiceErrorKind.RECOGNIZER_BUSY, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_RECOGNIZER_BUSY))
        assertEquals(VoiceErrorKind.LANGUAGE_UNSUPPORTED, SpeechErrorMapper.map(SpeechErrorMapper.ERROR_LANGUAGE_UNAVAILABLE))
        assertEquals(VoiceErrorKind.SERVICE_UNAVAILABLE, SpeechErrorMapper.map(999))
    }
}
