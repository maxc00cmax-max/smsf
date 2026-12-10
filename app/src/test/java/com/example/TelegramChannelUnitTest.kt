package com.example

import com.example.data.ChannelSelection
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.data.channel.DispatchChannelNames
import com.example.data.channel.MessageChunker
import com.example.data.channel.TelegramCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramChannelUnitTest {

    private fun verifiedSmsSource() = ForwardingConfig(
        smsForwardingEnabled = true,
        sectionName = "VF-Cash",
        matchMode = SectionMatchMode.SENDER_ONLY,
        smsRuleVerified = true,
        notificationForwardingEnabled = false,
        notificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
        targetPhoneNumber = "01012345678",
        targetVerified = true
    )

    @Test
    fun `chunking keeps short text whole and splits long text under the limit`() {
        assertEquals(listOf("hello"), MessageChunker.split("hello"))
        assertTrue(MessageChunker.split("").isEmpty())

        val long = "x".repeat(9000)
        val chunks = MessageChunker.split(long)
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.length <= MessageChunker.TELEGRAM_LIMIT })
        assertEquals(long, chunks.joinToString(""))
    }

    @Test
    fun `chunking prefers newline boundaries`() {
        val lines = (0 until 400).joinToString("\n") { "line $it ${"y".repeat(30)}" }
        val chunks = MessageChunker.split(lines)
        assertTrue(chunks.all { it.length <= MessageChunker.TELEGRAM_LIMIT })
        assertEquals(lines, chunks.joinToString(""))
        assertTrue(chunks.dropLast(1).all { it.endsWith("\n") })
    }

    @Test
    fun `chunking never splits a surrogate pair`() {
        val emoji = "😀".repeat(3000)
        val chunks = MessageChunker.split(emoji)
        assertEquals(emoji, chunks.joinToString(""))
        assertTrue(chunks.none { it.last().code in 0xD800..0xDBFF })
    }

    @Test
    fun `channel selection maps to the channels that will carry each message`() {
        assertEquals(listOf(DispatchChannelNames.SMS), ChannelSelection.SMS_ONLY.enabledChannels())
        assertEquals(listOf(DispatchChannelNames.TELEGRAM), ChannelSelection.TELEGRAM_ONLY.enabledChannels())
        assertEquals(
            listOf(DispatchChannelNames.SMS, DispatchChannelNames.TELEGRAM),
            ChannelSelection.BOTH.enabledChannels()
        )
        assertEquals(ChannelSelection.BOTH, ChannelSelection.fromName("BOTH"))
        assertEquals(ChannelSelection.SMS_ONLY, ChannelSelection.fromName("nonsense"))
        assertEquals(ChannelSelection.SMS_ONLY, ChannelSelection.fromName(null))
    }

    @Test
    fun `sms only readiness is unchanged by the telegram flag`() {
        val config = verifiedSmsSource()
        assertTrue(config.isReadyToForward)
        assertFalse(config.copy(telegramConnected = true).isReadyToForward.not())
    }

    @Test
    fun `telegram only readiness needs a connected channel instead of a phone number`() {
        val base = verifiedSmsSource().copy(channelSelection = ChannelSelection.TELEGRAM_ONLY)
        assertFalse(base.isReadyToForward)
        assertTrue(base.copy(telegramConnected = true).isReadyToForward)

        val noPhone = base.copy(targetPhoneNumber = "", targetVerified = false, telegramConnected = true)
        assertTrue(noPhone.isReadyToForward)
    }

    @Test
    fun `both channels need both destinations`() {
        val base = verifiedSmsSource().copy(channelSelection = ChannelSelection.BOTH)
        assertFalse(base.isReadyToForward)
        assertTrue(base.copy(telegramConnected = true).isReadyToForward)
        assertFalse(base.copy(telegramConnected = true, targetVerified = false).isReadyToForward)
        assertFalse(base.copy(telegramConnected = true, targetPhoneNumber = "123").isReadyToForward)
    }

    @Test
    fun `the telegram http client is built once and shared`() {
        assertSame(
            "every message must reuse the same connection pool",
            com.example.data.channel.TelegramChannel.defaultClient(),
            com.example.data.channel.TelegramChannel.defaultClient()
        )
    }

    @Test
    fun `telegram credentials only count when both token and chat are present`() {
        val complete = TelegramCredentials(botToken = "123:abc", chatId = "-1001", chatType = "supergroup", chatTitle = "Shop")
        assertTrue(complete.isComplete)
        assertEquals("Shop", complete.destinationLabel())
        assertFalse(complete.copy(chatId = "").isComplete)
        assertFalse(complete.copy(botToken = "").isComplete)
        assertEquals("محادثة خاصة", complete.copy(chatTitle = "", chatType = "private").destinationLabel())
        assertEquals("مجموعة", complete.copy(chatTitle = "", chatType = "group").destinationLabel())
        assertEquals("قناة", complete.copy(chatTitle = "", chatType = "channel").destinationLabel())
    }
}
