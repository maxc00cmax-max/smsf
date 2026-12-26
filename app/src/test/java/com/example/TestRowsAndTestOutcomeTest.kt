package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.DispatchDestination
import com.example.data.SmsDispatchEntity
import com.example.data.TestRows
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.DispatchChannelNames
import com.example.sms.BotPoolCoordinator
import com.example.sms.SmsFailureNotifier
import com.example.sms.TelegramDestinationDispatch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A test send must not look like a message the shop received, and a test must not disable a bot.
 *
 * What would have to break for these tests to fail: a test row counted in the dashboard numbers, a
 * test row taking a number from the capture order, a test row showing up as a failure she has to
 * chase, or a failed test marking a bot permanently dead - which on a single-bot phone stops real
 * sending with nothing on screen to explain it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestRowsAndTestOutcomeTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        BotPoolCoordinator.shared.resetAll()
    }

    @After
    fun tearDown() {
        db.close()
        BotPoolCoordinator.shared.resetAll()
    }

    private fun row(
        section: String,
        status: String,
        body: String = "رسالة",
        now: Long = 1_765_000_000_000L
    ) = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = section,
        messageBody = body,
        targetPhone = "01000000000",
        subscriptionId = 1,
        dedupeHash = "hash-$section-$body-$status",
        channel = DispatchChannelNames.TELEGRAM,
        status = status,
        createdAtMs = now,
        updatedAtMs = now
    )

    @Test
    fun `a test row is not counted as a queued or a delivered message`() = runBlocking {
        val dao = db.smsDispatchDao()
        dao.insert(row(section = "بنوك", status = "PENDING"))
        dao.insert(row(section = TestRows.SIM, status = "PENDING"))
        dao.insert(row(section = TestRows.TELEGRAM, status = "PENDING"))

        assertEquals("only the real row is queued", 1, dao.countQueued())
        assertEquals(1, dao.observePendingCount().first())
        assertEquals(0, dao.observeSuccessCount().first())

        dao.insert(row(section = "بنوك", status = "DELIVERED", body = "وصلت"))
        dao.insert(row(section = TestRows.SIM, status = "DELIVERED", body = "اختبار"))

        assertEquals("only the real delivery counts", 1, dao.observeSuccessCount().first())
    }

    @Test
    fun `a failed test row is not in the failures she chases`() = runBlocking {
        val dao = db.smsDispatchDao()
        dao.insert(row(section = "بنوك", status = "FAILED", body = "فشلت"))
        dao.insert(row(section = TestRows.SIM, status = "FAILED", body = "اختبار الشريحة"))
        dao.insert(row(section = TestRows.TELEGRAM, status = "FAILED", body = "اختبار البوت"))

        val held = dao.heldRows()
        assertEquals(1, held.size)
        assertEquals("فشلت", held.first().messageBody)
    }

    @Test
    fun `the recent list she reads shows no test rows`() = runBlocking {
        val dao = db.smsDispatchDao()
        dao.insert(row(section = "بنوك", status = "DELIVERED"))
        dao.insert(row(section = TestRows.SIM, status = "DELIVERED", body = "اختبار"))

        val recent = dao.observeRecentDispatches().first()
        assertEquals(1, recent.size)
        assertFalse(TestRows.isTest(recent.first().matchedSection))
    }

    @Test
    fun `the section constants are the ones the rest of the app writes`() {
        assertEquals(SmsFailureNotifier.SECTION_SIM_TEST, TestRows.SIM)
        assertTrue(TestRows.isTest(TestRows.SIM))
        assertTrue(TestRows.isTest(TestRows.TELEGRAM))
        assertFalse(TestRows.isTest("بنوك"))
        assertFalse(TestRows.isTest(null))
    }

    @Test
    fun `a failed test never marks a bot permanently dead`() {
        val bot = DispatchDestination.telegram(botToken = "123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZabcd", chatId = "42")
        val now = 1_765_000_000_000L

        TelegramDestinationDispatch.recordTestOutcome(
            bot,
            ChannelSendResult.CredentialInvalid("unauthorized"),
            now
        )
        TelegramDestinationDispatch.recordTestOutcome(
            bot,
            ChannelSendResult.Rejected("chat_not_found"),
            now
        )

        val health = BotPoolCoordinator.shared.healthOf(bot.id)
        assertTrue("the bot must still be known", health != null)
        assertFalse("a test must never disable a bot", health!!.permanentlyDisabled)
        assertTrue("and it must stay available for real sending", BotPoolCoordinator.shared.isAvailable(bot.id, now))
    }

    @Test
    fun `a successful test records success without disabling anything`() {
        val bot = DispatchDestination.telegram(botToken = "123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZabcd", chatId = "42")
        val now = 1_765_000_000_000L
        TelegramDestinationDispatch.recordTestOutcome(bot, ChannelSendResult.Accepted, now)
        // A success clears the record, so no entry is the good outcome here.
        val health = BotPoolCoordinator.shared.healthOf(bot.id)
        assertTrue(health == null || !health.permanentlyDisabled)
        assertTrue(BotPoolCoordinator.shared.isAvailable(bot.id, now))
    }

    @Test
    fun `testing all sends one message per chat, not per bot`() {
        val a = DispatchDestination.telegram(botToken = "111111111:AAAAAAAAAAAAAAAAAAAAAAAAAA", chatId = "42")
        val b = DispatchDestination.telegram(botToken = "222222222:BBBBBBBBBBBBBBBBBBBBBBBBBB", chatId = "42")
        val c = DispatchDestination.telegram(botToken = "333333333:CCCCCCCCCCCCCCCCCCCCCCCCCC", chatId = "77")

        val collapsed = TelegramDestinationDispatch.onePerChat(listOf(a, b, c))
        assertEquals(2, collapsed.size)
        assertEquals(setOf("42", "77"), collapsed.map { it.telegramCredentials()?.chatId }.toSet())
    }
}
