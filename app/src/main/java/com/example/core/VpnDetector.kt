package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Whether the phone is routing through a VPN right now.
 *
 * It is read at the moment of sending, because that is the state the send has to survive: a tunnel
 * that came up a minute ago is the reason this attempt is slow or its IPv6 side is gone.
 */
object VpnDetector {

    fun isActive(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val networks = manager?.allNetworks.orEmpty()
        networks.any { network ->
            val caps = manager?.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    } catch (_: Throwable) {
        false
    }

    fun arabic(active: Boolean): String = if (active) "VPN شغال" else "من غير VPN"
}
