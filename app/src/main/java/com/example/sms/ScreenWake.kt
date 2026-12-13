package com.example.sms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Turns the display on when something is captured, which is what she asked for on 10 December:
 * "لو التقط اشعار ينشط الشاشه علشان يبقي الشاشه يقظة". A CPU wake lock is not that; the screen
 * itself has to light up.
 *
 * How it works, and where Android limits it: a background app cannot start an activity at will on
 * modern versions, so the display is woken the way the platform allows, with a notification carrying
 * a full-screen intent that opens [ScreenWakeActivity], which asks the window to turn the screen on
 * and show over the lock screen. On Android 14 and later the system grants that full-screen intent
 * to calling and alarm apps by default; for an app like this one the shop owner has to allow
 * full-screen notifications for it, and without that the system shows a heads-up notification
 * instead and the display does not light. That is stated to her rather than hidden.
 */
object ScreenWake {

    const val CHANNEL_ID = "capture_wake"
    const val NOTIFICATION_ID = 8801

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.screen_wake_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.screen_wake_channel_why)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
    }

    /** The notification, built on its own so a test can assert it carries a full-screen intent. */
    fun buildNotification(context: Context): Notification {
        val intent = Intent(context, ScreenWakeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle(context.getString(R.string.screen_wake_title))
            .setContentText(context.getString(R.string.screen_wake_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(10_000L)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .build()
    }

    /**
     * Wakes the display. Called after a capture has actually been queued, never before: a screen
     * lighting up for a message that was then dropped would be a lie.
     */
    fun wake(context: Context) {
        // The wake rides on a notification, so it needs the notification permission on the versions
        // that have one. Without it the platform refuses the call, and the screen simply stays off.
        if (!canNotify(context)) return
        try {
            ensureChannel(context)
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, buildNotification(context))
        } catch (_: SecurityException) {
            // No notification permission on this phone: the display simply stays off.
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
