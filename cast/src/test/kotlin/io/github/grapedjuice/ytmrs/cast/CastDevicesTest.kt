/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Receivers as the searches find them, and the list they make. */
class CastDevicesTest {
    @Test
    fun `a TV found both ways is shown once, as FCast, and the list is sorted by name`() {
        val fcastTv = CastDevice(CastProtocol.FCAST, "fcast:TV", "Living room TV", "192.168.1.30", 46899)
        val dlnaTv = CastDevice(CastProtocol.DLNA, "uuid:tv", "Living room TV (DLNA)", "192.168.1.30", 9197, "http://192.168.1.30:9197/d.xml")
        val speaker = CastDevice(CastProtocol.DLNA, "uuid:spk", "bedroom speaker", "192.168.1.31", 1400, "http://192.168.1.31:1400/d.xml")
        val merged = CastDevices.merge(listOf(fcastTv), listOf(dlnaTv, speaker, speaker))
        assertEquals(listOf(speaker, fcastTv), merged)
    }

    @Test
    fun `a Chromecast found by NSD goes by the name people gave it, and its own id`() {
        val txt = mapOf(
            "id" to "5d1f0c7e8b2a4c1d".toByteArray(),
            "fn" to "Living room TV".toByteArray(),
            "md" to "Chromecast".toByteArray(),
            "ca" to "4101".toByteArray(),
            "rs" to null,
        )
        val tv = CastDevices.chromecast("Chromecast-5d1f0c7e8b2a4c1d", InetAddress.getByName("192.168.1.40"), 8009, txt)
        assertEquals(CastDevice(CastProtocol.CHROMECAST, "chromecast:5d1f0c7e8b2a4c1d", "Living room TV", "192.168.1.40", 8009, model = "Chromecast"), tv)
        assertFalse(tv.audioOnly)

        // A group: no screen (ca 2084 lacks the video bit), a port of its own, and the leader's address.
        val group = CastDevices.chromecast(
            "Google-Cast-Group-8a1b", InetAddress.getByName("192.168.1.40"), 32187,
            mapOf("id" to "8a1b".toByteArray(), "fn" to "Downstairs".toByteArray(), "md" to "Google Cast Group".toByteArray(), "ca" to "2084".toByteArray()),
        )
        assertTrue(group.audioOnly)
        assertEquals(32187, group.port)

        // Without fn the model names it, and without either the service name does.
        assertEquals("Google Nest Mini", CastDevices.chromecast("Google-Nest-Mini-1", InetAddress.getByName("192.168.1.41"), 8009, mapOf("md" to "Google Nest Mini".toByteArray())).name)
        val bare = CastDevices.chromecast("Chromecast-77", InetAddress.getByName("192.168.1.42"), 8009, emptyMap())
        assertEquals("Chromecast-77", bare.name)
        assertEquals("chromecast:Chromecast-77", bare.id)
        assertFalse(bare.audioOnly)
    }

    @Test
    fun `a name can't turn the text around it`() {
        val at = InetAddress.getByName("192.168.1.40")
        fun text(s: String) = s.toByteArray()
        val fcast = CastDevices.fcast("\u202eDen \u2066TV\u2069", at, 46899, mapOf("appName" to text("\u200fReceiver\n")))
        assertEquals("Den TV", fcast.name)
        assertEquals("FCast Receiver", fcast.model)
        // It is still known by what it announced, which is what the search says when it goes.
        assertEquals("fcast:\u202eDen \u2066TV\u2069", fcast.id)
        val cast = CastDevices.chromecast("Chromecast-1", at, 8009, mapOf("fn" to text("Living\u202d room"), "md" to text("\u061cNest\u200e Hub")))
        assertEquals("Living room", cast.name)
        assertEquals("Nest Hub", cast.model)
        // Nothing left of one: the next best, and at last the address.
        assertEquals("Nest Hub", CastDevices.chromecast("Chromecast-1", at, 8009, mapOf("fn" to text("\u202e \u200f"), "md" to text("Nest Hub"))).name)
        assertEquals("192.168.1.40", CastDevices.fcast("\u202e", at, 46899, emptyMap()).name)
        assertEquals("192.168.1.40", CastDevices.chromecast("\u202e", at, 8009, emptyMap()).name)
        // A right-to-left name needs none of them, and what joins its letters stays.
        val hebrew = "\u05d4\u05de\u05d7\u05e9\u05d1 \u05e9\u05dc\u05d9"
        assertEquals(hebrew, CastDevices.fcast("\u200f\u202b$hebrew\u202c", at, 46899, emptyMap()).name)
        val persian = "\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645"
        assertEquals(persian, CastDevices.fcast(persian, at, 46899, emptyMap()).name)
        assertNull(shownName(null))
    }

    @Test
    fun `a TV with Chromecast is shown once as that, not as DLNA, and a group beside its leader both show`() {
        val tv = CastDevice(CastProtocol.CHROMECAST, "chromecast:a", "Bedroom TV", "192.168.1.40", 8009)
        val group = CastDevice(CastProtocol.CHROMECAST, "chromecast:g", "Downstairs", "192.168.1.40", 32187, audioOnly = true)
        val dlnaTv = CastDevice(CastProtocol.DLNA, "uuid:tv", "Bedroom TV (DLNA)", "192.168.1.40", 9197, "http://192.168.1.40:9197/d.xml")
        val fcastTv = CastDevice(CastProtocol.FCAST, "fcast:TV", "Bedroom TV", "192.168.1.40", 46899)
        assertEquals(listOf(tv, group), CastDevices.merge(emptyList(), listOf(dlnaTv), listOf(tv, group)))
        assertEquals(listOf(fcastTv, tv, group), CastDevices.merge(listOf(fcastTv), listOf(dlnaTv), listOf(tv, group, tv)))
    }

    @Test
    fun `a renderer that never sends its description is given up within the search's limits`() {
        val loopback = InetAddress.getByName("127.0.0.1")
        // Takes the connection and says nothing, for ever.
        val silent = ServerSocket(0, 4, loopback)
        val held = CopyOnWriteArrayList<Socket>()
        thread(isDaemon = true) { runCatching { while (true) held += silent.accept() } }
        val responder = DatagramSocket(0, loopback)
        thread(isDaemon = true) {
            val buffer = ByteArray(2048)
            runCatching {
                while (true) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    responder.receive(packet)
                    val reply = ("HTTP/1.1 200 OK\r\nLOCATION: http://127.0.0.1:${silent.localPort}/desc.xml\r\n" +
                        "ST: ${Ssdp.MEDIA_RENDERER}\r\nUSN: uuid:silent::${Ssdp.MEDIA_RENDERER}\r\n\r\n").toByteArray()
                    responder.send(DatagramPacket(reply, reply.size, packet.socketAddress))
                }
            }
        }
        try {
            val started = System.nanoTime()
            val found = runBlocking {
                DlnaDiscovery.search(timeoutMs = 500, http = DlnaDiscovery.descriptionHttp(), destination = InetSocketAddress(loopback, responder.localPort))
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(found.isEmpty())
            assertTrue("asked, then waited on its description", held.isNotEmpty())
            // Half a second of search and four of waiting for the answer; it used to be eight.
            assertTrue("gave up after $elapsedMs ms", elapsedMs in 4_000..6_500)
        } finally {
            responder.close()
            silent.close()
            held.forEach { runCatching { it.close() } }
        }
    }
}
