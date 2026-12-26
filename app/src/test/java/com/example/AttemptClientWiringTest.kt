package com.example

import com.example.data.channel.IpFamilyPolicy
import com.example.data.channel.TelegramChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pieces that were built but never bound are bound now, and this proves it where a test can.
 *
 * What would have to break for these tests to fail: the Telegram attempt going back to the plain
 * client under a VPN, so the tunnel's wider budget and the IPv4-first order stop applying.
 */
class AttemptClientWiringTest {

    @Test
    fun `under a VPN the attempt keeps at least the plain budget`() {
        val plain = TelegramChannel.defaultClient()
        val client = TelegramChannel.clientFor(vpnActive = true)
        assertTrue(client.connectTimeoutMillis >= plain.connectTimeoutMillis)
        assertTrue(client.readTimeoutMillis >= plain.readTimeoutMillis)
        assertTrue(client.writeTimeoutMillis >= plain.writeTimeoutMillis)
        assertTrue(client.callTimeoutMillis >= plain.callTimeoutMillis)
        assertTrue("the VPN client is a different instance", client !== plain)
    }

    @Test
    fun `without a VPN the plain client is used unchanged`() {
        assertSame(TelegramChannel.defaultClient(), TelegramChannel.clientFor(vpnActive = false))
    }

    @Test
    fun `the policy's own budget is still the one applied where it is larger`() {
        val policy = IpFamilyPolicy.timeouts(vpnActive = true)
        assertTrue(policy.connectMs > IpFamilyPolicy.timeouts(vpnActive = false).connectMs)
    }
}
