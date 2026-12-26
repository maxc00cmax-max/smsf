package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.sms.BotPoolCoordinator
import com.example.sms.OperationalEventLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The exact text the network callback writes, through the exact call the callback makes.
 *
 * This is the path that killed the app at boot: the framework called the network callback on its own
 * thread, the callback logged a recovery line, and the sanitizer compiled a pattern that Android's
 * engine rejects. On the JVM the old pattern compiled, so nothing here failed until the phone did.
 * With the patterns fixed and `IcuRegex` guarding the compile, the same text now lands in the log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkCallbackTextTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `the recovery lines the network callback writes are recorded, not thrown`() {
        OperationalEventLog.record(
            context,
            OperationalEventLog.Kind.RECOVERY,
            "الشبكة",
            "عاد الاتصال بالإنترنت",
            "تم تحديث الاتصالات وبدء إرسال الرسائل المعلقة"
        )
        OperationalEventLog.record(
            context,
            OperationalEventLog.Kind.INFO,
            "الشبكة",
            "تغيّرت الشبكة أو VPN",
            "تم تجديد الاتصال لضمان عدم انقطاع الإرسال"
        )
        OperationalEventLog.record(
            context,
            OperationalEventLog.Kind.INFO,
            "الشبكة",
            "انقطع الاتصال مؤقتاً",
            "الرسائل محفوظة في الطابور وستُرسل فور عودة الشبكة"
        )

        val entries = OperationalEventLog.entries.value
        assertTrue("the recovery line must be in the log", entries.any { it.event == "الشبكة" })
        assertEquals("عاد الاتصال بالإنترنت", entries.first { it.reason.startsWith("عاد") }.reason)
    }

    @Test
    fun `a reason carrying a placeholder or an object dump reaches the log cleaned`() {
        OperationalEventLog.record(
            context,
            OperationalEventLog.Kind.FAILURE,
            "{{اسم البوت}}",
            "Input(internalId=7, retry=2)",
            "at com.example.sms.SmsDispatcher.send(SmsDispatcher.kt:412)"
        )

        val entry = OperationalEventLog.entries.value.first()
        assertTrue("placeholder must not survive: ${entry.event}", !entry.event.contains("{{"))
        assertTrue("object dump must not survive: ${entry.reason}", !entry.reason.contains("Input("))
        assertTrue(
            "stack frame must not survive: ${entry.resolution}",
            !entry.resolution.contains("at com.example")
        )
    }

    @Test
    fun `the failure alert text builds without a fault`() {
        val text = BotPoolCoordinator.buildFailureAlertText(
            failedBotLabel = "بوت {{الرئيسي}}",
            reasonArabic = "انتهت مهلة الاتصال",
            rescuedByBotLabel = null,
            lastMessagePreview = "Input(1, 2, 3)",
            pendingCount = 2
        )
        assertTrue(text.contains("انتهت مهلة الاتصال"))
        assertTrue("placeholder must not survive: $text", !text.contains("{{"))
        assertTrue("object dump must not survive: $text", !text.contains("Input("))
    }
}
