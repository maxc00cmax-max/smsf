package com.example.core

import com.example.data.channel.IpFamilyPolicy
import com.example.sms.SmsDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** She keeps a VPN on, so the send path is built for a tunnel, not for a clean connection. */
class VpnPathTest {

    @Test
    fun aVpnGetsLongerBudgetsThanADirectConnection() {
        val direct = IpFamilyPolicy.timeouts(vpnActive = false)
        val vpn = IpFamilyPolicy.timeouts(vpnActive = true)
        assertTrue(vpn.connectMs > direct.connectMs)
        assertTrue(vpn.readMs > direct.readMs)
        assertTrue(vpn.callMs > vpn.readMs)
        assertTrue(direct.callMs > direct.readMs)
    }

    @Test
    fun everyAttemptTriesBothFamiliesIpv4First() {
        assertEquals(listOf(true, false), IpFamilyPolicy.attempts(vpnActive = true))
        assertEquals(listOf(true, false), IpFamilyPolicy.attempts(vpnActive = false))
    }

    @Test
    fun addressesAreOrderedByTheFamilyWeWantFirst() {
        val v4 = InetAddress.getByName("149.154.166.110")
        val v6 = InetAddress.getByName("2001:67c:4e8:f004::9")
        assertEquals(listOf(v4, v6), IpFamilyPolicy.order(listOf(v6, v4), preferIpv4 = true))
        assertEquals(listOf(v6, v4), IpFamilyPolicy.order(listOf(v4, v6), preferIpv4 = false))
    }

    @Test
    fun aMissingFamilyIsNotAnErrorJustTheOtherOneCarryingIt() {
        val v4 = InetAddress.getByName("149.154.166.110")
        assertEquals(listOf(v4), IpFamilyPolicy.order(listOf(v4), preferIpv4 = false))
    }

    @Test
    fun theFailureReasonNamesTheVpnSoTheCauseIsNeverAnonymous() {
        val withVpn = SmsDispatcher.reasonArabic("TELEGRAM", "unconfirmed_delivery_vpn")
        val noVpn = SmsDispatcher.reasonArabic("TELEGRAM", "no_network_vpn")
        assertTrue(withVpn.contains("VPN"))
        assertTrue(noVpn.contains("VPN"))
        assertFalse(withVpn.contains("Input("))
        assertFalse(noVpn.contains("{{}"))
    }

    @Test
    fun theHealthLabelSaysWhetherTheTunnelIsUp() {
        assertEquals("VPN شغال", VpnDetector.arabic(true))
        assertEquals("من غير VPN", VpnDetector.arabic(false))
    }
}
