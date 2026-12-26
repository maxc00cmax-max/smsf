package com.example

import com.example.data.ForwardedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The reference line is what lets a receiver spot a duplicate instead of calling the shop. */
class ForwardedTextTest {

    private val stampMs = 1_765_000_000_000L

    @Test
    fun `a forwarded message ends with its reference`() {
        val out = ForwardedText.append("تم استلام 250 جنيه", dispatchId = 1234L, createdAtMs = stampMs)
        // The order number leads, so the order is obvious at a glance; the message itself follows
        // unchanged and the reference still closes it.
        assertTrue(out.startsWith("تم استلام 250 جنيه"))
        assertTrue(out.contains("تم استلام 250 جنيه"))
        assertTrue(out.contains("#1234"))
        assertTrue(out.endsWith(")"))
    }

    @Test
    fun `the reference carries the day and the minute the message arrived`() {
        val expected = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(stampMs))
        assertEquals("#7 · $expected", ForwardedText.reference(7L, stampMs))
    }

    @Test
    fun `a row without an id is forwarded untouched`() {
        assertEquals("نص", ForwardedText.append("نص", 0L, stampMs))
    }

    @Test
    fun `an empty body stays empty instead of becoming a lone reference`() {
        assertEquals("", ForwardedText.append("   ", 9L, stampMs))
    }

    @Test
    fun `trailing whitespace does not push the reference away from the text`() {
        val out = ForwardedText.append("تم استلام\n\n", 9L, stampMs)
        assertFalse(out.contains("\n\n\n"))
        assertTrue(out.lines().first() == "تم استلام")
    }

    @Test
    fun everyForwardedMessageEndsWithExactlyOneSeparator() {
        val body = com.example.data.ForwardedText.withSeparator(
            com.example.data.ForwardedText.append("[VF-Cash | VF-Cash]\nتم إيداع 15 جنيه", 38, 1_700_000_000_000L)
        )
        val lines = body.lines()
        org.junit.Assert.assertEquals(com.example.data.ForwardedText.SEPARATOR, lines.last())
        org.junit.Assert.assertEquals(1, lines.count { it == com.example.data.ForwardedText.SEPARATOR })
        // Applying it twice must not stack a second line.
        val twice = com.example.data.ForwardedText.withSeparator(body)
        org.junit.Assert.assertEquals(body, twice)
    }

    @Test
    fun theFirstLineSaysWhetherItIsAnSmsOrAnAppNotification() {
        // An SMS names the box it entered; a notification names the app that posted it.
        org.junit.Assert.assertEquals(
            "SMS | VF-Cash",
            com.example.data.ForwardedText.typeLine(isSms = true, smsBox = "VF-Cash", appName = "الرسائل")
        )
        org.junit.Assert.assertEquals(
            "إشعار | واتساب",
            com.example.data.ForwardedText.typeLine(isSms = false, smsBox = "+201000000000", appName = "واتساب")
        )
        org.junit.Assert.assertEquals(
            "SMS | غير معروف",
            com.example.data.ForwardedText.typeLine(isSms = true, smsBox = "  ", appName = "الرسائل")
        )
        org.junit.Assert.assertEquals(
            "إشعار | إشعار",
            com.example.data.ForwardedText.typeLine(isSms = false, smsBox = "", appName = "")
        )
    }

    @Test
    fun theTypeLineComesFirstAndTheSeparatorStillComesLast() {
        val typeLine = com.example.data.ForwardedText.typeLine(true, "VF-Cash", "الرسائل")
        val body = com.example.data.ForwardedText.withSeparator(
            com.example.data.ForwardedText.append(
                "$typeLine\n[VF-Cash | VF-Cash]\nتم إيداع 15 جنيه",
                38,
                1_700_000_000_000L
            )
        )
        val lines = body.lines()
        org.junit.Assert.assertEquals("SMS | VF-Cash", lines.first())
        org.junit.Assert.assertEquals(com.example.data.ForwardedText.SEPARATOR, lines.last())
        org.junit.Assert.assertEquals(1, lines.count { it == com.example.data.ForwardedText.SEPARATOR })
        org.junit.Assert.assertTrue(lines.any { it.contains("تم إيداع 15 جنيه") })
        org.junit.Assert.assertTrue(lines.any { it.contains("مرجع") })
    }
}
