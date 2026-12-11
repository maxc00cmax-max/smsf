package com.example

import com.example.sms.MoneyBotPoller
import com.example.sms.MoneyBotRouter
import com.example.sms.TelegramBotStateStore
import com.example.sms.TelegramBotTransport
import com.example.sms.VfCashParser
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The loop behind the buttons, with the network and the storage replaced. What matters: one reply per
 * press, the offset saved before acting, a reset only after confirmation, and never an answer to a
 * chat the destination is not bound to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoneyBotPollerTest {

    private class FakeTransport(var payload: JSONArray?) : TelegramBotTransport {
        val sent = mutableListOf<String>()
        val sentTo = mutableListOf<String>()
        val sentKeyboard = mutableListOf<Boolean>()
        var failSend = false

        override suspend fun getUpdates(token: String, offset: Long): JSONArray? = payload

        override suspend fun sendMessage(
            token: String,
            chatId: String,
            text: String,
            withKeyboard: Boolean
        ): Boolean {
            if (failSend) return false
            sent += text
            sentTo += chatId
            sentKeyboard += withKeyboard
            return true
        }
    }

    private class MemoryState : TelegramBotStateStore {
        val offsets = mutableMapOf<String, Long>()
        val pending = mutableMapOf<String, MoneyBotRouter.PendingReset>()

        override fun offset(token: String): Long = offsets[token] ?: 0L

        override fun saveOffset(token: String, offset: Long) {
            offsets[token] = offset
        }

        override fun pendingReset(token: String): MoneyBotRouter.PendingReset? = pending[token]

        override fun savePendingReset(token: String, pending: MoneyBotRouter.PendingReset) {
            this.pending[token] = pending
        }

        override fun clearPendingReset(token: String) {
            pending.remove(token)
        }
    }

    private val now = 1_700_000_000_000L
    private val destination = MoneyBotPoller.BotDestination.of(token = "tok", chatId = "555")

    private fun update(id: Long, text: String, chatId: String = "555"): String =
        """{"update_id":$id,"message":{"chat":{"id":"$chatId"},"text":"$text"}}"""

    private fun poller(
        transport: FakeTransport,
        state: MemoryState,
        resets: MutableList<VfCashParser.Direction> = mutableListOf()
    ) = MoneyBotPoller(
        transport = transport,
        state = state,
        totalsReply = { "الإجمالي لـ $it" },
        resetBaseline = { resets += it },
        nowMs = { now }
    )

    @Test
    fun `a press answers once and the offset is saved before the reply`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(10, MoneyBotRouter.LABEL_RECEIVED)}]"))
        val state = MemoryState()
        val result = poller(transport, state).pollOnce(destination)

        assertEquals(1, result.handled)
        assertEquals(listOf("الإجمالي لـ RECEIVED"), transport.sent)
        assertEquals(11L, state.offset("tok"))
        assertTrue(transport.sentKeyboard.single())
    }

    @Test
    fun `the same press delivered twice is answered once`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(10, MoneyBotRouter.LABEL_RECEIVED)}]"))
        val state = MemoryState()
        val bot = poller(transport, state)
        bot.pollOnce(destination)
        bot.pollOnce(destination)
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun `a failed send still leaves the offset advanced, so the press is not repeated`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(20, MoneyBotRouter.LABEL_SENT)}]"))
        transport.failSend = true
        val state = MemoryState()
        poller(transport, state).pollOnce(destination)
        assertEquals(21L, state.offset("tok"))
    }

    @Test
    fun `a press from another chat gets no reply`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(30, MoneyBotRouter.LABEL_RECEIVED, chatId = "999")}]"))
        val state = MemoryState()
        val result = poller(transport, state).pollOnce(destination)
        assertEquals(0, result.handled)
        assertTrue(transport.sent.isEmpty())
        assertEquals(31L, state.offset("tok"))
    }

    @Test
    fun `a reset asks first and only the confirmation moves the baseline`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(40, MoneyBotRouter.LABEL_RESET_SENT)}]"))
        val state = MemoryState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)

        bot.pollOnce(destination)
        assertTrue(resets.isEmpty())
        assertEquals(VfCashParser.Direction.SENT, state.pendingReset("tok")?.direction)

        transport.payload = JSONArray("[${update(41, MoneyBotRouter.LABEL_CONFIRM)}]")
        bot.pollOnce(destination)
        assertEquals(listOf(VfCashParser.Direction.SENT), resets)
        assertNull(state.pendingReset("tok"))
    }

    @Test
    fun `cancel disarms the reset and nothing moves`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(50, MoneyBotRouter.LABEL_RESET_RECEIVED)}]"))
        val state = MemoryState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)
        bot.pollOnce(destination)

        transport.payload = JSONArray("[${update(51, MoneyBotRouter.LABEL_CANCEL)}]")
        bot.pollOnce(destination)
        assertTrue(resets.isEmpty())
        assertNull(state.pendingReset("tok"))
    }

    @Test
    fun `an unknown message is ignored without a reply`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(60, "مرحبا")}]"))
        val state = MemoryState()
        val result = poller(transport, state).pollOnce(destination)
        assertEquals(0, result.handled)
        assertTrue(transport.sent.isEmpty())
        assertEquals(61L, state.offset("tok"))
    }

    @Test
    fun `one bot serving two chats answers each in its own chat`() = runBlocking {
        val transport = FakeTransport(
            JSONArray(
                "[${update(70, MoneyBotRouter.LABEL_RECEIVED, chatId = "555")}," +
                    "${update(71, MoneyBotRouter.LABEL_SENT, chatId = "777")}]"
            )
        )
        val state = MemoryState()
        val both = MoneyBotPoller.BotDestination(token = "tok", chatIds = setOf("555", "777"))
        val result = poller(transport, state).pollOnce(both)

        assertEquals(2, result.handled)
        assertEquals(listOf("555", "777"), transport.sentTo)
        assertEquals(listOf("الإجمالي لـ RECEIVED", "الإجمالي لـ SENT"), transport.sent)
    }
}
