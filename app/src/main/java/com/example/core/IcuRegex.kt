package com.example.core

/**
 * Android compiles patterns with ICU. The unit tests compile them on the JDK engine, and the two
 * disagree in one place this app walked into.
 *
 * ICU rejects a closing brace that does not end a counted quantifier (`Syntax error in regexp
 * pattern near index N`). The JDK accepts it as a literal. So `\{\{[^}]*}}` compiled in every unit
 * test and threw on the phone, inside the network callback, which took the process down at boot.
 *
 * Two rules follow, and both are enforced here rather than trusted to memory:
 * - a pattern this app compiles at runtime goes through [compile], which escapes a bare brace
 *   before the engine sees it, so a wrong brace can never kill the app again;
 * - [isIcuSafe] and [unsafeIndex] let a test hold the line on the JVM, where the engine that
 *   decides on the phone is not the one running.
 */
object IcuRegex {

    /** True when Android's engine accepts [pattern]: every brace is escaped or a counted quantifier. */
    fun isIcuSafe(pattern: String): Boolean = unsafeIndex(pattern) < 0

    /**
     * Where Android reports the fault, one past the offending character, or -1 when the pattern is
     * safe. Kept in ICU's own numbering so a crash notification maps straight onto a test.
     */
    fun unsafeIndex(pattern: String): Int {
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (inClass) {
                if (ch == ']') inClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inClass = true
                    i++
                }
                '{' -> {
                    val quantifier = countedQuantifierLength(pattern, i)
                    if (quantifier > 0) i += quantifier else return i + 1
                }
                '}' -> return i + 1
                else -> i++
            }
        }
        return -1
    }

    /**
     * Escapes a brace that is a literal so Android accepts it. A pattern that is already safe comes
     * back unchanged, which is why this can run on every compile without changing any meaning: a
     * brace outside a character class that does not end a counted quantifier can only be a literal.
     */
    fun escapeBareBraces(pattern: String): String {
        if (isIcuSafe(pattern)) return pattern
        val out = StringBuilder(pattern.length + 8)
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                out.append(ch)
                if (i + 1 < pattern.length) out.append(pattern[i + 1])
                i += 2
                continue
            }
            if (inClass) {
                if (ch == ']') inClass = false
                out.append(ch)
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inClass = true
                    out.append(ch)
                    i++
                }
                '{' -> {
                    val quantifier = countedQuantifierLength(pattern, i)
                    if (quantifier > 0) {
                        out.append(pattern, i, i + quantifier)
                        i += quantifier
                    } else {
                        out.append("\\{")
                        i++
                    }
                }
                '}' -> {
                    out.append("\\}")
                    i++
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** Compiles a pattern this app owns, with a bare brace escaped instead of crashing the phone. */
    fun compile(pattern: String, options: Set<RegexOption> = emptySet()): Regex =
        Regex(escapeBareBraces(pattern), options)

    /** Length of a counted quantifier starting at [start] (`{2}`, `{2,}`, `{2,5}`), else 0. */
    private fun countedQuantifierLength(pattern: String, start: Int): Int {
        if (pattern.getOrNull(start) != '{') return 0
        var i = start + 1
        val digitsStart = i
        while (i < pattern.length && pattern[i] in '0'..'9') i++
        if (i == digitsStart) return 0
        if (pattern.getOrNull(i) == ',') {
            i++
            while (i < pattern.length && pattern[i] in '0'..'9') i++
        }
        if (pattern.getOrNull(i) != '}') return 0
        return i - start + 1
    }
}
