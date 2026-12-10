package com.example

import com.example.sms.SimSendTargetLabel
import com.example.sms.SimSlotInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line that tells the shop which SIM a message will go out on.
 *
 * On a dual-SIM phone the wrong line is a message the customer never answers, so the app has to say
 * which one it will use before it sends, and has to say so honestly when the chosen SIM is gone.
 */
class SimSendTargetLabelTest {

    private val sims = listOf(
        SimSlotInfo(subscriptionId = 3, slotIndex = 1, displayName = "Vodafone", carrierName = "VF EG"),
        SimSlotInfo(subscriptionId = 4, slotIndex = 2, displayName = "Orange", carrierName = "Orange EG")
    )

    @Test
    fun theChosenSimIsNamedWithItsSlotAndCarrier() {
        assertEquals(
            "سيتم الإرسال عبر: شريحة 1: Vodafone / VF EG",
            SimSendTargetLabel.describe(preferredSubscriptionId = 3, activeSims = sims)
        )
    }

    @Test
    fun theSecondSimIsNamedTheSameWay() {
        assertTrue(
            SimSendTargetLabel.describe(preferredSubscriptionId = 4, activeSims = sims).contains("شريحة 2")
        )
    }

    @Test
    fun automaticSaysSo() {
        assertEquals(SimSendTargetLabel.AUTOMATIC, SimSendTargetLabel.describe(-1, sims))
        assertEquals(SimSendTargetLabel.MISSING, SimSendTargetLabel.describe(0, sims))
        assertEquals(null, SimSendTargetLabel.resolve(-1, sims))
        val first = sims.first().copy(subscriptionId = 0)
        assertEquals(first, SimSendTargetLabel.resolve(0, listOf(first, sims.last())))
        assertEquals(first, SimSendTargetLabel.resolve(-1, listOf(first)))
        assertEquals(null, SimSendTargetLabel.resolve(0, listOf(sims.last())))
    }

    @Test
    fun aChosenSimThatIsNoLongerInThePhoneIsReportedAsMissing() {
        assertEquals(SimSendTargetLabel.MISSING, SimSendTargetLabel.describe(preferredSubscriptionId = 9, activeSims = sims))
        assertEquals(SimSendTargetLabel.MISSING, SimSendTargetLabel.describe(preferredSubscriptionId = 3, activeSims = emptyList()))
    }

    @Test
    fun aSimWithoutACarrierNameStillReadsCleanly() {
        val plain = listOf(SimSlotInfo(subscriptionId = 5, slotIndex = 1, displayName = "شريحة 1", carrierName = ""))
        assertEquals("سيتم الإرسال عبر: شريحة 1: شريحة 1", SimSendTargetLabel.describe(5, plain))
    }
}
