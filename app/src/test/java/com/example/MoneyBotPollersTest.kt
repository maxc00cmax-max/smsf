package com.example

import com.example.sms.MoneyBotPoller
import com.example.sms.MoneyBotPollers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The poller supervisor. What matters here: one loop per bot, a failed call backs off instead of
 * spinning, one bot's trouble never reaches another's, and removing a destination stops its loop.
 */
class MoneyBotPollersTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun destination(token: String) = MoneyBotPoller.BotDestination.of(token, "555")

    @Test
    fun `a failed call waits longer each time`() = runBlocking {
        val waits = mutableListOf<Long>()
        var calls = 0
        val pollers = MoneyBotPollers(
            scope = scope,
            pollOnce = {
                calls++
                if (calls <= 3) {
                    MoneyBotPoller.PollResult(0, 0L, fetched = false)
                } else {
                    throw CancellationException("stop")
                }
            },
            hello = { },
            delayFor = { waits += it }
        )
        pollers.sync(listOf(destination("tok")))
        repeat(50) { yield() }

        assertEquals(listOf(2_000L, 4_000L, 8_000L), waits)
    }

    @Test
    fun `an exception in one bot does not stop the other, and a healthy bot greets once`() = runBlocking {
        val greeted = mutableListOf<String>()
        var healthyCalls = 0
        var brokenCalls = 0
        val pollers = MoneyBotPollers(
            scope = scope,
            pollOnce = { destination ->
                if (destination.token == "broken") {
                    // Capped for the same reason as below: without a real long poll, an always-failing
                    // bot would spin this test forever.
                    brokenCalls++
                    if (brokenCalls >= 200) throw CancellationException("stop")
                    error("boom")
                }
                healthyCalls++
                if (healthyCalls >= 3) throw CancellationException("stop")
                MoneyBotPoller.PollResult(0, 0L)
            },
            hello = { destination -> greeted += destination.token },
            delayFor = { }
        )
        pollers.sync(listOf(destination("broken"), destination("good")))
        repeat(60) { yield() }

        assertEquals(3, healthyCalls)
        assertEquals(listOf("good"), greeted)
    }

    @Test
    fun `one loop per bot even when the bot serves two chats`() = runBlocking {
        var starts = 0
        val seen = mutableListOf<Set<String>>()
        val pollers = MoneyBotPollers(
            scope = scope,
            pollOnce = { destination ->
                starts++
                seen += destination.chatIds
                throw CancellationException("stop")
            },
            hello = { },
            delayFor = { }
        )
        pollers.sync(
            listOf(
                MoneyBotPoller.BotDestination.of("tok", "555"),
                MoneyBotPoller.BotDestination.of("tok", "777")
            )
        )
        repeat(20) { yield() }

        assertEquals(1, starts)
        assertEquals(listOf(setOf("555", "777")), seen)
    }

    @Test
    fun `removing a destination stops its loop`() = runBlocking {
        // The loop waits on a gate instead of spinning: a fake that returns instantly cannot show
        // whether a loop was cancelled, and the earlier version of this test proved only that the
        // scheduler is fast.
        val gate = CompletableDeferred<Unit>()
        var polls = 0
        var cancelled = false
        val pollers = MoneyBotPollers(
            scope = scope,
            pollOnce = {
                polls++
                try {
                    gate.await()
                } catch (cancellation: CancellationException) {
                    cancelled = true
                    throw cancellation
                }
                MoneyBotPoller.PollResult(0, 0L)
            },
            hello = { },
            delayFor = { }
        )
        pollers.sync(listOf(destination("tok")))
        repeat(10) { yield() }
        assertEquals("one loop, waiting on the gate", 1, polls)

        pollers.sync(emptyList())
        repeat(10) { yield() }
        assertTrue("the loop must be cancelled when its destination goes", cancelled)
        assertEquals("no further poll may start", 1, polls)
    }

    @Test
    fun `an http 409 conflict uses the longer conflict backoff and reports it clearly`() = runBlocking {
        val waits = mutableListOf<Long>()
        val failures = mutableListOf<String>()
        var calls = 0
        val pollers = MoneyBotPollers(
            scope = scope,
            pollOnce = {
                calls++
                if (calls <= 2) {
                    MoneyBotPoller.PollResult(0, 0L, fetched = false, conflict = true)
                } else {
                    throw CancellationException("stop")
                }
            },
            hello = { },
            delayFor = { waits += it },
            onFailure = { failures += it }
        )
        pollers.sync(listOf(destination("tok")))
        repeat(50) { yield() }

        assertEquals(listOf(15_000L, 30_000L), waits)
        assertEquals(listOf("telegram_conflict_409", "telegram_conflict_409"), failures)
    }
}
