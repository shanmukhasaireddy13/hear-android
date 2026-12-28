/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.URI
import javax.net.SocketFactory

/** DLNA renderers on the network: an SSDP search, then each one's description. */
object DlnaDiscovery {
    /**
     * [http] reads the descriptions, all at once, so a search lasts [timeoutMs] and then as long as
     * the slowest description, which is at most its connect and answer limits put together:
     * [descriptionHttp] in the app.
     */
    suspend fun search(
        timeoutMs: Long = 3_000,
        prepare: (DatagramSocket) -> Unit = {},
        http: LanHttp = descriptionHttp(),
        destination: InetSocketAddress = InetSocketAddress(Ssdp.MULTICAST_ADDRESS, Ssdp.PORT),
    ): List<CastDevice> {
        val replies = withContext(Dispatchers.IO) {
            Ssdp.search(Ssdp.MEDIA_RENDERER, timeoutMs, destination = destination, prepare = prepare)
        }
        return coroutineScope {
            replies.distinctBy { it.location }.map { reply ->
                async(Dispatchers.IO) { describe(reply.location, http) }
            }.awaitAll().filterNotNull().distinctBy { it.id }
        }
    }

    /**
     * Six seconds at most for a description while searching, as two for the connection and four
     * for the answer. A timeout around [describe] cannot do it, since a blocking read does not
     * stop for a cancelled coroutine; only the socket's own limits end it. A renderer slower than
     * that is left out of this search and found by the next.
     */
    fun descriptionHttp(socketFactory: SocketFactory = SocketFactory.getDefault()) =
        LanHttp(socketFactory, connectTimeoutMs = 2_000, answerTimeoutMs = 4_000)

    /** The renderer at [location] as a [CastDevice], or null when it is not one or cannot be read. */
    fun describe(location: String, http: LanHttp = LanHttp()): CastDevice? {
        val answer = runCatching { http.get(location) }.getOrNull()?.takeIf { it.status == 200 } ?: return null
        val renderer = UpnpDevice.parse(answer.text, location) ?: return null
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        val host = uri.host?.trim('[', ']') ?: return null
        return CastDevice(
            protocol = CastProtocol.DLNA,
            id = renderer.udn,
            name = renderer.friendlyName,
            host = host,
            port = if (uri.port > 0) uri.port else 80,
            location = location,
            model = listOfNotNull(renderer.manufacturer, renderer.modelName).joinToString(" ").takeIf { it.isNotBlank() },
        )
    }
}
