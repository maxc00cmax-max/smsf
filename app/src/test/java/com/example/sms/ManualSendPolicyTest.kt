package com.example.sms

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round nine: three buttons sent outside the licence gate.
 *
 * This file fails if the retry button can send without a live licence or with forwarding off, if a
 * test send can send without a live licence, if the two refusals are collapsed so she is told the
 * wrong reason, or if a licensed phone with forwarding on stops being allowed to send (which would
 * leave the buttons dead on a working phone).
 */
class ManualSendPolicyTest {

    @Test
    fun `a live licence with forwarding on retries`() {
        assertEquals(
            ManualSendPolicy.Action.SEND,
            ManualSendPolicy.retry(licenceActive = true, forwardingEnabled = true)
        )
    }

    @Test
    fun `no live licence refuses a retry and names the licence`() {
        assertEquals(
            ManualSendPolicy.Action.REFUSE_NOT_LICENSED,
            ManualSendPolicy.retry(licenceActive = false, forwardingEnabled = true)
        )
    }

    @Test
    fun `forwarding switched off refuses a retry and names forwarding`() {
        assertEquals(
            ManualSendPolicy.Action.REFUSE_FORWARDING_OFF,
            ManualSendPolicy.retry(licenceActive = true, forwardingEnabled = false)
        )
    }

    @Test
    fun `both off names the licence, the reason she has to fix first`() {
        assertEquals(
            ManualSendPolicy.Action.REFUSE_NOT_LICENSED,
            ManualSendPolicy.retry(licenceActive = false, forwardingEnabled = false)
        )
    }

    @Test
    fun `a test send needs a live licence and nothing else`() {
        assertEquals(
            ManualSendPolicy.Action.SEND,
            ManualSendPolicy.testSend(licenceActive = true)
        )
        assertEquals(
            ManualSendPolicy.Action.REFUSE_NOT_LICENSED,
            ManualSendPolicy.testSend(licenceActive = false)
        )
    }
}
