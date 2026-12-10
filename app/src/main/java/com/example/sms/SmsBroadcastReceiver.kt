package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.HisnApplication
import com.example.data.DispatchStatus
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import com.example.data.SectionMatchMode
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val grouped = LinkedHashMap<String, StringBuilder>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress.orEmpty()
            val body = sms.displayMessageBody ?: sms.messageBody.orEmpty()
            grouped.getOrPut(sender) { StringBuilder() }.append(body)
        }
        if (grouped.isEmpty()) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handleInbound(context, intent, grouped)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep receiver resilient
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleInbound(
        context: Context,
        intent: Intent,
        grouped: Map<String, StringBuilder>
    ) {
        val app = context.applicationContext as? HisnApplication ?: return
        val securityRepo = app.securityRepository
        val dispatchDao = app.database.smsDispatchDao()
        val missedDao = app.database.missedInboundDao()
        val now = System.currentTimeMillis()
        val subIdFromIntent = intent.getIntExtra("subscription", -1)

        // The configuration decides whether this shop is expecting forwarding at all, so it is read
        // first. If the vault cannot be opened there is nothing to decide from, and a shop whose
        // vault is broken would otherwise see total silence with no explanation: the arrival is
        // recorded so the gap shows up in the app.
        val config = try {
            securityRepo.getForwardingConfig()
        } catch (_: Throwable) {
            recordMissed(missedDao, grouped.keys, MissedReason.VAULT_UNAVAILABLE, subIdFromIntent, now)
            return
        }

        val license = try {
            securityRepo.evaluateActiveLicense()
        } catch (_: Throwable) {
            recordMissed(missedDao, grouped.keys, MissedReason.VAULT_UNAVAILABLE, subIdFromIntent, now)
            return
        }

        // A failure inside the integrity audit must not stop a paying shop's forwarding, so an
        // audit that cannot run counts as no threat. Everything else fails closed.
        val criticalThreat = runCatching { securityRepo.runSecurityAudit().hasCriticalThreat }
            .getOrDefault(false)

        val decision = InboundGate.evaluate(
            forwardingEnabled = config.isForwardingEnabled,
            smsForwardingEnabled = config.smsForwardingEnabled,
            licenseActive = license is LicenseSessionState.ActiveUser,
            criticalThreat = criticalThreat,
            ruleVerified = config.smsRuleVerified,
            destinationReady = config.isDestinationReady
        )

        when (decision.outcome) {
            InboundOutcome.IGNORE -> Unit
            InboundOutcome.MISSED -> recordMissed(
                missedDao = missedDao,
                senders = grouped.keys,
                reason = decision.reason ?: MissedReason.NOT_CONFIGURED,
                subscriptionId = subIdFromIntent,
                nowMs = now
            )
            InboundOutcome.FORWARD -> enqueue(
                context = context,
                grouped = grouped,
                config = config,
                subId = subIdFromIntent.takeIf { it > 0 } ?: config.preferredSubscriptionId,
                dispatchDao = dispatchDao,
                now = now
            )
        }
    }

    private suspend fun enqueue(
        context: Context,
        grouped: Map<String, StringBuilder>,
        config: ForwardingConfig,
        subId: Int,
        dispatchDao: SmsDispatchDao,
        now: Long
    ) {
        var enqueuedAny = false

        for ((sender, bodyBuilder) in grouped) {
            val fullBody = bodyBuilder.toString().take(1600)
            if (fullBody.isBlank()) continue

            if (SectionMatcher.isSamePhoneNumber(sender, config.targetPhoneNumber)) continue

            val matched = SectionMatcher.matches(
                sectionQuery = config.sectionName,
                mode = config.matchMode,
                senderAddress = sender,
                messageBody = fullBody
            )
            if (!matched) continue

            val dedupeHash = SectionMatcher.computeDedupeHash(sender, fullBody)
            val sectionLabel = if (config.matchMode == SectionMatchMode.ALL_SMS) {
                "الكل"
            } else {
                config.sectionName
            }

            // One queue row per enabled channel, each with its own dedupe check so the same message
            // still reaches SMS and Telegram when the shop wants both.
            for (channel in config.channelSelection.enabledChannels()) {
                val recentDupes = dispatchDao.countRecentWithHash(dedupeHash, channel, now - 30_000L)
                if (recentDupes > 0) continue

                dispatchDao.insert(
                    SmsDispatchEntity(
                        originalSender = sender,
                        matchedSection = sectionLabel,
                        messageBody = fullBody,
                        targetPhone = config.targetPhoneNumber,
                        subscriptionId = subId,
                        dedupeHash = dedupeHash,
                        channel = channel,
                        status = DispatchStatus.PENDING,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                enqueuedAny = true
            }
        }

        if (enqueuedAny) {
            val startedFgs = SmsForwardService.startOrKick(context)
            if (!startedFgs) {
                SmsDispatcher(context).drainQueue()
            }
        }
    }

    /**
     * Notes that a message arrived and was not forwarded. The same sender repeating the same
     * failure inside one minute collapses into the existing row, so a busy sender cannot turn the
     * list into noise the shop learns to ignore.
     */
    private suspend fun recordMissed(
        missedDao: MissedInboundDao,
        senders: Collection<String>,
        reason: String,
        subscriptionId: Int,
        nowMs: Long
    ) {
        val distinct = senders.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.isEmpty()) {
            missedDao.insert(
                MissedInboundEntity(
                    sender = "—",
                    reason = reason,
                    subscriptionId = subscriptionId,
                    createdAtMs = nowMs
                )
            )
            return
        }

        for (sender in distinct) {
            val recent = missedDao.countRecent(sender, reason, nowMs - MISSED_DEDUPE_WINDOW_MS)
            if (recent > 0) continue
            missedDao.insert(
                MissedInboundEntity(
                    sender = sender,
                    reason = reason,
                    subscriptionId = subscriptionId,
                    createdAtMs = nowMs
                )
            )
        }
    }

    private companion object {
        const val MISSED_DEDUPE_WINDOW_MS = 60_000L
    }
}
