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
        assertTrue(out.startsWith("تم استلام 250 جنيه"))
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
}
