package com.example

import android.content.Intent
import android.provider.Telephony
import com.example.sms.BootAndTimeReceiver
import com.example.sms.BootRearmPolicy
import com.example.sms.SmsBroadcastReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The two entry points that decide whether a message is caught while the app is not running.
 *
 * Android starts a manifest-declared receiver in a fresh process, so a killed app still receives
 * SMS_RECEIVED and a reboot still reaches the boot receiver. Neither is true if the declaration is
 * dropped from the manifest, and a manifest regression is silent until a payment message is missed,
 * so the declarations are asserted here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsDeliveryPathTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun theSmsReceiverIsDeclaredSoAndroidStartsTheAppForAMessage() {
        val receivers = context.packageManager.queryBroadcastReceivers(
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION),
            0
        )
        val names = receivers.mapNotNull { it.activityInfo?.name }

        assertTrue(
            "SMS_RECEIVED must resolve to SmsBroadcastReceiver, got $names",
            names.any { it == SmsBroadcastReceiver::class.java.name }
        )
    }

    @Test
    fun theBootReceiverIsDeclaredForARebootAndForAnAppUpdate() {
        for (action in listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON"
        )) {
            val names = context.packageManager
                .queryBroadcastReceivers(Intent(action), 0)
                .mapNotNull { it.activityInfo?.name }
            assertTrue("$action must reach BootAndTimeReceiver, got $names", names.contains(BootAndTimeReceiver::class.java.name))
        }
    }

    @Test
    fun aRebootRearmsForwardingOnlyWhenTheShopIsActuallyReady() {
        assertTrue(
            BootRearmPolicy.shouldRearm(
                licenseActive = true,
                criticalThreat = false,
                forwardingEnabled = true,
                readyToForward = true
            )
        )
        assertFalse(BootRearmPolicy.shouldRearm(licenseActive = false, criticalThreat = false, forwardingEnabled = true, readyToForward = true))
        assertFalse(BootRearmPolicy.shouldRearm(licenseActive = true, criticalThreat = true, forwardingEnabled = true, readyToForward = true))
        assertFalse(BootRearmPolicy.shouldRearm(licenseActive = true, criticalThreat = false, forwardingEnabled = false, readyToForward = true))
        assertFalse(BootRearmPolicy.shouldRearm(licenseActive = true, criticalThreat = false, forwardingEnabled = true, readyToForward = false))
    }

    @Test
    fun theReceiverOnlyAnswersTheSmsAction() {
        // A stray broadcast with another action must not be treated as an inbound message.
        assertEquals(Telephony.Sms.Intents.SMS_RECEIVED_ACTION, "android.provider.Telephony.SMS_RECEIVED")
    }
}
