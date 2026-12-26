package com.example

import com.example.data.NotificationCapturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The plain snapshot the notification listener reads on every notification.
 *
 * It is written by the settings save and read by the listener, so a field that does not survive the
 * round trip is a switch that does nothing. Capture-all in particular has to come back out of the
 * preferences, not just out of the vault.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationCapturePolicyStoreTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun theChosenAppsSurviveTheRoundTrip() {
        NotificationCapturePolicy.save(context, enabled = true, packages = setOf("com.bank.app", "com.wallet"), captureAll = false)
        val snapshot = NotificationCapturePolicy.load(context)
        assertTrue(snapshot.enabled)
        assertFalse(snapshot.captureAll)
        assertEquals(setOf("com.bank.app", "com.wallet"), snapshot.packages)
        assertTrue(snapshot.allows("com.bank.app"))
        assertFalse(snapshot.allows("com.whatsapp"))
    }

    @Test
    fun switchingTheSourceOffClosesTheSnapshotTheListenerReads() {
        // The capability switch writes through the same save, so the listener must see the change on
        // its very next notification without the service being killed and rebound.
        NotificationCapturePolicy.save(context, enabled = true, packages = setOf("com.bank.app"))
        assertTrue(NotificationCapturePolicy.load(context).allows("com.bank.app"))

        NotificationCapturePolicy.save(context, enabled = false, packages = setOf("com.bank.app"))
        assertFalse(NotificationCapturePolicy.load(context).allows("com.bank.app"))

        NotificationCapturePolicy.save(context, enabled = true, packages = setOf("com.bank.app"))
        assertTrue(NotificationCapturePolicy.load(context).allows("com.bank.app"))
    }

    @Test
    fun captureAllSurvivesTheRoundTripAndKeepsTheList() {
        NotificationCapturePolicy.save(context, enabled = true, packages = setOf("com.bank.app"), captureAll = true)
        val snapshot = NotificationCapturePolicy.load(context)
        assertTrue(snapshot.captureAll)
        assertEquals("the list is kept for when the switch goes off", setOf("com.bank.app"), snapshot.packages)
        assertTrue(snapshot.allows("com.whatsapp"))
    }

    @Test
    fun turningNotificationForwardingOffStopsEverythingEvenInCaptureAll() {
        NotificationCapturePolicy.save(context, enabled = false, packages = setOf("com.bank.app"), captureAll = true)
        val snapshot = NotificationCapturePolicy.load(context)
        assertFalse(snapshot.enabled)
        assertFalse(snapshot.allows("com.bank.app"))
        assertFalse(snapshot.allows("com.whatsapp"))
    }

    @Test
    fun theOngoingSwitchSurvivesTheRoundTrip() {
        NotificationCapturePolicy.save(
            context,
            enabled = true,
            packages = setOf("com.bank.app"),
            captureAll = false,
            captureOngoing = false
        )
        assertFalse("the listener must see the switch before it reads anything", NotificationCapturePolicy.load(context).captureOngoing)

        NotificationCapturePolicy.save(context, enabled = true, packages = setOf("com.bank.app"), captureOngoing = true)
        assertTrue(NotificationCapturePolicy.load(context).captureOngoing)
    }

    @Test
    fun aFreshInstallReadsNothing() {
        val snapshot = NotificationCapturePolicy.load(context)
        assertFalse(snapshot.enabled)
        assertFalse(snapshot.captureAll)
        assertTrue(snapshot.packages.isEmpty())
        assertFalse(snapshot.allows("com.bank.app"))
    }
}
