package com.solson.core.resources

/**
 * Pure parser for Linux /proc/self/status memory fields.
 * Keeps VmRSS independent from PSS and native heap accounting.
 */
object ProcStatusParser {
    private val VM_RSS_REGEX = Regex("""^VmRSS:\s+(\d+)\s+kB\s*$""", RegexOption.MULTILINE)

    fun parseVmRssMb(statusContent: String?): Long? {
        if (statusContent.isNullOrBlank()) return null
        val match = VM_RSS_REGEX.find(statusContent) ?: return null
        val kb = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return null
        return (kb / 1024L).coerceAtLeast(0L)
    }
}
