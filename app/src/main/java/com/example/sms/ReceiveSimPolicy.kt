package com.example.sms

import com.example.data.MissedReason

object ReceiveSimPolicy {
    const val ALL = -1

    fun skipReason(selected: Int, received: Int): String? = when {
        selected == ALL || selected == received -> null
        received < 0 -> MissedReason.RECEIVE_SIM_UNKNOWN
        else -> MissedReason.RECEIVE_SIM_FILTERED
    }

    fun describe(selected: Int, sims: List<SimSlotInfo>): String {
        if (selected == ALL) return "يتم التقاط رسائل كل الشرائح."
        val sim = sims.firstOrNull { it.subscriptionId == selected }
            ?: return "شريحة الاستقبال المختارة غير متاحة. لن تُلتقط رسائل الشرائح الأخرى."
        return "يتم التقاط رسائل شريحة ${sim.slotIndex} فقط (${sim.displayName})."
    }
}
