package com.example

import com.example.data.channel.TelegramChannel
import com.example.sms.NotificationGroupTracker
import com.example.sms.NotificationMessageExtractor
import com.example.sms.SmsForwardService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Verifies the targeted reliability, performance, and notification parsing upgrades.
 */
class AuditUpgradesUnitTest {

    @Before
    fun resetTracker() {
        NotificationGroupTracker.reset()
    }

    @Test
    fun `messaging style formatter joins sender and text, skips blanks, and enforces char cap`() {
        val formatted = NotificationMessageExtractor.formatMessageLines(
            listOf(
                NotificationMessageExtractor.MessageLine("  بنك مصر  ", "  تم إيداع 500 جنيه  "),
                NotificationMessageExtractor.MessageLine("تجاهل", "   "),
                NotificationMessageExtractor.MessageLine("", "رسالة بدون مرسل")
            )
        )
        assertEquals("بنك مصر: تم إيداع 500 جنيه\nرسالة بدون مرسل", formatted)

        val oversized = NotificationMessageExtractor.formatMessageLines(
            listOf(NotificationMessageExtractor.MessageLine("A", "x".repeat(2_000)))
        )
        assertEquals(NotificationMessageExtractor.MAX_EXTRACTED_CHARS, oversized.length)
    }

    @Test
    fun `group tracker prunes expired entries past threshold without losing active groups`() {
        val oldTime = 1_000L
        repeat(70) { i ->
            NotificationGroupTracker.noteChild("old-group-$i", oldTime)
        }
        val now = oldTime + NotificationGroupTracker.TEXT_MATCH_WINDOW_MS + 1_000L
        NotificationGroupTracker.noteChild("fresh-group", now)

        assertTrue(NotificationGroupTracker.trackedCount() == 1)
        assertTrue(NotificationGroupTracker.shouldSkipSummary("fresh-group", now + 1_000L))
        assertFalse(NotificationGroupTracker.shouldSkipSummary("old-group-0", now + 1_000L))
    }

    @Test
    fun `forward service backs off when idle to stay under 24 wakeups per hour`() {
        val activeDelayMs = SmsForwardService.nextLoopDelayMs(queuedCount = 3)
        val idleDelayMs = SmsForwardService.nextLoopDelayMs(queuedCount = 0)
        assertEquals(15_000L, activeDelayMs)
        assertEquals(300_000L, idleDelayMs)
        assertTrue("idle wakeups/hour must stay under 24", (3_600_000L / idleDelayMs) < 24L)
    }

    @Test
    fun `telegram send client uses IpFamilyPolicy mobile timeouts, connection retries, and disables redirects`() {
        val client = TelegramChannel.defaultClient()
        val budget = com.example.data.channel.IpFamilyPolicy.timeouts(vpnActive = false)
        assertEquals(budget.connectMs.toInt(), client.connectTimeoutMillis)
        assertEquals(budget.readMs.toInt(), client.readTimeoutMillis)
        assertEquals(budget.writeMs.toInt(), client.writeTimeoutMillis)
        assertEquals(budget.callMs.toInt(), client.callTimeoutMillis)
        assertTrue(client.retryOnConnectionFailure)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }
}
