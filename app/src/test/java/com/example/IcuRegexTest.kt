package com.example

import com.example.core.IcuRegex
import com.example.data.NotificationFormatMode
import com.example.sms.BotPoolCoordinator
import com.example.sms.NotificationMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone compiles patterns with ICU and the unit tests compile them on the JDK, so a brace the
 * JDK accepts can still be a syntax error on the device.
 *
 * What would have to break for these tests to fail: a pattern this app compiles goes back to a bare
 * brace. That is exactly what killed the app at boot - `Syntax error in regexp pattern near index 10`
 * on the network callback thread, from the `{{...}}` stripper in `sanitizeForUser`.
 */
class IcuRegexTest {

    @Test
    fun `the pattern that killed the app is rejected at index 10`() {
        // The old sanitizer pattern: escaped opening braces, then a bare closing pair.
        val old = "\\{\\{[^}]*}}"
        assertFalse(IcuRegex.isIcuSafe(old))
        assertEquals(
            "the index Android reported in the crash notification",
            10,
            IcuRegex.unsafeIndex(old)
        )
    }

    @Test
    fun `the second broken pattern in the same file is rejected too`() {
        val old = "\\{\\{|}}"
        assertFalse(IcuRegex.isIcuSafe(old))
        assertEquals(6, IcuRegex.unsafeIndex(old))
    }

    @Test
    fun `the sanitizer patterns shipped now are safe on the phone's engine`() {
        val shipped = listOf(
            BotPoolCoordinator.RAW_INPUT_DUMP_REGEX.pattern,
            BotPoolCoordinator.TEMPLATE_PLACEHOLDER_REGEX.pattern,
            BotPoolCoordinator.STRAY_BRACES_REGEX.pattern
        )
        for (pattern in shipped) {
            assertTrue("not safe for ICU: $pattern", IcuRegex.isIcuSafe(pattern))
        }
    }

    @Test
    fun `compiling the old pattern repairs the braces instead of throwing on the phone`() {
        val regex = IcuRegex.compile("\\{\\{[^}]*}}")
        assertTrue(regex.containsMatchIn("{{اسم البوت}}"))
        assertEquals("the placeholder is stripped whole", "", "{{اسم البوت}}".replace(regex, ""))
    }

    @Test
    fun `a pattern that is already safe is compiled unchanged`() {
        assertEquals("\\s+", IcuRegex.escapeBareBraces("\\s+"))
        assertEquals("[0-9]{1,2}", IcuRegex.escapeBareBraces("[0-9]{1,2}"))
        assertEquals("\\{\\{[^}]*\\}\\}", IcuRegex.escapeBareBraces("\\{\\{[^}]*\\}\\}"))
        assertEquals("[^}]*", IcuRegex.escapeBareBraces("[^}]*"))
    }

    @Test
    fun `a closing brace inside a character class is not a fault`() {
        assertTrue(IcuRegex.isIcuSafe("[^}]*"))
        assertTrue(IcuRegex.isIcuSafe("\\{\\{[^}]*\\}\\}"))
    }

    @Test
    fun `every pattern this app compiles passes the phone's rule`() {
        // One line per pattern, next to the file that owns it. A new pattern with a bare brace
        // fails here instead of on her phone.
        val patterns = listOf(
            "sms/SectionMatcher.kt" to "[\\u064B-\\u065F\\u0670\\u0640]",
            "sms/SectionMatcher.kt" to "\\s+",
            "sms/NotificationGroupTracker.kt" to "\\s+",
            "sms/BotPoolCoordinator.kt" to "Input\\([^)]*\\)",
            "sms/SmsNotificationOverlap.kt" to "\\s+",
            "sms/SmsNotificationOverlap.kt" to "[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]",
            "sms/NotificationMatcher.kt" to "\\\\[1-9]|\\(\\?[=!<]",
            "sms/MoneyBotRouter.kt" to "\\s+",
            "sms/VfCashParser.kt" to
                "^تم تحويل\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه\\s+لرقم\\s+([0-9]+)\\s+" +
                "مصاريف الخدمة\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه",
            "sms/VfCashParser.kt" to
                "^تم استلام مبلغ\\s+([0-9]+(?:\\.[0-9]{1,2})?)\\s*جنيه\\s+من رقم\\s+([0-9]+)\\s+" +
                "المسجل بإسم\\s+(.+?)\\s+على رقم محفظتك\\s+([0-9]+)",
            "sms/VfCashParser.kt" to "رقم العملية\\s*:?\\s*([0-9]{6,})",
            "sms/VfCashParser.kt" to
                "تاريخ العملية\\s*:?\\s*([0-9]{1,2}):([0-9]{2})\\s+([0-9]{2})-([0-9]{2})-([0-9]{2})",
            "data/DispatchIdentity.kt" to "\\s+",
            "data/SecurityRepository.kt" to "^\\d{1,3}(\\.\\d{1,3}){3}$",
            "data/channel/TelegramDirectConnector.kt" to "^[0-9]{5,16}:[A-Za-z0-9_-]{25,100}$",
            "data/cloud/CloudModels.kt" to
                "^https://(t\\.me|telegram\\.me)/[A-Za-z0-9_/+\\-]{2,120}$"
        )
        val broken = patterns.filterNot { IcuRegex.isIcuSafe(it.second) }
        assertTrue("patterns Android's engine would reject: $broken", broken.isEmpty())
    }

    @Test
    fun `the real text from the network callback sanitizes without a fault`() {
        val inputs = listOf(
            "عاد الاتصال بالإنترنت",
            "عاد الاتصال بالإنترنت وتم تنشيط إرسال الرسائل المعلقة.",
            "تم تحديث مسار الشبكة/VPN",
            "{{اسم البوت}}",
            "Input(internalId=12, retry=3)",
            "حدث خطأ\nat com.example.sms.SmsDispatcher.send(SmsDispatcher.kt:412)"
        )
        for (input in inputs) {
            val clean = BotPoolCoordinator.sanitizeForUser(input)
            assertFalse("placeholder leaked: $clean", clean.contains("{{"))
            assertFalse("object dump leaked: $clean", clean.contains("Input("))
            assertFalse("stack frame leaked: $clean", clean.contains("at com.example"))
        }
    }

    @Test
    fun `a regex the settings screen accepts is one the phone can run`() {
        // `}}` compiles on the JVM and throws on Android; the screen must refuse it on both.
        assertEquals(
            "صيغة Regex غير صحيحة",
            NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "اسم}}")
        )
        assertEquals(
            null,
            NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "اسم\\}\\}")
        )
    }
}
