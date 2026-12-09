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
        if (preferredSubscriptionId > 0) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val base = context.getSystemService(SmsManager::class.java)
                base?.createForSubscriptionId(preferredSubscriptionId)
                    ?: SmsManager.getSmsManagerForSubscriptionId(preferredSubscriptionId)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(preferredSubscriptionId)
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
        } else {
            SmsManager.getDefault()
        }
    }
}
