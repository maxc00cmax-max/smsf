package com.example.sms

/**
 * The line that tells the shop which SIM a message will go out on, before it goes.
 *
 * On a dual-SIM phone this is the difference between a message arriving from the line the customer
 * knows and one arriving from a line they do not answer.
 */
object SimSendTargetLabel {

    const val AUTOMATIC = "سيتم الإرسال عبر: الشريحة الافتراضية للهاتف (تلقائي)"
    const val MISSING = "الشريحة المختارة غير موجودة الآن، سيُستخدم الافتراضي"

    fun describe(preferredSubscriptionId: Int, activeSims: List<SimSlotInfo>): String {
        if (preferredSubscriptionId <= 0) return AUTOMATIC
        val sim = activeSims.firstOrNull { it.subscriptionId == preferredSubscriptionId } ?: return MISSING
        val carrier = sim.carrierName.trim().takeIf { it.isNotEmpty() }?.let { " — $it" }.orEmpty()
        return "سيتم الإرسال عبر: شريحة ${sim.slotIndex}: ${sim.displayName}$carrier"
    }
}
