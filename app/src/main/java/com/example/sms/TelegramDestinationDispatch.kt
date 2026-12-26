package com.example.sms

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramCredentials

internal object TelegramDestinationDispatch {

    data class FailedAttempt(
        val bot: DispatchDestination,
        val result: ChannelSendResult
    )

    data class PoolDispatchResult(
        val finalResult: ChannelSendResult,
        val attemptedBot: DispatchDestination?,
        val rescuedByBot: DispatchDestination?,
        val failedAttempts: List<FailedAttempt>,
        val recoveredBot: DispatchDestination?
    )

    suspend fun send(
        row: SmsDispatchEntity,
        config: ForwardingConfig,
        transport: suspend (TelegramCredentials) -> ChannelSendResult
    ): ChannelSendResult {
        val credentials = config.enabledDestinations().firstOrNull { it.id == row.destinationId }
            ?.telegramCredentials()
            ?: return ChannelSendResult.Rejected("destination_unavailable")
        return transport(credentials)
    }

    /**
     * Dispatches one Telegram queue row using per-chat round-robin and automatic failover across
     * enabled bots sharing the SAME chatId.
     *
     * Guarantees:
     * - Every message lands on at most ONE bot.
     * - An ambiguous mid-flight timeout (Unconfirmed) stops immediately without trying a second
     *   bot, preventing duplicate messages inside the same chat.
     * - Removing a destination without another bot sharing its chatId still returns
     *   `destination_unavailable` (never redirects silently to a different chat).
     */
    suspend fun sendWithPool(
        row: SmsDispatchEntity,
        config: ForwardingConfig,
        pool: BotPoolCoordinator,
        nowMs: Long = System.currentTimeMillis(),
        transport: suspend (TelegramCredentials) -> ChannelSendResult
    ): PoolDispatchResult {
        val enabledTelegram = config.enabledDestinations()
            .filter { it.kind == DestinationKind.TELEGRAM && it.isComplete }
        val primary = enabledTelegram.firstOrNull { it.id == row.destinationId }
            ?: return PoolDispatchResult(
                finalResult = ChannelSendResult.Rejected("destination_unavailable"),
                attemptedBot = null,
                rescuedByBot = null,
                failedAttempts = emptyList(),
                recoveredBot = null
            )

        val sameChatPool = enabledTelegram.filter { it.chatId == primary.chatId }
        val ordered = pool.orderedCandidates(sameChatPool, primary.chatId, nowMs)
        val failures = mutableListOf<FailedAttempt>()

        for (candidate in ordered) {
            val credentials = candidate.telegramCredentials() ?: continue
            val result = transport(credentials)
            when (result) {
                is ChannelSendResult.Accepted -> {
                    val recovered = pool.recordSuccess(candidate.id, nowMs)
                    val rescuedBy = if (failures.isNotEmpty()) candidate else null
                    return PoolDispatchResult(
                        finalResult = ChannelSendResult.Accepted,
                        attemptedBot = candidate,
                        rescuedByBot = rescuedBy,
                        failedAttempts = failures,
                        recoveredBot = if (recovered) candidate else null
                    )
                }

                is ChannelSendResult.Unconfirmed -> {
                    // Never fail over on an ambiguous mid-flight send: Telegram may already have accepted it.
                    pool.recordTransientFailure(candidate.id, result.reason, nowMs)
                    failures += FailedAttempt(candidate, result)
                    return PoolDispatchResult(
                        finalResult = result,
                        attemptedBot = candidate,
                        rescuedByBot = null,
                        failedAttempts = failures,
                        recoveredBot = null
                    )
                }

                is ChannelSendResult.CredentialInvalid -> {
                    pool.recordPermanentFailure(candidate.id, result.reason, nowMs)
                    failures += FailedAttempt(candidate, result)
                    // Continue loop to try next healthy bot sharing this chatId.
                }

                is ChannelSendResult.Retry -> {
                    if (result.reason == "rate_limited") {
                        pool.recordRateLimit(candidate.id, result.delayMs, nowMs)
                    } else {
                        pool.recordTransientFailure(candidate.id, result.reason, nowMs)
                    }
                    failures += FailedAttempt(candidate, result)
                    // Continue loop to rescue the message immediately via the next bot.
                }

                is ChannelSendResult.Deferred -> {
                    pool.recordTransientFailure(candidate.id, result.reason, nowMs)
                    failures += FailedAttempt(candidate, result)
                    // Network-level outage affects the device itself; stop after recording so we don't spam sockets.
                    return PoolDispatchResult(
                        finalResult = result,
                        attemptedBot = candidate,
                        rescuedByBot = null,
                        failedAttempts = failures,
                        recoveredBot = null
                    )
                }

                is ChannelSendResult.Rejected -> {
                    if (result.reason == "chat_not_found" || result.reason == "chat_migrated") {
                        pool.recordPermanentFailure(candidate.id, result.reason, nowMs)
                    }
                    failures += FailedAttempt(candidate, result)
                    return PoolDispatchResult(
                        finalResult = result,
                        attemptedBot = candidate,
                        rescuedByBot = null,
                        failedAttempts = failures,
                        recoveredBot = null
                    )
                }
            }
        }

        val lastFailure = failures.lastOrNull()
        return PoolDispatchResult(
            finalResult = lastFailure?.result ?: ChannelSendResult.Rejected("destination_unavailable"),
            attemptedBot = lastFailure?.bot,
            rescuedByBot = null,
            failedAttempts = failures,
            recoveredBot = null
        )
    }
}
