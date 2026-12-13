package com.example

import com.example.ui.FormatUtils
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one line of licence text on the first screen.
 *
 * What would have to break for these tests to fail: an open licence going back to a day count (the
 * ungated build stores no expiry as Long.MAX_VALUE, and a day count from that reads as a broken
 * app), a real expiry losing its day or hour wording, a lapsed licence not saying it lapsed, or the
 * open-licence boundary swallowing a real hundred-year expiry.
 */
class FormatUtilsTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun `an open licence says so instead of a day count`() {
        assertEquals("صلاحية مفتوحة", FormatUtils.formatRemainingTime(Long.MAX_VALUE, now))
    }

    @Test
    fun `a licence a century out is still open`() {
        assertEquals("صلاحية مفتوحة", FormatUtils.formatRemainingTime(now + 200L * 365L * day, now))
    }

    @Test
    fun `a real expiry keeps its days and hours`() {
        assertEquals("متبقي 2 يوم و 3 ساعة", FormatUtils.formatRemainingTime(now + 2L * day + 3L * 60L * 60L * 1000L, now))
    }

    @Test
    fun `hours only`() {
        assertEquals("متبقي 5 ساعة و 30 دقيقة", FormatUtils.formatRemainingTime(now + 5L * 60L * 60L * 1000L + 30L * 60L * 1000L, now))
    }

    @Test
    fun `minutes only`() {
        assertEquals("متبقي 7 دقيقة", FormatUtils.formatRemainingTime(now + 7L * 60L * 1000L, now))
    }

    @Test
    fun `a lapsed licence says it lapsed`() {
        assertEquals("منتهي الصلاحية", FormatUtils.formatRemainingTime(now - day, now))
    }
}
