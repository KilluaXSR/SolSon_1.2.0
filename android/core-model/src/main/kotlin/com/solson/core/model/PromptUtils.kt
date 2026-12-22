package com.solson.core.model

data class SanitizedOutput(
    val visibleText: String,
    val thinkingText: String?
)

/**
 * Pure Kotlin sanitizer and streaming control-token filter for Qwen3 / Qwen2.5 /
 * DeepSeek-R1 / Llama 3 chat template families.
 *
 * Crucially preserves template markers that appear intentionally inside Markdown
 * fenced code blocks (```...```) or inline code spans (`...`).
 */
object OutputSanitizer {
    private val THINK_BLOCK_REGEX = Regex("(?s)<think>(.*?)</think>")
    private val UNCLOSED_THINK_REGEX = Regex("(?s)<think>(.*)$")

    val CONTROL_TOKENS: List<String> = listOf(
        "<|im_start|>assistant\n",
        "<|im_start|>assistant",
        "<|im_start|>user\n",
        "<|im_start|>user",
        "<|im_start|>system\n",
        "<|im_start|>system",
        "<|im_start|>",
        "<|im_end|>",
        "<|endoftext|>",
        "<|begin_of_text|>",
        "<|end_of_text|>",
        "<|eot_id|>",
        "<|start_header_id|>assistant<|end_header_id|>",
        "<|start_header_id|>user<|end_header_id|>",
        "<|start_header_id|>system<|end_header_id|>",
        "<|start_header_id|>",
        "<|end_header_id|>",
        "<｜begin▁of▁sentence｜>",
        "<｜end▁of▁sentence｜>",
        "<｜Assistant｜>",
        "<｜User｜>",
        "</s>"
    )

    private val LEADING_ASSISTANT_ROLE_REGEX = Regex("^\\s*(?:<\\|im_start\\|>\\s*)?(?:assistant\\s*<\\|end_header_id\\|>\\s*)")

    fun sanitizeAssistantOutput(
        rawContent: String,
        nativeReasoning: String?,
        keepThinking: Boolean
    ): SanitizedOutput {
        val extracted = mutableListOf<String>()
        if (!nativeReasoning.isNullOrBlank()) {
            extracted += nativeReasoning.trim()
        }

        var working = rawContent
        THINK_BLOCK_REGEX.findAll(working).forEach { match ->
            val inner = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (inner.isNotEmpty()) {
                extracted += inner
            }
        }
        working = THINK_BLOCK_REGEX.replace(working, "")

        val unclosed = UNCLOSED_THINK_REGEX.find(working)
        if (unclosed != null) {
            val inner = unclosed.groupValues.getOrNull(1)?.trim().orEmpty()
            if (inner.isNotEmpty()) {
                extracted += inner
            }
            working = working.substring(0, unclosed.range.first)
        }

        val cleanedVisible = stripControlTokensOutsideCode(working)
            .let { LEADING_ASSISTANT_ROLE_REGEX.replace(it, "") }
            .trim()

        val combinedThinking = if (keepThinking && extracted.isNotEmpty()) {
            extracted.joinToString(separator = "\n\n")
        } else {
            null
        }

        return SanitizedOutput(
            visibleText = cleanedVisible,
            thinkingText = combinedThinking
        )
    }

    /**
     * Removes leaked special chat-template control tokens outside fenced (```) and
     * inline (`) code spans so user/model code examples remain completely intact.
     */
    fun stripControlTokensOutsideCode(input: String): String {
        if (input.isEmpty()) return input
        val out = StringBuilder(input.length)
        var i = 0
        var inFence = false
        var inInline = false

        while (i < input.length) {
            if (!inInline && input.startsWith("```", i)) {
                inFence = !inFence
                out.append("```")
                i += 3
                continue
            }
            if (!inFence && input[i] == '`') {
                inInline = !inInline
                out.append('`')
                i += 1
                continue
            }
            if (!inFence && !inInline) {
                var matchedLen = 0
                for (tok in CONTROL_TOKENS) {
                    if (input.startsWith(tok, i)) {
                        matchedLen = tok.length
                        break
                    }
                }
                if (matchedLen > 0) {
                    i += matchedLen
                    continue
                }
            }
            out.append(input[i])
            i += 1
        }
        return out.toString()
    }
}

/**
 * Stateful streaming filter that holds back potential partial control-token prefixes
 * across arbitrary chunk boundaries so leaked markers like "<|im_" + "start|>assistant"
 * never flash in streaming UI or persist into saved chat history.
 *
 * Preserves markers that appear inside Markdown fenced or inline code spans.
 */
class StreamingTemplateSanitizer {
    private val pending = StringBuilder()
    private var inFence = false
    private var inInline = false
    private val maxTokenLen = OutputSanitizer.CONTROL_TOKENS.maxOf { it.length }

    fun push(chunk: String): String {
        if (chunk.isEmpty()) return ""
        pending.append(chunk)
        return drain(flush = false)
    }

    fun finish(): String = drain(flush = true)

    private fun drain(flush: Boolean): String {
        val out = StringBuilder()
        var i = 0
        val s = pending.toString()
        while (i < s.length) {
            if (!inInline && s.startsWith("```", i)) {
                inFence = !inFence
                out.append("```")
                i += 3
                continue
            }
            if (!flush && !inInline && (s.length - i) < 3 && "```".startsWith(s.substring(i))) {
                break
            }
            if (!inFence && s[i] == '`') {
                inInline = !inInline
                out.append('`')
                i += 1
                continue
            }
            if (!inFence && !inInline) {
                val matched = OutputSanitizer.CONTROL_TOKENS.firstOrNull { s.startsWith(it, i) }
                if (matched != null) {
                    i += matched.length
                    continue
                }
                if (!flush) {
                    val tail = s.substring(i)
                    if (tail.length < maxTokenLen && OutputSanitizer.CONTROL_TOKENS.any { it.startsWith(tail) }) {
                        break
                    }
                }
            }
            out.append(s[i])
            i += 1
        }
        pending.delete(0, i)
        return out.toString()
    }
}

object PromptContextBuilder {
    fun buildSystemPrompt(
        profile: UserMemoryProfile,
        notes: List<MemoryNote>,
        includeMemory: Boolean,
        language: AppLanguage,
        branchSummary: String? = null,
        isTemporaryChat: Boolean = false
    ): String {
        val base = if (language == AppLanguage.AR) {
            "أنت SolSon، مساعد ذكاء اصطناعي محلي يعمل بالكامل على الجهاز. كن دقيقاً وموجزاً ومفيداً، وأجب بنفس لغة المستخدم ما لم يطلب خلاف ذلك."
        } else {
            "You are SolSon, an offline-first on-device AI assistant. Be accurate, concise, and helpful, and reply in the user's language."
        }

        return buildString {
            append(base)
            if (!branchSummary.isNullOrBlank()) {
                append("\n\n[Earlier Branched Context Summary]\n")
                append(branchSummary.trim())
            }
            if (!isTemporaryChat && includeMemory) {
                val memoryLines = buildList {
                    if (profile.name.isNotBlank()) add("Name: ${profile.name.trim()}")
                    if (profile.userDescription.isNotBlank()) add("User description: ${profile.userDescription.trim()}")
                    if (profile.interestingTopic.isNotBlank()) add("Interesting topics: ${profile.interestingTopic.trim()}")
                    if (profile.generalCharacteristic.isNotBlank()) add("Preferences / characteristics: ${profile.generalCharacteristic.trim()}")
                    notes.filter { !it.hasConflict }.take(8).forEach { note ->
                        if (note.content.isNotBlank()) {
                            val label = note.title.ifBlank { note.topic.wireValue }
                            add("$label: ${note.content.trim()}")
                        }
                    }
                }
                if (memoryLines.isNotEmpty()) {
                    append("\n\n[User Memory]\n")
                    memoryLines.forEach { line ->
                        append("- ").append(line).append('\n')
                    }
                }
            }
        }.trim()
    }

    /**
     * Enforces bounded temporary conversation context so memory and prefill latency
     * stay predictable on 4 GB RAM hardware. Keeps the most recent turns up to maxChars.
     */
    fun trimRecentHistory(
        messages: List<ChatMessage>,
        maxTurns: Int = 10,
        maxChars: Int = 3600
    ): List<ChatMessage> {
        if (messages.isEmpty()) return emptyList()
        val eligible = messages.filter { !it.isError && it.content.isNotBlank() && it.role != MessageRole.SYSTEM }
        val result = ArrayDeque<ChatMessage>()
        var charCount = 0
        for (msg in eligible.asReversed()) {
            if (result.size >= maxTurns) break
            val nextLen = msg.content.length
            if (result.isNotEmpty() && charCount + nextLen > maxChars) break
            result.addFirst(msg)
            charCount += nextLen
        }
        return result.toList()
    }
}
