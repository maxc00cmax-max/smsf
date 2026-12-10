package com.example.sms

/**
 * Rebuilds one message from the parts Android hands the SMS receiver.
 *
 * A long SMS arrives as several PDUs in one broadcast. Forwarding each part on its own would send
 * the shop a fragment per part and charge for each one; joining them out of order would garble an
 * amount or an OTP. Parts are grouped per sender and joined in arrival order, which is the order
 * the carrier numbered them in.
 */
object SmsMultipartAssembler {

    data class Part(val sender: String, val body: String)

    /** One entry per sender, in the order the senders first appeared. */
    fun assemble(parts: List<Part>): Map<String, String> {
        val grouped = LinkedHashMap<String, StringBuilder>()
        for (part in parts) {
            grouped.getOrPut(part.sender) { StringBuilder() }.append(part.body)
        }
        return grouped.mapValues { (_, body) -> body.toString() }
    }
}
