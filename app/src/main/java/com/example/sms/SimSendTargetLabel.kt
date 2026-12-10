package com.example.sms

/**
 * The line that tells the shop which SIM a message will go out on, before it goes.
 *
 * On a dual-SIM phone this is the difference between a message arriving from the line the customer
 * knows and one arriving from a line they do not answer.
 */
object SimSendTargetLabel {

    const val AUTOMATIC = "اختر شريحة الإرسال عند وجود أكثر من شريحة."
    const val MISSING = "شريحة الإرسال المختارة غير متاحة. لن يُستخدم بديل."

    fun resolve(preferredSubscriptionId: Int, activeSims: List<SimSlotInfo>): SimSlotInfo? =
        if (preferredSubscriptionId < 0) activeSims.singleOrNull()
        else activeSims.firstOrNull { it.subscriptionId == preferredSubscriptionId }

    fun describe(preferredSubscriptionId: Int, activeSims: List<SimSlotInfo>): String {
        val sim = resolve(preferredSubscriptionId, activeSims)
            ?: return if (preferredSubscriptionId < 0 && activeSims.size > 1) AUTOMATIC else MISSING
        val carrier = sim.carrierName.trim().takeIf { it.isNotEmpty() }?.let { " / $it" }.orEmpty()
        return "سيتم الإرسال عبر: شريحة ${sim.slotIndex}: ${sim.displayName}$carrier"
    }
}
