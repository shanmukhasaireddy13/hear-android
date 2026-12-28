/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Which of the phone's own addresses the server listens on. */
object LanAddresses {
    /**
     * The address to listen on and hand to receivers: IPv4, which is what every receiver can reach,
     * or failing that a unique local IPv6 address (fc00::/7), which stays on the local network.
     * Never a global IPv6 address: phones have no firewall for what comes in, so on a router that
     * lets IPv6 in, the server would be open to the internet. Never loopback, link-local or
     * multicast either: a link-local IPv6 address needs a zone no receiver would be given. A Wi-Fi
     * with none of these counts as no Wi-Fi.
     */
    fun pick(addresses: List<InetAddress>): InetAddress? = addresses
        .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress && !it.isMulticastAddress }
        .filter { it is Inet4Address || isUniqueLocal(it) }
        .minByOrNull { if (it is Inet4Address) 0 else 1 }

    private fun isUniqueLocal(address: InetAddress) = address is Inet6Address && (address.address[0].toInt() and 0xFE) == 0xFC
}
