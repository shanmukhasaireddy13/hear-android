package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Made up for these tests. */
private const val DUMMY_KEY = "dummy-key-for-tests-0000000000000000"

/** The addresses and answers here are the ones the desktop app is tested with. */
class LyricsAccessTest {
    /** The access of a build given [key], masked as the build does it. */
    private fun access(key: String = DUMMY_KEY, version: String = "0.4.1", abi: String? = "arm64-v8a", released: Boolean = true): LyricsAccess? {
        val plain = key.toByteArray()
        val pad = ByteArray(plain.size) { (it * 37 + 11).toByte() }
        return LyricsAccess.of(ByteArray(plain.size) { (plain[it].toInt() xor pad[it].toInt()).toByte() }, pad, version, abi, released)
    }

    @Test
    fun onlyTheProxysOwnAddressIsOfficial() {
        fun official(url: String) = url.toHttpUrlOrNull()?.let { LyricsAccess.official(it) } ?: false
        assertEquals(LyricsAccess.STREAM, LyricsProxy.URL + "v2/lyrics")
        for (same in listOf(LyricsAccess.STREAM, "https://lyrics.aerimusic.app:443/v2/lyrics", "HTTPS://LYRICS.AERIMUSIC.APP/v2/lyrics")) {
            assertTrue(official(same), same)
        }
        for (other in listOf(
            "http://lyrics.aerimusic.app/v2/lyrics",
            "https://lyrics.aerimusic.app:8443/v2/lyrics",
            "https://aerimusic.app/v2/lyrics",
            "https://www.lyrics.aerimusic.app/v2/lyrics",
            "https://lyrics.aerimusic.app./v2/lyrics",
            "https://lyrics.aerimusic.app.evil.test/v2/lyrics",
            "https://evil.test/lyrics.aerimusic.app/v2/lyrics",
            "https://lyrics.aerimusic.app@evil.test/v2/lyrics",
            "https://me@lyrics.aerimusic.app/v2/lyrics",
            "https://me:secret@lyrics.aerimusic.app/v2/lyrics",
            "https://lyrics.aerimusic.app/v2/lyrics/",
            "https://lyrics.aerimusic.app/v2/lyrics/more",
            "https://lyrics.aerimusic.app/V2/lyrics",
            "https://lyrics.aerimusic.app/invalidate",
            "https://lyrics.aerimusic.app/",
            "https://lyrics.aerimusic.app/v2/lyrics?",
            "https://lyrics.aerimusic.app/v2/lyrics?a=b",
            "https://lyrics.aerimusic.app/v2/lyrics#a",
            "https://lyrics.api.dacubeking.com/v2/lyrics",
            "http://127.0.0.1:8787/v2/lyrics",
            "lyrics.aerimusic.app/v2/lyrics",
            "",
        )) assertFalse(official(other), other)
    }

    @Test
    fun theHeadersAreForTheProxysOwnAddress() {
        val mine = access()!!
        assertEquals(
            mapOf(
                "X-Aeri-Key" to DUMMY_KEY,
                "X-Aeri-Client" to "android",
                "X-Aeri-Platform" to "android",
                "X-Aeri-Arch" to "aarch64",
                "X-Aeri-Channel" to "stable",
                "X-Aeri-Version" to "0.4.1",
            ),
            mine.headers(LyricsAccess.STREAM.toHttpUrl()),
        )
        for (other in listOf("https://lyrics.api.dacubeking.com/v2/lyrics", "http://127.0.0.1:8787/v2/lyrics", "https://lyrics.aerimusic.app.evil.test/v2/lyrics", "http://lyrics.aerimusic.app/v2/lyrics")) {
            assertTrue(mine.headers(other.toHttpUrl()).isEmpty(), other)
        }
        // Not shown where an object is printed.
        assertFalse(DUMMY_KEY in mine.toString())
    }

    @Test
    fun aBuildWithoutAUsableKeyHasNoAccess() {
        assertNull(LyricsAccess.of(ByteArray(0), ByteArray(0), "0.4.1", "arm64-v8a", true))
        assertNull(LyricsAccess.of(DUMMY_KEY.toByteArray(), ByteArray(3), "0.4.1", "arm64-v8a", true))
        for (key in listOf("k".repeat(32), "k".repeat(128), "Az09_-".repeat(6))) assertNotNull(access(key), key)
        // The last ones OkHttp would throw on, with the value in the error.
        for (key in listOf("k".repeat(31), "k".repeat(129), "dummy key with spaces 00000000000000", "dummy-key-with-a-dot.000000000000000", "dummy-key-with-a-newline-0000000000\n", "dummy-key-with-an-\u00e9-000000000000000")) {
            assertNull(access(key), key)
        }
    }

    @Test
    fun theBuildIsNamedAsTheProxyKnowsIt() {
        for ((abi, arch) in listOf("arm64-v8a" to "aarch64", "armeabi-v7a" to "arm", "x86_64" to "x86_64", "x86" to "x86", "riscv64" to "unknown", null to "unknown")) {
            assertEquals(arch, LyricsAccess.arch(abi), "$abi")
        }
        assertEquals("stable", LyricsAccess.channel("0.5.0", released = true))
        assertEquals("dev", LyricsAccess.channel("0.5.0", released = false))
        for (version in listOf("0.5.1-nightly.20261223", "0.5.1-nightly.20261223.2")) {
            assertEquals("nightly", LyricsAccess.channel(version, released = true), version)
        }
        // A version that can't be sent is left out, and the rest still goes.
        val headers = access(version = "0.4.1\n")!!.headers(LyricsAccess.STREAM.toHttpUrl())
        assertEquals(DUMMY_KEY, headers["X-Aeri-Key"])
        assertFalse("X-Aeri-Version" in headers)
    }

    // ------------------------------------------------------------------ the proxy

    private class Asked(val request: Request, val followsRedirects: Boolean) {
        val aeri: List<String> get() = request.headers.names().filter { it.startsWith("x-aeri-", ignoreCase = true) }
    }

    /** Answers every request itself with [code]: nothing here reaches the network. */
    private class Net(val code: Int, val location: String? = null) : Interceptor {
        val asked: MutableList<Asked> = Collections.synchronizedList(ArrayList())

        override fun intercept(chain: Interceptor.Chain): Response {
            asked += Asked(chain.request(), chain.followRedirects || chain.followSslRedirects)
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body("".toResponseBody())
                .apply { location?.let { header("Location", it) } }.build()
        }
    }

    private val q = LyricsQuery("v", "Song", "Artist", null, 200)

    private fun asking(net: Net, access: LyricsAccess?, url: String = LyricsProxy.URL) =
        LyricsProxy(OkHttpClient.Builder().addInterceptor(net).build(), url, "Aeri", access)

    @Test
    fun aRequestWithTheKeyStopsAtARedirect() = runBlocking<Unit> {
        val net = Net(307, "https://evil.test/v2/lyrics")
        val got = asking(net, access()).fetch(q)
        assertTrue(got.sources.isEmpty() && !got.clean)
        val asked = net.asked.single()
        assertEquals(LyricsAccess.STREAM, asked.request.url.toString())
        assertEquals(DUMMY_KEY, asked.request.header("X-Aeri-Key"))
        assertEquals(6, asked.aeri.size)
        assertFalse(asked.followsRedirects)
    }

    @Test
    fun aBuildWithoutAKeyAsksAsBeforeWithoutTheHeaders() = runBlocking<Unit> {
        for (status in listOf(200, 401, 403)) {
            val net = Net(status)
            val proxy = asking(net, access = null)
            repeat(2) { proxy.fetch(q) }
            assertEquals(2, net.asked.size, "$status")
            assertTrue(net.asked.all { it.request.url.toString() == LyricsAccess.STREAM && it.aeri.isEmpty() && it.followsRedirects }, "$status")
        }
    }

    @Test
    fun anotherServerGetsNoKeyAndA401FromItIsNotForGood() = runBlocking<Unit> {
        for (url in listOf("http://127.0.0.1:8787/", "https://lyrics.aerimusic.app.evil.test/", "http://lyrics.aerimusic.app/")) {
            val net = Net(401)
            val proxy = asking(net, access(), url)
            repeat(2) { proxy.fetch(q) }
            assertEquals(2, net.asked.size, url)
            assertTrue(net.asked.all { it.aeri.isEmpty() && DUMMY_KEY !in it.request.toString() }, url)
        }
    }

    @Test
    fun aRefusedKeyIsNotSentAgain() = runBlocking<Unit> {
        for (status in listOf(401, 403)) {
            val net = Net(status)
            val proxy = asking(net, access())
            repeat(3) {
                val got = proxy.fetch(q)
                assertTrue(got.sources.isEmpty() && !got.clean)
            }
            assertEquals(1, net.asked.size, "$status")
        }
        // Any other answer says nothing about the key.
        val net = Net(302)
        val proxy = asking(net, access())
        repeat(2) { proxy.fetch(q) }
        assertEquals(2, net.asked.size)
    }
}
