package com.example

import com.example.sms.NotificationDedupeTracker
import com.example.sms.NotificationMessageExtractor.MessageLine
import com.example.sms.SmsNotificationOverlap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationDedupeTrackerTest {

    @Before
    fun setUp() {
        NotificationDedupeTracker.reset()
    }

    @Test
    fun sameKeyRepostWithSameContentIsBlockedForTwentyFourHours() {
        val t0 = 1_000_000L
        NotificationDedupeTracker.recordForwarded(
            notificationKey = "0|com.whatsapp|1|null|100",
            packageName = "com.whatsapp",
            contentHash = "hashA",
            whenMs = 999_000L,
            nowMs = t0
        )

        // Same key re-posted 2 hours later with same event time
        assertTrue(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "0|com.whatsapp|1|null|100",
                packageName = "com.whatsapp",
                contentHash = "hashA",
                whenMs = 999_000L,
                nowMs = t0 + 2L * 60L * 60L * 1000L
            )
        )
        // Allowed after 24 hours
        assertFalse(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "0|com.whatsapp|1|null|100",
                packageName = "com.whatsapp",
                contentHash = "hashA",
                whenMs = 999_000L,
                nowMs = t0 + NotificationDedupeTracker.SAME_KEY_WINDOW_MS + 1L
            )
        )
    }

    @Test
    fun crossKeySameContentBlockedWithinFiveMinutesButAllowedLaterWithNewWhen() {
        val t0 = 2_000_000L
        NotificationDedupeTracker.recordForwarded(
            notificationKey = "key1",
            packageName = "com.bank.app",
            contentHash = "deposit100",
            whenMs = t0,
            nowMs = t0
        )

        assertTrue(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "key2",
                packageName = "com.bank.app",
                contentHash = "deposit100",
                whenMs = t0 + 30_000L,
                nowMs = t0 + 30_000L
            )
        )
        // Different package with same text is not suppressed
        assertFalse(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "key3",
                packageName = "com.other.app",
                contentHash = "deposit100",
                whenMs = t0 + 30_000L,
                nowMs = t0 + 30_000L
            )
        )
        // New genuine identical message after 5 minutes with a new timestamp is allowed
        assertFalse(
            NotificationDedupeTracker.isDuplicate(
                notificationKey = "key2",
                packageName = "com.bank.app",
                contentHash = "deposit100",
                whenMs = t0 + NotificationDedupeTracker.SAME_CONTENT_WINDOW_MS + 1_000L,
                nowMs = t0 + NotificationDedupeTracker.SAME_CONTENT_WINDOW_MS + 1_000L
            )
        )
    }

    @Test
    fun messagingStyleDeltaForwardsOnlyNewlyAppendedLines() {
        val key = "0|com.whatsapp|9|chat1|100"
        val first = listOf(
            MessageLine("أحمد", "السلام عليكم"),
            MessageLine("أحمد", "تم التحويل 500")
        )
        assertEquals(first, NotificationDedupeTracker.extractNewMessagingLines(key, first, 10_000L))
        NotificationDedupeTracker.recordMessagingLines(key, first, 10_000L)

        // Exact re-post emits nothing
        assertTrue(NotificationDedupeTracker.extractNewMessagingLines(key, first, 12_000L).isEmpty())

        // Appended message emits ONLY the new message
        val second = first + MessageLine("أحمد", "وصلت الرسالة؟")
        assertEquals(
            listOf(MessageLine("أحمد", "وصلت الرسالة؟")),
            NotificationDedupeTracker.extractNewMessagingLines(key, second, 15_000L)
        )
        NotificationDedupeTracker.recordMessagingLines(key, second, 15_000L)

        // Scrolling window drops oldest line and adds a new one
        val third = listOf(
            MessageLine("أحمد", "تم التحويل 500"),
            MessageLine("أحمد", "وصلت الرسالة؟"),
            MessageLine("أحمد", "تمام شكراً")
        )
        assertEquals(
            listOf(MessageLine("أحمد", "تمام شكراً")),
            NotificationDedupeTracker.extractNewMessagingLines(key, third, 20_000L)
        )
    }

    @Test
    fun smsOverlapWindowCoversDelayedNotifications() {
        assertTrue(SmsNotificationOverlap.WINDOW_MS >= 120_000L)
    }
}
