package com.example.data.channel

/**
 * Formats forwarded plain text into Telegram HTML where numeric tokens (phone numbers, OTPs,
 * reference codes, and amounts) are wrapped in `<code>...</code>` so Telegram renders them in
 * highlighted blue/cyan monospace and lets the user copy any number with a single tap.
 *
 * URLs, message header lines, reference footers, and divider lines are left untouched (only
 * HTML-escaped), keeping links clickable and metadata visually distinct from copyable numbers.
 */
object TelegramHtmlFormatter {

    const val TELEGRAM_HARD_LIMIT = 4096

    private val URL_PATTERN = Regex("""(?:https?://|www\.)[^\s<>"']+""", RegexOption.IGNORE_CASE)

    // Supports ASCII digits (0-9), Arabic-Indic digits (٠-٩), and Extended Arabic-Indic digits (۰-۹),
    // optional leading '+', and internal separators (., -, :) only when followed by more digits.
    private val NUMBER_PATTERN = Regex(
        """\+?(?:[0-9\u0660-\u0669\u06F0-\u06F9]+(?:[.,:\-][0-9\u0660-\u0669\u06F0-\u06F9]+)*)"""
    )

    private val FOOTER_LINE_PATTERN = Regex("""^\(مرجع:\s*#.*\)$""")
    private val DIVIDER_LINE_PATTERN = Regex("""^[\u2B1C\s]+$""")
    private val TRAILING_URL_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}')

    fun escapeHtml(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun formatWithCopyableNumbers(plainText: String): String {
        if (plainText.isEmpty()) return plainText
        return plainText.split('\n').joinToString("\n") { line ->
            if (shouldSkipLine(line)) {
                escapeHtml(line)
            } else {
                formatLine(line)
            }
        }
    }

    private fun shouldSkipLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("🟡 ") || trimmed.startsWith("🔴 ")) return true
        if (FOOTER_LINE_PATTERN.matches(trimmed)) return true
        if (DIVIDER_LINE_PATTERN.matches(trimmed)) return true
        return false
    }

    private fun formatLine(line: String): String {
        val sb = StringBuilder(line.length + 32)
        var cursor = 0
        for (urlMatch in URL_PATTERN.findAll(line)) {
            val rawUrl = urlMatch.value
            val trimmedUrl = rawUrl.trimEnd { it in TRAILING_URL_PUNCTUATION }
            val urlEnd = urlMatch.range.first + trimmedUrl.length
            if (urlMatch.range.first > cursor) {
                appendWithCopyableNumbers(sb, line.substring(cursor, urlMatch.range.first))
            }
            sb.append(escapeHtml(trimmedUrl))
            cursor = urlEnd
        }
        if (cursor < line.length) {
            appendWithCopyableNumbers(sb, line.substring(cursor))
        }
        return sb.toString()
    }

    private fun appendWithCopyableNumbers(sb: StringBuilder, segment: String) {
        var cursor = 0
        for (numMatch in NUMBER_PATTERN.findAll(segment)) {
            if (numMatch.range.first > cursor) {
                sb.append(escapeHtml(segment.substring(cursor, numMatch.range.first)))
            }
            sb.append("<code>")
            sb.append(escapeHtml(numMatch.value))
            sb.append("</code>")
            cursor = numMatch.range.last + 1
        }
        if (cursor < segment.length) {
            sb.append(escapeHtml(segment.substring(cursor)))
        }
    }
}
