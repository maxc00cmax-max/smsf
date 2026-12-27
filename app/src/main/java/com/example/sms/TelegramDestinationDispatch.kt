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

        val primaryChat = primary.chatId.trim()
        val sameChatPool = enabledTelegram.filter { it.chatId.trim() == primaryChat }
        val ordered = pool.orderedCandidates(sameChatPool, primaryChat, nowMs)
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
                    val botSpecificRejection =
                        result.reason == "chat_not_found" || result.reason == "chat_migrated"
                    if (botSpecificRejection) {
                        pool.recordPermanentFailure(candidate.id, result.reason, nowMs)
                        failures += FailedAttempt(candidate, result)
                        // Definite non-delivery for this bot — try the next bot in the circular pool.
                        continue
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

        val retryFailure = failures
            .filter { it.result is ChannelSendResult.Retry }
            .minByOrNull { (it.result as ChannelSendResult.Retry).delayMs }
        val chosenFailure = retryFailure ?: failures.lastOrNull()
        return PoolDispatchResult(
            finalResult = chosenFailure?.result ?: ChannelSendResult.Rejected("destination_unavailable"),
            attemptedBot = chosenFailure?.bot,
            rescuedByBot = null,
            failedAttempts = failures,
            recoveredBot = null
        )
    }

    /**
     * Collapses matching destinations so Telegram bots sharing the same `chatId` produce exactly
     * one queue row (distributed round-robin across the pool with zero duplicates). Distinct
     * `chatId`s and SMS destinations remain independent.
     */
    fun collapseByChatPool(destinations: List<DispatchDestination>): List<DispatchDestination> {
        val seenChats = mutableSetOf<String>()
        val result = ArrayList<DispatchDestination>(destinations.size)
        for (destination in destinations) {
            if (destination.kind != DestinationKind.TELEGRAM) {
                result += destination
                continue
            }
            val chatKey = destination.chatId.trim()
            if (chatKey.isEmpty()) {
                result += destination
                continue
            }
            if (seenChats.add(chatKey)) {
                result += destination
            }
        }
        return result
    }

    /**
     * Returns every destination ID belonging to the same Telegram chat pool as [representative],
     * so duplicate and SMS-mirror checks hold even if bots are added, reordered, or disabled.
     */
    fun poolMemberIds(
        representative: DispatchDestination,
        allDestinations: List<DispatchDestination>
    ): List<String> {
        if (representative.kind != DestinationKind.TELEGRAM) return listOf(representative.id)
        val chatKey = representative.chatId.trim()
        if (chatKey.isEmpty()) return listOf(representative.id)
        val ids = allDestinations
            .filter { it.kind == DestinationKind.TELEGRAM && it.chatId.trim() == chatKey }
            .map { it.id }
        return if (representative.id in ids) ids else ids + representative.id
    }

    /**
     * One bot per chat, so "test all" sends one message per chat rather than one per bot.
     *
     * Bots that share a chatId share the same conversation: testing each of them would put the same
     * test line in that conversation once per bot.
     */
    fun onePerChat(bots: List<DispatchDestination>): List<DispatchDestination> =
        bots.distinctBy { it.telegramCredentials()?.chatId?.trim() ?: it.id }

    /**
     * Picks one bot per chat for "test all", rotating fairly across healthy bots sharing a card
     * so 1 bot, 2 bots, or 7 bots all get exercised across repeated tests while still sending only
     * one test message per chat conversation.
     */
    fun selectOnePerChatForTest(
        bots: List<DispatchDestination>,
        pool: BotPoolCoordinator = BotPoolCoordinator.shared,
        nowMs: Long = System.currentTimeMillis()
    ): List<DispatchDestination> {
        if (bots.size <= 1) return bots
        return bots
            .groupBy { it.telegramCredentials()?.chatId?.trim().orEmpty().ifBlank { it.id } }
            .values
            .map { chatBots ->
                if (chatBots.size <= 1) {
                    chatBots.first()
                } else {
                    val chatKey = chatBots.first().chatId.trim().ifBlank { chatBots.first().id }
                    pool.orderedCandidates(chatBots, chatKey, nowMs).first()
                }
            }
    }

    /** The raw reason behind a failed send, for logging and for the sentence she reads. */
    fun reasonOf(result: ChannelSendResult): String = when (result) {
        is ChannelSendResult.Accepted -> ""
        is ChannelSendResult.Retry -> result.reason
        is ChannelSendResult.CredentialInvalid -> result.reason
        is ChannelSendResult.Unconfirmed -> result.reason
        is ChannelSendResult.Deferred -> result.reason
        is ChannelSendResult.Rejected -> result.reason
    }

    /**
     * Records what a test proved, and never more than that.
     *
     * A test must not mark a bot permanently unusable: a 403 or a chat lookup can fail for a minute
     * and be fine after it, and a single bot marked dead would stop real sending with nothing on
     * screen to explain it. Only a real send decides permanence.
     */
    fun recordTestOutcome(bot: DispatchDestination, result: ChannelSendResult, nowMs: Long) {
        when (result) {
            is ChannelSendResult.Accepted -> BotPoolCoordinator.shared.recordSuccess(bot.id, nowMs)
            is ChannelSendResult.Retry ->
                if (result.reason == "rate_limited") {
                    BotPoolCoordinator.shared.recordRateLimit(bot.id, result.delayMs, nowMs)
                } else {
                    BotPoolCoordinator.shared.recordTransientFailure(bot.id, result.reason, nowMs)
                }
            is ChannelSendResult.CredentialInvalid,
            is ChannelSendResult.Unconfirmed,
            is ChannelSendResult.Deferred,
            is ChannelSendResult.Rejected ->
                BotPoolCoordinator.shared.recordTransientFailure(bot.id, reasonOf(result), nowMs)
        }
    }

    data class DirectTestOutcome(
        val bot: DispatchDestination,
        val result: ChannelSendResult
    )

    /**
     * Tests every provided Telegram bot directly using its own credentials without round-robin
     * pooling, so each bot's token and chat are verified independently even when bots share a chatId.
     */
    suspend fun testBotsDirectly(
        bots: List<DispatchDestination>,
        transport: suspend (DispatchDestination, TelegramCredentials) -> ChannelSendResult
    ): List<DirectTestOutcome> {
        val outcomes = ArrayList<DirectTestOutcome>(bots.size)
        for (bot in bots) {
            val credentials = bot.telegramCredentials()
            val result = if (credentials == null) {
                ChannelSendResult.Rejected("destination_unavailable")
            } else {
                transport(bot, credentials)
            }
            outcomes += DirectTestOutcome(bot, result)
        }
        return outcomes
    }
}
