package com.example.data.channel

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * How one send walks the network this phone has.
 *
 * She keeps a VPN on, which is why a send can fail with nothing wrong at either end: the tunnel adds
 * latency, commonly drops IPv6, and some providers throttle Telegram's host. So the attempt order and
 * the time budgets are chosen for that, not for a clean office connection.
 */
object IpFamilyPolicy {

    data class Budget(val connectMs: Long, val readMs: Long, val writeMs: Long, val callMs: Long)

    /** Direct: the numbers the send path was tuned to. Through a VPN: room for the extra hop. */
    fun timeouts(vpnActive: Boolean): Budget = if (vpnActive) {
        Budget(connectMs = 25_000L, readMs = 45_000L, writeMs = 30_000L, callMs = 70_000L)
    } else {
        Budget(connectMs = 15_000L, readMs = 35_000L, writeMs = 25_000L, callMs = 45_000L)
    }

    /** IPv4 first, then IPv6: the family a VPN most often breaks is the one tried second. */
    fun attempts(vpnActive: Boolean): List<Boolean> = listOf(true, false)

    /** Addresses in the order OkHttp should try them; the other family stays as the fallback. */
    fun order(addresses: List<InetAddress>, preferIpv4: Boolean): List<InetAddress> {
        val first = addresses.filter { if (preferIpv4) it is Inet4Address else it is Inet6Address }
        val rest = addresses.filter { !first.contains(it) }
        return first + rest
    }

    fun preferringDns(preferIpv4: Boolean): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val resolved = Dns.SYSTEM.lookup(hostname)
            // OkHttp rejects an empty answer outright; a family with nothing in it is not an error
            // here, it just means the other family carries the attempt.
            return order(resolved, preferIpv4).ifEmpty { resolved }
        }
    }
}
