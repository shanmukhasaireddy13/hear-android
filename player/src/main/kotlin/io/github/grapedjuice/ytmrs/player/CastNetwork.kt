/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import io.github.grapedjuice.ytmrs.cast.LanAddresses
import java.net.InetAddress

/**
 * The Wi-Fi a cast runs on. Speakers and TVs are on the local network, so everything casting
 * does stays there: searches and connections are bound to it, past a VPN, and the server that
 * hands out the songs listens on the phone's address on it and nowhere else.
 */
internal class CastNetwork(context: Context) {
    /** The Wi-Fi network and the phone's address on it. */
    class Wifi(val network: Network, val address: InetAddress)

    private val connectivity by lazy { context.getSystemService(ConnectivityManager::class.java) }

    /** The Wi-Fi the phone is on, or null when it is on none, or has no address there a speaker could reach. */
    fun wifi(): Wifi? {
        val cm = connectivity ?: return null
        // All networks, not the active one: with a VPN up that is the VPN, over the same Wi-Fi.
        @Suppress("DEPRECATION")
        for (network in cm.allNetworks) {
            val capabilities = cm.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val addresses = cm.getLinkProperties(network)?.linkAddresses?.map { it.address } ?: continue
            return Wifi(network, LanAddresses.pick(addresses) ?: continue)
        }
        return null
    }

    /**
     * Calls [onGone] when [wifi] goes away or the phone loses its address on it: a server left
     * listening there would serve nobody, or, on another network's same address, strangers. It
     * may come more than once and on any thread. Returns what ends the watch.
     */
    fun watch(wifi: Wifi, onGone: () -> Unit): () -> Unit {
        val cm = connectivity ?: return {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == wifi.network) onGone()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (network == wifi.network && linkProperties.linkAddresses.none { it.address == wifi.address }) onGone()
            }
        }
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (_: RuntimeException) {
            // Too many callbacks already: a speaker that stops answering ends the cast instead.
            return {}
        }
        return {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
