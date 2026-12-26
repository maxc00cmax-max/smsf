package com.example.sms

import com.example.data.SectionMatchMode
import java.security.MessageDigest
import java.util.Locale

object SectionMatcher {

    private val ARABIC_DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

    fun normalizeText(input: String): String {
        val noDiacritics = ARABIC_DIACRITICS.replace(input, "")
        val unified = buildString(noDiacritics.length) {
            for (ch in noDiacritics) {
                when (ch) {
                    'أ', 'إ', 'آ' -> append('ا')
                    'ة' -> append('ه')
                    'ى' -> append('ي')
                    else -> append(ch)
                }
            }
        }
        return unified.trim()
            .replace(com.example.core.TextPatterns.WHITESPACE, " ")
            .lowercase(Locale.ROOT)
    }

    fun normalizeCompact(input: String): String {
        return normalizeText(input)
            .replace("-", "")
            .replace("_", "")
            .replace(" ", "")
    }

    fun matches(
        sectionQuery: String,
        mode: SectionMatchMode,
        senderAddress: String,
        messageBody: String
    ): Boolean {
        if (mode == SectionMatchMode.ALL_SMS) return true
        val qNorm = normalizeText(sectionQuery)
        val qCompact = normalizeCompact(sectionQuery)
        if (qNorm.isBlank() || qCompact.isBlank()) return false

        val senderNorm = normalizeText(senderAddress)
        val senderCompact = normalizeCompact(senderAddress)

        val senderMatched = senderNorm == qNorm ||
            senderCompact == qCompact ||
            (qNorm.length >= 3 && (senderNorm.contains(qNorm) || senderCompact.contains(qCompact)))

        if (senderMatched) return true
        if (mode == SectionMatchMode.SENDER_ONLY) return false

        val bodyNorm = normalizeText(messageBody)
        val bodyCompact = normalizeCompact(messageBody)
        return bodyNorm.contains(qNorm) || (qCompact.length >= 4 && bodyCompact.contains(qCompact))
    }

    fun similarityScore(query: String, candidateSender: String): Int {
        val q = normalizeCompact(query)
        val c = normalizeCompact(candidateSender)
        if (q.isBlank() || c.isBlank()) return 0
        if (q == c) return 100
        if (c.contains(q) || q.contains(c)) return 80
        // Shared bigram count for typo tolerance (e.g., VF-Cach vs VF-Cash)
        if (q.length < 2 || c.length < 2) return 0
        val qBigrams = q.windowed(2).toSet()
        val cBigrams = c.windowed(2).toSet()
        val intersection = qBigrams.intersect(cBigrams).size
        return (200 * intersection) / (qBigrams.size + cBigrams.size)
    }

    fun isSamePhoneNumber(phoneA: String, phoneB: String): Boolean {
        val digitsA = phoneA.filter { it.isDigit() }
        val digitsB = phoneB.filter { it.isDigit() }
        if (digitsA.length < 7 || digitsB.length < 7) {
            return normalizeCompact(phoneA) == normalizeCompact(phoneB)
        }
        val tailA = digitsA.takeLast(10)
        val tailB = digitsB.takeLast(10)
        return tailA == tailB || digitsA.takeLast(9) == digitsB.takeLast(9)
    }

    fun computeDedupeHash(sender: String, body: String): String {
        val normalized = "${normalizeCompact(sender)}|${normalizeText(body)}"
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
