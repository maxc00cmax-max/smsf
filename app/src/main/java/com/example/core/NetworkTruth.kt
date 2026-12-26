package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * What the phone's network actually is right now.
 *
 * The old reading asked the *active* network for NET_CAPABILITY_INTERNET and called anything else
 * "no internet". Under an always-on VPN that is wrong: the active network is the tunnel, and a tunnel
 * that does not advertise the capability looks like an outage while every request it carries works.
 * The app then refused to send at all - the queue stalled on a verdict instead of on an attempt.
 *
 * So: any network that is validated or carries the internet capability counts, a VPN on top of one is
 * still connected, and this reading is advisory. It decides what the screen says, never whether a
 * queued message is allowed to try.
 */
object NetworkTruth {

    data class Reading(
        val connected: Boolean,
        val vpnActive: Boolean,
        val validated: Boolean
    ) {
        val arabic: String
            get() = when {
                vpnActive && connected -> "VPN شغال والاتصال متاح"
                vpnActive && !connected -> "VPN شغال ومفيش اتصال تحت الإنترنت"
                connected -> "الاتصال متاح"
                else -> "مفيش اتصال بالإنترنت"
            }
    }

    fun read(context: Context): Reading = try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (manager == null) {
            Reading(connected = true, vpnActive = false, validated = false)
        } else {
            var anyConnected = false
            var vpn = false
            var validated = false
            for (network in manager.allNetworks) {
                val caps = manager.getNetworkCapabilities(network) ?: continue
                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                if (isVpn) vpn = true
                // A VPN is a path, not a destination: what matters is that something underneath can
                // reach the internet, whether or not the tunnel repeats the capability.
                if (hasInternet || isValidated) {
                    anyConnected = true
                    if (isValidated) validated = true
                }
            }
            if (vpn && !anyConnected) {
                // Some tunnels hide the underlying network entirely. The tunnel existing is not proof
                // of internet, but it is not proof of an outage either - the attempt decides.
                anyConnected = true
            }
            Reading(connected = anyConnected, vpnActive = vpn, validated = validated)
        }
    } catch (_: Throwable) {
        // Never let a connectivity read be the reason a message is not tried.
        Reading(connected = true, vpnActive = false, validated = false)
    }

    fun arabic(context: Context): String = read(context).arabic
}
