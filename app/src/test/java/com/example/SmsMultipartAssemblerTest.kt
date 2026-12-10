package com.example

import com.example.sms.SmsMultipartAssembler
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A long SMS arrives as several parts in one broadcast.
 *
 * Two failures are visible to a customer: a fragment forwarded per part (three messages, three
 * charges, unreadable), and parts joined out of order (a garbled amount). Both are decided here.
 */
class SmsMultipartAssemblerTest {

    private fun part(sender: String, body: String) = SmsMultipartAssembler.Part(sender, body)

    @Test
    fun thePartsOfOneLongMessageBecomeOneMessageInOrder() {
        val assembled = SmsMultipartAssembler.assemble(
            listOf(
                part("VF-Cash", "تم استلام مبلغ 250"),
                part("VF-Cash", " جنيهاً من محفظتك"),
                part("VF-Cash", " رصيدك الحالي 1200")
            )
        )

        assertEquals(1, assembled.size)
        assertEquals("تم استلام مبلغ 250 جنيهاً من محفظتك رصيدك الحالي 1200", assembled["VF-Cash"])
    }

    @Test
    fun aSinglePartMessageIsForwardedWhole() {
        val assembled = SmsMultipartAssembler.assemble(listOf(part("BANK", "OTP 1234")))
        assertEquals(mapOf("BANK" to "OTP 1234"), assembled)
    }

    @Test
    fun twoSendersInOneBroadcastStaySeparate() {
        val assembled = SmsMultipartAssembler.assemble(
            listOf(
                part("A", "first "),
                part("B", "other "),
                part("A", "second")
            )
        )

        assertEquals("first second", assembled["A"])
        assertEquals("other ", assembled["B"])
        assertEquals(listOf("A", "B"), assembled.keys.toList())
    }

    @Test
    fun nothingIsInventedWhenThereAreNoParts() {
        assertEquals(emptyMap<String, String>(), SmsMultipartAssembler.assemble(emptyList()))
    }
}
