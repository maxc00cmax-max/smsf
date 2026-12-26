package com.example

import com.example.sms.ProofState
import com.example.ui.user.Capability
import com.example.ui.user.CapabilityDisplay
import com.example.ui.user.CapabilityState
import com.example.ui.user.CapabilityStatusPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round three of the audit: what a capability row is allowed to claim.
 *
 * Three separate claims used to be mixed into one green word: the switch is on, the settings are
 * complete, and it works. The row now separates them, and a failure the pipeline actually saw is
 * shown as a failure with its own reason rather than as "not proven yet".
 */
class CapabilityProofStateTest {

    private fun telegram(proof: ProofState, detail: String? = null) = CapabilityStatusPolicy.telegram(
        forwardingEnabled = true,
        connected = true,
        destinationReady = true,
        proof = proof,
        proofDetail = detail
    )

    @Test
    fun aConfiguredCapabilityWithNoEvidenceIsUnprovenNotGreen() {
        val state = telegram(ProofState.UNKNOWN, "لم يصل أي شيء إلى تليجرام بعد")
        assertEquals(CapabilityDisplay.UNPROVEN, state.display)
        assertEquals(Capability.TELEGRAM, state.capability)
    }

    @Test
    fun aProvenCapabilityIsTheOnlyGreenOne() {
        assertEquals(CapabilityDisplay.PROVEN, telegram(ProofState.PROVEN, "آخر رسالة وصلت البوت").display)
    }

    @Test
    fun aFailureTheChannelReportedIsABlockerWithItsReason() {
        val state = telegram(ProofState.FAILED, "البوت محظور من المحادثة، أرسل Start للبوت من جديد")
        assertEquals(CapabilityDisplay.BLOCKED, state.display)
        assertEquals("البوت محظور من المحادثة، أرسل Start للبوت من جديد", state.proofDetailArabic)
    }

    @Test
    fun aStaleProofIsNotGreenEither() {
        assertEquals(CapabilityDisplay.UNPROVEN, telegram(ProofState.STALE, "آخر إرسال ناجح قبل أكثر من يوم").display)
    }

    @Test
    fun aMissingPermissionOutranksAnyProof() {
        val state = CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = true,
            smsEnabled = true,
            canReadSms = false,
            canReceiveSms = true,
            ruleVerified = true,
            destinationReady = true,
            proof = ProofState.PROVEN
        )
        assertEquals(CapabilityDisplay.BLOCKED, state.display)
        assertEquals("لم يُمنح إذن قراءة الرسائل — لا يمكن التقاط ما فات", state.blockingReason)
    }

    @Test
    fun aSwitchedOffCapabilityIsOffWhateverTheEvidenceSays() {
        val state = CapabilityState(
            capability = Capability.NOTIFICATIONS,
            enabled = false,
            ready = false,
            blockingReason = null,
            proof = ProofState.PROVEN
        )
        assertEquals(CapabilityDisplay.OFF, state.display)
    }
}
