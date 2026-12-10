package com.example.data

import android.content.Context

/**
 * The one rule that decides whether the notification listener may read an app's notification.
 *
 * Capture-all wins over the selection and the selection is ignored while it is on. That is written
 * once, here, so the listener, the matcher and the settings test cannot disagree about it.
 */
object NotificationCaptureRule {

    fun allowsPackage(captureAll: Boolean, packages: Set<String>, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return if (captureAll) true else packageName in packages
    }
}

/**
 * Which apps the notification listener is allowed to read at all.
 *
 * The listener sees every notification the phone posts, so the selection has to be decided before
 * the title and body are extracted, not after. That decision must also be cheap: opening the
 * encrypted vault costs a key derivation and a decrypt per value, which is far too much work to do
 * on every notification. Package names are not secrets, so this snapshot lives in plain
 * preferences and is rewritten by the same call that saves the forwarding configuration.
 *
 * The chosen packages are kept while capture-all is on, so turning the switch back off returns the
 * shop to exactly the apps it had picked before, with nothing to redo.
 */
object NotificationCapturePolicy {

    private const val PREFS_NAME = "hisn_notification_capture"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACKAGES = "packages"
    private const val KEY_CAPTURE_ALL = "capture_all"
    private const val KEY_CAPTURE_ONGOING = "capture_ongoing"

    data class Snapshot(
        val enabled: Boolean,
        val packages: Set<String>,
        val captureAll: Boolean = false,
        val captureOngoing: Boolean = true
    ) {

        /**
         * False unless the shop turned notification forwarding on and either chose this app or
         * turned on capture-all. An empty selection with capture-all off means nothing is read: the
         * shop has not said which apps matter yet.
         */
        fun allows(packageName: String): Boolean =
            enabled && NotificationCaptureRule.allowsPackage(captureAll, packages, packageName)
    }

    fun load(context: Context): Snapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val packages = prefs.getString(KEY_PACKAGES, null)
            .orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        return Snapshot(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            packages = packages,
            captureAll = prefs.getBoolean(KEY_CAPTURE_ALL, false),
            captureOngoing = prefs.getBoolean(KEY_CAPTURE_ONGOING, true)
        )
    }

    fun save(
        context: Context,
        enabled: Boolean,
        packages: Set<String>,
        captureAll: Boolean = false,
        captureOngoing: Boolean = true
    ) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_PACKAGES, packages.joinToString(","))
            .putBoolean(KEY_CAPTURE_ALL, captureAll)
            .putBoolean(KEY_CAPTURE_ONGOING, captureOngoing)
            .apply()
    }
}
