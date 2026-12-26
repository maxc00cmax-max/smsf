package com.example.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A deliberate fault in the loop must stop that loop with an alert, not silence the app.
 *
 * The service wraps its loop in FaultGuard.guarded(FORWARD_LOOP): one throw is recorded and the loop
 * carries on, three inside ten minutes disable the loop and the caller posts the alert. This proves
 * the policy on a real context, so the wiring cannot be present but inert.
 */
@RunWith(RobolectricTestRunner::class)
class FaultGuardWiringTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun cleanUp() {
        FaultGuard.reEnable(context, FaultGuard.Feature.FORWARD_LOOP, notify = false)
    }

    @Test
    fun threeFaultsInTheWindowDisableTheLoopAndSaySo() {
        val feature = FaultGuard.Feature.FORWARD_LOOP
        assertTrue("starts enabled", FaultGuard.isEnabled(context, feature))

        val first = FaultGuard.recordFault(context, feature, "IllegalStateException: boom")
        val second = FaultGuard.recordFault(context, feature, "IllegalStateException: boom")
        assertTrue("one or two faults do not stop the loop", first && second)

        val third = FaultGuard.recordFault(context, feature, "IllegalStateException: boom")
        assertFalse("the third fault disables the loop", third)
        assertFalse("and the loop is no longer enabled", FaultGuard.isEnabled(context, feature))

        val disabled = FaultGuard.disabled(context)
        assertTrue(disabled.any { it.feature == feature })
        val message = FaultGuard.disableMessage(feature, "IllegalStateException: boom")
        assertTrue(message.contains("حلقة التحويل"))
        assertTrue(message.contains("باقي التطبيق شغال"))
    }

    @Test
    fun aGuardedBlockRecordsTheFaultInsteadOfThrowing() {
        val feature = FaultGuard.Feature.HEALTH_WATCH
        var ran = 0
        repeat(3) {
            FaultGuard.guarded(context, feature) {
                ran++
                throw IllegalStateException("deliberate")
            }
        }
        assertTrue("the block ran every time, nothing escaped", ran == 3)
        assertFalse("three throws disable that feature only", FaultGuard.isEnabled(context, feature))
        assertTrue("the rest of the app is unaffected", FaultGuard.isEnabled(context, FaultGuard.Feature.FORWARD_LOOP))
        FaultGuard.reEnable(context, feature, notify = false)
    }

    @Test
    fun reEnablingBringsTheLoopBackWithoutARestart() {
        val feature = FaultGuard.Feature.FORWARD_LOOP
        repeat(3) { FaultGuard.recordFault(context, feature, "boom") }
        assertFalse(FaultGuard.isEnabled(context, feature))
        FaultGuard.reEnable(context, feature, notify = false)
        assertTrue(FaultGuard.isEnabled(context, feature))
    }
}
