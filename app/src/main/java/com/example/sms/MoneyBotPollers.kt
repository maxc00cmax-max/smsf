package com.example.sms

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One long-poll loop per bot, and nothing else.
 *
 * The rule this class exists to keep: the buttons can never cost a forward. Each loop has its own
 * scope, its own try/catch and its own backoff, and it holds no state the capture path reads, so a
 * Telegram outage, a bad reply or a hung socket delays only this bot's answers.
 *
 * Telegram keeps one offset per bot, so the key is the token: a bot bound to the owner and to a shop
 * group is one loop answering both chats, never two loops fighting over the same offset.
 */
class MoneyBotPollers(
    private val scope: CoroutineScope,
    private val pollOnce: suspend (MoneyBotPoller.BotDestination) -> MoneyBotPoller.PollResult,
    private val hello: suspend (MoneyBotPoller.BotDestination) -> Unit,
    private val delayFor: suspend (Long) -> Unit = { delay(it) },
    private val onFailure: (String) -> Unit = {}
) {

    private val jobs = mutableMapOf<String, Job>()
    private val running = mutableMapOf<String, MoneyBotPoller.BotDestination>()
    private val greeted = mutableSetOf<String>()
    private val lock = Any()

    /** Starts a loop for each new bot, cancels the ones whose destination was removed or disabled. */
    fun sync(destinations: List<MoneyBotPoller.BotDestination>) {
        // Grouped, not associated: two destinations can share one bot, and both chats must survive or
        // the second one would silently stop being answered.
        val wanted = destinations.filter { it.token.isNotBlank() && it.chatIds.isNotEmpty() }
            .groupBy { it.token }
            .mapValues { (token, bound) ->
                MoneyBotPoller.BotDestination(token = token, chatIds = bound.flatMap { it.chatIds }.toSet())
            }
        synchronized(lock) {
            val gone = jobs.keys - wanted.keys
            for (token in gone) {
                jobs.remove(token)?.cancel()
                running.remove(token)
                greeted.remove(token)
            }
            for ((token, destination) in wanted) {
                // A chat added to a bot that is already polling needs a new loop: the chat set is read
                // when the loop starts. The offset lives in the store, so a restart loses no press.
                if (jobs[token]?.isActive == true && running[token]?.chatIds == destination.chatIds) continue
                jobs.remove(token)?.cancel()
                running[token] = destination
                jobs[token] = scope.launch { loop(token, destination) }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            running.clear()
            greeted.clear()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loop(token: String, destination: MoneyBotPoller.BotDestination) {
        var backoff = FIRST_BACKOFF_MS
        while (currentCoroutineContext().isActive) {
            val result = try {
                pollOnce(destination)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                // Cancellation is rethrown above; everything else is this bot's problem alone.
                onFailure(failure.javaClass.simpleName)
                null
            }
            if (result != null && result.conflict) {
                onFailure("telegram_conflict_409")
                val waitMs = backoff.coerceAtLeast(CONFLICT_BACKOFF_MS).coerceAtMost(MAX_BACKOFF_MS)
                delayFor(waitMs)
                backoff = (waitMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                continue
            }
            if (result == null || !result.fetched) {
                // The call itself failed: wait before asking again, doubling up to the ceiling, so a
                // Telegram outage is a slow trickle of requests instead of a hot loop.
                delayFor(backoff)
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                continue
            }
            backoff = FIRST_BACKOFF_MS
            greetOnce(token, destination)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun greetOnce(token: String, destination: MoneyBotPoller.BotDestination) {
        val first = synchronized(lock) { greeted.add(token) }
        if (!first) return
        try {
            hello(destination)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            // The greeting is a convenience: the keyboard also rides on every totals reply.
            onFailure(failure.javaClass.simpleName)
        }
    }

    companion object {
        const val FIRST_BACKOFF_MS = 2_000L
        const val CONFLICT_BACKOFF_MS = 15_000L
        const val MAX_BACKOFF_MS = 60_000L
    }
}
