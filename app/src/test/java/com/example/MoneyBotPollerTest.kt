package com.example

import com.example.sms.MoneyBotPoller
import com.example.sms.MoneyBotRouter
import com.example.sms.OwnerChat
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
 * The loop behind the buttons, with the network and the storage replaced.
 *
 * What matters: one reply per press, the offset saved before acting, a reset only after confirmation,
 * and the money surface closed to every chat except the one approved private chat. Being bound to a
 * bot is not consent: a shop group bound to the same bot gets a refusal and no number of any kind,
 * and a pending confirmation is only good for the sender and chat that armed it.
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
        val owners = mutableMapOf<String, OwnerChat>()
        val pending = mutableMapOf<String, MoneyBotRouter.PendingReset>()

        private fun key(token: String, chatId: String, senderId: String) = "$token|$chatId|$senderId"

        override fun offset(token: String): Long = offsets[token] ?: 0L

        override fun saveOffset(token: String, offset: Long) {
            offsets[token] = offset
        }

        override fun ownerChat(token: String): OwnerChat? = owners[token]

        override fun approveOwnerChat(token: String, chatId: String): Boolean {
            val numeric = chatId.toLongOrNull() ?: return false
            if (numeric <= 0L) return false
            owners[token] = OwnerChat(chatId)
            return true
        }

        override fun clearOwnerChat(token: String) {
            owners.remove(token)
        }

        override fun pendingReset(token: String, chatId: String, senderId: String) =
            pending[key(token, chatId, senderId)]

        override fun savePendingReset(
            token: String,
            chatId: String,
            senderId: String,
            pending: MoneyBotRouter.PendingReset
        ) {
            this.pending[key(token, chatId, senderId)] = pending
        }

        override fun clearPendingReset(token: String, chatId: String, senderId: String) {
            pending.remove(key(token, chatId, senderId))
        }
    }

    private val now = 1_700_000_000_000L
    private val destination = MoneyBotPoller.BotDestination(token = "tok", chatIds = setOf("555", "-100777"))

    private fun update(id: Long, text: String, chatId: String = "555", from: String = "42"): String =
        """{"update_id":$id,"message":{"chat":{"id":"$chatId"},"from":{"id":"$from"},"text":"$text"}}"""

    private fun approvedState(): MemoryState = MemoryState().apply { approveOwnerChat("tok", "555") }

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
    fun `a press in the approved chat answers once and the offset is saved before the reply`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(10, MoneyBotRouter.LABEL_RECEIVED)}]"))
        val state = approvedState()
        val result = poller(transport, state).pollOnce(destination)

        assertEquals(1, result.handled)
        assertEquals(listOf("الإجمالي لـ RECEIVED"), transport.sent)
        assertEquals(11L, state.offset("tok"))
        assertTrue(transport.sentKeyboard.single())
    }

    @Test
    fun `the same press delivered twice is answered once`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(10, MoneyBotRouter.LABEL_RECEIVED)}]"))
        val state = approvedState()
        val bot = poller(transport, state)
        bot.pollOnce(destination)
        bot.pollOnce(destination)
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun `a failed send still leaves the offset advanced, so the press is not repeated`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(20, MoneyBotRouter.LABEL_SENT)}]"))
        transport.failSend = true
        val state = approvedState()
        poller(transport, state).pollOnce(destination)
        assertEquals(21L, state.offset("tok"))
    }

    @Test
    fun `a group bound to the same bot gets a refusal and no numbers`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(30, MoneyBotRouter.LABEL_RECEIVED, chatId = "-100777")}]"))
        val state = approvedState()
        val result = poller(transport, state).pollOnce(destination)

        assertEquals(1, result.handled)
        assertEquals(listOf(MoneyBotPoller.REFUSAL), transport.sent)
        assertEquals(listOf("-100777"), transport.sentTo)
        assertEquals(31L, state.offset("tok"))
    }

    @Test
    fun `a chat that was never approved gets a refusal and no numbers`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(35, MoneyBotRouter.LABEL_SENT)}]"))
        val state = MemoryState()
        poller(transport, state).pollOnce(destination)
        assertEquals(listOf(MoneyBotPoller.REFUSAL), transport.sent)
    }

    @Test
    fun `a group cannot reset the baseline`() = runBlocking {
        val transport = FakeTransport(
            JSONArray(
                "[${update(40, MoneyBotRouter.LABEL_RESET_RECEIVED, chatId = "-100777")}," +
                    "${update(41, MoneyBotRouter.LABEL_CONFIRM, chatId = "-100777")}]"
            )
        )
        val state = approvedState()
        val resets = mutableListOf<VfCashParser.Direction>()
        poller(transport, state, resets).pollOnce(destination)

        assertTrue("a group must never move a baseline", resets.isEmpty())
        assertTrue("a group must never arm a confirmation", state.pending.isEmpty())
        assertTrue("the group got no reply at all", transport.sent.isNotEmpty())
        assertTrue("a group must never be answered with anything but the refusal", transport.sent.all { it == MoneyBotPoller.REFUSAL })
    }

    @Test
    fun `another sender cannot confirm a pending reset`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(50, MoneyBotRouter.LABEL_RESET_SENT)}]"))
        val state = approvedState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)
        bot.pollOnce(destination)
        assertEquals(VfCashParser.Direction.SENT, state.pendingReset("tok", "555", "42")?.direction)

        // A different sender in the same chat tries to finish what she started.
        transport.payload = JSONArray("[${update(51, MoneyBotRouter.LABEL_CONFIRM, from = "99")}]")
        bot.pollOnce(destination)
        assertTrue("another sender must not move the baseline", resets.isEmpty())
        assertEquals(VfCashParser.Direction.SENT, state.pendingReset("tok", "555", "42")?.direction)
    }

    @Test
    fun `a pending confirmation does not leak across chats or bots`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(60, MoneyBotRouter.LABEL_RESET_RECEIVED)}]"))
        val state = approvedState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)
        bot.pollOnce(destination)

        assertNull(state.pendingReset("other-token", "555", "42"))
        assertNull(state.pendingReset("tok", "-100777", "42"))
        assertNull(state.pendingReset("tok", "555", "99"))
        assertTrue(resets.isEmpty())
    }

    @Test
    fun `a reset asks first and only the confirmation moves the baseline`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(70, MoneyBotRouter.LABEL_RESET_SENT)}]"))
        val state = approvedState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)

        bot.pollOnce(destination)
        assertTrue(resets.isEmpty())
        assertEquals(VfCashParser.Direction.SENT, state.pendingReset("tok", "555", "42")?.direction)

        transport.payload = JSONArray("[${update(71, MoneyBotRouter.LABEL_CONFIRM)}]")
        bot.pollOnce(destination)
        assertEquals(listOf(VfCashParser.Direction.SENT), resets)
        assertNull(state.pendingReset("tok", "555", "42"))
    }

    @Test
    fun `cancel disarms the reset and nothing moves`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(80, MoneyBotRouter.LABEL_RESET_RECEIVED)}]"))
        val state = approvedState()
        val resets = mutableListOf<VfCashParser.Direction>()
        val bot = poller(transport, state, resets)
        bot.pollOnce(destination)

        transport.payload = JSONArray("[${update(81, MoneyBotRouter.LABEL_CANCEL)}]")
        bot.pollOnce(destination)
        assertTrue(resets.isEmpty())
        assertNull(state.pendingReset("tok", "555", "42"))
    }

    @Test
    fun `an unknown message is ignored without a reply`() = runBlocking {
        val transport = FakeTransport(JSONArray("[${update(90, "مرحبا")}]"))
        val state = approvedState()
        val result = poller(transport, state).pollOnce(destination)
        assertEquals(0, result.handled)
        assertTrue(transport.sent.isEmpty())
        assertEquals(91L, state.offset("tok"))
    }

    @Test
    fun `the greeting goes only to the approved chat`() = runBlocking {
        val transport = FakeTransport(null)
        val state = approvedState()
        poller(transport, state).greet(destination)
        assertEquals(listOf("555"), transport.sentTo)
        assertTrue(transport.sentKeyboard.single())

        val unapproved = FakeTransport(null)
        poller(unapproved, MemoryState()).greet(destination)
        assertTrue("no approved chat, no greeting", unapproved.sent.isEmpty())
    }
}
