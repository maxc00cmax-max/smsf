package com.example.sms

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager

data class SimSlotInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String
)

object SimSlotHelper {

    /**
     * The SIM a message arrived on, in the words she reads: slot number plus the name the platform
     * gives it. Empty for a notification (there is no SIM) and for an unknown subscription.
     */
    @SuppressLint("MissingPermission")
    fun describe(context: Context, subscriptionId: Int): String {
        if (subscriptionId < 0) return ""
        val info = getActiveSims(context).firstOrNull { it.subscriptionId == subscriptionId }
        return labelFor(subscriptionId, info)
    }

    /**
     * The line the shop reads. Pure, so the words are tested without a phone: the slot number and the
     * carrier the platform reports, and never a guess when the platform gives nothing.
     */
    fun labelFor(subscriptionId: Int, info: SimSlotInfo?): String {
        if (subscriptionId < 0) return ""
        if (info == null) return "شريحة $subscriptionId"
        val carrier = info.carrierName.trim().ifBlank { info.displayName.trim() }
        return if (carrier.isBlank()) "شريحة ${info.slotIndex}" else "شريحة ${info.slotIndex} · $carrier"
    }

    @SuppressLint("MissingPermission")
    fun getActiveSims(context: Context): List<SimSlotInfo> {
        if (!PermissionsHelper.hasPhoneStatePermission(context)) return emptyList()
        return runCatching {
            val subMgr = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                ?: return emptyList()
            val list = subMgr.activeSubscriptionInfoList.orEmpty()
            list.map { info ->
                SimSlotInfo(
                    subscriptionId = info.subscriptionId,
                    slotIndex = info.simSlotIndex + 1,
                    displayName = info.displayName?.toString()?.ifBlank { "شريحة ${info.simSlotIndex + 1}" }
                        ?: "شريحة ${info.simSlotIndex + 1}",
                    carrierName = info.carrierName?.toString().orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    @Suppress("DEPRECATION")
    fun resolveSmsManager(context: Context, preferredSubscriptionId: Int): SmsManager {
        require(preferredSubscriptionId >= 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java)
            base?.createForSubscriptionId(preferredSubscriptionId)
                ?: SmsManager.getSmsManagerForSubscriptionId(preferredSubscriptionId)
        } else {
            SmsManager.getSmsManagerForSubscriptionId(preferredSubscriptionId)
        }
    }
}
