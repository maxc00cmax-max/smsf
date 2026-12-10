package com.example

import android.app.Notification
import android.app.NotificationManager
import com.example.sms.NotificationNoisePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Messages is doing work in the background" is not a message, and it must not be forwarded even
 * when ongoing capture is on. A wallet or bank alert is a message and must still go out.
 */
class NotificationNoisePolicyTest {

    private val ongoing = Notification.FLAG_ONGOING_EVENT
    private val foreground = Notification.FLAG_FOREGROUND_SERVICE

    @Test
    fun theMessagesBackgroundWorkNotificationIsSkipped() {
        assertTrue(
            NotificationNoisePolicy.isBackgroundService(
                ongoing or foreground,
                Notification.CATEGORY_SERVICE,
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    @Test
    fun anOngoingServiceNotificationIsSkippedEvenAtDefaultImportance() {
        assertTrue(
            NotificationNoisePolicy.isBackgroundService(ongoing, Notification.CATEGORY_SERVICE, NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    @Test
    fun aQuietProgressNotificationIsSkipped() {
        assertTrue(
            NotificationNoisePolicy.isBackgroundService(0, Notification.CATEGORY_PROGRESS, NotificationManager.IMPORTANCE_MIN)
        )
    }

    @Test
    fun aForegroundServiceWithNoCategoryIsSkippedWhenItIsQuietAndOngoing() {
        assertTrue(
            NotificationNoisePolicy.isBackgroundService(
                ongoing or foreground,
                null,
                NotificationManager.IMPORTANCE_MIN
            )
        )
    }

    @Test
    fun aWalletOrBankAlertIsStillForwarded() {
        assertFalse(NotificationNoisePolicy.isBackgroundService(0, Notification.CATEGORY_MESSAGE, NotificationManager.IMPORTANCE_HIGH))
        assertFalse(NotificationNoisePolicy.isBackgroundService(0, null, NotificationManager.IMPORTANCE_DEFAULT))
        assertFalse(
            NotificationNoisePolicy.isBackgroundService(ongoing, null, NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    @Test
    fun aMessageCategoryIsNeverTreatedAsServiceNoise() {
        assertFalse(
            NotificationNoisePolicy.isBackgroundService(
                ongoing or foreground,
                Notification.CATEGORY_MESSAGE,
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    @Test
    fun anOngoingBankAlertAtDefaultImportanceIsKept() {
        assertFalse(
            NotificationNoisePolicy.isBackgroundService(
                ongoing,
                Notification.CATEGORY_STATUS,
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }
}
