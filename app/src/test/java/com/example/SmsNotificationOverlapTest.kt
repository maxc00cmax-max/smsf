package com.example

import com.example.sms.SmsNotificationOverlap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The duplicate that started this: one VF-Cash message arrived as an SMS, then again as a
 * notification from the Messages app, then as an empty "doing work in the background" notification.
 *
 * The notification is only the same message when the sender and the body are both the same after
 * normalisation. A timer, a substring or a shared app name is not enough, because two identical
 * payments from the same shop are two messages and must both go out.
 */
class SmsNotificationOverlapTest {

    private val sender = "VF-Cash"
    private val body = "رصيد حسابك في فودافون كاش الحالي 6.10 جنيه.\nرقم العملية: 026734018701."

    @Test
    fun matchesWhenTheTitleIsTheSenderAndTheBodyIsTheMessage() {
        assertTrue(SmsNotificationOverlap.matches(sender, body, "VF-Cash", body))
    }

    @Test
    fun matchesWhenTheNotificationRepeatsTheSenderBeforeTheBody() {
        assertTrue(SmsNotificationOverlap.matches(sender, body, "إشعار: Messages", "$sender: $body"))
    }

    @Test
    fun matchesTheFullWidthColonArabicKeyboardsProduce() {
        assertTrue(SmsNotificationOverlap.matches(sender, body, "Messages", "VF-Cash：$body"))
    }

    @Test
    fun ignoresBidiMarksAndCollapsedWhitespace() {
        assertTrue(
            SmsNotificationOverlap.matches(
                sender,
                "رصيد حسابك الحالي 6.10 جنيه",
                "VF-Cash",
                "\u200fVF-Cash\u200f:  رصيد حسابك الحالي\n6.10 جنيه"
            )
        )
    }

    @Test
    fun aDifferentSenderIsADifferentMessage() {
        assertFalse(SmsNotificationOverlap.matches("VF-Cash", body, "Etisalat", "Etisalat: $body"))
        assertFalse(SmsNotificationOverlap.matches("VF-Cash", body, "بنك مصر", body))
    }

    @Test
    fun theSenderInTheBodyIdentifiesTheMessageEvenWhenTheTitleIsAConversationName() {
        // In a thread the title can be the conversation, so the "<sender>: <text>" prefix is what
        // says who sent it. The title is not the identity in that shape.
        assertTrue(SmsNotificationOverlap.matches(sender, body, "عائلة", "$sender: $body"))
    }

    @Test
    fun aDifferentBodyIsADifferentMessage() {
        assertFalse(SmsNotificationOverlap.matches(sender, body, sender, "$sender: رصيد حسابك الحالي 6.10 جنيه"))
        assertFalse(SmsNotificationOverlap.matches(sender, body, sender, body + " نسخة تانية"))
    }

    @Test
    fun aSecondIdenticalMessageStillMatchesItsOwnRow() {
        // Two real messages with the same words are two rows; the matcher answers "same content",
        // and the queue keeps them apart by provider row.
        assertTrue(SmsNotificationOverlap.matches(sender, body, sender, body))
        assertTrue(SmsNotificationOverlap.matches(sender, body, sender, body))
    }

    @Test
    fun aBodyThatContainsTheSenderAndAColonStillMatches() {
        assertTrue(SmsNotificationOverlap.matches("VF-Cash", "رصيد: 6.10", "Messages", "VF-Cash: رصيد: 6.10"))
    }

    @Test
    fun aSenderThatOnlyAppearsInsideTheBodyIsNotAMatch() {
        assertFalse(SmsNotificationOverlap.matches("VF-Cash", body, "Messages", "تحويل إلى VF-Cash: $body"))
    }

    @Test
    fun emptyTextNeverMatches() {
        assertFalse(SmsNotificationOverlap.matches("", body, "", body))
        assertFalse(SmsNotificationOverlap.matches(sender, "", sender, ""))
        assertFalse(SmsNotificationOverlap.matches(sender, body, "", ""))
    }
}
