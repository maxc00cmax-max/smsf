package com.example

import com.example.data.DispatchDestination
import com.example.data.MoneyChatApproval
import com.example.data.VaultBotStateStore
import com.example.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The approval that stands between a group and her money.
 *
 * It is granted from the app, per bot, and only for a private chat. What would have to break for these
 * tests to fail: a group id being accepted through this path, approval on one bot leaking to another,
 * or a revocation not taking effect.
 */
class MoneyChatApprovalTest {

    private class MemoryVault : VaultStore {
        val values = mutableMapOf<String, String>()

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getString(key: String): String? = values[key]

        override fun putLong(key: String, value: Long) {
            values[key] = value.toString()
        }

        override fun getLong(key: String, defaultValue: Long): Long = values[key]?.toLongOrNull() ?: defaultValue

        override fun putInt(key: String, value: Int) {
            values[key] = value.toString()
        }

        override fun getInt(key: String, defaultValue: Int): Int = values[key]?.toIntOrNull() ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value.toString()
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key]?.toBooleanStrictOrNull() ?: defaultValue

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun flushWrites(): Boolean = true
    }

    private val approval = MoneyChatApproval(VaultBotStateStore(MemoryVault()))

    private fun bot(token: String = "111:AAA", chatId: String = "555") = DispatchDestination.telegram(
        botToken = token,
        chatId = chatId,
        chatTitle = "شات"
    )

    @Test
    fun `a private chat is approved and reported as approved`() {
        val destination = bot()
        assertTrue(approval.approve(destination) is MoneyChatApproval.Outcome.Approved)
        assertEquals("555", approval.approvedChatId(destination))
    }

    @Test
    fun `a group id cannot be approved even through the settings path`() {
        val group = bot(chatId = "-100777")
        val outcome = approval.approve(group)
        assertTrue(outcome.toString(), outcome is MoneyChatApproval.Outcome.Refused)
        assertEquals(MoneyChatApproval.NOT_PRIVATE, (outcome as MoneyChatApproval.Outcome.Refused).reason)
        assertNull(approval.approvedChatId(group))
    }

    @Test
    fun `approving one bot does not approve another`() {
        approval.approve(bot(token = "111:AAA"))
        assertNull(approval.approvedChatId(bot(token = "222:BBB")))
        assertEquals("555", approval.approvedChatId(bot(token = "111:AAA")))
    }

    @Test
    fun `revoking is as easy as approving and takes effect at once`() {
        val destination = bot()
        approval.approve(destination)
        assertTrue(approval.revoke(destination) is MoneyChatApproval.Outcome.Revoked)
        assertNull(approval.approvedChatId(destination))
        assertTrue(approval.revoke(destination) is MoneyChatApproval.Outcome.Refused)
    }

    @Test
    fun `an SMS destination is not a chat to approve`() {
        val sms = DispatchDestination.sms("01000000000")
        assertTrue(approval.approve(sms) is MoneyChatApproval.Outcome.Refused)
        assertNull(approval.approvedChatId(sms))
    }
}
