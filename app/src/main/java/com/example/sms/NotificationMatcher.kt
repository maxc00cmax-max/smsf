package com.example.sms

import com.example.core.IcuRegex
import com.example.data.NotificationCaptureRule
import com.example.data.NotificationFormatMode
import java.util.regex.PatternSyntaxException

object NotificationMatcher {

    fun extractNotificationText(title: String, body: String): String {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        return when {
            cleanTitle.isBlank() -> cleanBody
            cleanBody.isBlank() -> cleanTitle
            cleanBody.startsWith(cleanTitle) -> cleanBody
            else -> "$cleanTitle: $cleanBody"
        }
    }

    fun validatePattern(mode: NotificationFormatMode, pattern: String): String? {
        if (mode == NotificationFormatMode.ALL_FROM_APP) return null
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) {
            return if (mode == NotificationFormatMode.REGEX_PATTERN) {
                "أدخل صيغة Regex"
            } else {
                "أدخل كلمة أو نص الصيغة"
            }
        }
        if (trimmed.length > 200) {
            return "الصيغة طويلة جداً"
        }
        if (mode == NotificationFormatMode.REGEX_PATTERN) {
            if (hasUnsafeRegexConstructs(trimmed)) {
                return "صيغة Regex معقدة جداً — بسّط التكرار"
            }
            // Android's engine refuses a bare brace and the JVM accepts it; the check keeps the
            // verdict the same on both, so what the settings screen accepts is what the phone runs.
            if (!IcuRegex.isIcuSafe(trimmed)) {
                return "صيغة Regex غير صحيحة"
            }
            return try {
                Regex(trimmed, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
                null
            } catch (_: PatternSyntaxException) {
                "صيغة Regex غير صحيحة"
            }
        }
        return null
    }

    private fun hasUnsafeRegexConstructs(pattern: String): Boolean {
        // Reject backreferences (\1..\9) and lookaround assertions that can trigger catastrophic backtracking
        if (Regex("\\\\[1-9]|\\(\\?[=!<]").containsMatchIn(pattern)) return true

        val stackHasQuantifier = ArrayDeque<Boolean>()
        var escaped = false
        var inCharClass = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (ch == '\\') {
                escaped = true
                i++
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> inCharClass = true
                '(' -> stackHasQuantifier.addLast(false)
                ')' -> {
                    val innerHadQuantifier = if (stackHasQuantifier.isEmpty()) false else stackHasQuantifier.removeLast()
                    val next = pattern.getOrNull(i + 1)
                    val groupQuantified = next == '+' || next == '*' || next == '?' || next == '{'
                    if (innerHadQuantifier && groupQuantified) return true
                    if (groupQuantified && stackHasQuantifier.isNotEmpty()) {
                        stackHasQuantifier[stackHasQuantifier.lastIndex] = true
                    }
                }
                '+', '*', '?', '{' -> {
                    if (stackHasQuantifier.isNotEmpty()) {
                        stackHasQuantifier[stackHasQuantifier.lastIndex] = true
                    }
                }
            }
            i++
        }
        return false
    }

    fun matches(
        selectedPackages: Set<String>,
        mode: NotificationFormatMode,
        pattern: String,
        packageName: String,
        title: String,
        body: String,
        captureAll: Boolean = false
    ): Boolean {
        if (!NotificationCaptureRule.allowsPackage(captureAll, selectedPackages, packageName)) return false
        val combined = extractNotificationText(title, body).take(2000)
        if (combined.isBlank()) return false

        return when (mode) {
            NotificationFormatMode.ALL_FROM_APP -> true
            NotificationFormatMode.CONTAINS_KEYWORD -> {
                val tokens = pattern.split('|', ',', '،')
                    .map { SectionMatcher.normalizeText(it) }
                    .filter { it.isNotBlank() }
                if (tokens.isEmpty()) return false
                val normText = SectionMatcher.normalizeText(combined)
                val compactText = SectionMatcher.normalizeCompact(combined)
                tokens.any { tok ->
                    val compactTok = SectionMatcher.normalizeCompact(tok)
                    normText.contains(tok) || (compactTok.length >= 3 && compactText.contains(compactTok))
                }
            }
            NotificationFormatMode.REGEX_PATTERN -> {
                val trimmed = pattern.trim()
                if (trimmed.isEmpty() || hasUnsafeRegexConstructs(trimmed)) return false
                if (!IcuRegex.isIcuSafe(trimmed)) return false
                runCatching {
                    Regex(trimmed, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
                        .containsMatchIn(combined)
                }.getOrDefault(false)
            }
        }
    }
}
