package com.example

import com.example.data.NotificationCapturePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the notification listener may read an app's notification text at all.
 *
 * The listener sees every notification the phone posts. Anything it is not allowed to read must be
 * refused before the title and body are extracted, so these are the rules that keep the app out of
 * a shop owner's personal messages.
 */
class NotificationCapturePolicyTest {

    @Test
    fun readsOnlyAppsTheShopSelected() {
        val snapshot = NotificationCapturePolicy.Snapshot(enabled = true, packages = setOf("com.bank.app"))
        assertTrue(snapshot.allows("com.bank.app"))
        assertFalse(snapshot.allows("com.whatsapp"))
    }

    @Test
    fun readsNothingWhileNotificationForwardingIsOff() {
        val snapshot = NotificationCapturePolicy.Snapshot(enabled = false, packages = setOf("com.bank.app"))
        assertFalse(snapshot.allows("com.bank.app"))
    }

    @Test
    fun anEmptySelectionReadsNothing() {
        val snapshot = NotificationCapturePolicy.Snapshot(enabled = true, packages = emptySet())
        assertFalse(snapshot.allows("com.bank.app"))
        assertFalse(snapshot.allows(""))
    }
}
