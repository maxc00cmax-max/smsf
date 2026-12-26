package com.example

import com.example.sms.SmsIntentPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round five of the audit: nothing is skipped because of how Android delivered it.
 *
 * The same arrival has two broadcast names depending on whether this app is the default SMS app.
 * Listening to one of them meant capture stopped on the phone where she made it her messaging app.
 */
class SmsIntentPolicyTest {

    @Test
    fun bothBroadcastNamesAreTreatedAsAnArrival() {
        assertTrue(SmsIntentPolicy.isInboundSms("android.provider.Telephony.SMS_RECEIVED"))
        assertTrue(SmsIntentPolicy.isInboundSms("android.provider.Telephony.SMS_DELIVER"))
    }

    @Test
    fun anythingElseIsNotAnArrival() {
        assertFalse(SmsIntentPolicy.isInboundSms(null))
        assertFalse(SmsIntentPolicy.isInboundSms("android.intent.action.BOOT_COMPLETED"))
        assertFalse(SmsIntentPolicy.isInboundSms(""))
    }
}
