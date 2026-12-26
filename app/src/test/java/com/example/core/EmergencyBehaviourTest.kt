package com.example.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The emergency behaviour she asked for: nothing dies silently, nothing repeats forever, and there is
 * a written way back.
 */
class EmergencyBehaviourTest {

    private val minute = 60_000L

    @Test
    fun oneOrTwoFaultsDoNotStopAFeature() {
        val first = FaultGuard.decide(emptyList(), nowMs = 1_000L)
        assertFalse(first.disableNow)
        val second = FaultGuard.decide(first.recentFaults, nowMs = 2_000L)
        assertFalse(second.disableNow)
        assertEquals(2, second.recentFaults.size)
    }

    @Test
    fun theThirdFaultInTheWindowStopsThatFeatureOnly() {
        var faults = emptyList<Long>()
        var disable = false
        for (i in 1..3) {
            val verdict = FaultGuard.decide(faults, nowMs = i * minute)
            faults = verdict.recentFaults
            disable = verdict.disableNow
        }
        assertTrue(disable)
        assertEquals(3, faults.size)
    }

    @Test
    fun oldFaultsFallOutOfTheWindow() {
        val stale = listOf(1L, 2L)
        val verdict = FaultGuard.decide(stale, nowMs = FaultGuard.WINDOW_MS + minute)
        assertFalse(verdict.disableNow)
        assertEquals(1, verdict.recentFaults.size)
    }

    @Test
    fun aFaultThatHasNotHappenedYetIsIgnored() {
        val verdict = FaultGuard.decide(listOf(9_000_000L, 9_000_000L), nowMs = 1_000L)
        assertEquals(1, verdict.recentFaults.size)
        assertFalse(verdict.disableNow)
    }

    @Test
    fun theAlertNamesTheFeatureSaysWhyAndPromisesTheWayBack() {
        val text = FaultGuard.disableMessage(FaultGuard.Feature.HEALTH_WATCH, "IllegalStateException: boom")
        assertTrue(text.contains("مراقبة الحالة"))
        assertTrue(text.contains("3"))
        assertTrue(text.contains("باقي التطبيق شغال"))
        assertTrue(text.contains("30"))
    }

    @Test
    fun everyFeatureHasAnArabicNameAndTheListCoversThemAll() {
        for (feature in FaultGuard.Feature.ALL) {
            val name = FaultGuard.Feature.arabic(feature)
            assertTrue(name.isNotBlank())
            assertFalse("$feature has no Arabic name", name.contains("غير معروفة"))
        }
    }

    @Test
    fun theRecoveryPlanIsWrittenDownAndCoversTheWholePath() {
        val steps = RecoveryPlan.steps
        assertTrue("the plan must have real steps", steps.size >= 6)
        for (step in steps) {
            assertTrue(step.title.isNotBlank())
            assertTrue(step.detail.isNotBlank())
        }
        val all = RecoveryPlan.summaryArabic()
        assertTrue(all.contains("طابور"))
        assertTrue(all.contains("٣٠ دقيقة"))
        assertTrue(all.contains("إشعار"))
        assertTrue(all.contains("مهلة"))
    }

    @Test
    fun aCrashIsDescribedInOneSentenceWithoutAStackTrace() {
        val error = IllegalStateException("vault read failed\n\tat com.example.Foo.bar(Foo.kt:12)")
        val text = CrashGuard.describe("main", error)
        assertTrue(text.contains("IllegalStateException"))
        assertTrue(text.contains("main"))
        assertFalse("no stack trace lines", text.contains("\n"))
        assertFalse(text.contains("at com.example"))
    }

    @Test
    fun aCrashWithNoMessageStillReadsAsASentence() {
        val text = CrashGuard.describe("", RuntimeException())
        assertTrue(text.contains("RuntimeException"))
        assertTrue(text.contains("الخلفية"))
        assertTrue(text.endsWith("."))
    }

    @Test
    fun aVeryLongCrashMessageIsTrimmed() {
        val text = CrashGuard.describe("main", RuntimeException("x".repeat(500)))
        assertTrue(text.length < 260)
    }
}
