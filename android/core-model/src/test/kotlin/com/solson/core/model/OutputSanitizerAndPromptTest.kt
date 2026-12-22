package com.solson.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputSanitizerAndPromptTest {

    @Test
    fun `strips think tags when keepThinking is false`() {
        val raw = "<think>\nLet me analyze step by step.\n</think>\n\nHello! How can I help?"
        val result = OutputSanitizer.sanitizeAssistantOutput(
            rawContent = raw,
            nativeReasoning = "internal reasoning",
            keepThinking = false
        )
        assertEquals("Hello! How can I help?", result.visibleText)
        assertNull(result.thinkingText)
    }

    @Test
    fun `extracts think tags and native reasoning when keepThinking is true`() {
        val raw = "<think>First thought</think>Final answer."
        val result = OutputSanitizer.sanitizeAssistantOutput(
            rawContent = raw,
            nativeReasoning = null,
            keepThinking = true
        )
        assertEquals("Final answer.", result.visibleText)
        assertEquals("First thought", result.thinkingText)
    }

    @Test
    fun `handles unclosed think block safely`() {
        val raw = "Answer prefix<think>cut off reasoning"
        val result = OutputSanitizer.sanitizeAssistantOutput(
            rawContent = raw,
            nativeReasoning = null,
            keepThinking = false
        )
        assertEquals("Answer prefix", result.visibleText)
        assertNull(result.thinkingText)
    }

    @Test
    fun `strips chatml llama3 deepseek and eos tokens outside code spans`() {
        val raw = "<|im_start|>assistant\nHello<|im_end|><|start_header_id|>assistant<|end_header_id|> world<|eot_id|><｜end▁of▁sentence｜></s>"
        val result = OutputSanitizer.sanitizeAssistantOutput(
            rawContent = raw,
            nativeReasoning = null,
            keepThinking = false
        )
        assertEquals("Hello world", result.visibleText)
    }

    @Test
    fun `preserves template markers inside fenced and inline code`() {
        val raw = "Use `<|im_end|>` to stop.\n```\n<|im_start|>user\nHi<|im_end|>\n```\nDone<|im_end|>"
        val cleaned = OutputSanitizer.stripControlTokensOutsideCode(raw)
        assertTrue(cleaned.contains("`<|im_end|>`"))
        assertTrue(cleaned.contains("<|im_start|>user\nHi<|im_end|>"))
        assertTrue(cleaned.endsWith("Done"))
    }

    @Test
    fun `streaming sanitizer strips split control tokens across chunk boundaries`() {
        val filter = StreamingTemplateSanitizer()
        val chunks = listOf(
            "Hel",
            "lo ",
            "<|im_",
            "start|>assi",
            "stant\n",
            "world",
            "<|eo",
            "t_id|>",
            "!"
        )
        val emitted = buildString {
            chunks.forEach { append(filter.push(it)) }
            append(filter.finish())
        }
        assertEquals("Hello world!", emitted)
    }

    @Test
    fun `streaming sanitizer keeps markers inside split fenced code block`() {
        val filter = StreamingTemplateSanitizer()
        val chunks = listOf("``", "`\n<|im_", "end|>\n``", "`", "<|im_end|>")
        val emitted = buildString {
            chunks.forEach { append(filter.push(it)) }
            append(filter.finish())
        }
        assertEquals("```\n<|im_end|>\n```", emitted)
    }

    @Test
    fun `temporary chat excludes memory and branch summary is injected`() {
        val profile = UserMemoryProfile(name = "Tariq")
        val notes = listOf(
            MemoryNote(id = "1", title = "Work", content = "Android engineer", updatedAtMillis = 1L),
            MemoryNote(
                id = "2",
                title = "Location",
                content = "Conflicting city",
                conflictWithNoteId = "1",
                updatedAtMillis = 2L
            )
        )
        val tempPrompt = PromptContextBuilder.buildSystemPrompt(
            profile = profile,
            notes = notes,
            includeMemory = true,
            language = AppLanguage.EN,
            branchSummary = "U: Start | A: Reply",
            isTemporaryChat = true
        )
        assertTrue(tempPrompt.contains("[Earlier Branched Context Summary]"))
        assertTrue(tempPrompt.contains("U: Start | A: Reply"))
        assertFalse(tempPrompt.contains("[User Memory]"))
        assertFalse(tempPrompt.contains("Tariq"))

        val normalPrompt = PromptContextBuilder.buildSystemPrompt(
            profile = profile,
            notes = notes,
            includeMemory = true,
            language = AppLanguage.EN,
            branchSummary = null,
            isTemporaryChat = false
        )
        assertTrue(normalPrompt.contains("[User Memory]"))
        assertTrue(normalPrompt.contains("Android engineer"))
        assertFalse(normalPrompt.contains("Conflicting city"))
    }

    @Test
    fun `trimRecentHistory respects bounded char budget`() {
        val msgs = (1..8).map { i ->
            ChatMessage(
                id = "m$i",
                conversationId = "c1",
                role = if (i % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Message $i " + "x".repeat(500),
                createdAtMillis = i * 1000L
            )
        }
        val trimmed = PromptContextBuilder.trimRecentHistory(msgs, maxTurns = 10, maxChars = 1600)
        assertEquals(3, trimmed.size)
        assertEquals("m6", trimmed.first().id)
        assertEquals("m8", trimmed.last().id)
    }
}

