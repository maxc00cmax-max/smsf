package com.example

import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import com.example.sms.NotificationGroupTracker
import com.example.sms.OperationalEventLog
import okhttp3.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OperationalEventLogAndDedupeTest {

    @Before
    fun setUp() {
        NotificationGroupTracker.reset()
    }

    @Test
    fun `operational event log encodes and decodes round trip accurately`() {
        val now = 1_765_000_000_000L
        val original = listOf(
            OperationalEventLog.Entry(
                timestampMs = now,
                kind = OperationalEventLog.Kind.FAILURE,
                event = "بوت ١",
                reason = "انتهت مهلة الاتصال",
                resolution = "تم التحويل تلقائياً عبر بوت ٢"
            ),
            OperationalEventLog.Entry(
                timestampMs = now + 5_000L,
                kind = OperationalEventLog.Kind.RECOVERY,
                event = "الشبكة",
                reason = "عاد الاتصال بالإنترنت",
                resolution = "يعمل الآن بشكل طبيعي"
            )
        )

        val decoded = OperationalEventLog.decode(OperationalEventLog.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `operational event log summarizes today counts ignoring previous days`() {
        val now = System.currentTimeMillis()
        val yesterday = now - 36L * 60L * 60L * 1000L
        val entries = listOf(
            OperationalEventLog.Entry(now, OperationalEventLog.Kind.FAILURE, "بوت ١", "خطأ مؤقت"),
            OperationalEventLog.Entry(now, OperationalEventLog.Kind.RECOVERY, "تحويل تلقائي", "تم الإنقاذ"),
            OperationalEventLog.Entry(now, OperationalEventLog.Kind.INFO, "الشبكة", "تغيير VPN"),
            OperationalEventLog.Entry(yesterday, OperationalEventLog.Kind.FAILURE, "بوت قديم", "أمس")
        )

        val summary = OperationalEventLog.summarizeToday(entries, pendingCount = 2, nowMs = now)
        assertEquals(1, summary.failedToday)
        assertEquals(1, summary.autoResolvedToday)
        assertEquals(2, summary.pendingCount)
        assertTrue(summary.statusLabel.contains("2"))

        val healthy = OperationalEventLog.summarizeToday(entries, pendingCount = 0, nowMs = now)
        assertEquals("يعمل بشكل طبيعي", healthy.statusLabel)
    }

    @Test
    fun `group tracker skips delayed summary containing recently captured child text`() {
        val t0 = 1_000_000L
        NotificationGroupTracker.noteChild("com.bank.app", t0, "تحويل وارد 1500 جنيه من احمد")

        // Past the 30s burst window, still inside the 5m text-match window.
        val tDelayed = t0 + 90_000L
        assertTrue(
            NotificationGroupTracker.shouldSkipSummary(
                groupKey = "com.bank.app",
                summaryText = "ملخص الإشعارات: تحويل وارد 1500 جنيه من احمد",
                nowMs = tDelayed
            )
        )

        // Distinct new summary after the 30s burst window must NOT be dropped.
        assertFalse(
            NotificationGroupTracker.shouldSkipSummary(
                groupKey = "com.bank.app",
                summaryText = "تم سحب مبلغ 300 جنيه من ماكينة الصراف",
                nowMs = tDelayed
            )
        )

        // Same text after the 5m window expires is allowed through.
        assertFalse(
            NotificationGroupTracker.shouldSkipSummary(
                groupKey = "com.bank.app",
                summaryText = "تحويل وارد 1500 جنيه من احمد",
                nowMs = t0 + NotificationGroupTracker.TEXT_MATCH_WINDOW_MS + 1_000L
            )
        )
    }

    @Test
    fun `telegram header distinguishes notification rows from sms rows`() {
        val now = 1_765_000_000_000L
        val channel = TelegramChannel(TelegramCredentials(botToken = "111:abc", chatId = "-1001"))

        val notifRow = SmsDispatchEntity(
            id = 42L,
            originalSender = "إنستا باي",
            matchedSection = "إنستا باي",
            messageBody = "تم استلام تحويل بقيمة 250 جنيه",
            targetPhone = "",
            subscriptionId = -1,
            dedupeHash = "notif_abc123",
            destinationId = "d1",
            destinationLabel = "بوت ١",
            channel = DispatchChannelNames.TELEGRAM,
            createdAtMs = now
        )
        val smsRow = notifRow.copy(id = 43L, subscriptionId = 1, dedupeHash = "sms_xyz")
        val inboxRow = notifRow.copy(id = 44L, subscriptionId = -1, dedupeHash = "inbox:99")

        val notifFormatted = channel.formatMessage(notifRow, nowMs = now)
        val smsFormatted = channel.formatMessage(smsRow, nowMs = now)
        val inboxFormatted = channel.formatMessage(inboxRow, nowMs = now)

        assertTrue(notifFormatted.contains("#42 | إشعار |"))
        assertTrue(smsFormatted.contains("#43 | SMS |"))
        assertTrue(inboxFormatted.contains("#44 | SMS |"))
    }

    @Test
    fun `telegram default client forces HTTP 1_1 for VPN and mobile handoff stability`() {
        val protocols = TelegramChannel.defaultClient().protocols
        assertEquals(listOf(Protocol.HTTP_1_1), protocols)
    }
}
