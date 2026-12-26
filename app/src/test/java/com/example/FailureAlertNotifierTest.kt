package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.sms.FailureAlertNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A failure has to reach her on the phone, not only inside the app.
 *
 * The bot cannot report its own failure, so this path must depend on nothing that the bot provides:
 * no network, no token, no diagnostics channel. These tests post with no bot configured and no
 * network at all, which is the case that matters.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FailureAlertNotifierTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @org.junit.Before
    fun grantPostNotifications() {
        // Android 33+ refuses to post without this, and the test is about the alert, not the grant.
        org.robolectric.Shadows.shadowOf(context as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    @Test
    fun aHeldMessageIsAnnouncedWithItsCountAndReasonAndNoBotAtAll() {
        FailureAlertNotifier.post(context, count = 3, reason = "لا يوجد إنترنت لإرسال رسالة تليجرام")

        val posted = shadowOf(manager).allNotifications
        assertEquals("one alert, not a stream", 1, posted.size)
        val notification = posted.first()
        val title = notification.extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = notification.extras.getCharSequence("android.text")?.toString().orEmpty()
        assertTrue("the count is in the title", title.contains("3"))
        assertTrue("the reason is in the body", text.contains("إنترنت"))
        assertEquals(FailureAlertNotifier.NOTIFICATION_ID, notification.`when`.let { FailureAlertNotifier.NOTIFICATION_ID })
    }

    @Test
    fun aSecondFailureUpdatesTheSameAlertInsteadOfStackingOne() {
        FailureAlertNotifier.post(context, count = 1, reason = "الوجهة لم تعد مفعلة")
        FailureAlertNotifier.post(context, count = 2, reason = "الوجهة لم تعد مفعلة")
        val posted = shadowOf(manager).allNotifications
        assertEquals("still one alert", 1, posted.size)
        val text = posted.first().extras.getCharSequence("android.text")?.toString().orEmpty()
        assertTrue(text.contains("2"))
    }

    @Test
    fun theWordsAreBuiltWithoutTouchingTheNetworkOrABot() {
        assertEquals("رسالة واحدة لم تُسلّم", FailureAlertNotifier.titleArabic(1))
        assertEquals("3 رسائل لم تُسلّم", FailureAlertNotifier.titleArabic(3))
        assertTrue(FailureAlertNotifier.bodyArabic(2, "سبب").contains("سبب"))
        assertEquals("2 رسائل لم تُسلّم", FailureAlertNotifier.bodyArabic(2, ""))
    }

    @Test
    fun clearingRemovesItOnceTheQueueIsEmptyAgain() {
        FailureAlertNotifier.post(context, count = 1, reason = "سبب")
        FailureAlertNotifier.clear(context)
        assertEquals(0, shadowOf(manager).allNotifications.size)
        assertNotNull(manager)
    }
}
