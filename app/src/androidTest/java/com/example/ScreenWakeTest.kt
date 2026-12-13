package com.example

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.sms.ScreenWake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The screen wake she asked for on 10 December: "لو التقط اشعار ينشط الشاشه علشان يبقي الشاشه يقظة".
 *
 * What would have to break for these tests to fail: the wake notification losing its full-screen
 * intent (which is the only thing that makes Android light the display), the channel dropping below
 * high importance (which turns it into a silent entry in the shade), or the permission that allows
 * the full-screen intent disappearing from the manifest.
 */
@RunWith(AndroidJUnit4::class)
class ScreenWakeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theWakeNotificationCarriesAFullScreenIntent() {
        val notification = ScreenWake.buildNotification(context)
        assertNotNull(
            "without a full-screen intent Android never lights the display",
            notification.fullScreenIntent
        )
        assertEquals(Notification.CATEGORY_EVENT, notification.category)
        assertTrue(
            "the full-screen intent must be the activity that turns the screen on",
            notification.fullScreenIntent!!.isActivity
        )
    }

    @Test
    fun theWakeChannelIsHighImportance() {
        ScreenWake.ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(ScreenWake.CHANNEL_ID)
        assertNotNull("the wake channel must exist once it is asked for", channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
    }
}
