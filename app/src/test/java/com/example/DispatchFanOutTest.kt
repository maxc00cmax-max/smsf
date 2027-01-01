package com.example

import com.example.data.ChannelSelection
import com.example.data.DispatchDestination
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.sms.InboundQueueWriter
import com.example.sms.TelegramDestinationDispatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One message, several destinations, one row each.
 *
 * What matters to a shop: bot A getting the message does not depend on bot B, retrying sends only
 * to the destinations that do not already have it, and the log can say which destination got what.
 */
class DispatchFanOutTest {

    private class QueueDao : SmsDispatchDao {
        val rows = mutableListOf<SmsDispatchEntity>()

        override fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>> = flowOf(rows.toList())
        override fun observeSuccessCount(): Flow<Int> = flowOf(0)
        override fun observePendingCount(): Flow<Int> = flowOf(rows.size)
        override suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity> = rows.toList()
        override suspend fun getById(id: Long): SmsDispatchEntity? = rows.firstOrNull { it.id == id }
        override suspend fun heldRows(): List<com.example.data.SmsDispatchEntity> = emptyList()
        override suspend fun countDeliveredSameBody(
            destinationId: String,
            body: String,
            sender: String,
            id: Long,
            sinceMs: Long
        ): Int = 0

        override suspend fun countRecentWithHash(hash: String, destinationId: String, sinceMs: Long): Int =
            rows.count { it.dedupeHash == hash && it.destinationId == destinationId && it.createdAtMs >= sinceMs }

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

    private class MissedDao : MissedInboundDao {
        val rows = mutableListOf<MissedInboundEntity>()

        override fun observeRecent(): Flow<List<MissedInboundEntity>> = flowOf(rows.toList())
        override suspend fun countRecent(sender: String, reason: String, sinceMs: Long): Int = 0
        override suspend fun insert(entity: MissedInboundEntity): Long {
            rows += entity
            return rows.size.toLong()
        }
        override suspend fun deleteOlderThan(cutoffMs: Long): Int = 0
        override suspend fun clearAll() = Unit
    }

    private val now = 1_700_000_000_000L
    private val message = InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام 250 جنيه", providerIdentity = "inbox:3511")

    private val ownerBot = DispatchDestination.telegram(botToken = "1:owner", chatId = "111", label = "بوت المالك")
    private val shopBot = DispatchDestination.telegram(botToken = "2:shop", chatId = "222", label = "بوت المحل")
    private val smsNumber = DispatchDestination.sms("01012345678", label = "رقم المحل")

    private fun config(destinations: List<DispatchDestination>) = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = "VF-Cash",
        matchMode = SectionMatchMode.SENDER_ONLY,
        smsRuleVerified = true,
        targetPhoneNumber = "01012345678",
        targetVerified = true,
        channelSelection = ChannelSelection.BOTH,
        destinations = destinations,
        isForwardingEnabled = true
    )

    private fun write(dao: QueueDao, missed: MissedDao, config: ForwardingConfig, nowMs: Long = now) = runBlocking {
        InboundQueueWriter.write(config, listOf(message), 1, dao, missed, nowMs)
    }

    @Test
    fun oneMessageGoesToEveryDestinationAsItsOwnRow() {
        val dao = QueueDao()
        val written = write(dao, MissedDao(), config(listOf(ownerBot, shopBot, smsNumber)))

        assertEquals(3, written)
        assertEquals(
            setOf("tg-1-111", "tg-2-222", "sms"),
            dao.rows.map { it.destinationId }.toSet()
        )
        assertEquals(
            setOf("بوت المالك", "بوت المحل", "رقم المحل"),
            dao.rows.map { it.destinationLabel }.toSet()
        )
        assertTrue(dao.rows.all { it.status == DispatchStatus.PENDING })
        assertEquals(
            "the SMS row carries the number, the bot rows carry none",
            "01012345678",
            dao.rows.single { it.destinationId == "sms" }.targetPhone
        )
    }

    @Test
    fun aDisabledDestinationReceivesNothing() {
        val dao = QueueDao()
        write(dao, MissedDao(), config(listOf(ownerBot, shopBot.copy(enabled = false), smsNumber)))

        assertEquals(setOf("tg-1-111", "sms"), dao.rows.map { it.destinationId }.toSet())
    }

    @Test
    fun aSecondRunDoesNotSendToAnyDestinationTwice() {
        val dao = QueueDao()
        val missed = MissedDao()
        val cfg = config(listOf(ownerBot, shopBot, smsNumber))

        write(dao, missed, cfg)
        val second = write(dao, missed, cfg, nowMs = now + 5_000L)

        assertEquals(0, second)
        assertEquals(3, dao.rows.size)
    }

    @Test
    fun replayingTheSameIdentityAWeekLaterDoesNotRequeueTheFirstDestination() {
        // Fan-out is idempotent per destination: a destination that has the message is skipped,
        // and one that does not yet have it is not, so retrying never doubles up anywhere.
        val dao = QueueDao()
        val missed = MissedDao()
        write(dao, missed, config(listOf(ownerBot)))

        val added = write(dao, missed, config(listOf(ownerBot, shopBot)), nowMs = now + 60_000L)

        assertEquals(1, added)
        assertEquals(1, dao.rows.count { it.destinationId == "tg-1-111" })
        assertEquals(1, dao.rows.count { it.destinationId == "tg-2-222" })

        // Outside the identity window the same text is a new event, not a replay: a company that
        // sends the same line every morning must still reach her every morning.
        val laterAdded = write(dao, missed, config(listOf(ownerBot, shopBot)), nowMs = now + 7 * 86_400_000L)
        assertEquals(2, laterAdded)
    }

    @Test
    fun theSameTextFromTheSameSenderIsOneEventWhicheverProviderRowCarriesIt() = runBlocking {
        // The same SMS can be seen twice: once by the receiver and once through the Messages
        // notification. Identity is content, so the second sighting writes nothing.
        val dao = QueueDao()
        val miss = MissedDao()
        val cfg = config(listOf(ownerBot))
        InboundQueueWriter.write(cfg, listOf(message), 1, dao, miss, now)
        InboundQueueWriter.write(cfg, listOf(message.copy(providerIdentity = "inbox:another")), 1, dao, miss, now)
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun removingTheQueuedDestinationDoesNotSendToTheRemainingBot() = runBlocking {
        val dao = QueueDao()
        write(dao, MissedDao(), config(listOf(ownerBot)))
        val row = dao.rows.single()
        val addresses = mutableListOf<String>()
        val result = TelegramDestinationDispatch.send(row, config(listOf(shopBot))) { credentials ->
            addresses += credentials.chatId
            ChannelSendResult.Accepted
        }
        assertEquals(ChannelSendResult.Rejected("destination_unavailable"), result)
        assertTrue(addresses.isEmpty())
    }
}
