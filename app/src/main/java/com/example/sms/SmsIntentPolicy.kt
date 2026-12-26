package com.example.sms

import android.provider.Telephony

/**
 * Which broadcast means "a message arrived".
 *
 * Android delivers SMS_RECEIVED to every app with the permission, except the app that is the default
 * SMS app: that one gets SMS_DELIVER instead. Listening to only the first meant capture went silent
 * on the phone where the app was made the messaging app - the one change a shop owner makes without
 * thinking about it.
 */
internal object SmsIntentPolicy {

    fun isInboundSms(action: String?): Boolean =
        action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION ||
            action == Telephony.Sms.Intents.SMS_DELIVER_ACTION
}
