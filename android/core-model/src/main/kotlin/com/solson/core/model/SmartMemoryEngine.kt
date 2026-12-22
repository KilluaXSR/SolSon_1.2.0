package com.solson.core.model

/**
 * Honest label describing how memory notes were ranked for a prompt.
 * Never claims dense neural "Semantic Search" unless a real [MemoryEmbeddingProvider]
 * is loaded and produced vectors.
 */
enum class MemoryRetrievalMode(val wireId: String) {
    HYBRID_LEXICAL_PHRASE_RECENCY("hybrid_lexical_phrase_recency"),
    HYBRID_EMBEDDING_PLUS_LEXICAL("hybrid_embedding_plus_lexical")
}

/**
 * Pluggable contract for an optional local dense-embedding model (e.g. GGUF embedding model).
 * When unavailable, [SmartMemoryEngine] transparently falls back to its lightweight
 * hybrid lexical + Arabic-stemmed + phrase + recency ranker without extra RAM overhead.
 */
interface MemoryEmbeddingProvider {
    val isReady: Boolean
    fun embed(text: String): FloatArray?
}

data class MemoryRetrievalResult(
    val notes: List<MemoryNote>,
    val mode: MemoryRetrievalMode
)

/**
 * Lightweight, zero-dependency, on-device adaptive memory engine (EN + AR).
 *
 * Designed specifically for 4 GB RAM Android devices:
 * - Zero mandatory neural embedding model overhead.
 * - Normalizes Arabic diacritics (tashkeel), alef/yaa/taa-marbuta forms, applies light
 *   Arabic prefix/suffix stemming, and scores phrase bigrams + topic + importance + recency.
 * - Optional [MemoryEmbeddingProvider] fusion enables true dense semantic similarity
 *   when a compatible local embedding model is loaded.
 * - Blocks sensitive secrets from automatic persistence, detects duplicates, flags
 *   conflicting facts without silent overwrites, and prevents injecting unrelated notes.
 */
object SmartMemoryEngine {
    private val ARABIC_DIACRITICS = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u0640]")
    private val NON_WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val ARABIC_PREFIXES = listOf("وال", "بال", "كال", "لال", "فال", "ال", "لل")
    private val ARABIC_SUFFIXES = listOf("هما", "كم", "كن", "هم", "هن", "ها", "نا", "ون", "ين", "ات", "يه")

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "have", "has", "was", "were",
        "are", "you", "your", "can", "will", "would", "could", "should", "what", "when",
        "where", "how", "why", "who", "about", "into", "just", "very", "also", "then",
        "than", "please", "tell", "me", "my", "is", "in", "on", "at", "to", "of", "a", "an",
        "من", "في", "على", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "التي", "الذي", "كان",
        "هل", "ما", "كيف", "متى", "أين", "لماذا", "أنت", "أنا", "هو", "هي", "هم", "أو", "و", "ثم"
    )

    private val SENSITIVE_PATTERNS: List<Pair<String, Regex>> = listOf(
        "API key or access token" to Regex("(?i)\\b(api[_\\s-]?key|access[_\\s-]?token|secret[_\\s-]?key|bearer\\s+[a-z0-9._-]{12,}|sk-[a-z0-9]{16,}|ghp_[a-z0-9]{20,}|aiza[a-z0-9_-]{20,})\\b"),
        "password or passcode" to Regex("(?i)(password|passwd|passcode|pin\\s*code|كلمة\\s*المرور|كلمة\\s*السر|الرمز\\s*السري)\\s*[:=]?\\s*\\S{3,}"),
        "payment card number" to Regex("\\b(?:\\d[ -]?){13,19}\\b"),
        "bank account / IBAN" to Regex("(?i)\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),
        "recovery or seed phrase" to Regex("(?i)(seed\\s+phrase|recovery\\s+phrase|mnemonic|عبارة\\s*الاسترداد)"),
        "private credential or national ID" to Regex("(?i)(ssn|social\\s+security|passport\\s*#?|national\\s*id|رقم\\s*الهوية|رقم\\s*جواز\\s*السفر|PRIVATE\\s+KEY)")
    )

    private val IDENTITY_SLOTS: List<Pair<String, Regex>> = listOf(
        "name" to Regex("(?i)(?:^|\\b)(?:my\\s+name\\s+is|call\\s+me|i\\s+am\\s+named|اسمي\\s+(?:هو\\s+)?|نادني)\\s+([^.,;\\n!?]{2,40})"),
        "location" to Regex("(?i)(?:^|\\b)(?:i\\s+live\\s+in|i'?m\\s+from|my\\s+city\\s+is|أعيش\\s+في|أسكن\\s+في|أنا\\s+من)\\s+([^.,;\\n!?]{2,50})"),
        "occupation" to Regex("(?i)(?:^|\\b)(?:i\\s+work\\s+as|my\\s+job\\s+is|i\\s+am\\s+a|أعمل\\s+(?:كـ|ك|في)|وظيفتي)\\s+([^.,;\\n!?]{2,60})"),
        "language_pref" to Regex("(?i)(?:^|\\b)(?:always\\s+reply\\s+in|prefer\\s+speaking|respond\\s+in|تحدث\\s+معي\\s+ب|أجب\\s+دائماً\\s+ب|أفضل\\s+اللغة)\\s+([^.,;\\n!?]{2,35})"),
        "preference" to Regex("(?i)(?:^|\\b)(?:i\\s+prefer|i\\s+like|my\\s+favorite\\s+\\w+\\s+is|أفضل|أحب|المفضل\\s+لدي)\\s+([^.,;\\n!?]{2,80})"),
        "project" to Regex("(?i)(?:^|\\b)(?:i'?m\\s+building|my\\s+project\\s+is|working\\s+on\\s+a\\s+project|أعمل\\s+على\\s+مشروع|مشروعي\\s+هو)\\s+([^.,;\\n!?]{2,90})")
    )

    private val EXPLICIT_REMEMBER_TRIGGERS = Regex(
        "(?i)(?:remember\\s+that|don'?t\\s+forget|save\\s+this|keep\\s+in\\s+mind|تذكر\\s+أن|لا\\s+تنسى|احفظ\\s+هذه|ضع\\s+في\\s+اعتبارك)\\s*[:,-]?\\s*(.{4,220})"
    )

    fun normalize(text: String): String {
        val noDiacritics = ARABIC_DIACRITICS.replace(text, "")
        val unified = buildString(noDiacritics.length) {
            for (ch in noDiacritics.lowercase()) {
                when (ch) {
                    'أ', 'إ', 'آ', 'ٱ' -> append('ا')
                    'ى' -> append('ي')
                    'ة' -> append('ه')
                    else -> append(ch)
                }
            }
        }
        return unified.trim()
    }

    /** Light Arabic/English token stemming for improved recall without a neural model. */
    fun stemToken(token: String): String {
        if (token.length <= 3) return token
        val isArabic = token.any { it in '\u0600'..'\u06FF' }
        if (!isArabic) {
            return when {
                token.endsWith("ing") && token.length > 5 -> token.dropLast(3)
                token.endsWith("ies") && token.length > 4 -> token.dropLast(3) + "y"
                token.endsWith("ed") && token.length > 4 -> token.dropLast(2)
                token.endsWith("es") && token.length > 4 -> token.dropLast(2)
                token.endsWith("s") && token.length > 4 -> token.dropLast(1)
                else -> token
            }
        }
        var stem = token
        for (prefix in ARABIC_PREFIXES) {
            if (stem.startsWith(prefix) && stem.length - prefix.length >= 3) {
                stem = stem.removePrefix(prefix)
                break
            }
        }
        for (suffix in ARABIC_SUFFIXES) {
            if (stem.endsWith(suffix) && stem.length - suffix.length >= 3) {
                stem = stem.removeSuffix(suffix)
                break
            }
        }
        return stem
    }

    fun tokenize(text: String): List<String> {
        return normalize(text)
            .split(NON_WORD_SPLIT)
            .map { it.trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
    }

    fun stemmedTokens(text: String): List<String> = tokenize(text).map { stemToken(it) }

    fun tokenBigrams(tokens: List<String>): Set<String> {
        if (tokens.size < 2) return emptySet()
        val out = HashSet<String>(tokens.size)
        for (i in 0 until tokens.size - 1) {
            out += "${tokens[i]}_${tokens[i + 1]}"
        }
        return out
    }

    fun charBigrams(text: String): Set<String> {
        val compact = normalize(text).replace(Regex("\\s+"), " ")
        if (compact.length < 3) return emptySet()
        val out = HashSet<String>(compact.length)
        for (i in 0 until compact.length - 1) {
            out += compact.substring(i, i + 2)
        }
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB)
        return if (denom <= 1e-9) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun detectSensitiveReason(text: String): String? {
        for ((label, regex) in SENSITIVE_PATTERNS) {
            if (regex.containsMatchIn(text)) {
                return label
            }
        }
        return null
    }

    fun classifyTopic(text: String): MemoryTopic {
        val norm = normalize(text)
        return when {
            Regex("\\b(name|اسمي|نادني|live|اعيش|اسكن|age|عمري|city|مدينتي|from|انا من)\\b").containsMatchIn(norm) -> MemoryTopic.IDENTITY
            Regex("\\b(reply|language|arabic|english|اللغه|العربيه|الانجليزيه|ترجمه|speak|تحدث)\\b").containsMatchIn(norm) -> MemoryTopic.LANGUAGE
            Regex("\\b(prefer|favorite|like|style|short|concise|detailed|افضل|احب|اسلوب|مختصر|مفصل)\\b").containsMatchIn(norm) -> MemoryTopic.PREFERENCE
            Regex("\\b(project|app|build|release|repo|مشروع|تطبيق|اصدار|برمجه)\\b").containsMatchIn(norm) -> MemoryTopic.PROJECT
            Regex("\\b(work|job|company|team|career|عمل|وظيفه|شركه|فريق)\\b").containsMatchIn(norm) -> MemoryTopic.WORK
            Regex("\\b(kotlin|android|cmake|llama|python|sql|linux|ram|cpu|gpu|api|ndk|كوتلن|اندرويد|ذاكره)\\b").containsMatchIn(norm) -> MemoryTopic.TECHNICAL
            else -> MemoryTopic.FACT
        }
    }

    fun classifyImportance(text: String, topic: MemoryTopic, explicitRemember: Boolean): MemoryImportance {
        if (explicitRemember || topic == MemoryTopic.IDENTITY || topic == MemoryTopic.LANGUAGE) {
            return MemoryImportance.HIGH
        }
        if (topic == MemoryTopic.PREFERENCE || topic == MemoryTopic.PROJECT || topic == MemoryTopic.WORK) {
            return MemoryImportance.MEDIUM
        }
        return if (text.length >= 40) MemoryImportance.MEDIUM else MemoryImportance.LOW
    }

    fun similarityScore(
        query: String,
        note: MemoryNote,
        nowMillis: Long = System.currentTimeMillis(),
        queryEmbedding: FloatArray? = null,
        noteEmbedding: FloatArray? = null
    ): Float {
        val qStems = stemmedTokens(query)
        val noteText = "${note.title} ${note.content}"
        val nStems = stemmedTokens(noteText)
        if (qStems.isEmpty() || nStems.isEmpty()) return 0f

        val qSet = qStems.toSet()
        val nSet = nStems.toSet()
        val exactOverlap = qSet.intersect(nSet).size.toFloat()
        val lexical = exactOverlap / qSet.size.toFloat().coerceAtLeast(1f)

        val qPhrases = tokenBigrams(qStems)
        val nPhrases = tokenBigrams(nStems)
        val phraseBonus = if (qPhrases.isNotEmpty() && nPhrases.isNotEmpty()) {
            (qPhrases.intersect(nPhrases).size.toFloat() / qPhrases.size.toFloat()) * 0.20f
        } else {
            0f
        }

        val qGrams = charBigrams(query)
        val nGrams = charBigrams(noteText)
        val gramOverlap = if (qGrams.isNotEmpty() && nGrams.isNotEmpty()) {
            qGrams.intersect(nGrams).size.toFloat() / minOf(qGrams.size, nGrams.size).toFloat()
        } else {
            0f
        }

        // Strict relevance gate: a pure topic coincidence with zero lexical or phrase match
        // must never pull unrelated facts into the prompt.
        val hasDirectMatch = exactOverlap > 0f || phraseBonus > 0f
        val topicBoost = if (hasDirectMatch && classifyTopic(query) == note.topic && note.topic != MemoryTopic.GENERAL) {
            0.10f
        } else {
            0f
        }

        val ageDays = if (nowMillis > note.updatedAtMillis && note.updatedAtMillis > 0L) {
            ((nowMillis - note.updatedAtMillis) / 86_400_000L).toFloat()
        } else {
            0f
        }
        val recencyMultiplier = (1f / (1f + (ageDays / 180f))).coerceIn(0.75f, 1.0f)

        val lexicalComposite = (lexical * 0.55f) + (gramOverlap * 0.15f) + phraseBonus + topicBoost
        val baseScore = if (queryEmbedding != null && noteEmbedding != null) {
            val dense = cosineSimilarity(queryEmbedding, noteEmbedding).coerceAtLeast(0f)
            (dense * 0.60f) + (lexicalComposite * 0.40f)
        } else {
            if (!hasDirectMatch && gramOverlap < 0.55f) return 0f
            lexicalComposite
        }

        return baseScore * note.importance.weight * recencyMultiplier
    }

    /**
     * Retrieves relevant notes along with an honest [MemoryRetrievalMode] tag.
     * Pending conflict notes are always excluded from prompt injection until reviewed.
     */
    fun retrieveRelevantDetailed(
        query: String,
        notes: List<MemoryNote>,
        maxItems: Int = 5,
        minScore: Float = 0.28f,
        nowMillis: Long = System.currentTimeMillis(),
        embeddingProvider: MemoryEmbeddingProvider? = null
    ): MemoryRetrievalResult {
        if (notes.isEmpty() || query.isBlank()) {
            return MemoryRetrievalResult(emptyList(), MemoryRetrievalMode.HYBRID_LEXICAL_PHRASE_RECENCY)
        }
        val activeNotes = notes.filter { !it.hasConflict && it.content.isNotBlank() }
        val qEmbed = if (embeddingProvider?.isReady == true) embeddingProvider.embed(query) else null
        val usedEmbeddings = qEmbed != null

        val ranked = activeNotes
            .map { note ->
                val nEmbed = if (usedEmbeddings) embeddingProvider?.embed("${note.title} ${note.content}") else null
                val score = similarityScore(
                    query = query,
                    note = note,
                    nowMillis = nowMillis,
                    queryEmbedding = qEmbed,
                    noteEmbedding = nEmbed
                )
                note to score
            }
            .filter { (_, score) -> score >= minScore }
            .sortedWith(
                compareByDescending<Pair<MemoryNote, Float>> { it.second }
                    .thenByDescending { it.first.importance.weight }
                    .thenByDescending { it.first.updatedAtMillis }
            )
            .take(maxItems)
            .map { it.first }

        return MemoryRetrievalResult(
            notes = ranked,
            mode = if (usedEmbeddings) {
                MemoryRetrievalMode.HYBRID_EMBEDDING_PLUS_LEXICAL
            } else {
                MemoryRetrievalMode.HYBRID_LEXICAL_PHRASE_RECENCY
            }
        )
    }

    /**
     * Backwards-compatible convenience wrapper returning strictly relevant non-conflicted notes.
     */
    fun retrieveRelevant(
        query: String,
        notes: List<MemoryNote>,
        maxItems: Int = 5,
        minScore: Float = 0.28f,
        nowMillis: Long = System.currentTimeMillis(),
        embeddingProvider: MemoryEmbeddingProvider? = null
    ): List<MemoryNote> = retrieveRelevantDetailed(
        query = query,
        notes = notes,
        maxItems = maxItems,
        minScore = minScore,
        nowMillis = nowMillis,
        embeddingProvider = embeddingProvider
    ).notes

    /**
     * Extracts at most one high-signal candidate fact from a user message, checks
     * sensitivity, detects duplicates, and flags conflicts without random overwriting.
     */
    fun analyzeCandidate(
        userMessage: String,
        existingNotes: List<MemoryNote>
    ): MemoryCandidate? {
        val trimmed = userMessage.trim()
        if (trimmed.length < 8 || trimmed.length > 400) return null
        // Skip pure questions so questions never pollute memory.
        if (trimmed.endsWith("?") || trimmed.endsWith("؟")) return null

        val explicitMatch = EXPLICIT_REMEMBER_TRIGGERS.find(trimmed)
        var slotKey: String? = null
        var extractedContent: String? = null

        if (explicitMatch != null) {
            extractedContent = explicitMatch.groupValues[1].trim().trimEnd('.', '،', ';')
        } else {
            for ((slot, regex) in IDENTITY_SLOTS) {
                val m = regex.find(trimmed)
                if (m != null) {
                    slotKey = slot
                    extractedContent = trimmed.take(200).trim()
                    break
                }
            }
        }

        val fact = extractedContent?.takeIf { it.length >= 4 } ?: return null
        val sensitiveReason = detectSensitiveReason(fact) ?: detectSensitiveReason(trimmed)
        val topic = when (slotKey) {
            "name", "location" -> MemoryTopic.IDENTITY
            "occupation" -> MemoryTopic.WORK
            "language_pref" -> MemoryTopic.LANGUAGE
            "preference" -> MemoryTopic.PREFERENCE
            "project" -> MemoryTopic.PROJECT
            else -> classifyTopic(fact)
        }
        val title = when (slotKey) {
            "name" -> "User Name"
            "location" -> "Location"
            "occupation" -> "Work"
            "language_pref" -> "Language Preference"
            "preference" -> "Preference"
            "project" -> "Active Project"
            else -> fact.take(36).trim()
        }
        val importance = classifyImportance(fact, topic, explicitMatch != null)

        val normNew = normalize(fact)
        val existingExact = existingNotes.firstOrNull { old ->
            val normOld = normalize(old.content)
            normOld == normNew || (old.topic == topic && old.title.equals(title, ignoreCase = true) && normOld == normNew)
        }
        if (existingExact != null) {
            return MemoryCandidate(
                title = title,
                content = fact,
                topic = topic,
                importance = importance,
                isSensitive = sensitiveReason != null,
                sensitiveReason = sensitiveReason,
                duplicateOfNoteId = existingExact.id
            )
        }

        // Similarity duplicate check
        val nearDup = existingNotes.firstOrNull { old ->
            !old.hasConflict && old.topic == topic && jaccardTokens(fact, old.content) >= 0.85f
        }
        if (nearDup != null) {
            return MemoryCandidate(
                title = title,
                content = fact,
                topic = topic,
                importance = importance,
                isSensitive = sensitiveReason != null,
                sensitiveReason = sensitiveReason,
                duplicateOfNoteId = nearDup.id
            )
        }

        // Conflict check: same structured slot / title with different factual value
        val conflicting = if (slotKey != null && slotKey != "preference") {
            existingNotes.firstOrNull { old ->
                !old.hasConflict && old.title.equals(title, ignoreCase = true) && normalize(old.content) != normNew
            }
        } else {
            null
        }

        return MemoryCandidate(
            title = title,
            content = fact,
            topic = topic,
            importance = importance,
            isSensitive = sensitiveReason != null,
            sensitiveReason = sensitiveReason,
            conflictWithNoteId = conflicting?.id,
            conflictSummary = conflicting?.let { "Differs from saved '${it.title}': \"${it.content.take(80)}\"" }
        )
    }

    private fun jaccardTokens(a: String, b: String): Float {
        val ta = tokenize(a).toSet()
        val tb = tokenize(b).toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        return ta.intersect(tb).size.toFloat() / ta.union(tb).size.toFloat()
    }
}
