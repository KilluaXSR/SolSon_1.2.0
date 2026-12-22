package com.solson.core.experience.api

/**
 * Pure-JVM lightweight block parser for assistant messages.
 * Supports fenced code blocks (with language tag), headings, bullet/numbered lists,
 * and plain paragraphs without pulling in WebView or heavy Markdown libraries.
 */
sealed interface MessageBlock {
    data class Paragraph(val text: String) : MessageBlock
    data class Heading(val level: Int, val text: String) : MessageBlock
    data class BulletItem(val text: String, val marker: String = "•") : MessageBlock
    data class CodeBlock(val language: String, val code: String, val closed: Boolean = true) : MessageBlock
}

object LightweightMarkdownParser {
    private val bulletRegex = Regex("""^([-*+])\s+(.*)$""")
    private val numberedRegex = Regex("""^(\d+\.)\s+(.*)$""")
    private val headingRegex = Regex("""^(#{1,3})\s+(.*)$""")

    fun parse(raw: String): List<MessageBlock> {
        if (raw.isEmpty()) return emptyList()
        val lines = raw.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<MessageBlock>()
        val paraBuffer = StringBuilder()
        var inCode = false
        var codeLang = ""
        val codeBuffer = StringBuilder()

        fun flushParagraph() {
            if (paraBuffer.isNotEmpty()) {
                out += MessageBlock.Paragraph(paraBuffer.toString().trimEnd())
                paraBuffer.setLength(0)
            }
        }

        for (line in lines) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    flushParagraph()
                    inCode = true
                    codeLang = trimmed.removePrefix("```").trim().take(24)
                    codeBuffer.setLength(0)
                } else {
                    out += MessageBlock.CodeBlock(
                        language = codeLang,
                        code = codeBuffer.toString().trimEnd('\n'),
                        closed = true
                    )
                    inCode = false
                    codeLang = ""
                    codeBuffer.setLength(0)
                }
                continue
            }

            if (inCode) {
                if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
                codeBuffer.append(line)
                continue
            }

            if (line.isBlank()) {
                flushParagraph()
                continue
            }

            val headingMatch = headingRegex.matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                out += MessageBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim()
                )
                continue
            }

            val bulletMatch = bulletRegex.matchEntire(trimmed)
            if (bulletMatch != null) {
                flushParagraph()
                out += MessageBlock.BulletItem(text = bulletMatch.groupValues[2])
                continue
            }

            val numMatch = numberedRegex.matchEntire(trimmed)
            if (numMatch != null) {
                flushParagraph()
                out += MessageBlock.BulletItem(
                    text = numMatch.groupValues[2],
                    marker = numMatch.groupValues[1]
                )
                continue
            }

            if (paraBuffer.isNotEmpty()) paraBuffer.append('\n')
            paraBuffer.append(line)
        }

        if (inCode) {
            out += MessageBlock.CodeBlock(
                language = codeLang,
                code = codeBuffer.toString().trimEnd('\n'),
                closed = false
            )
        } else {
            flushParagraph()
        }

        return out
    }

    /**
     * Parses inline Markdown spans (`**bold**`, `*italic*`, `` `code` ``, `[label](https://...)`)
     * into UI-free segments. Only `http://` and `https://` link targets are accepted.
     */
    fun parseInline(text: String): List<InlineSegment> {
        if (text.isEmpty()) return emptyList()
        val segments = mutableListOf<InlineSegment>()
        val buffer = StringBuilder()
        var i = 0

        fun flushPlain() {
            if (buffer.isNotEmpty()) {
                segments += InlineSegment.Plain(buffer.toString())
                buffer.setLength(0)
            }
        }

        while (i < text.length) {
            when {
                // Inline code: `...`
                text[i] == '`' -> {
                    val close = text.indexOf('`', startIndex = i + 1)
                    if (close > i + 1) {
                        flushPlain()
                        segments += InlineSegment.Code(text.substring(i + 1, close))
                        i = close + 1
                    } else {
                        buffer.append(text[i])
                        i++
                    }
                }
                // Bold: **...**
                text.startsWith("**", startIndex = i) -> {
                    val close = text.indexOf("**", startIndex = i + 2)
                    if (close > i + 2) {
                        flushPlain()
                        segments += InlineSegment.Bold(text.substring(i + 2, close))
                        i = close + 2
                    } else {
                        buffer.append("**")
                        i += 2
                    }
                }
                // Link: [label](url)
                text[i] == '[' -> {
                    val labelClose = text.indexOf(']', startIndex = i + 1)
                    if (labelClose > i + 1 && labelClose + 1 < text.length && text[labelClose + 1] == '(') {
                        val urlClose = text.indexOf(')', startIndex = labelClose + 2)
                        if (urlClose > labelClose + 2) {
                            val label = text.substring(i + 1, labelClose)
                            val rawUrl = text.substring(labelClose + 2, urlClose).trim()
                            val lowerUrl = rawUrl.lowercase()
                            if (lowerUrl.startsWith("https://") || lowerUrl.startsWith("http://")) {
                                flushPlain()
                                segments += InlineSegment.Link(label = label, url = rawUrl)
                                i = urlClose + 1
                                continue
                            }
                        }
                    }
                    buffer.append(text[i])
                    i++
                }
                // Italic: *...* (single asterisk not followed by space or another asterisk)
                text[i] == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() && text[i + 1] != '*' -> {
                    val close = text.indexOf('*', startIndex = i + 1)
                    if (close > i + 1 && !text[close - 1].isWhitespace()) {
                        flushPlain()
                        segments += InlineSegment.Italic(text.substring(i + 1, close))
                        i = close + 1
                    } else {
                        buffer.append(text[i])
                        i++
                    }
                }
                else -> {
                    buffer.append(text[i])
                    i++
                }
            }
        }
        flushPlain()
        return segments
    }
}

sealed interface InlineSegment {
    data class Plain(val text: String) : InlineSegment
    data class Bold(val text: String) : InlineSegment
    data class Italic(val text: String) : InlineSegment
    data class Code(val text: String) : InlineSegment
    data class Link(val label: String, val url: String) : InlineSegment
}
