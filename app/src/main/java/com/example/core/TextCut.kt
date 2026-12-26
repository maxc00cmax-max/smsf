package com.example.core

/**
 * Cutting text without cutting a character in half.
 *
 * An emoji is two UTF-16 units. Cutting a preview at a fixed count can land between them, and what
 * is left is half a character: it shows as a broken glyph, and it is not what the message said. The
 * forwarded text carries emoji on its first line, so this is a real preview, not a corner case.
 */
object TextCut {

    /** [text] limited to at most [limit] characters, never ending between the halves of one. */
    fun at(text: String, limit: Int): String {
        if (limit <= 0) return ""
        if (text.length <= limit) return text
        var end = limit
        if (text[end - 1].isHighSurrogate()) end -= 1
        return text.substring(0, end)
    }

    /** [text] limited to [limit] characters, with an ellipsis when something was left out. */
    fun withEllipsis(text: String, limit: Int): String {
        val cut = at(text, limit)
        return if (cut.length == text.length) cut else "$cut…"
    }
}
