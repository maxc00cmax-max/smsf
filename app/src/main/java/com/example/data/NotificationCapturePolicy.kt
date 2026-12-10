package com.example.data

import android.content.Context

/**
 * Which apps the notification listener is allowed to read at all.
 *
 * The listener sees every notification the phone posts, so the selection has to be decided before
 * the title and body are extracted, not after. That decision must also be cheap: opening the
 * encrypted vault costs a key derivation and a decrypt per value, which is far too much work to do
 * on every notification. Package names are not secrets, so this snapshot lives in plain
 * preferences and is rewritten by the same call that saves the forwarding configuration.
 */
object NotificationCapturePolicy {

    private const val PREFS_NAME = "hisn_notification_capture"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACKAGES = "packages"

    data class Snapshot(val enabled: Boolean, val packages: Set<String>) {

        /**
         * False unless the shop turned notification forwarding on and chose this app. An empty
         * selection means nothing is read: the shop has not said which apps matter yet, so no app
         * gets to have its notifications copied to the dashboard.
         */
        fun allows(packageName: String): Boolean =
            enabled && packageName.isNotEmpty() && packageName in packages
    }

    fun load(context: Context): Snapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val packages = prefs.getString(KEY_PACKAGES, null)
            .orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        return Snapshot(enabled = prefs.getBoolean(KEY_ENABLED, false), packages = packages)
    }

    fun save(context: Context, enabled: Boolean, packages: Set<String>) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_PACKAGES, packages.joinToString(","))
            .apply()
    }
}
