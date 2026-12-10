package com.example.sms

import android.app.Notification
import android.app.NotificationManager

/**
 * "Messages is doing work in the background" and the progress bars a foreground service posts are
 * not messages. They are skipped before any text is read, and the skip is recorded like every other
 * outcome so a shop can see it instead of wondering.
 *
 * The rule asks for positive evidence of service noise, because dropping a real wallet or bank
 * alert costs the shop more than forwarding one progress bar: a service or progress category, or a
 * foreground-service flag on a quiet ongoing notification. A bank alert keeps its own category and
 * importance, so it still goes out.
 */
internal object NotificationNoisePolicy {

    fun isBackgroundService(flags: Int, category: String?, importance: Int?): Boolean {
        // A message is a message even when a service posted it.
        if (category == Notification.CATEGORY_MESSAGE) return false
        val ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0
        val foregroundService = flags and Notification.FLAG_FOREGROUND_SERVICE != 0
        val quiet = importance != null && importance <= NotificationManager.IMPORTANCE_LOW
        val serviceCategory = category == Notification.CATEGORY_SERVICE
        val progressCategory = category == Notification.CATEGORY_PROGRESS
        if (serviceCategory || progressCategory) return quiet || ongoing || foregroundService
        return foregroundService && ongoing && quiet
    }
}
