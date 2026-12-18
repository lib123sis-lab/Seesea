// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * M-07: the home status card must not call cached discovery entries "online" while the device
 * has no usable network.
 *
 * A default network with internet capability covers Wi-Fi, cellular, Ethernet and VPN. Phones
 * sharing a hotspot can have no default network while their AP interface still has a LAN
 * address, so any up, non-loopback IPv4 interface also counts. Airplane mode leaves neither,
 * which is the real "no network" state shown by the card.
 */
object LocalSendNetwork {
    /** Passive only. Never request internet access or keep a radio alive for discovery. */
    internal fun observe(context: Context, onChange: () -> Unit): (() -> Unit)? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onChange()
            override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) = onChange()
            override fun onLost(network: Network) = onChange()
        }
        // OEMs can reject callbacks. The regular announcement still detects hotspot changes.
        if (runCatching { manager.registerNetworkCallback(request, callback) }.isFailure) return null
        return { runCatching { manager.unregisterNetworkCallback(callback) }; Unit }
    }

    fun isAvailable(context: Context): Boolean =
        hasDefaultNetwork(context) || hasLocalIpv4Interface()

    private fun hasDefaultNetwork(context: Context): Boolean {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun hasLocalIpv4Interface(): Boolean = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().any { nic ->
            nic.isUp && !nic.isLoopback && nic.interfaceAddresses.any { address ->
                val host = address.address
                host is Inet4Address && !host.isLoopbackAddress && !host.isLinkLocalAddress
            }
        }
    }.getOrDefault(false)
}
