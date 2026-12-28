package com.example

import com.example.data.DispatchIdentity
import com.example.sms.NotificationDedupeTracker
import com.example.sms.NotificationMessageExtractor.MessageLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Both capture engines run at once: the NotificationListener and the Accessibility fallback.
 *
 * They see the same post through different doors and key it differently, so the only thing that
 * can stop a second forward is the content guard and the per-conversation line delta. These tests
 * pin the timing cases a real phone produces: both engines at once, a second apart, thirty seconds
 * apart, and after the service process is restarted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DualEngineCaptureDedupeTest {

    private val pkg = "com.whatsapp"
    private val title = "أحمد"
    private val conversationTitle = ""

    /** What StatusBarNotification.key looks like for the listener. */
    private val listenerKey = "0|com.whatsapp|42|null|10123"

    /** What NotificationAccessibilityService builds for the same post. */
    private val accessibilityKey = "a11y:$pkg:1750000000000:${title.hashCode()}"

    private fun hashOf(title: String, body: String): String =
        DispatchIdentity.notificationKey(packageName = pkg, label = title, body = body)

    private fun record(key: String, hash: String, whenMs: Long, nowMs: Long) =
        NotificationDedupeTracker.recordForwarded(
            notificationKey = key,
            packageName = pkg,
            contentHash = hash,
            whenMs = whenMs,
            nowMs = nowMs
        )

    private fun duplicate(key: String, hash: String, whenMs: Long, nowMs: Long): Boolean =
        NotificationDedupeTracker.isDuplicate(
            notificationKey = key,
            packageName = pkg,
            contentHash = hash,
            whenMs = whenMs,
            nowMs = nowMs
        )

    @Before
    fun setUp() {
        NotificationDedupeTracker.reset()
    }

    @Test
    fun theTwoEnginesKeyTheSamePostDifferently() {
        // This is why the guard cannot rely on the key: it has to compare the text.
        assertNotEquals(listenerKey, accessibilityKey)
    }

    @Test
    fun samePostFromBothEnginesAtTheSameInstantIsForwardedOnce() {
        val postTime = 1_750_000_000_000L
        val body = "تم استلام 500 جنيه"
        val hash = hashOf(title, body)

        record(listenerKey, hash, whenMs = postTime, nowMs = postTime)
        assertTrue(
            "the accessibility engine must see the listener's post as a duplicate",
            duplicate(accessibilityKey, hash, whenMs = postTime, nowMs = postTime)
        )
    }

    @Test
    fun accessibilityOneSecondLaterIsStillTheSamePost() {
        val postTime = 1_750_000_000_000L
        val hash = hashOf(title, "كود التحويل 4421")

        record(listenerKey, hash, whenMs = postTime, nowMs = postTime)
        assertTrue(duplicate(accessibilityKey, hash, whenMs = postTime, nowMs = postTime + 1_000L))
    }

    @Test
    fun accessibilityThirtySecondsLaterIsStillTheSamePost() {
        val postTime = 1_750_000_000_000L
        val hash = hashOf(title, "تم إرسال 200 جنيه")

        record(listenerKey, hash, whenMs = postTime, nowMs = postTime)
        assertTrue(duplicate(accessibilityKey, hash, whenMs = postTime, nowMs = postTime + 30_000L))
    }

    @Test
    fun afterAServiceRestartTheGuardStillHoldsForTheSamePost() {
        val context = RuntimeEnvironment.getApplication()
        val postTime = 1_750_000_000_000L
        val hash = hashOf(title, "دفعة وصلت")

        NotificationDedupeTracker.recordForwarded(
            notificationKey = listenerKey,
            packageName = pkg,
            contentHash = hash,
            whenMs = postTime,
            nowMs = postTime,
            context = context
        )
        // The guard writes its state off the capture thread; wait for the file, then simulate a
        // process death by emptying the in-memory maps without touching what was persisted.
        val persisted = waitForPersistedState(context)
        assertTrue("dedupe state must be persisted for a restart", persisted)

        NotificationDedupeTracker.reset()
        NotificationDedupeTracker.warm(context, postTime + 20_000L)

        assertTrue(
            "a restarted service must still recognise the post it already forwarded",
            duplicate(accessibilityKey, hash, whenMs = postTime, nowMs = postTime + 20_000L)
        )
    }

    @Test
    fun messagingUpdateSentByTheListenerIsNotResentByAccessibility() {
        // The listener saw the conversation first and forwarded only the new line.
        val postTime = 1_750_000_000_000L
        val conversation = NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle)
        val lines = listOf(
            MessageLine(title, "الرسالة الأولى"),
            MessageLine(title, "الرسالة الثانية"),
            MessageLine(title, "الرسالة الثالثة")
        )
        NotificationDedupeTracker.recordMessagingLines(conversation, lines, postTime)

        // The accessibility engine now sees the same list under its own key.
        val deltaForAccessibility =
            NotificationDedupeTracker.extractNewMessagingLines(conversation, lines, postTime + 1_000L)

        assertTrue(
            "the accessibility engine must not re-send lines the listener already forwarded",
            deltaForAccessibility.isEmpty()
        )
    }

    @Test
    fun messagingUpdateSendsOnlyTheNewLineWhenAccessibilitySeesTheListFirst() {
        val postTime = 1_750_000_000_000L
        val conversation = NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle)
        val first = listOf(
            MessageLine(title, "الرسالة الأولى"),
            MessageLine(title, "الرسالة الثانية")
        )
        NotificationDedupeTracker.recordMessagingLines(conversation, first, postTime)

        val updated = first + MessageLine(title, "الرسالة الثالثة")
        val delta = NotificationDedupeTracker.extractNewMessagingLines(conversation, updated, postTime + 1_000L)

        assertEquals(listOf(MessageLine(title, "الرسالة الثالثة")), delta)
    }

    @Test
    fun aFreshConversationStillSendsEveryLine() {
        val conversation = NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle)
        val lines = listOf(MessageLine(title, "أول مرة"))
        assertEquals(lines, NotificationDedupeTracker.extractNewMessagingLines(conversation, lines, 1_000L))
    }

    @Test
    fun differentConversationsDoNotShareTheirLineHistory() {
        val postTime = 1_750_000_000_000L
        val first = NotificationDedupeTracker.conversationKey(pkg, "أحمد", conversationTitle)
        val second = NotificationDedupeTracker.conversationKey(pkg, "محمود", conversationTitle)
        val lines = listOf(MessageLine("أحمد", "رسالة"))
        NotificationDedupeTracker.recordMessagingLines(first, lines, postTime)

        assertFalse(
            "another sender's conversation is a different history",
            NotificationDedupeTracker.extractNewMessagingLines(second, lines, postTime + 1_000L).isEmpty()
        )
    }

    @Test
    fun engineKeyedLineHistoryIsExactlyTheDuplicateTheFixRemoves() {
        // What the code did before: each engine compared the list against its own key, so the
        // accessibility engine never saw the listener's history and forwarded every line again.
        val postTime = 1_750_000_000_000L
        val lines = listOf(
            MessageLine(title, "الرسالة الأولى"),
            MessageLine(title, "الرسالة الثانية")
        )
        // The listener forwards the list and the tracker now remembers it per conversation.
        NotificationDedupeTracker.recordMessagingLines(
            NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle),
            lines,
            postTime
        )

        val withEngineKey = NotificationDedupeTracker.extractNewMessagingLines(
            accessibilityKey, lines, postTime + 1_000L
        )
        assertEquals("an engine-keyed lookup re-sends the whole list", lines, withEngineKey)

        val withConversationKey = NotificationDedupeTracker.extractNewMessagingLines(
            NotificationDedupeTracker.conversationKey(pkg, title, conversationTitle),
            lines,
            postTime + 1_000L
        )
        assertTrue("the conversation key sends nothing twice", withConversationKey.isEmpty())
    }

    private fun waitForPersistedState(context: android.content.Context): Boolean {
        val prefs = context.getSharedPreferences("hisn_notif_dedupe_v1", android.content.Context.MODE_PRIVATE)
        repeat(200) {
            if (prefs.getString("by_content", null) != null) return true
            Thread.sleep(10L)
        }
        return prefs.getString("by_content", null) != null
    }
}
