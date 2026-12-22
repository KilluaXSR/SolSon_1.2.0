package com.solson.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMemoryAndBranchingTest {

    @Test
    fun `normalizes arabic diacritics alef yaa and taa marbuta`() {
        val raw = "أَنَا أَعِيشُ فِي الإِسْكَنْدَرِيَّةِ"
        val normalized = SmartMemoryEngine.normalize(raw)
        assertEquals("انا اعيش في الاسكندريه", normalized)
    }

    @Test
    fun `detects sensitive api keys passwords and cards`() {
        assertNotNull(SmartMemoryEngine.detectSensitiveReason("My api_key is sk-1234567890abcdef1234"))
        assertNotNull(SmartMemoryEngine.detectSensitiveReason("كلمة المرور: secret123"))
        assertNotNull(SmartMemoryEngine.detectSensitiveReason("Card 4111 1111 1111 1111"))
        assertNull(SmartMemoryEngine.detectSensitiveReason("I prefer concise technical explanations."))
    }

    @Test
    fun `classifies topics and importance in english and arabic`() {
        assertEquals(MemoryTopic.IDENTITY, SmartMemoryEngine.classifyTopic("My name is Karim"))
        assertEquals(MemoryTopic.LANGUAGE, SmartMemoryEngine.classifyTopic("أفضل اللغة العربية في الردود"))
        assertEquals(MemoryTopic.PROJECT, SmartMemoryEngine.classifyTopic("Working on my Android app project"))
        assertEquals(MemoryTopic.TECHNICAL, SmartMemoryEngine.classifyTopic("Using Kotlin and CMake on ARM64"))
        assertEquals(
            MemoryImportance.HIGH,
            SmartMemoryEngine.classifyImportance("Short note", MemoryTopic.IDENTITY, explicitRemember = false)
        )
        assertEquals(
            MemoryImportance.HIGH,
            SmartMemoryEngine.classifyImportance("Save deadline", MemoryTopic.FACT, explicitRemember = true)
        )
    }

    @Test
    fun `analyzeCandidate skips pure questions and flags sensitive facts`() {
        assertNull(SmartMemoryEngine.analyzeCandidate("What is my name?", emptyList()))
        assertNull(SmartMemoryEngine.analyzeCandidate("ما هو اسمي؟", emptyList()))

        val sensitive = SmartMemoryEngine.analyzeCandidate(
            "Remember that my password is superSecretValue",
            emptyList()
        )
        assertNotNull(sensitive)
        assertTrue(sensitive!!.isSensitive)
        assertNotNull(sensitive.sensitiveReason)
    }

    @Test
    fun `analyzeCandidate detects duplicates and flags conflicts without overwrite`() {
        val existing = listOf(
            MemoryNote(
                id = "n-loc",
                title = "Location",
                content = "I live in Cairo",
                topic = MemoryTopic.IDENTITY,
                importance = MemoryImportance.HIGH,
                updatedAtMillis = 100L
            )
        )

        val duplicate = SmartMemoryEngine.analyzeCandidate("I live in Cairo", existing)
        assertNotNull(duplicate)
        assertEquals("n-loc", duplicate!!.duplicateOfNoteId)
        assertNull(duplicate.conflictWithNoteId)

        val conflict = SmartMemoryEngine.analyzeCandidate("I live in Amman", existing)
        assertNotNull(conflict)
        assertNull(conflict!!.duplicateOfNoteId)
        assertEquals("n-loc", conflict.conflictWithNoteId)
        assertNotNull(conflict.conflictSummary)
    }

    @Test
    fun `retrieveRelevant prioritizes matching notes and excludes conflicted notes`() {
        val notes = listOf(
            MemoryNote(
                id = "n1",
                title = "Active Project",
                content = "Building SolSon Android app with Kotlin and llama.cpp",
                topic = MemoryTopic.PROJECT,
                importance = MemoryImportance.HIGH,
                updatedAtMillis = 10L
            ),
            MemoryNote(
                id = "n2",
                title = "Location",
                content = "Conflicting unverified note about Kotlin",
                topic = MemoryTopic.IDENTITY,
                conflictWithNoteId = "n0",
                updatedAtMillis = 20L
            ),
            MemoryNote(
                id = "n3",
                title = "Cooking",
                content = "Enjoys pasta recipes on weekends",
                topic = MemoryTopic.FACT,
                importance = MemoryImportance.LOW,
                updatedAtMillis = 30L
            )
        )

        val relevant = SmartMemoryEngine.retrieveRelevant("How should I optimize my Kotlin app?", notes)
        assertEquals(listOf("n1"), relevant.map { it.id })
    }

    @Test
    fun `branch slice copies strictly up to target and preserves long context summary`() {
        val messages = (1..8).map { idx ->
            ChatMessage(
                id = "m$idx",
                conversationId = "orig",
                role = if (idx % 2 == 1) MessageRole.USER else MessageRole.ASSISTANT,
                content = "Turn $idx " + "alpha ".repeat(120),
                createdAtMillis = idx * 1000L
            )
        }

        val missing = ConversationBranching.sliceUpToMessage(messages, "does-not-exist")
        assertNull(missing)

        val slice = ConversationBranching.sliceUpToMessage(messages, "m6", maxDirectChars = 1500)
        assertNotNull(slice)
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5", "m6"), slice!!.includedMessages.map { it.id })
        assertNotNull(slice.summaryForLongContext)
        assertTrue(slice.summaryForLongContext!!.contains("U: Turn 1"))
        assertFalse(slice.summaryForLongContext!!.contains("Turn 7"))
    }

    @Test
    fun `arabic light stemming matches prefixed and suffixed forms`() {
        assertEquals("مشروع", SmartMemoryEngine.stemToken("والمشروع"))
        assertEquals("تطبيق", SmartMemoryEngine.stemToken("تطبيقات"))
        assertEquals("برمجه", SmartMemoryEngine.stemToken("بالبرمجه"))
    }

    @Test
    fun `strict relevance gate rejects unrelated notes and reports honest retrieval mode`() {
        val now = 1_750_000_000_000L
        val notes = listOf(
            MemoryNote(
                id = "pasta",
                title = "Food",
                content = "Loves homemade pasta and olive oil",
                topic = MemoryTopic.FACT,
                importance = MemoryImportance.MEDIUM,
                updatedAtMillis = now
            )
        )
        val unrelated = SmartMemoryEngine.retrieveRelevantDetailed(
            query = "How do I configure CMake for ARM64 Android?",
            notes = notes,
            nowMillis = now
        )
        assertTrue(unrelated.notes.isEmpty())
        assertEquals(MemoryRetrievalMode.HYBRID_LEXICAL_PHRASE_RECENCY, unrelated.mode)

        val denseProvider = object : MemoryEmbeddingProvider {
            override val isReady: Boolean = true
            override fun embed(text: String): FloatArray = floatArrayOf(1f, 0f, 0f)
        }
        val denseRes = SmartMemoryEngine.retrieveRelevantDetailed(
            query = "dinner idea",
            notes = notes,
            nowMillis = now,
            embeddingProvider = denseProvider
        )
        assertEquals(MemoryRetrievalMode.HYBRID_EMBEDDING_PLUS_LEXICAL, denseRes.mode)
        assertEquals(listOf("pasta"), denseRes.notes.map { it.id })
    }

    @Test
    fun `recency favors newer equally matching memory notes`() {
        val now = 1_750_000_000_000L
        val oldNote = MemoryNote(
            id = "old",
            title = "Android Project",
            content = "Working on Android app release",
            topic = MemoryTopic.PROJECT,
            importance = MemoryImportance.MEDIUM,
            updatedAtMillis = now - 365L * 86_400_000L
        )
        val freshNote = MemoryNote(
            id = "fresh",
            title = "Android Project",
            content = "Working on Android app release",
            topic = MemoryTopic.PROJECT,
            importance = MemoryImportance.MEDIUM,
            updatedAtMillis = now - 1_000L
        )
        val ranked = SmartMemoryEngine.retrieveRelevant(
            query = "Android app release",
            notes = listOf(oldNote, freshNote),
            nowMillis = now
        )
        assertEquals(listOf("fresh", "old"), ranked.map { it.id })
    }
}

