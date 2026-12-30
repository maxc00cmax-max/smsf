package com.example

import com.example.sms.NotificationGroupTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A grouped notification must be forwarded once, and must never be lost.
 *
 * Dropping summaries outright is the easy mistake: an app that posts only the summary then has its
 * message thrown away. So a summary is skipped only when the same group already delivered content
 * a moment ago.
 */
class NotificationGroupTrackerTest {

    private val group = "com.whatsapp|chat"

    @Before
    fun reset() {
        NotificationGroupTracker.reset()
    }

    @Test
    fun aSummaryRightAfterItsChildrenIsSkipped() {
        NotificationGroupTracker.noteChild(group, 1_000L)
        assertTrue(NotificationGroupTracker.shouldSkipSummary(group, 1_500L))
    }

    @Test
    fun aSummaryWithNoChildrenIsCaptured() {
        assertFalse(
            "an app that posts only a summary must not lose the message",
            NotificationGroupTracker.shouldSkipSummary(group, 1_500L)
        )
    }

    @Test
    fun aSummaryLongAfterTheChildrenIsCapturedAgain() {
        NotificationGroupTracker.noteChild(group, 1_000L)
        assertFalse(NotificationGroupTracker.shouldSkipSummary(group, 1_000L + NotificationGroupTracker.WINDOW_MS))
    }

    @Test
    fun groupsDoNotSilenceEachOther() {
        NotificationGroupTracker.noteChild("group-a", 1_000L)
        assertFalse(NotificationGroupTracker.shouldSkipSummary("group-b", 1_100L))
        assertTrue(NotificationGroupTracker.shouldSkipSummary("group-a", 1_100L))
    }

    @Test
    fun aClockThatJumpsBackwardsDoesNotSwallowTheSummary() {
        NotificationGroupTracker.noteChild(group, 5_000L)
        assertFalse(NotificationGroupTracker.shouldSkipSummary(group, 4_000L))
    }

    @Test
    fun aSummaryWithRepeatingChildTextIsSkippedWhileGeniuinelyNewContentPasses() {
        NotificationGroupTracker.noteChild(group, 1_000L, "تحويل وارد بمبلغ 500 جنيه من العميل")
        assertTrue(
            NotificationGroupTracker.shouldSkipSummary(
                group,
                "تحويل وارد بمبلغ 500 جنيه من العميل",
                2_000L
            )
        )
        assertFalse(
            NotificationGroupTracker.shouldSkipSummary(
                group,
                "رسالة جديدة مستقلة تماما: تم سحب 1200 جنيه",
                2_000L
            )
        )
    }
}
