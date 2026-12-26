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
        // The head reads a system intent; a throw here is dispatched by the system and ends the
        // process, which in this app also means the SMS that arrived is lost.
        FrameworkCallbackGuard.guard { handleBroadcast(context, intent) }
    }

    private fun handleBroadcast(context: Context, intent: Intent) {
        if (!SmsIntentPolicy.isInboundSms(intent.action)) return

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
            } catch (t: Throwable) {
                // Keep receiver resilient, and report it on the diagnostics channel.
                DiagnosticsReporter.report("sms_receiver", t)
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
            InboundOutcome.FORWARD -> captureFromInbox(context, app, config, now, subIdFromIntent)
            // Captured and kept, not sent: the queue drains when she switches forwarding on.
            InboundOutcome.HELD -> captureFromInbox(context, app, config, now, subIdFromIntent)
        }
    }

    private suspend fun captureFromInbox(
        context: Context,
        app: HisnApplication,
        config: ForwardingConfig,
        now: Long,
        hintSubId: Int
    ) {
        // Some default SMS apps (especially when open in foreground) commit to the provider after
        // SMS_RECEIVED is delivered. Re-read progressively without writing a second identity.
        val insertedIds = mutableListOf<Long>()
        var written = SmsInboxCatchUp.run(
            context = context,
            securityRepo = app.securityRepository,
            config = config,
            database = app.database,
            nowMs = now,
            hintSubId = hintSubId,
            insertedIds = insertedIds
        )
        for (waitMs in PROVIDER_RECHECK_DELAYS_MS) {
            if (written > 0) break
            delay(waitMs)
            written = SmsInboxCatchUp.run(
                context = context,
                securityRepo = app.securityRepository,
                config = config,
                database = app.database,
                nowMs = System.currentTimeMillis(),
                hintSubId = hintSubId,
                insertedIds = insertedIds
            )
        }
        SmsWatchdogJobService.schedule(context)
        // The screen comes on for a captured message, after it is written and never before.
        if (written > 0) ScreenWake.wake(context)
        // Send each new row now, in this same flow, one after another. Starting the service is for
        // staying alive afterwards; it is not a delivery mechanism, and treating it as one is what
        // made messages arrive in a clump. deliverNow does not queue behind a backlog.
        SmsForwardService.startOrKick(context)
        if (insertedIds.isNotEmpty()) {
            val dispatcher = SmsDispatcher(context)
            for (id in insertedIds) runCatching { dispatcher.sendSingleDispatchNow(id) }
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
        val PROVIDER_RECHECK_DELAYS_MS = longArrayOf(400L, 600L, 800L, 1_000L, 1_200L)
        const val MISSED_DEDUPE_WINDOW_MS = 60_000L
    }
}
