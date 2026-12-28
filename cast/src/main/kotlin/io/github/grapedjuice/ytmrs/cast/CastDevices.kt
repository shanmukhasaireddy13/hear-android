/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import java.net.InetAddress

/** How the receivers found by the searches are shown: once each, by name. */
object CastDevices {
    /**
     * [fcast], [dlna] and [chromecast] as one list. A TV running an FCast receiver, or with
     * Chromecast built in, often also answers as a DLNA renderer; it is shown once as that, since
     * both play our songs as they are and report far better than DLNA. A TV with both an FCast
     * receiver and Chromecast is shown both ways: they are two different ways in, and FCast works
     * only while its app is there. Chromecasts are never merged by address, since a speaker group
     * has the address of one of its speakers.
     */
    fun merge(
        fcast: Collection<CastDevice>,
        dlna: Collection<CastDevice>,
        chromecast: Collection<CastDevice> = emptyList(),
    ): List<CastDevice> {
        val betterHosts = (fcast + chromecast).map { it.host.lowercase() }.toSet()
        return (fcast + chromecast + dlna.filter { it.host.lowercase() !in betterHosts })
            .distinctBy { it.protocol to it.id }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** An FCast receiver as NSD found it. Its TXT record says little that matters to a sender. */
    fun fcast(serviceName: String, host: InetAddress, port: Int, attributes: Map<String, ByteArray?>): CastDevice {
        val appName = shownName(attributes["appName"]?.toString(Charsets.UTF_8))
        val address = host.hostAddress ?: host.toString()
        return CastDevice(
            protocol = CastProtocol.FCAST,
            id = "fcast:$serviceName",
            name = shownName(serviceName) ?: address,
            host = address,
            port = port,
            model = appName?.let { "FCast $it" },
        )
    }

    /**
     * A Chromecast as NSD found it. Its service name is a model and an id (Chromecast-5d1f...), so
     * the name people gave it comes from the TXT record's `fn`, and failing that its model, `md`.
     * `id` is its own id, which stays the same across addresses; `ca` is a set of capability bits,
     * of which 1 is a screen, missing on speakers and speaker groups. The port comes from the SRV
     * record: 8009 for a device, another for a group.
     */
    fun chromecast(serviceName: String, host: InetAddress, port: Int, attributes: Map<String, ByteArray?>): CastDevice {
        fun text(key: String) = attributes[key]?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotEmpty() }
        val model = shownName(text("md"))
        val address = host.hostAddress ?: host.toString()
        val capabilities = text("ca")?.toIntOrNull()
        return CastDevice(
            protocol = CastProtocol.CHROMECAST,
            id = "chromecast:${text("id") ?: serviceName}",
            name = shownName(text("fn")) ?: model ?: shownName(serviceName) ?: address,
            host = address,
            port = port,
            model = model,
            audioOnly = capabilities != null && capabilities and CAPABILITY_VIDEO_OUT == 0,
        )
    }

    private const val CAPABILITY_VIDEO_OUT = 1
}
