package com.example.sms

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One place that turns an inbound message into queue rows.
 *
 * Both sources go through it: the SMS_RECEIVED broadcast for messages that arrive while the app is
 * live, and the inbox catch-up for messages that arrived while it was not. Sharing the writer is
 * what keeps the two from disagreeing about matching, deduplication and channel fan-out, and it is
 * why the whole write sits behind one lock: the two paths can run at the same instant, and a
 * check-then-insert without a lock lets both see an empty queue and forward the same message twice.
 */
object InboundQueueWriter {

    data class InboundMessage(
        val sender: String,
        val body: String,
        /** The SIM that received this message, for the log. Never the SIM it is sent on. */
        val sourceSubscriptionId: Int = -1
    )

    /** Live broadcasts dedupe inside half a minute; a catch-up looks back much further. */
    const val LIVE_DEDUPE_WINDOW_MS = 30_000L
    const val CATCH_UP_DEDUPE_WINDOW_MS = 24L * 60L * 60L * 1000L

    /**
     * How much of a body is stored and forwarded. Ten 153-character parts is the largest multipart
     * SMS a carrier sends, so this holds a full message without letting a malformed one grow the
     * queue without limit. The dedupe hash is taken from the whole body, before this cap.
     */
    const val MAX_STORED_BODY = 1600

    /** A sender that keeps missing the rule collapses into one visible row per minute. */
    private const val SKIPPED_DEDUPE_WINDOW_MS = 60_000L

    /** The id the single-bot build's Telegram rows carry, kept so their history lines up. */
    internal const val LEGACY_TELEGRAM_ID = "telegram"

    private val writeMutex = Mutex()

    /**
     * Writes one row per enabled channel for every message that matches the shop's rule, and
     * returns how many rows it wrote. A message that matches nothing, or that is already queued on
     * that channel, writes nothing, and a message that was not forwarded is recorded with its
     * reason so the shop can see it instead of seeing silence.
     */
    suspend fun write(
        config: ForwardingConfig,
        messages: List<InboundMessage>,
        subId: Int,
        dispatchDao: SmsDispatchDao,
        missedDao: MissedInboundDao,
        nowMs: Long,
        dedupeWindowMs: Long = LIVE_DEDUPE_WINDOW_MS
    ): Int = writeMutex.withLock {
        writeLocked(config, messages, subId, dispatchDao, missedDao, nowMs, dedupeWindowMs)
    }

    private suspend fun writeLocked(
        config: ForwardingConfig,
        messages: List<InboundMessage>,
        subId: Int,
        dispatchDao: SmsDispatchDao,
        missedDao: MissedInboundDao,
        nowMs: Long,
        dedupeWindowMs: Long
    ): Int {
        var written = 0

        for (message in messages) {
            val sender = message.sender
            val fullBody = message.body
            if (fullBody.isBlank()) continue
            val sourceSubId = message.sourceSubscriptionId.takeIf { it > 0 } ?: subId

            if (SectionMatcher.isSamePhoneNumber(sender, config.targetPhoneNumber)) {
                recordSkipped(missedDao, sender, MissedReason.OWN_NUMBER, sourceSubId, nowMs)
                continue
            }

            val matched = SectionMatcher.matches(
                sectionQuery = config.sectionName,
                mode = config.matchMode,
                senderAddress = sender,
                messageBody = fullBody
            )
            if (!matched) {
                recordSkipped(missedDao, sender, MissedReason.FILTERED, sourceSubId, nowMs)
                continue
            }

            // Hashed from the whole body: two long messages that share a first 1600 characters are
            // different messages, and hashing the capped text dropped the second one as a duplicate.
            val dedupeHash = SectionMatcher.computeDedupeHash(sender, fullBody)
            val sectionLabel = if (config.matchMode == SectionMatchMode.ALL_SMS) {
                "الكل"
            } else {
                config.sectionName
            }

            // One row per destination: that is what gives each bot and the SMS number its own
            // state, its own retry and its own visible line in the log.
            for (destination in targetsFor(config)) {
                val recentDupes = dispatchDao.countRecentWithHash(
                    hash = dedupeHash,
                    destinationId = destination.id,
                    sinceMs = nowMs - dedupeWindowMs
                )
                if (recentDupes > 0) continue

                dispatchDao.insert(
                    SmsDispatchEntity(
                        originalSender = sender,
                        matchedSection = sectionLabel,
                        messageBody = fullBody.take(MAX_STORED_BODY),
                        targetPhone = destination.phone,
                        // Which SIM received it is history; which SIM sends it is the shop's choice.
                        subscriptionId = sourceSubId,
                        sendSubscriptionId = config.preferredSubscriptionId,
                        dedupeHash = dedupeHash,
                        destinationId = destination.id,
                        destinationLabel = destination.displayLabel(),
                        channel = when (destination.kind) {
                            DestinationKind.SMS -> DispatchChannelNames.SMS
                            DestinationKind.TELEGRAM -> DispatchChannelNames.TELEGRAM
                        },
                        status = DispatchStatus.PENDING,
                        createdAtMs = nowMs,
                        updatedAtMs = nowMs
                    )
                )
                written++
            }
        }

        return written
    }

    /**
     * The destinations to write a row for.
     *
     * A phone that has not been through the destination migration yet has an empty list, and it
     * still has to forward: the single number and the single bot stand in, under the same ids the
     * migration will give them, so no row is written twice when the list arrives.
     */
    internal fun targetsFor(config: ForwardingConfig): List<DispatchDestination> {
        val ready = config.enabledDestinations()
        if (ready.isNotEmpty()) return ready
        if (config.destinations.isNotEmpty()) return emptyList()
        return config.channelSelection.enabledChannels().map { channel ->
            if (channel == DispatchChannelNames.SMS) {
                DispatchDestination.sms(config.targetPhoneNumber)
            } else {
                DispatchDestination(
                    id = LEGACY_TELEGRAM_ID,
                    kind = DestinationKind.TELEGRAM,
                    label = "تليجرام"
                )
            }
        }
    }

    /** Metadata only: the reason a message was seen and not forwarded, never its text. */
    private suspend fun recordSkipped(
        missedDao: MissedInboundDao,
        sender: String,
        reason: String,
        subscriptionId: Int,
        nowMs: Long
    ) {
        runCatching {
            if (missedDao.countRecent(sender, reason, nowMs - SKIPPED_DEDUPE_WINDOW_MS) > 0) return
            missedDao.insert(
                MissedInboundEntity(
                    sender = sender.ifBlank { "—" },
                    reason = reason,
                    subscriptionId = subscriptionId,
                    createdAtMs = nowMs
                )
            )
        }
    }
}
