package com.example

import com.example.sms.HealthStateWatch
import com.example.sms.HealthStateWatch.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * She asked to be told about a failure while the app still looks connected: the network going away,
 * the service dying, the listener disconnecting, a permission being revoked, the bot going quiet, and
 * messages being held - plus a word when it comes back.
 *
 * These are the state machine's rules, tested without a phone: what counts as broken, what counts as
 * a change, and when the app must stay silent.
 */
class HealthStateWatchTest {

    private fun healthy() = HealthStateWatch.Input(
        forwardingEnabled = true,
        heldCount = 0,
        heldReason = "",
        internetAvailable = true,
        serviceRunning = true,
        listenerConnected = true,
        notificationSourceEnabled = true,
        missingPermissionArabic = "",
        lastDeliveryFailureArabic = ""
    )

    @Test
    fun aHealthyPipelineSaysNothingAtAll() {
        val state = HealthStateWatch.evaluate(healthy())
        assertTrue(state.isHealthy)
        val (added, removed) = HealthStateWatch.change(emptySet(), state.signals)
        assertTrue(added.isEmpty())
        assertTrue(removed.isEmpty())
    }

    @Test
    fun everyBrokenStateIsNamed() {
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(internetAvailable = false))
                .signals.contains(Signal.NETWORK_DOWN)
        )
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(serviceRunning = false))
                .signals.contains(Signal.SERVICE_DOWN)
        )
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(listenerConnected = false))
                .signals.contains(Signal.LISTENER_DOWN)
        )
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(missingPermissionArabic = "صلاحية قراءة SMS"))
                .signals.contains(Signal.PERMISSION_LOST)
        )
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(lastDeliveryFailureArabic = "البوت محظور"))
                .signals.contains(Signal.BOT_SILENT)
        )
        assertTrue(
            HealthStateWatch.evaluate(healthy().copy(heldCount = 3, heldReason = "لا يوجد إنترنت"))
                .signals.contains(Signal.DELIVERY_HELD)
        )
    }

    @Test
    fun aHeldMessageCarriesItsCountAndReason() {
        val state = HealthStateWatch.evaluate(
            healthy().copy(heldCount = 4, heldReason = "لا يوجد إنترنت")
        )
        val reason = state.reasons.getValue(Signal.DELIVERY_HELD)
        assertTrue(reason.contains("4"))
        assertTrue(reason.contains("إنترنت"))
    }

    @Test
    fun aListenerThatIsSwitchedOffIsNotReportedAsDisconnected() {
        val state = HealthStateWatch.evaluate(
            healthy().copy(notificationSourceEnabled = false, listenerConnected = false)
        )
        assertFalse(state.signals.contains(Signal.LISTENER_DOWN))
    }

    @Test
    fun aSwitchedOffAppIsNotAnAlertStormButItIsNotSilentEither() {
        val state = HealthStateWatch.evaluate(
            healthy().copy(forwardingEnabled = false, internetAvailable = false, serviceRunning = false)
        )
        // One state, not three: a switched-off app must not fire a storm of signals. But it must not
        // be silent either - ten rows queued behind a switched-off app is exactly what she could not
        // see, so the one state says the messages will not be sent.
        assertEquals(setOf(HealthStateWatch.Signal.FORWARDING_OFF), state.signals)
        assertTrue(state.reasons.getValue(HealthStateWatch.Signal.FORWARDING_OFF).contains("مش هتتبعت"))
    }

    @Test
    fun severalBreakagesAtOnceBecomeOneCoalescedAlert() {
        val state = HealthStateWatch.evaluate(
            healthy().copy(internetAvailable = false, serviceRunning = false)
        )
        val (added, _) = HealthStateWatch.change(emptySet(), state.signals)
        assertEquals(2, added.size)
        assertEquals("أكثر من خلل في التطبيق (2)", HealthStateWatch.titleArabic(added))
        val body = HealthStateWatch.bodyArabic(state, added, "14:05")
        assertTrue(body.contains("بدأ الآن"))
        assertTrue(body.contains("14:05"))
    }

    @Test
    fun nothingIsSaidTwiceForTheSameState() {
        val state = HealthStateWatch.evaluate(healthy().copy(internetAvailable = false))
        val (added, removed) = HealthStateWatch.change(state.signals, state.signals)
        assertTrue(added.isEmpty())
        assertTrue(removed.isEmpty())
    }

    @Test
    fun theAlertReadsAsASentenceAndNeverLeaksADebugString() {
        // Her notification said "Input(forwardingEnabled=true, ...)" because a format placeholder was
        // fed the whole input object. No state may ever produce that text again.
        val states = listOf(
            healthy().copy(heldCount = 1, heldReason = ""),
            healthy().copy(heldCount = 3, heldReason = "لا يوجد إنترنت"),
            healthy().copy(internetAvailable = false),
            healthy().copy(serviceRunning = false, internetAvailable = false),
            healthy().copy(listenerConnected = false),
            healthy().copy(missingPermissionArabic = "صلاحية قراءة SMS"),
            healthy().copy(lastDeliveryFailureArabic = "البوت محظور")
        )
        for (input in states) {
            val state = HealthStateWatch.evaluate(input)
            val (added, _) = HealthStateWatch.change(emptySet(), state.signals)
            val title = HealthStateWatch.titleArabic(added)
            val body = HealthStateWatch.bodyArabic(state, added, "07:23")
            for (text in listOf(title, body)) {
                assertFalse("no data-class toString: $text", text.contains("Input("))
                assertFalse("no raw field dump: $text", text.contains("="))
                assertTrue("the time is shown: $text", body.contains("07:23"))
            }
        }
        val held = HealthStateWatch.evaluate(healthy().copy(heldCount = 2, heldReason = "لا يوجد إنترنت"))
        val heldBody = HealthStateWatch.bodyArabic(
            held,
            HealthStateWatch.change(emptySet(), held.signals).first,
            "07:23"
        )
        assertTrue("the count is a number, not a field name: $heldBody", heldBody.contains("2 رسالة"))
        assertTrue(heldBody.contains("لا يوجد إنترنت"))
    }

    @Test
    fun comingBackIsAnnouncedWithWhatRecovered() {
        val broken = HealthStateWatch.evaluate(healthy().copy(internetAvailable = false, serviceRunning = false))
        val fixed = HealthStateWatch.evaluate(healthy())
        val (added, removed) = HealthStateWatch.change(broken.signals, fixed.signals)
        assertTrue(added.isEmpty())
        assertEquals(2, removed.size)
        val text = HealthStateWatch.recoveryArabic(removed, "14:10")
        assertTrue(text.contains("رجعت طبيعية"))
        assertTrue(text.contains("14:10"))
    }
}
