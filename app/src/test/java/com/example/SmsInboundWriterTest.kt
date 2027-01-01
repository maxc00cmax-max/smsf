package com.example

import com.example.data.ChannelSelection
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.sms.InboundQueueWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The inbound writer: one message in, one queued message out.
 *
 * Every case here is a way a shop loses or doubles a payment message: the same message queued
 * twice because the broadcast and the catch-up ran together, a message that does not match the
 * rule disappearing without a trace, two long messages collapsed into one, or the row forgetting
 * which SIM should send it.
 */
class SmsInboundWriterTest {

    /** Keeps the rows so dedupe, which is a query over the queue, behaves like the real one. */
    private class InMemoryDispatchDao : SmsDispatchDao {
        val rows = mutableListOf<SmsDispatchEntity>()

        override fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>> = flowOf(rows.toList())
        override fun observeSuccessCount(): Flow<Int> = flowOf(0)
        override fun observePendingCount(): Flow<Int> = flowOf(rows.size)
        override suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity> = rows.toList()
        override suspend fun getById(id: Long): SmsDispatchEntity? = rows.firstOrNull { it.id == id }
        override suspend fun heldRows(): List<com.example.data.SmsDispatchEntity> = emptyList()
        override suspend fun countRecentWithHash(hash: String, destinationId: String, sinceMs: Long): Int =
            rows.count { it.dedupeHash == hash && it.destinationId == destinationId && it.createdAtMs >= sinceMs }

        override suspend fun countDeliveredSameBody(
            destinationId: String,
            body: String,
            sender: String,
            id: Long,
            sinceMs: Long
        ): Int = rows.count {
            it.destinationId == destinationId && it.messageBody == body && it.id != id &&
                (it.status == DispatchStatus.SENT || it.status == DispatchStatus.DELIVERED) &&
                it.createdAtMs >= sinceMs
        }
        override suspend fun insert(entity: SmsDispatchEntity): Long {
            rows += entity.copy(id = rows.size + 1L)
            return rows.size.toLong()
        }

        override suspend fun oldestQueued(limit: Int): List<SmsDispatchEntity> =
            rows.filter { it.status in setOf(DispatchStatus.PENDING, DispatchStatus.RETRY_SCHEDULED, DispatchStatus.DEFERRED) }
                .sortedBy { it.createdAtMs }
                .take(limit)

        override suspend fun claimForSend(id: Long, nowMs: Long): Int {
            val index = rows.indexOfFirst { it.id == id && it.status == DispatchStatus.PENDING }
            if (index < 0) return 0
            rows[index] = rows[index].copy(status = DispatchStatus.SENDING, updatedAtMs = nowMs)
            return 1
        }

        override suspend fun updateStatus(id: Long, status: String, errorReason: String?, nowMs: Long) = Unit
        override suspend fun scheduleRetry(
            id: Long,
            status: String,
            retryCount: Int,
            nextRetryAtMs: Long,
            errorReason: String?,
            nowMs: Long
        ) = Unit
        override suspend fun failUnsentForDestination(destinationId: String, reason: String, now: Long): Int = 0
        override suspend fun reassignUnsentDestination(oldDestinationId: String, newDestinationId: String, newDestinationLabel: String, now: Long): Int = 0
        override suspend fun markSendingUnconfirmed(id: Long, staleBeforeMs: Long, reason: String, nowMs: Long): Int = 0
        override suspend fun getStaleSending(staleBeforeMs: Long): List<SmsDispatchEntity> = emptyList()
        override suspend fun pruneBodiesBefore(cutoffMs: Long, placeholder: String, nowMs: Long): Int = 0
        override suspend fun deleteTerminalBefore(cutoffMs: Long): Int = 0
        override suspend fun deferUntil(
            id: Long,
            status: String,
            nextRetryAtMs: Long,
            errorReason: String?,
            nowMs: Long
        ) = Unit
        override suspend fun wakeDeferredForNetwork(nowMs: Long): Int = 0
        override suspend fun resetForManualRetry(id: Long, nowMs: Long) = Unit
        override suspend fun bindHeldRowForRetry(
            id: Long,
            destinationId: String,
            destinationLabel: String,
            channel: String,
            targetPhone: String,
            sendSubscriptionId: Int,
            nowMs: Long
        ): Int = 0
        override suspend fun clearAll() = Unit

        override suspend fun countQueued(): Int = 0

        override suspend fun countDeliveredNow(): Int =
            rows.count { it.status == DispatchStatus.SENT || it.status == DispatchStatus.DELIVERED }

        override suspend fun countDropped(): Int = 0

        override suspend fun requeueDropped(nowMs: Long): Int = 0

        override suspend fun oldestQueuedIds(limit: Int): List<Long> = emptyList()

        override suspend fun dropQueued(ids: List<Long>, reason: String, nowMs: Long): Int = 0
    }

    private class InMemoryMissedDao : MissedInboundDao {
        val rows = mutableListOf<MissedInboundEntity>()

        override fun observeRecent(): Flow<List<MissedInboundEntity>> = flowOf(rows.toList())
        override suspend fun countRecent(sender: String, reason: String, sinceMs: Long): Int =
            rows.count { it.sender == sender && it.reason == reason && it.createdAtMs >= sinceMs }

        override suspend fun insert(entity: MissedInboundEntity): Long {
            rows += entity
            return rows.size.toLong()
        }
        override suspend fun deleteOlderThan(cutoffMs: Long): Int = 0
        override suspend fun clearAll() = Unit
    }

    private val now = 1_700_000_000_000L

    private fun config(
        sendSubId: Int = 1,
        section: String = "VF-Cash",
        mode: SectionMatchMode = SectionMatchMode.SENDER_ONLY
    ) = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = section,
        matchMode = mode,
        smsRuleVerified = true,
        targetPhoneNumber = "01012345678",
        targetVerified = true,
        destinations = listOf(com.example.data.DispatchDestination.sms("01012345678")),
        preferredSubscriptionId = sendSubId,
        channelSelection = ChannelSelection.SMS_ONLY,
        isForwardingEnabled = true
    )

    private fun write(
        dispatchDao: InMemoryDispatchDao,
        missedDao: InMemoryMissedDao,
        cfg: ForwardingConfig = config(),
        messages: List<InboundQueueWriter.InboundMessage>,
        nowMs: Long = now,
        subId: Int = 2
    ) = runBlocking {
        InboundQueueWriter.write(
            config = cfg,
            messages = messages,
            subId = subId,
            dispatchDao = dispatchDao,
            missedDao = missedDao,
            nowMs = nowMs
        )
    }

    @Test
    fun selectedIncomingSimAndSenderBothHaveToMatch() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val incoming = listOf(
            InboundQueueWriter.InboundMessage("VF-Cash", "correct", 0, "inbox:1"),
            InboundQueueWriter.InboundMessage("VF-Cash", "wrong SIM", 3, "inbox:2"),
            InboundQueueWriter.InboundMessage("VF-Cash", "another from wrong SIM", 3, "inbox:3"),
            InboundQueueWriter.InboundMessage("VF-Cash", "unknown SIM", -1, "inbox:4"),
            InboundQueueWriter.InboundMessage("other", "selected SIM but wrong sender", 0, "inbox:5")
        )
        val written = write(dispatchDao, missedDao, config(sendSubId = 1).copy(receiveSubscriptionId = 0), incoming, subId = -1)
        assertEquals(1, written)
        assertEquals("correct", dispatchDao.rows.single().messageBody)
        assertEquals(0, dispatchDao.rows.single().subscriptionId)
        assertEquals(1, dispatchDao.rows.single().sendSubscriptionId)
        assertEquals(listOf(MissedReason.RECEIVE_SIM_FILTERED, MissedReason.RECEIVE_SIM_FILTERED,
            MissedReason.RECEIVE_SIM_UNKNOWN, MissedReason.FILTERED), missedDao.rows.map { it.reason })
    }

    @Test
    fun defaultKeepsBothSimsAndUnknownReceivingSim() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val incoming = listOf(0, 3, -1).map {
            InboundQueueWriter.InboundMessage("VF-Cash", "message $it", it, "inbox:$it")
        }
        assertEquals(3, write(dispatchDao, missedDao, config(), incoming, subId = -1))
        assertEquals(listOf(0, 3, -1), dispatchDao.rows.map { it.subscriptionId })
        assertTrue(missedDao.rows.isEmpty())
    }

    @Test
    fun aBurstOfThreeHundredMessagesQueuesEveryOneExactlyOnce() {
        // Her question in round two: if a lot of messages arrive at once, does the app order them
        // or choke? This is the writer's half of that answer: 300 distinct messages written
        // concurrently, every one queued, none twice, none lost.
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val messages = (1..300).map {
            InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام $it جنيه", 0, "inbox:$it")
        }

        val written = runBlocking {
            messages.map { message ->
                async(Dispatchers.Default) {
                    InboundQueueWriter.write(config(), listOf(message), 2, dispatchDao, missedDao, now)
                }
            }.awaitAll()
        }

        assertEquals(300, written.sum())
        assertEquals(300, dispatchDao.rows.size)
        assertEquals(300, dispatchDao.rows.map { it.messageBody }.toSet().size)
        assertTrue(missedDao.rows.isEmpty())
    }

    @Test
    fun theSameBurstArrivingOnBothPathsAtOnceIsStillQueuedOnce() {
        // The broadcast and the inbox catch-up can both see the whole burst. The queue must end up
        // with one row per message, not two.
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val messages = (1..120).map {
            InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام $it جنيه", 0, "inbox:$it")
        }

        val written = runBlocking {
            listOf(
                async(Dispatchers.Default) {
                    InboundQueueWriter.write(config(), messages, 2, dispatchDao, missedDao, now)
                },
                async(Dispatchers.Default) {
                    InboundQueueWriter.write(config(), messages, 2, dispatchDao, missedDao, now)
                }
            ).awaitAll()
        }

        assertEquals(120, dispatchDao.rows.size)
        assertEquals(120, written.sum())
    }

    @Test
    fun theSameMessageWrittenTwiceAtOnceIsQueuedOnce() {
        // The broadcast and the catch-up can fire in the same instant. Both used to check the
        // queue, both found it empty, both inserted: one message, two forwards.
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val message = InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام 250 جنيه", providerIdentity = "inbox:5280")

        val written = runBlocking {
            listOf(
                async {
                    InboundQueueWriter.write(config(), listOf(message), 2, dispatchDao, missedDao, now)
                },
                async {
                    InboundQueueWriter.write(config(), listOf(message), 2, dispatchDao, missedDao, now)
                }
            ).awaitAll()
        }

        assertEquals(1, written.sum())
        assertEquals(1, dispatchDao.rows.size)
    }

    @Test
    fun aMessageThatDoesNotMatchTheRuleIsRecordedWithItsReason() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()

        val written = write(
            dispatchDao,
            missedDao,
            messages = listOf(InboundQueueWriter.InboundMessage("OTHER-SENDER", "عرض تخفيضات", providerIdentity = "inbox:6103"))
        )

        assertEquals(0, written)
        assertTrue(dispatchDao.rows.isEmpty())
        assertEquals(1, missedDao.rows.size)
        assertEquals(MissedReason.FILTERED, missedDao.rows.single().reason)
        assertEquals("OTHER-SENDER", missedDao.rows.single().sender)
    }

    @Test
    fun aMessageFromTheShopsOwnNumberIsRecordedAndNotLoopedBack() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()

        val written = write(
            dispatchDao,
            missedDao,
            cfg = config(mode = SectionMatchMode.ALL_SMS),
            messages = listOf(InboundQueueWriter.InboundMessage("01012345678", "أي نص", providerIdentity = "inbox:6794"))
        )

        assertEquals(0, written)
        assertEquals(MissedReason.OWN_NUMBER, missedDao.rows.single().reason)
    }

    @Test
    fun aChattySkippedSenderCollapsesIntoOneRowPerMinute() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val messages = listOf(InboundQueueWriter.InboundMessage("ADS", "عرض", providerIdentity = "inbox:7175"))

        write(dispatchDao, missedDao, messages = messages, nowMs = now)
        write(dispatchDao, missedDao, messages = messages, nowMs = now + 10_000L)
        write(dispatchDao, missedDao, messages = messages, nowMs = now + 61_000L)

        assertEquals(2, missedDao.rows.size)
    }

    @Test
    fun twoLongMessagesThatShareAFirstThousandCharactersAreBothForwarded() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()
        val prefix = "أ".repeat(1_500)
        val first = InboundQueueWriter.InboundMessage("VF-Cash", prefix + " الأولى", providerIdentity = "inbox:7752")
        val second = InboundQueueWriter.InboundMessage("VF-Cash", prefix + " الثانية", providerIdentity = "inbox:7838")

        write(dispatchDao, missedDao, messages = listOf(first), nowMs = now)
        write(dispatchDao, missedDao, messages = listOf(second), nowMs = now + 1_000L)

        assertEquals(2, dispatchDao.rows.size)
        assertNotEquals(dispatchDao.rows[0].dedupeHash, dispatchDao.rows[1].dedupeHash)
    }

    @Test
    fun theRowKeepsTheReceivingSimAndTheChosenSendingSimApart() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()

        write(
            dispatchDao,
            missedDao,
            cfg = config(sendSubId = 7),
            messages = listOf(
                InboundQueueWriter.InboundMessage(
                    sender = "VF-Cash",
                    body = "تم استلام 250 جنيه",
                    sourceSubscriptionId = 3,
                    providerIdentity = "inbox:sim"
                )
            )
        )

        val row = dispatchDao.rows.single()
        assertEquals("received on SIM 3", 3, row.subscriptionId)
        assertEquals("sends on the SIM the shop chose", 7, row.sendSubscriptionId)
        assertEquals(DispatchStatus.PENDING, row.status)
    }

    @Test
    fun aBlankMessageWritesNothingAndIsNotRecordedAsMissed() {
        val dispatchDao = InMemoryDispatchDao()
        val missedDao = InMemoryMissedDao()

        val written = write(
            dispatchDao,
            missedDao,
            messages = listOf(InboundQueueWriter.InboundMessage("VF-Cash", "   ", providerIdentity = "inbox:9273"))
        )

        assertEquals(0, written)
        assertTrue(dispatchDao.rows.isEmpty())
        assertTrue(missedDao.rows.isEmpty())
    }
}
