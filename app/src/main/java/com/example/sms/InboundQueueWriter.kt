package com.example.sms

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import com.example.data.MoneyLedgerDao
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
        val sourceSubscriptionId: Int = -1,
        val providerIdentity: String
    )

    /** A sender that keeps missing the rule collapses into one visible row per minute. */
    private const val SKIPPED_DEDUPE_WINDOW_MS = 60_000L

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
        ledgerDao: MoneyLedgerDao? = null,
        /** Filled with the ids just written, so the caller can send them immediately. */
        insertedIds: MutableList<Long>? = null
    ): Int = writeMutex.withLock {
        writeLocked(config, messages, subId, dispatchDao, missedDao, nowMs, ledgerDao, insertedIds)
    }

    private suspend fun writeLocked(
        config: ForwardingConfig,
        messages: List<InboundMessage>,
        subId: Int,
        dispatchDao: SmsDispatchDao,
        missedDao: MissedInboundDao,
        nowMs: Long,
        ledgerDao: MoneyLedgerDao?,
        insertedIds: MutableList<Long>? = null
    ): Int {
        var written = 0

        for (message in messages) {
            val sender = message.sender
            val fullBody = message.body
            if (fullBody.isBlank()) continue
            // The ledger is about the shop's money, not about this shop's forwarding rule, so it is
            // written before the filters below. A ledger failure must never cost a forward, so it
            // cannot throw out of here.
            recordMoney(ledgerDao, fullBody, message.providerIdentity, nowMs)
            val sourceSubId = message.sourceSubscriptionId.takeIf { it >= 0 } ?: subId

            val targets = targetsFor(config)
            val anyCustomSms = targets.any { it.hasCustomSmsRouting() }

            if (!anyCustomSms) {
                val simReason = ReceiveSimPolicy.skipReason(config.receiveSubscriptionId, sourceSubId)
                if (simReason != null) {
                    missedDao.insert(MissedInboundEntity(sender = sender.ifBlank { "غير معروف" }, reason = simReason,
                        subscriptionId = sourceSubId, createdAtMs = nowMs))
                    continue
                }
            }

            if (SectionMatcher.isSamePhoneNumber(sender, config.targetPhoneNumber)) {
                recordSkipped(missedDao, sender, MissedReason.OWN_NUMBER, sourceSubId, nowMs)
                continue
            }

            val matchingTargets = if (!anyCustomSms) {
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
                targets
            } else {
                val allowed = targets.filter {
                    BotRoutingPolicy.allowsSms(it, config, sender, fullBody, sourceSubId)
                }
                if (allowed.isEmpty()) {
                    val simEnabledTargets = targets.filter { it.acceptSms }
                    val allBlockedBySim = simEnabledTargets.isNotEmpty() && simEnabledTargets.all { dest ->
                        val effectiveSubId = if (dest.smsReceiveSubId != DispatchDestination.INHERIT_RECEIVE_SIM) {
                            dest.smsReceiveSubId
                        } else {
                            config.receiveSubscriptionId
                        }
                        ReceiveSimPolicy.skipReason(effectiveSubId, sourceSubId) != null
                    }
                    if (allBlockedBySim) {
                        val reason = if (sourceSubId < 0) {
                            MissedReason.RECEIVE_SIM_UNKNOWN
                        } else {
                            MissedReason.RECEIVE_SIM_FILTERED
                        }
                        missedDao.insert(
                            MissedInboundEntity(
                                sender = sender.ifBlank { "غير معروف" },
                                reason = reason,
                                subscriptionId = sourceSubId,
                                createdAtMs = nowMs
                            )
                        )
                    } else {
                        recordSkipped(missedDao, sender, MissedReason.FILTERED, sourceSubId, nowMs)
                    }
                    continue
                }
                allowed
            }

            // The event's own identity: same sender, same text, one event. The provider row identity
            // is still what the money ledger uses, but it is not comparable with the notification
            // route, and that mismatch is how one SMS could go out twice.
            val dedupeHash = com.example.data.DispatchIdentity.smsKey(sender, fullBody)

            // Collapse Telegram bots sharing the same chatId into one row per pool so adding 10+
            // bots for one app/chat rotates load round-robin without ever duplicating the message.
            val pooledTargets = TelegramDestinationDispatch.collapseByChatPool(matchingTargets)
            for (destination in pooledTargets) {
                val memberIds = TelegramDestinationDispatch.poolMemberIds(destination, config.destinations)
                val recentDupes = memberIds.sumOf { memberId ->
                    dispatchDao.countRecentWithHash(
                        hash = dedupeHash,
                        destinationId = memberId,
                        sinceMs = nowMs - com.example.data.DispatchIdentity.WINDOW_MS
                    )
                }
                if (recentDupes > 0) continue

                val effectiveMode = destination.smsMatchMode ?: config.matchMode
                val sectionLabel = when {
                    destination.smsSectionFilter.isNotBlank() -> destination.smsSectionFilter.trim()
                    effectiveMode == SectionMatchMode.ALL_SMS -> "الكل"
                    else -> config.sectionName
                }

                val newId = dispatchDao.insert(
                    SmsDispatchEntity(
                        originalSender = sender,
                        matchedSection = sectionLabel,
                        messageBody = fullBody,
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
                if (newId > 0L) insertedIds?.add(newId)
                written++
            }
        }

        return written
    }

    /**
     * One row per provider row, and one per operation number: a message that arrives twice by two
     * paths is one movement, and a re-capture of the same row is not a second one.
     */
    private suspend fun recordMoney(
        ledgerDao: MoneyLedgerDao?,
        body: String,
        providerIdentity: String,
        nowMs: Long
    ) {
        val dao = ledgerDao ?: return
        val written = runCatching {
            val row = MoneyLedgerRecorder.toEntity(body, providerIdentity, nowMs) ?: return@runCatching true
            val operationNumber = row.operationNumber
            if (operationNumber != null && dao.countByOperationNumber(operationNumber) > 0) return@runCatching true
            dao.insertMovement(row)
            true
        }.getOrElse { false }
        // A write that keeps failing is said out loud once in the app status, not swallowed.
        if (written) LedgerWriteHealth.recordSuccess() else LedgerWriteHealth.recordFailure()
    }

    internal fun targetsFor(config: ForwardingConfig): List<DispatchDestination> = config.enabledDestinations()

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
