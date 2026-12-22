package com.solson.core.model

/**
 * Pure-JVM helpers for deterministic conversation branching ("Branch in New Chat").
 * Preserves exact history up to and including the selected message without mutating
 * the source conversation, and summarizes overflow turns cleanly without losing originals.
 */
object ConversationBranching {
    data class BranchSlice(
        val includedMessages: List<ChatMessage>,
        val summaryForLongContext: String?
    )

    fun sliceUpToMessage(
        allMessages: List<ChatMessage>,
        targetMessageId: String,
        maxDirectChars: Int = 3600
    ): BranchSlice? {
        val idx = allMessages.indexOfFirst { it.id == targetMessageId }
        if (idx < 0) return null
        val upToTarget = allMessages.subList(0, idx + 1).toList()

        val totalChars = upToTarget.sumOf { it.content.length }
        if (totalChars <= maxDirectChars || upToTarget.size <= 4) {
            return BranchSlice(includedMessages = upToTarget, summaryForLongContext = null)
        }

        // Summarize older turns outside the recent window while retaining ALL copied messages in DB.
        var keptChars = 0
        var splitIdx = upToTarget.size
        for (i in upToTarget.lastIndex downTo 0) {
            val len = upToTarget[i].content.length
            if (splitIdx < upToTarget.size && keptChars + len > maxDirectChars) break
            keptChars += len
            splitIdx = i
        }
        val older = upToTarget.subList(0, splitIdx)
        val summary = if (older.isEmpty()) null else buildDeterministicSummary(older)
        return BranchSlice(includedMessages = upToTarget, summaryForLongContext = summary)
    }

    internal fun buildDeterministicSummary(messages: List<ChatMessage>, maxLength: Int = 600): String {
        val lines = messages
            .filter { !it.isError && it.content.isNotBlank() && it.role != MessageRole.SYSTEM }
            .map { msg ->
                val roleLabel = if (msg.role == MessageRole.USER) "U" else "A"
                val snippet = msg.content.replace(Regex("\\s+"), " ").trim().take(90)
                "$roleLabel: $snippet"
            }
        val joined = lines.joinToString(" | ")
        return if (joined.length <= maxLength) joined else joined.take(maxLength - 1) + "…"
    }
}
