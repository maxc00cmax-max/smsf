package com.example

import com.example.core.IcuRegex
import com.example.core.StorageFootprint
import com.example.core.TextPatterns
import com.example.data.DispatchIdentity
import com.example.data.SecurityRepository
import com.example.sms.SectionMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two engines, held to the same answer.
 *
 * The tests run on the JDK engine and the phone runs ICU. They define `\s` and `\d` differently and
 * they disagree about a bare brace, so anything that leans on a shorthand behaves one way here and
 * another there. This file pins the parts of the app that normalise or validate text, using the
 * characters that actually differ: a non-breaking space and an Arabic-Indic digit.
 *
 * What would have to break for these tests to fail: a normaliser going back to `\s`, an ASCII-only
 * check going back to `\d`, or a byte size formatted in the device locale instead of a fixed one.
 */
class EngineParityTest {

    private val nbsp = '\u00A0'
    private val arabicThree = '\u0663'

    @Test
    fun `whitespace normalisation collapses a non-breaking space the same way it collapses a space`() {
        assertEquals("أ ب", TextPatterns.WHITESPACE.replace("أ${nbsp}ب", " "))
        assertEquals("أ ب", TextPatterns.WHITESPACE.replace("أ \t ب", " "))
        assertEquals("أ ب", TextPatterns.WHITESPACE.replace("أ\u2007ب", " "))
        assertTrue("the pattern must be safe on the phone's engine", IcuRegex.isIcuSafe(TextPatterns.WHITESPACE.pattern))
    }

    @Test
    fun `section matching treats a non-breaking space as a space`() {
        val query = SectionMatcher.normalizeText("فودافون كاش")
        val body = SectionMatcher.normalizeText("فودافون${nbsp}كاش")
        assertEquals(query, body)
    }

    @Test
    fun `the dedupe identity is the same for the two space characters`() {
        assertEquals(
            DispatchIdentity.bodyKey("تم${nbsp}تحويل"),
            DispatchIdentity.bodyKey("تم تحويل")
        )
    }

    @Test
    fun `an address written with arabic-indic digits is not read as a public IPv4 host`() {
        // The point is the answer, not the reason: on both engines this must be refused.
        assertFalse(SecurityRepository.isSafePublicHttpsBaseUrl("https://123.45.67.89"))
        assertFalse(
            SecurityRepository.isSafePublicHttpsBaseUrl(
                "https://$arabicThree$arabicThree$arabicThree.45.67.89"
            )
        )
        assertTrue(SecurityRepository.isSafePublicHttpsBaseUrl("https://api.example.com"))
    }

    @Test
    fun `a byte size reads the same on the phone as in the test`() {
        val text = StorageFootprint.formatBytes(1024L * 1024L)
        assertEquals("1.0 ميجا", text)
        assertTrue(
            "digits must be ASCII whatever the device locale is: $text",
            text.none { it in '\u0660'..'\u0669' }
        )
    }
}
