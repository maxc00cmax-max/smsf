package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.HisnApplication
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.MissedInboundDao
import com.example.data.MissedInboundEntity
import com.example.data.MissedReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        // One broadcast carries every part of a long SMS. They are joined into one message here,
        // so a multipart message is forwarded once, whole, in the order the carrier sent it.
        val grouped = SmsMultipartAssembler.assemble(
            messages.map { sms ->
                SmsMultipartAssembler.Part(
                    sender = sms.displayOriginatingAddress ?: sms.originatingAddress.orEmpty(),
                    body = sms.displayMessageBody ?: sms.messageBody.orEmpty()
                )
            }
        )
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
        grouped: Map<String, String>
    ) {
        val app = context.applicationContext as? HisnApplication ?: return
        val securityRepo = app.securityRepository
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
            InboundOutcome.FORWARD -> captureFromInbox(context, app, config, now)
        }
    }

    private suspend fun captureFromInbox(
        context: Context,
        app: HisnApplication,
        config: ForwardingConfig,
        now: Long
    ) {
        // Some default SMS apps commit to the provider after SMS_RECEIVED is delivered.
        // Re-read the same source briefly rather than sending from PDUs under a second identity.
        var written = SmsInboxCatchUp.run(context, app.securityRepository, config, app.database, now)
        repeat(PROVIDER_RECHECKS) {
            if (written == 0) {
                delay(PROVIDER_RECHECK_DELAY_MS)
                written = SmsInboxCatchUp.run(context, app.securityRepository, config, app.database, now)
            }
        }
        SmsWatchdogJobService.schedule(context)
        // The screen comes on for a captured message, after it is written and never before.
        if (written > 0) ScreenWake.wake(context)
        val startedFgs = SmsForwardService.startOrKick(context)
        if (!startedFgs && written > 0) {
            SmsDispatcher(context).drainQueue()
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
        const val PROVIDER_RECHECKS = 3
        const val PROVIDER_RECHECK_DELAY_MS = 750L
        const val MISSED_DEDUPE_WINDOW_MS = 60_000L
    }
}
