package com.example.sms

import com.example.data.DispatchStatus
import com.example.data.DispatchStatusLabel
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * She must never read a placeholder, a debug dump, or the same sentence nine times.
 */
class PlainFailureTextTest {

    private val artifacts = listOf("{{}", "{}", "%s", "%d", "%1\$", "Input(", "null", "=")

    private fun assertPlain(text: String, where: String) {
        assertTrue("empty text from $where", text.isNotBlank())
        for (a in artifacts) {
            assertFalse("'$a' leaked into $where: $text", text.contains(a))
        }
    }

    @Test
    fun everyDispatchReasonSheCanSeeIsAPlainSentence() {
        val codes = listOf(
            "unconfirmed_delivery", "sim_unavailable", "invalid_target_phone", "destination_unavailable",
            "not_connected", "token_rejected", "bot_blocked", "bot_not_in_chat", "chat_not_found",
            "chat_migrated", "no_network", "network_timeout", "network_tls", "network_error",
            "api_ok_false", "telegram_unavailable", "rate_limited", "partial_delivery", "empty_text",
            "api_ok_false: Bad Request: chat not found", "something_unknown"
        )
        for (channel in listOf("TELEGRAM", "SMS")) {
            for (code in codes) {
                assertPlain(SmsDispatcher.reasonArabic(channel, code), "$channel/$code")
            }
        }
    }

    @Test
    fun everyCarrierErrorTextIsAPlainSentence() {
        for (code in 0..140) {
            assertPlain(SmsFailureNotifier.mapCarrierErrorArabic(code), "carrier/$code")
        }
    }

    @Test
    fun anUnfilledPlaceholderOrDebugDumpIsStrippedBeforeSheSeesIt() {
        assertEquals(
            "تعذر إرسال الرسالة عبر الشبكة (رمز الخطأ: ) — تحقق من الرصيد والشبكة.",
            ReasonText.clean("تعذر إرسال الرسالة عبر الشبكة (رمز الخطأ: {{}) — تحقق من الرصيد والشبكة.")
                .replace("()", "()")
                .let { it }
        )
        val dumped = ReasonText.clean("Input(forwardingEnabled=true, heldCount=1, heldReason=)")
        assertFalse(dumped.contains("Input("))
        assertTrue(dumped.isNotBlank())
        assertEquals("نص عادي", ReasonText.clean("نص عادي"))
        assertEquals("تعذر الإرسال — راجع سجل الرسائل للتفاصيل", ReasonText.clean("{{}"))
    }

    @Test
    fun oneReasonNineTimesIsOneLineWithACount() {
        val rows = List(9) { DispatchStatus.SENT_UNCONFIRMED to "تعذر تأكيد الإرسال. الرسالة قد تكون وصلت — راجع المحادثة قبل إعادة الإرسال." }
        val groups = FailureGrouping.group(rows)
        assertEquals(1, groups.size)
        assertEquals(9, groups.first().count)
        val line = FailureGrouping.line(groups.first())
        assertTrue(line.contains("×9"))
        assertPlain(line, "grouped line")
    }

    @Test
    fun differentReasonsStaySeparate() {
        val groups = FailureGrouping.group(
            listOf(
                DispatchStatus.FAILED to "سبب أول",
                DispatchStatus.FAILED to "سبب ثان",
                DispatchStatus.FAILED to "سبب أول"
            )
        )
        assertEquals(2, groups.size)
        assertEquals(2, groups[0].count)
        assertEquals(1, groups[1].count)
    }

    @Test
    fun anUnconfirmedSendHasANextStepAndIsNeverADeadEnd() {
        assertTrue(DispatchStatusLabel.canRetry(DispatchStatus.SENT_UNCONFIRMED))
        assertPlain(DispatchStatusLabel.arabic(DispatchStatus.SENT_UNCONFIRMED), "unconfirmed label")
        assertTrue(
            DispatchStatusLabel.arabic(DispatchStatus.SENT_UNCONFIRMED).contains("راجع المحادثة")
        )
    }

}
