package com.example

import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.NotificationCapturePolicy
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import com.example.sms.InboundGate
import com.example.sms.InboundOutcome
import com.example.sms.InboundQueueWriter
import com.example.sms.NotificationCaptureLog
import com.example.sms.NotificationRelayService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * SMS capture must not depend on a notification existing.
 *
 * Her case: the messaging app is open in front, so Android posts no notification at all. The SMS
 * path is the SMS_RECEIVED broadcast plus the inbox catch-up, both of which read the message
 * directly, so this test runs the whole inbound path with notification capture switched off and
 * checks that the message still reaches the queue and that nothing on the notification side ran.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsCaptureWithoutNotificationsTest {

    private val context = RuntimeEnvironment.getApplication()

    private class RecordingDispatchDao : SmsDispatchDao {
        val inserted = mutableListOf<SmsDispatchEntity>()

        override fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>> = flowOf(emptyList())
        override fun observeSuccessCount(): Flow<Int> = flowOf(0)
        override fun observePendingCount(): Flow<Int> = flowOf(0)
        override suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity> = emptyList()
        override suspend fun getById(id: Long): SmsDispatchEntity? = null
        override suspend fun heldRows(): List<com.example.data.SmsDispatchEntity> = emptyList()
        override suspend fun countDeliveredSameBody(
            destinationId: String,
            body: String,
            sender: String,
            id: Long,
            sinceMs: Long
        ): Int = 0

        override suspend fun countRecentWithHash(hash: String, channel: String, sinceMs: Long): Int = 0
        override suspend fun insert(entity: SmsDispatchEntity): Long {
            inserted += entity
            return inserted.size.toLong()
        }

        override suspend fun oldestQueued(limit: Int): List<SmsDispatchEntity> = emptyList()

        override suspend fun claimForSend(id: Long, nowMs: Long): Int = 0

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
        override suspend fun deleteTerminalBefore(cutoffMs: Long): Int = 0
        override suspend fun clearAll() = Unit

        override suspend fun countQueued(): Int = 0

        override suspend fun countDeliveredNow(): Int = 0

        override suspend fun countDropped(): Int = 0

        override suspend fun requeueDropped(nowMs: Long): Int = 0

        override suspend fun oldestQueuedIds(limit: Int): List<Long> = emptyList()

        override suspend fun dropQueued(ids: List<Long>, reason: String, nowMs: Long): Int = 0
    }

    private class RecordingMissedDao : MissedInboundDao {
        val inserted = mutableListOf<MissedInboundEntity>()

        override fun observeRecent(): Flow<List<MissedInboundEntity>> = flowOf(emptyList())
        override suspend fun countRecent(sender: String, reason: String, sinceMs: Long): Int = 0
        override suspend fun insert(entity: MissedInboundEntity): Long {
            inserted += entity
            return inserted.size.toLong()
        }
        override suspend fun deleteOlderThan(cutoffMs: Long): Int = 0
        override suspend fun clearAll() = Unit
    }

    private fun configuredForSms() = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = "VF-Cash",
        matchMode = SectionMatchMode.SENDER_ONLY,
        smsRuleVerified = true,
        targetPhoneNumber = "01012345678",
        targetVerified = true,
        destinations = listOf(com.example.data.DispatchDestination.sms("01012345678")),
        channelSelection = com.example.data.ChannelSelection.SMS_ONLY,
        isForwardingEnabled = true
    )

    @Test
    fun aMessageIsQueuedWithNotificationCaptureSwitchedOff() {
        // The notification path, switched off completely: nothing is allowed to be read there.
        NotificationCapturePolicy.save(
            context,
            enabled = false,
            packages = emptySet(),
            captureAll = false,
            captureOngoing = false
        )
        val policy = NotificationCapturePolicy.load(context)
        assertFalse("notification capture must be off for this proof", policy.enabled)
        assertFalse(policy.allows("com.android.messaging"))
        NotificationCaptureLog.clear(context)

        val config = configuredForSms()
        val decision = InboundGate.evaluate(
            forwardingEnabled = config.isForwardingEnabled,
            smsForwardingEnabled = config.smsForwardingEnabled,
            licenseActive = true,
            criticalThreat = false,
            ruleVerified = config.smsRuleVerified,
            destinationReady = config.isDestinationReady
        )
        assertEquals(InboundOutcome.FORWARD, decision.outcome)

        val dao = RecordingDispatchDao()
        val written = runBlocking {
            InboundQueueWriter.write(
                config = config,
                messages = listOf(
                    InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام 250 جنيه من 01012345678", providerIdentity = "inbox:5659")
                ),
                subId = 1,
                dispatchDao = dao,
                missedDao = RecordingMissedDao(),
                nowMs = 1_700_000_000_000L
            )
        }

        assertEquals(1, written)
        val row = dao.inserted.single()
        assertEquals(DispatchStatus.PENDING, row.status)
        assertEquals(DispatchChannelNames.SMS, row.channel)
        assertEquals("VF-Cash", row.originalSender)
        assertEquals("01012345678", row.targetPhone)
        assertTrue(row.messageBody.contains("250"))

        // And nothing on the notification side was touched by any of it.
        assertTrue(NotificationCaptureLog.entries.value.isEmpty())
        assertTrue(NotificationRelayService.recentPreviews.value.isEmpty())
    }

    @Test
    fun theSameMessageReachesTelegramTooWhenBothChannelsAreOn() {
        val config = configuredForSms().copy(
            channelSelection = com.example.data.ChannelSelection.BOTH,
            telegramConnected = true,
            destinations = configuredForSms().destinations +
                com.example.data.DispatchDestination.telegram("42:example", "100")
        )
        val dao = RecordingDispatchDao()
        val written = runBlocking {
            InboundQueueWriter.write(
                config = config,
                messages = listOf(InboundQueueWriter.InboundMessage("VF-Cash", "تم استلام 250 جنيه", providerIdentity = "inbox:6934")),
                subId = 1,
                dispatchDao = dao,
                missedDao = RecordingMissedDao(),
                nowMs = 1_700_000_000_000L
            )
        }
        assertEquals(2, written)
        assertEquals(
            listOf(DispatchChannelNames.SMS, DispatchChannelNames.TELEGRAM),
            dao.inserted.map { it.channel }
        )
    }
}
