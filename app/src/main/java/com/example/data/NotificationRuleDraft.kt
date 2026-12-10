package com.example.data

/**
 * One notification-rule save, in one object.
 *
 * The screen and the view model used to pass seven positional values through four lambda layers,
 * which is how a switch ends up wired to the wrong field. Adding the ongoing and capture-all
 * switches to that list is the point where it stops being readable.
 */
data class NotificationRuleDraft(
    val enabled: Boolean,
    val selectedPackages: Set<String>,
    val captureAll: Boolean,
    val captureOngoing: Boolean,
    val mode: NotificationFormatMode,
    val pattern: String,
    val sampleTitle: String,
    val sampleBody: String
)
