package com.example.data

/**
 * Whether a destination may be changed right now.
 *
 * The destination list is the setting that matters most: whoever can edit it can point every captured
 * message at their own number, and the app will forward there faithfully. So it locks with the rest of
 * the settings once the shop is running.
 *
 * The way through is the door she already named, the admin token: an admin session opened with it may
 * change a destination, and nothing else may. That keeps a shop that changes its number movable, and
 * keeps a phone someone else is holding useless. Nothing is wiped by either action.
 */
object DestinationLockPolicy {

    fun canChange(settingsLocked: Boolean, adminSessionActive: Boolean): Boolean =
        !settingsLocked || adminSessionActive
}
