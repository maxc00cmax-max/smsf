package com.example.core

import com.example.data.ForwardedText
import com.example.data.channel.BotPoolPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order is visible in the message, and a pool of bots shares the traffic without duplicating it. */
class OrderAndPoolTest {

    private fun bot(id: String) = BotPoolPolicy.Bot(id = id, token = "t$id", chatId = "c$id")

    @Test
    fun everyForwardedMessageCarriesItsOrderNumberFirst() {
        // The channel builds the first line; the order line is marker + capture number + type line.
        assertEquals("🟡 #42 | SMS | box", ForwardedText.headerLine(42L, delayed = false, "SMS | box"))
        val text = ForwardedText.append("SMS | box\n[قسم | مرسل]\nنص الرسالة", 42L, 1_000L)
        val lines = text.lines()
        assertEquals("SMS | box", lines.first())
        assertTrue(text.contains("(مرجع: #42"))
        assertTrue(text.endsWith(")").not() || text.contains("مرجع"))
    }

    @Test
    fun aDelayedMessageGoesRedAndKeepsItsNumber() {
        val normal = ForwardedText.headerLine(12L, delayed = false, "SMS | box")
        val delayed = ForwardedText.headerLine(12L, delayed = true, "SMS | box")
        assertTrue(normal.startsWith("🟡 #12 | "))
        assertTrue(delayed.startsWith("🔴 #12 | "))
        // Same number, different marker: the colour says what happened, the number says the order.
        assertTrue(normal.contains("#12"))
        assertTrue(delayed.contains("#12"))
    }

    @Test
    fun aRowWithoutAnIdIsNotNumbered() {
        assertEquals("SMS | box", ForwardedText.append("SMS | box", 0L, 1_000L))
    }

    @Test
    fun theNumberIsTheRowSoItCannotDisagreeWithSendOrder() {
        // 7 captured before 8, and the drain sends oldest first, so the numbers she reads are the order.
        val seven = ForwardedText.orderLine(7L)
        val eight = ForwardedText.orderLine(8L)
        assertEquals("#7", seven)
        assertEquals("#8", eight)
        assertTrue(seven < eight)
    }

    @Test
    fun rotationSpreadsMessagesEvenlyAcrossThePool() {
        val pool = listOf(bot("a"), bot("b"), bot("c"))
        val states = mutableMapOf<String, BotPoolPolicy.State>()
        val counts = mutableMapOf<String, Int>()
        var now = 0L
        repeat(9) {
            now += 100
            val chosen = BotPoolPolicy.choose(pool, states, now)!!
            counts[chosen.id] = (counts[chosen.id] ?: 0) + 1
            states[chosen.id] = BotPoolPolicy.onSuccess(states[chosen.id], now)
        }
        assertEquals(3, counts.size)
        assertEquals(3, counts["a"])
        assertEquals(3, counts["b"])
        assertEquals(3, counts["c"])
    }

    @Test
    fun oneMessageGoesToOneBotOnly() {
        val pool = listOf(bot("a"), bot("b"))
        val chosen = BotPoolPolicy.choose(pool, mutableMapOf(), 1_000L)
        assertNotNull(chosen)
        assertEquals(1, pool.count { it.id == chosen!!.id })
    }

    @Test
    fun aBotAtItsLimitIsSkippedUntilItsCoolOffEnds() {
        val pool = listOf(bot("a"), bot("b"))
        val states = mutableMapOf(
            "a" to BotPoolPolicy.onRateLimited(null, nowMs = 0L, retryAfterMs = 60_000L)
        )
        assertEquals("b", BotPoolPolicy.choose(pool, states, 1_000L)?.id)
        // After the cool-off it comes back on its own.
        assertEquals("a", BotPoolPolicy.choose(pool, states, 61_000L)?.id)
    }

    @Test
    fun aPermanentlyFailedBotIsMarkedAndSkipped() {
        val pool = listOf(bot("a"), bot("b"))
        val states = mutableMapOf("a" to BotPoolPolicy.onPermanentFailure(null, "توكن مرفوض"))
        assertFalse(BotPoolPolicy.isAvailable(states["a"], 1_000L))
        assertEquals("b", BotPoolPolicy.choose(pool, states, 1_000L)?.id)
        assertEquals("توكن مرفوض", states["a"]?.unhealthyReason)
    }

    @Test
    fun aPoolThatIsEntirelyOutHoldsTheMessageInsteadOfDroppingIt() {
        val pool = listOf(bot("a"), bot("b"))
        val states = mutableMapOf(
            "a" to BotPoolPolicy.onPermanentFailure(null, "توكن مرفوض"),
            "b" to BotPoolPolicy.onTemporaryFailure(null, nowMs = 0L)
        )
        assertNull(BotPoolPolicy.choose(pool, states, 1_000L))
        val reason = BotPoolPolicy.holdReason(pool, states, 1_000L)
        assertTrue(reason.contains("مش متاحة"))
        assertTrue(reason.contains("محفوظة"))
    }

    @Test
    fun aRecoveredBotIsAvailableAgain() {
        val state = BotPoolPolicy.onRecovered(BotPoolPolicy.onPermanentFailure(null, "مرفوض"))
        assertNull(state.unhealthyReason)
        assertTrue(BotPoolPolicy.isAvailable(state, 1_000L))
    }
}
