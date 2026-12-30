/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/**
 * The whole server, on a loopback port, against a fake source, fetched with OkHttp the way a
 * receiver fetches: a HEAD, then ranges.
 *
 * The fake songs are made of bytes computed from their position, so a song of any size can be
 * checked byte for byte without being held anywhere, and each is read through [ChunkedReader] in
 * short sources, the way the app's resolver hands a remote song out 512 KB at a time.
 */
class CastServerTest {
    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val client = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val servers = mutableListOf<CastServer>()

    @After
    fun tearDown() {
        servers.forEach { it.stop() }
    }

    private fun byteAt(position: Long): Byte = ((position * 31 + position / 7) and 0xFF).toByte()

    private fun expected(from: Long, count: Int) = ByteArray(count) { byteAt(from + it) }

    /** A song of [length] bytes that reads [chunk] bytes per source, and records what it was asked. */
    private inner class FakeSong(
        override val length: Long,
        override val mimeType: String = "audio/webm",
        private val chunk: Long = 1000,
        private val gate: CountDownLatch? = null,
        private val realLength: Long = length,
    ) : CastSong {
        val largestAsk = AtomicInteger()
        val chunksOpened = AtomicInteger()

        override fun openAt(position: Long): CastReader =
            ChunkedReader(position, if (length >= 0) length else -1) { from ->
                chunksOpened.incrementAndGet()
                object : CastReader {
                    var at = from
                    val stop = minOf(from + chunk, realLength)

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        gate?.await(10, TimeUnit.SECONDS)
                        largestAsk.accumulateAndGet(length) { a, b -> maxOf(a, b) }
                        if (at >= stop) return -1
                        val count = minOf(length.toLong(), stop - at).toInt()
                        for (i in 0 until count) buffer[offset + i] = byteAt(at + i)
                        at += count
                        return count
                    }

                    override fun close() = Unit
                }
            }
    }

    private inner class FakeSource(vararg songs: Pair<String, CastSong>) : CastSource {
        val songs = ConcurrentHashMap(songs.toMap())
        val aacSongs = ConcurrentHashMap<String, CastSong>()
        val opens = AtomicInteger()
        val aacOpens = AtomicInteger()
        var unavailable: String? = null

        override fun open(mediaId: String): CastSong {
            opens.incrementAndGet()
            unavailable?.let { throw CastUnavailableException(it) }
            return songs[mediaId] ?: throw CastUnavailableException("No such song")
        }

        override fun openAac(mediaId: String): CastSong {
            aacOpens.incrementAndGet()
            return aacSongs[mediaId] ?: throw CastUnavailableException("No AAC stream")
        }
    }

    private fun serve(
        source: CastSource,
        maxConnections: Int = CastServer.MAX_CONNECTIONS,
        maxPerPeer: Int = CastServer.MAX_PER_PEER,
        answers: (InetAddress) -> Boolean = { true },
    ): CastServer = CastServer(source, loopback, answers, maxConnections = maxConnections, maxPerPeer = maxPerPeer)
        .also { servers += it; it.start() }

    /** Where [id] is offered. */
    private fun CastServer.url(id: String) = prepare(id).url

    private fun CastServer.path(id: String) = url(id).substringAfter(":$boundPort")

    private fun get(url: String, range: String? = null): Response =
        client.newCall(Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build()).execute()

    private fun head(url: String): Response = client.newCall(Request.Builder().url(url).head().build()).execute()

    @Test
    fun `HEAD describes the song without sending it`() {
        val song = FakeSong(5000)
        val server = serve(FakeSource("a" to song))
        head(server.url("a")).use {
            assertEquals(200, it.code)
            assertEquals("5000", it.header("Content-Length"))
            assertEquals("audio/webm", it.header("Content-Type"))
            assertEquals("bytes", it.header("Accept-Ranges"))
            assertEquals(0, it.body!!.bytes().size)
        }
        assertEquals(0, song.chunksOpened.get())
    }

    @Test
    fun `GET sends the whole song across its sources`() {
        val server = serve(FakeSource("a" to FakeSong(5500, chunk = 1000)))
        get(server.url("a")).use {
            assertEquals(200, it.code)
            assertArrayEquals(expected(0, 5500), it.body!!.bytes())
        }
    }

    @Test
    fun `each form of range gets the right bytes`() {
        val server = serve(FakeSource("a" to FakeSong(5500, chunk = 1000)))
        get(server.url("a"), "bytes=950-2100").use {
            assertEquals(206, it.code)
            assertEquals("bytes 950-2100/5500", it.header("Content-Range"))
            assertArrayEquals(expected(950, 1151), it.body!!.bytes())
        }
        get(server.url("a"), "bytes=4000-").use {
            assertEquals(206, it.code)
            assertEquals("bytes 4000-5499/5500", it.header("Content-Range"))
            assertArrayEquals(expected(4000, 1500), it.body!!.bytes())
        }
        get(server.url("a"), "bytes=-10").use {
            assertEquals(206, it.code)
            assertEquals("bytes 5490-5499/5500", it.header("Content-Range"))
            assertArrayEquals(expected(5490, 10), it.body!!.bytes())
        }
        get(server.url("a"), "bytes=0-0").use {
            assertEquals(206, it.code)
            assertArrayEquals(expected(0, 1), it.body!!.bytes())
        }
    }

    @Test
    fun `a range past the end is 416`() {
        val server = serve(FakeSource("a" to FakeSong(5500)))
        get(server.url("a"), "bytes=5500-").use {
            assertEquals(416, it.code)
            assertEquals("bytes */5500", it.header("Content-Range"))
            assertEquals(0, it.body!!.bytes().size)
        }
    }

    @Test
    fun `a song is resolved once for its HEAD, its GET and every seek`() {
        val source = FakeSource("a" to FakeSong(5000))
        val server = serve(source)
        head(server.url("a")).close()
        get(server.url("a")).use { it.body!!.bytes() }
        get(server.url("a"), "bytes=2000-").use { it.body!!.bytes() }
        get(server.url("a"), "bytes=-100").use { it.body!!.bytes() }
        assertEquals(1, source.opens.get())
    }

    @Test
    fun `only what was offered has a url, and each its own`() {
        val source = FakeSource("a" to FakeSong(100), "b" to FakeSong(200))
        val server = serve(source)
        val a = server.prepare("a")
        val base = "http://127.0.0.1:${server.boundPort}"
        assertEquals("$base/c/", a.url.substring(0, base.length + 3))
        assertEquals("audio/webm", a.mimeType)
        assertEquals(100L, a.length)
        val token = CastHttp.parsePath(a.url)!!
        assertEquals(32, token.length)
        assertTrue(a.url, a.url.endsWith("/song.webm"))
        for (url in listOf(
            "$base/c/${CastHttp.newToken()}/song.webm",
            "$base/c/${token.dropLast(1)}/song.webm",
            "$base/c/${token}0/song.webm",
            "$base/c/$token/a.webm",
            "$base/c/b/song.webm",
            "$base/song.webm",
            "$base/",
        )) {
            get(url).use { assertEquals(url, 404, it.code) }
            head(url).use { assertEquals(url, 404, it.code) }
        }
        // The other song was never offered, so nothing looked it up.
        assertEquals(1, source.opens.get())
        val b = server.prepare("b")
        assertFalse(CastHttp.parsePath(b.url) == token)
        get(b.url).use { assertEquals("200", it.header("Content-Length")) }
        // Offered again, a song keeps its url, so a receiver still reading it is not cut off.
        assertEquals(a, server.prepare("a"))
    }

    @Test
    fun `an id in a url tells nothing, and two sessions share no url`() {
        val first = serve(FakeSource("dQw4w9WgXcQ" to FakeSong(100))).prepare("dQw4w9WgXcQ").url
        val second = serve(FakeSource("dQw4w9WgXcQ" to FakeSong(100))).prepare("dQw4w9WgXcQ").url
        assertFalse("dQw4w9WgXcQ" in first)
        assertFalse(CastHttp.parsePath(first) == CastHttp.parsePath(second))
    }

    @Test
    fun `only the receiver is answered`() {
        val asked = CopyOnWriteArrayList<String>()
        val source = FakeSource("a" to FakeSong(100))
        val server = serve(source, answers = { peer -> asked += peer.hostAddress; peer.hostAddress == "127.0.0.2" })
        val url = server.url("a")
        // This machine is not the receiver: hung up on, without even a refusal.
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 5000
            val answer = try {
                socket.getOutputStream().write("GET ${server.path("a")} HTTP/1.1\r\n\r\n".toByteArray())
                socket.getInputStream().read()
            } catch (e: IOException) {
                -1
            }
            assertEquals(-1, answer)
        }
        clientFrom("127.0.0.2").newCall(Request.Builder().url(url).build()).execute().use { assertEquals(200, it.code) }
        assertEquals(listOf("127.0.0.1", "127.0.0.2"), asked)
    }

    @Test
    fun `the oldest songs lose their url`() {
        val ids = (0..CastServer.MAX_SONGS).map { "s$it" }
        val server = serve(FakeSource(*ids.map { it to FakeSong(100) }.toTypedArray()))
        val first = server.prepare(ids[0]).url
        val second = server.prepare(ids[1]).url
        for (id in ids.drop(2).dropLast(1)) server.prepare(id)
        head(first).use { assertEquals(200, it.code) }
        // The first is offered again, so the second is the oldest when one too many comes.
        server.prepare(ids[0])
        server.prepare(ids.last())
        head(first).use { assertEquals(200, it.code) }
        head(second).use { assertEquals(404, it.code) }
    }

    @Test
    fun `a song that cannot be had is not offered, and is looked up again the next time`() {
        val source = FakeSource("a" to FakeSong(100)).apply { unavailable = "No internet" }
        val server = serve(source)
        try {
            server.prepare("a")
            fail("Offered a song that cannot be had")
        } catch (e: CastUnavailableException) {
            assertEquals("No internet", e.message)
        }
        source.unavailable = null
        get(server.url("a")).use { assertEquals(200, it.code) }
        assertEquals(2, source.opens.get())
    }

    @Test
    fun `the AAC copy is resolved and served apart from the song as it is`() {
        val source = FakeSource("v" to FakeSong(6000, mimeType = "audio/webm")).apply {
            aacSongs["v"] = FakeSong(7000, mimeType = "audio/mp4")
        }
        val server = serve(source)
        val asIs = server.prepare("v")
        val aac = server.prepare("v", aac = true)
        assertTrue(aac.url, aac.url.endsWith("/song.m4a"))
        assertFalse(CastHttp.parsePath(asIs.url) == CastHttp.parsePath(aac.url))
        assertEquals("audio/mp4", aac.mimeType)
        assertEquals(7000L, aac.length)
        get(aac.url, "bytes=6000-").use {
            assertEquals(206, it.code)
            assertEquals("bytes 6000-6999/7000", it.header("Content-Range"))
        }
        get(asIs.url).use { assertEquals("6000", it.header("Content-Length")) }
        assertEquals(1, source.aacOpens.get())
        assertEquals(1, source.opens.get())

        // Forgetting a song takes both urls back, and offers it afresh under new ones.
        server.forget("v")
        head(aac.url).use { assertEquals(404, it.code) }
        head(asIs.url).use { assertEquals(404, it.code) }
        assertFalse(server.prepare("v").url == asIs.url)
        server.prepare("v", aac = true)
        assertEquals(2, source.aacOpens.get())
        assertEquals(2, source.opens.get())
    }

    @Test
    fun `a source with no AAC says so`() {
        try {
            serve({ FakeSong(100) }).prepare("in", aac = true)
            fail("Offered an AAC copy that cannot be had")
        } catch (e: CastUnavailableException) {
            assertEquals("No AAC copy of this song can be had", e.message)
        }
    }

    @Test
    fun `one address gets only so many connections`() {
        val gate = CountDownLatch(1)
        val server = serve(FakeSource("a" to FakeSong(100_000, gate = gate)), maxPerPeer = 2)
        // Each of these has its head and then waits for the gate, holding its place.
        val held = List(2) { get(server.url("a")) }
        try {
            get(server.url("a")).use {
                assertEquals(503, it.code)
                assertEquals("Busy\n", it.body!!.string())
            }
            clientFrom("127.0.0.2").newCall(Request.Builder().url(server.url("a")).build()).execute().use { response ->
                assertEquals(200, response.code)
                gate.countDown()
                assertEquals(100_000, response.body!!.bytes().size)
            }
        } finally {
            gate.countDown()
            held.forEach { it.use { response -> assertEquals(100_000, response.body!!.bytes().size) } }
        }
        // Their places are free again once they are done. The server gives a place back only after
        // the connection is closed, which can be a moment after the last byte has arrived here, so
        // this asks until it is answered.
        val started = System.nanoTime()
        var code = 0
        while (code != 200 && System.nanoTime() - started < 10_000_000_000L) {
            code = get(server.url("a")).use { it.code }
            if (code != 200) Thread.sleep(20)
        }
        assertEquals(200, code)
    }

    @Test
    fun `methods other than GET, HEAD and OPTIONS are refused`() {
        val server = serve(FakeSource("a" to FakeSong(100)))
        val post = Request.Builder().url(server.url("a")).post("x".repeat(20_000).toRequestBody()).build()
        client.newCall(post).execute().use {
            assertEquals(405, it.code)
            assertEquals("GET, HEAD, OPTIONS", it.header("Allow"))
        }
    }

    @Test
    fun `a CORS preflight is answered`() {
        val server = serve(FakeSource("a" to FakeSong(100)))
        client.newCall(Request.Builder().url(server.url("a")).method("OPTIONS", null).build()).execute().use {
            assertEquals(204, it.code)
            assertEquals("*", it.header("Access-Control-Allow-Origin"))
            assertEquals("Range", it.header("Access-Control-Allow-Headers"))
        }
    }

    @Test
    fun `a big song is streamed in pieces and arrives whole`() {
        val length = 24L * 1024 * 1024
        val song = FakeSong(length, chunk = 512 * 1024)
        val server = serve(FakeSource("a" to song))
        get(server.url("a")).use { response ->
            assertEquals(length.toString(), response.header("Content-Length"))
            val stream = response.body!!.byteStream()
            val buffer = ByteArray(100_000)
            var at = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                for (i in 0 until count) {
                    if (buffer[i] != byteAt(at + i)) fail("Byte ${at + i} differs")
                }
                at += count
            }
            assertEquals(length, at)
        }
        assertTrue("asked for ${song.largestAsk.get()}", song.largestAsk.get() <= 64 * 1024)
        assertEquals(48, song.chunksOpened.get())
    }

    @Test
    fun `a song whose length is unknown is sent whole and ended by closing`() {
        val server = serve(FakeSource("a" to FakeSong(-1, chunk = 10_000, realLength = 3000)))
        get(server.url("a"), "bytes=100-").use {
            assertEquals(200, it.code)
            assertNull(it.header("Content-Length"))
            assertEquals("none", it.header("Accept-Ranges"))
            assertArrayEquals(expected(0, 3000), it.body!!.bytes())
        }
    }

    @Test
    fun `a song that ends early cuts the answer short rather than padding it`() {
        // Said to be 5000 bytes, has 3000.
        val server = serve(FakeSource("a" to FakeSong(5000, chunk = 1000, realLength = 3000)))
        get(server.url("a")).use {
            assertEquals("5000", it.header("Content-Length"))
            try {
                it.body!!.bytes()
                fail("A short body was read as complete")
            } catch (expected: IOException) {
            }
        }
    }

    @Test
    fun `a request head that never ends is refused`() {
        val server = serve(FakeSource("a" to FakeSong(100)))
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 5000
            socket.getOutputStream().write(
                ("GET ${server.path("a")} HTTP/1.1\r\nX-Pad: " + "a".repeat(10_000) + "\r\n\r\n").toByteArray()
            )
            val answer = socket.getInputStream().bufferedReader().readLine()
            assertEquals("HTTP/1.1 431 Request Header Fields Too Large", answer)
        }
    }

    @Test
    fun `a request head trickled in a byte at a time is cut off at its deadline`() {
        val server = CastServer(FakeSource("a" to FakeSong(100)), loopback, { true }, headTimeoutMs = 600)
            .also { servers += it; it.start() }
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 5000
            val output = socket.getOutputStream()
            output.write("GET ${server.path("a")} HTTP/1.1\r\n".toByteArray())
            val started = System.nanoTime()
            // Each byte well inside any per-read timeout, never finishing the head.
            val trickle = Thread {
                runCatching {
                    repeat(50) {
                        output.write('X'.code)
                        output.flush()
                        Thread.sleep(100)
                    }
                }
            }.apply { start() }
            val answer = try {
                socket.getInputStream().read()
            } catch (e: IOException) {
                -1
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            trickle.interrupt()
            assertEquals(-1, answer)
            assertTrue("closed after $elapsedMs ms", elapsedMs in 400..2500)
        }
    }

    @Test
    fun `a request that is not HTTP is refused`() {
        val server = serve(FakeSource("a" to FakeSong(100)))
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 5000
            socket.getOutputStream().write("HELLO\r\n\r\n".toByteArray())
            assertEquals("HTTP/1.1 400 Bad Request", socket.getInputStream().bufferedReader().readLine())
        }
    }

    @Test
    fun `connections past the cap are told the server is busy`() {
        val gate = CountDownLatch(1)
        val server = serve(FakeSource("a" to FakeSong(100_000, gate = gate)), maxConnections = 2)
        // Each of these has its head and then waits for the gate, holding its worker.
        val held = List(2) { get(server.url("a")) }
        try {
            get(server.url("a")).use {
                assertEquals(503, it.code)
                assertEquals("Busy\n", it.body!!.string())
            }
        } finally {
            gate.countDown()
            held.forEach { it.use { response -> assertEquals(100_000, response.body!!.bytes().size) } }
        }
    }

    @Test
    fun `a connection that sends nothing is let go at the first byte's deadline`() {
        val server = CastServer(FakeSource("a" to FakeSong(100)), loopback, { true }, headTimeoutMs = 5_000, firstByteTimeoutMs = 300)
            .also { servers += it; it.start() }
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 5000
            val started = System.nanoTime()
            val answer = try {
                socket.getInputStream().read()
            } catch (e: IOException) {
                -1
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertEquals(-1, answer)
            assertTrue("closed after $elapsedMs ms", elapsedMs in 200..2500)
        }
        // One that does send its request in time is answered as ever.
        get(server.url("a")).use { assertEquals(200, it.code) }
    }

    /** OkHttp connecting from [local], one of the other loopback addresses, as another device would. */
    private fun clientFrom(local: String): OkHttpClient = client.newBuilder().socketFactory(object : SocketFactory() {
        override fun createSocket(): Socket = Socket().apply { bind(InetSocketAddress(local, 0)) }
        override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            Socket(host, port, localHost, localPort)
        override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            Socket(address, port, localAddress, localPort)
    }).build()

    @Test
    fun `connections refused in a burst do not hold up the next one`() {
        val gate = CountDownLatch(1)
        val server = CastServer(
            FakeSource("a" to FakeSong(100_000, gate = gate)), loopback, { true }, maxConnections = 1, maxPerPeer = 100,
        ).also { servers += it; it.start() }
        val held = get(server.url("a"))
        // Each is refused and then waited on for 250 ms, since it never closes; forty of them one
        // after another take the accept loop ten seconds. Timed from the first of them, as the
        // socket's backlog is short and a loop that slow holds up the connecting too.
        val started = System.nanoTime()
        val silent = List(40) { connectWhenRoom(server.boundPort, started + 20_000_000_000L) }
        try {
            Thread.sleep(200)
            gate.countDown()
            held.use { assertEquals(100_000, it.body!!.bytes().size) }
            // A try refused while the refusing thread is still busy can wait several seconds for its
            // answer, or be closed without one, so each is given up on soon and made again.
            val hasty = client.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
            var code = 0
            while (code != 200 && System.nanoTime() - started < 20_000_000_000L) {
                code = try {
                    hasty.newCall(Request.Builder().url(server.url("a")).build()).execute().use { it.code }
                } catch (e: IOException) {
                    0
                }
                if (code != 200) Thread.sleep(20)
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertEquals(200, code)
            assertTrue("answered after $elapsedMs ms", elapsedMs < 5_000)
        } finally {
            silent.forEach { runCatching { it.close() } }
        }
    }

    /** Connects, trying again while the backlog is full, which some systems answer with a refusal. */
    private fun connectWhenRoom(port: Int, deadline: Long): Socket {
        while (true) {
            try {
                return Socket("127.0.0.1", port)
            } catch (e: ConnectException) {
                if (System.nanoTime() > deadline) throw e
                Thread.sleep(20)
            }
        }
    }

    /** Sends a request for [id] on a raw socket and reads nothing, as a receiver that paused would. */
    private fun stalled(server: CastServer, id: String): Socket = Socket("127.0.0.1", server.boundPort).apply {
        soTimeout = 10_000
        getOutputStream().write("GET ${server.path(id)} HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
    }

    /** Reads everything [socket] still has, until the end, and says how much. */
    private fun readAll(socket: Socket): Long {
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        try {
            while (true) {
                val count = socket.getInputStream().read(buffer)
                if (count < 0) break
                total += count
            }
        } catch (e: IOException) {
            // Reset by the server, after what it had sent.
        }
        return total
    }

    @Test
    fun `a connection that stopped reading is let go when its worker is wanted`() {
        val length = 64L * 1024 * 1024
        val server = CastServer(
            FakeSource("a" to FakeSong(length, chunk = 512 * 1024)), loopback, { true }, maxConnections = 1, stalledAfterMs = 300,
        ).also { servers += it; it.start() }
        stalled(server, "a").use { paused ->
            // Long enough to fill every buffer on the way and wait past the limit.
            Thread.sleep(1_500)
            // Told the server is busy once, while the stalled answer's worker lets go of it.
            val started = System.nanoTime()
            var code = 0
            while (code != 206 && System.nanoTime() - started < 10_000_000_000L) {
                code = get(server.url("a"), "bytes=0-99").use { it.code }
                if (code != 206) Thread.sleep(50)
            }
            assertEquals(206, code)
            assertTrue("the stalled answer was cut short", readAll(paused) < length)
        }
    }

    @Test
    fun `a connection that stopped reading is kept while nothing else needs its worker`() {
        val length = 64L * 1024 * 1024
        val server = CastServer(
            FakeSource("a" to FakeSong(length, chunk = 512 * 1024)), loopback, { true }, maxConnections = 2, stalledAfterMs = 300,
        ).also { servers += it; it.start() }
        stalled(server, "a").use { paused ->
            Thread.sleep(1_500)
            // A worker is free for this one, so the paused receiver keeps its own.
            get(server.url("a"), "bytes=0-99").use { assertEquals(206, it.code) }
            Thread.sleep(500)
            val all = readAll(paused)
            // Everything, after the head.
            assertTrue("read $all of $length", all > length)
        }
    }

    @Test
    fun `stop ends a song being sent and refuses new connections`() {
        val server = serve(FakeSource("a" to FakeSong(64L * 1024 * 1024, chunk = 512 * 1024)))
        val port = server.boundPort
        get(server.url("a")).use { response ->
            val stream = response.body!!.byteStream()
            stream.read(ByteArray(1000))
            server.stop()
            assertFalse(server.isRunning)
            assertEquals(-1, server.boundPort)
            try {
                val buffer = ByteArray(64 * 1024)
                while (stream.read(buffer) >= 0) Unit
                fail("The song carried on after stop")
            } catch (expected: IOException) {
            }
        }
        // The port is the system's again once the server stops, and on a busy machine another
        // program can take it at once: a Gradle or Kotlin daemon opening a loopback port failed a
        // full check once. So what is checked is that this process no longer listens
        // there, read from Linux's own table, and where there is none, that nothing answers.
        val listening = listeningHere(port)
        if (listening != null) {
            assertFalse("Still listening after stop", listening)
        } else {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 2000) }
                fail("Still listening after stop")
            } catch (expected: IOException) {
            }
        }
        server.stop()
    }

    /**
     * Whether this process has a socket listening on [port], from /proc/net/tcp and tcp6 (the
     * listening sockets, by inode) and /proc/self/fd (this process's own); null without /proc.
     */
    private fun listeningHere(port: Int): Boolean? {
        val tables = listOf(File("/proc/net/tcp"), File("/proc/net/tcp6")).filter { it.canRead() }
        val fds = File("/proc/self/fd").listFiles()
        if (tables.isEmpty() || fds == null) return null
        val hex = "%04X".format(port)
        // Each line: sl, local address (ip:port in hex), remote address, state (0A is LISTEN), ..., inode.
        val inodes = tables.flatMap { it.readLines().drop(1) }.mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"))
            if (f.size > 9 && f[1].substringAfterLast(':') == hex && f[3] == "0A") f[9] else null
        }.toSet()
        if (inodes.isEmpty()) return false
        return fds.any { fd ->
            val target = runCatching { java.nio.file.Files.readSymbolicLink(fd.toPath()).toString() }.getOrNull()
            target != null && target.removePrefix("socket:[").removeSuffix("]") in inodes
        }
    }

    @Test
    fun `a server is started once`() {
        val server = serve(FakeSource())
        try {
            server.start()
            fail("Started twice")
        } catch (expected: IllegalStateException) {
        }
        server.stop()
        try {
            server.start()
            fail("Started again after stop")
        } catch (expected: IllegalStateException) {
        }
    }

    @Test
    fun `it listens on its own address and no other`() {
        val server = serve(FakeSource("a" to FakeSong(100)))
        // On Linux all of 127/8 is loopback, so this reaches the same machine on another address.
        try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.2", server.boundPort), 2000) }
            fail("Reachable on an address it was not bound to")
        } catch (expected: IOException) {
        }
    }

}
