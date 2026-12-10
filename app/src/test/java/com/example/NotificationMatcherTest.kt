package com.example

import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.sms.NotificationMatcher
import com.example.sms.SectionMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Notification matching decides whether a message reaches the shop at all.
 * Both directions of a mistake hurt: a missed payment SMS and a flood of junk.
 */
class NotificationMatcherTest {

    private val packages = setOf("com.vodafone.cash", "com.example.sms")

    @Test
    fun `title and body are joined only when they carry different text`() {
        assertEquals("تم استلام 250 جنيه", NotificationMatcher.extractNotificationText("", "تم استلام 250 جنيه"))
        assertEquals("فودافون كاش", NotificationMatcher.extractNotificationText("فودافون كاش", "   "))
        // The body already repeats the title, so it is sent as is instead of doubling the text.
        assertEquals(
            "تم استلام 250 جنيه من 01012345678",
            NotificationMatcher.extractNotificationText("تم استلام 250 جنيه", "تم استلام 250 جنيه من 01012345678")
        )
        assertEquals(
            "فودافون كاش: تم استلام 250 جنيه",
            NotificationMatcher.extractNotificationText("  فودافون كاش ", "تم استلام 250 جنيه")
        )
    }

    @Test
    fun `all-from-app needs no pattern at all`() {
        assertNull(NotificationMatcher.validatePattern(NotificationFormatMode.ALL_FROM_APP, ""))
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.ALL_FROM_APP, "", "com.vodafone.cash", "أي عنوان", "أي نص"
            )
        )
    }

    @Test
    fun `an empty pattern is refused with a message that matches the mode`() {
        assertEquals(
            "أدخل كلمة أو نص الصيغة",
            NotificationMatcher.validatePattern(NotificationFormatMode.CONTAINS_KEYWORD, "   ")
        )
        assertEquals(
            "أدخل صيغة Regex",
            NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "")
        )
    }

    @Test
    fun `an over-long pattern is refused`() {
        val long = "ا".repeat(201)
        assertNotNull(NotificationMatcher.validatePattern(NotificationFormatMode.CONTAINS_KEYWORD, long))
        assertNull(NotificationMatcher.validatePattern(NotificationFormatMode.CONTAINS_KEYWORD, "ا".repeat(200)))
    }

    @Test
    fun `catastrophic regex shapes are refused before they can hang the phone`() {
        val unsafe = listOf("(a+)+$", "(a*)*b", "(x?)+y", "(?=secret)", "(?!x)y", "(a)\\1")
        unsafe.forEach { pattern ->
            assertNotNull("should refuse $pattern", NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, pattern))
            assertFalse(
                "should not match with $pattern",
                NotificationMatcher.matches(
                    packages, NotificationFormatMode.REGEX_PATTERN, pattern, "com.vodafone.cash", "تم استلام", "تم استلام 250"
                )
            )
        }
    }

    @Test
    fun `safe regex shapes are accepted`() {
        val safe = listOf("تم استلام \\d+", "(?:قبض|استلام) 250", "[+*]?تم", "VF-Cash")
        safe.forEach { pattern ->
            assertNull("should accept $pattern", NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, pattern))
        }
    }

    @Test
    fun `a broken regex is reported as invalid rather than accepted`() {
        assertEquals(
            "صيغة Regex غير صحيحة",
            NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "[unclosed")
        )
    }

    @Test
    fun `a package that is not selected never matches`() {
        assertFalse(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.ALL_FROM_APP, "", "com.whatsapp", "عنوان", "نص"
            )
        )
        assertFalse(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.ALL_FROM_APP, "", "", "عنوان", "نص"
            )
        )
    }

    @Test
    fun `an empty notification never matches`() {
        assertFalse(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.ALL_FROM_APP, "", "com.vodafone.cash", "   ", "  "
            )
        )
    }

    @Test
    fun `keywords are split on pipe comma and the arabic comma`() {
        val pattern = "قبض|استلام،تحويل,ايداع"
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.CONTAINS_KEYWORD, pattern, "com.vodafone.cash", "", "تم تحويل 100 جنيه"
            )
        )
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.CONTAINS_KEYWORD, pattern, "com.vodafone.cash", "", "تم ايداع 100 جنيه"
            )
        )
        assertFalse(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.CONTAINS_KEYWORD, pattern, "com.vodafone.cash", "", "تم سحب 100 جنيه"
            )
        )
    }

    @Test
    fun `keyword matching ignores arabic spelling variants and spacing`() {
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.CONTAINS_KEYWORD, "استلام", "com.vodafone.cash", "", "تم إستلام المبلغ"
            )
        )
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.CONTAINS_KEYWORD, "VF Cash", "com.vodafone.cash", "", "قبض VF-Cash 250"
            )
        )
    }

    @Test
    fun `regex matching ignores case`() {
        assertTrue(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.REGEX_PATTERN, "vf-cash", "com.vodafone.cash", "", "قبض VF-CASH 250"
            )
        )
    }

    @Test
    fun `arabic letters are unified before comparing`() {
        assertEquals("استلام", SectionMatcher.normalizeText("إستلام"))
        assertEquals("مبلغه", SectionMatcher.normalizeText("مبلغة"))
        assertEquals("علي", SectionMatcher.normalizeText("على"))
        assertEquals("تم استلام", SectionMatcher.normalizeText("  تم   استلام  "))
        assertEquals("قبض", SectionMatcher.normalizeText("قبض"))
        assertEquals("vfcash", SectionMatcher.normalizeText("VFـCash"))
    }

    @Test
    fun `the same phone number in local or international form is recognised`() {
        assertTrue(SectionMatcher.isSamePhoneNumber("+201012345678", "01012345678"))
        assertTrue(SectionMatcher.isSamePhoneNumber("00201012345678", "1012345678"))
        assertFalse(SectionMatcher.isSamePhoneNumber("+201012345678", "01099999999"))
        assertFalse(SectionMatcher.isSamePhoneNumber("", "01012345678"))
        assertTrue(SectionMatcher.isSamePhoneNumber("12345", "12345"))
        assertFalse(SectionMatcher.isSamePhoneNumber("12345", "12346"))
    }

    @Test
    fun `the dedupe hash is stable across cosmetic differences and changes with the text`() {
        val first = SectionMatcher.computeDedupeHash("VF-Cash", "تم استلام 250 جنيه")
        assertEquals(first, SectionMatcher.computeDedupeHash("vf cash", "  تم   استلام 250 جنيه "))
        assertEquals(first, SectionMatcher.computeDedupeHash("VF-Cash", "تم إستلام 250 جنيه"))
        assertNotEquals(first, SectionMatcher.computeDedupeHash("VF-Cash", "تم استلام 500 جنيه"))
        assertNotEquals(first, SectionMatcher.computeDedupeHash("CIB", "تم استلام 250 جنيه"))
        assertEquals(64, first.length)
    }

    @Test
    fun `sender similarity tolerates a typo but not a different sender`() {
        assertTrue(SectionMatcher.similarityScore("VF-Cash", "VF-Cash") >= 90)
        assertTrue(SectionMatcher.similarityScore("VF-Cach", "VF-Cash") in 60..90)
        assertTrue(SectionMatcher.similarityScore("VF-Cash", "InstaPay") < 60)
        assertEquals(0, SectionMatcher.similarityScore("", "VF-Cash"))
    }

    @Test
    fun `sender matching modes stop at the sender when asked`() {
        assertTrue(
            SectionMatcher.matches("VF-Cash", SectionMatchMode.SENDER_ONLY, "VF-Cash", "أي نص")
        )
        assertFalse(
            SectionMatcher.matches("قبض", SectionMatchMode.SENDER_ONLY, "VF-Cash", "تم قبض 250")
        )
        assertTrue(
            SectionMatcher.matches("قبض", SectionMatchMode.SENDER_OR_BODY, "VF-Cash", "تم قبض 250")
        )
        assertTrue(SectionMatcher.matches("", SectionMatchMode.ALL_SMS, "أي مرسل", "أي نص"))
    }

    @Test
    fun `capture-all lets an app through that the selection leaves out`() {
        assertFalse(
            NotificationMatcher.matches(
                packages, NotificationFormatMode.ALL_FROM_APP, "", "com.whatsapp", "عنوان", "نص"
            )
        )
        assertTrue(
            NotificationMatcher.matches(
                packages,
                NotificationFormatMode.ALL_FROM_APP,
                "",
                "com.whatsapp",
                "عنوان",
                "نص",
                captureAll = true
            )
        )
    }

    @Test
    fun `capture-all still needs text to forward`() {
        assertFalse(
            NotificationMatcher.matches(
                emptySet(),
                NotificationFormatMode.ALL_FROM_APP,
                "",
                "com.whatsapp",
                "   ",
                "  ",
                captureAll = true
            )
        )
    }
}
