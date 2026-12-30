package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchIdentity
import com.example.data.DispatchStatus
import com.example.data.DispatchStatusLabel
import com.example.data.SmsDispatchEntity
import com.example.sms.AttemptOutcome
import com.example.sms.DispatchOrdering
import com.example.sms.SimSlotHelper
import com.example.sms.SimSlotInfo
import kotlinx.coroutines.runBlocking
import org.junit.After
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
 * One event, one message - and the message says where it came from.
 *
 * The duplicate that reached her was not a retry: the same SMS came through the receiver and through
 * the Messages notification, and the two rows carried different keys so the queue saw two events. The
 * guard is therefore on the text at the moment of send, and the identity is content, not a clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DispatchIdentityAndArrivalTest {

    private lateinit var db: AppDatabase
    private val now = 1_700_000_000_000L

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDatabase() = db.close()

    private fun row(
        id: Long = 0,
        body: String = "تم إيداع 100 جنيه",
        destination: String = "b1",
        status: String = DispatchStatus.PENDING,
        createdAtMs: Long = now,
        sender: String = "VF-Cash"
    ) = SmsDispatchEntity(
        id = id,
        originalSender = sender,
        matchedSection = "VF-Cash",
        messageBody = body,
        targetPhone = "",
        subscriptionId = 1,
        dedupeHash = DispatchIdentity.smsKey("VF-Cash", body),
        destinationId = destination,
        destinationLabel = "بوت",
        channel = "TELEGRAM",
        status = status,
        createdAtMs = createdAtMs,
        updatedAtMs = createdAtMs
    )

    @Test
    fun theSameEventCarriesTheSameKeyWhicheverRouteCapturedIt() {
        val fromSms = DispatchIdentity.smsKey("VF-Cash", "تم إيداع 100 جنيه")
        val sameAgain = DispatchIdentity.smsKey(" vf-cash ", "تم  إيداع 100 جنيه ")
        assertEquals("spacing and case are not a second event", fromSms, sameAgain)
        assertNotEquals(
            "a different body is a different event",
            fromSms,
            DispatchIdentity.smsKey("VF-Cash", "تم إيداع 200 جنيه")
        )
        assertNotEquals(
            "two apps posting the same text are two events",
            DispatchIdentity.notificationKey("com.bank", "البنك", "تم إيداع"),
            DispatchIdentity.notificationKey("com.wallet", "البنك", "تم إيداع")
        )
    }

    @Test
    fun theSendTimeGuardSeesATwinThatWasAlreadyDelivered() = runBlocking {
        val dao = db.smsDispatchDao()
        val deliveredId = dao.insert(row(status = DispatchStatus.DELIVERED))
        val second = dao.insert(row())

        assertEquals(
            1,
            dao.countDeliveredSameBody("b1", "تم إيداع 100 جنيه", "VF-Cash", second, now - DispatchIdentity.WINDOW_MS)
        )
        assertEquals(
            "a row never counts itself",
            0,
            dao.countDeliveredSameBody("b1", "تم إيداع 100 جنيه", "VF-Cash", deliveredId, now - DispatchIdentity.WINDOW_MS)
        )
        assertEquals(
            "another destination has its own copy",
            0,
            dao.countDeliveredSameBody("b2", "تم إيداع 100 جنيه", "VF-Cash", second, now - DispatchIdentity.WINDOW_MS)
        )
        assertEquals(
            "outside the window the same text is a new event",
            0,
            dao.countDeliveredSameBody("b1", "تم إيداع 100 جنيه", "VF-Cash", second, now + DispatchIdentity.WINDOW_MS)
        )
        // The delivered row above is from VF-Cash. The same words from another sender are another
        // message: it must not be suppressed, and VF-Cash's own delivered copy must still count.
        val otherSender = dao.insert(row(sender = "بنك تاني"))
        assertEquals(
            "the same words from a different sender are a different message",
            0,
            dao.countDeliveredSameBody("b1", "تم إيداع 100 جنيه", "بنك تاني", otherSender, now - DispatchIdentity.WINDOW_MS)
        )
        assertEquals(
            "the sender that did send it still counts",
            1,
            dao.countDeliveredSameBody("b1", "تم إيداع 100 جنيه", "VF-Cash", otherSender, now - DispatchIdentity.WINDOW_MS)
        )
    }

    @Test
    fun aSuppressedRowIsFinishedAndNeverRetriedOrCountedAsQueued() = runBlocking {
        val dao = db.smsDispatchDao()
        dao.insert(row(status = DispatchStatus.SUPPRESSED))
        assertEquals(0, dao.countQueued())
        assertFalse(DispatchOrdering.blocksFollowing(AttemptOutcome.SUPPRESSED))
        assertFalse(DispatchStatusLabel.canRetry(DispatchStatus.SUPPRESSED))
        assertTrue(DispatchStatusLabel.arabic(DispatchStatus.SUPPRESSED).contains("مكرر"))
    }

    @Test
    fun theForwardedLineNamesTheSimItArrivedOn() {
        val sim = SimSlotInfo(subscriptionId = 2, slotIndex = 2, displayName = "شريحة 2", carrierName = "Vodafone")
        assertEquals("شريحة 2 · Vodafone", SimSlotHelper.labelFor(2, sim))
        assertEquals(
            "the display name is used when the carrier is not exposed",
            "شريحة 1 · STC",
            SimSlotHelper.labelFor(1, SimSlotInfo(1, 1, "STC", ""))
        )
        assertEquals(
            "the subscription id is all we have, so it is what we say",
            "شريحة 7",
            SimSlotHelper.labelFor(7, null)
        )
        assertEquals("a notification has no SIM", "", SimSlotHelper.labelFor(-1, sim))
    }

    @Test
    fun theSendTimeGuardIsKeyedOnTheTextSoItCatchesBothRoutes() {
        // The two capture routes compute different identity keys on purpose - an SMS from a bank and a
        // notification from another app are different events even with the same words - but the guard
        // that runs at the moment of send compares the text, which is the one thing both routes share
        // for one incoming SMS.
        val smsRoute = DispatchIdentity.smsKey("VF-Cash", "تم إيداع 100 جنيه")
        val notificationRoute = DispatchIdentity.notificationKey("com.android.mms", "الرسائل", "تم إيداع 100 جنيه")
        assertNotEquals(smsRoute, notificationRoute)
        assertEquals(
            DispatchIdentity.bodyKey("تم إيداع 100 جنيه"),
            DispatchIdentity.bodyKey("تم  إيداع 100 جنيه ")
        )
    }
}
