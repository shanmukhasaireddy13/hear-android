package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerScriptTest {
    private fun fixture(name: String) = PlayerScriptTest::class.java.getResource("/fixtures/$name")!!.readText()

    /** Solves by reversing, and counts what it was asked. */
    private class FakeSolver(var preparedSts: Int? = null) : ChallengeSolver {
        val prepares = Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
        val solves = Collections.synchronizedList(mutableListOf<Triple<String, String?, String?>>())
        /** The prepared files are gone: solving fails until the player is prepared again. */
        var gone = false
        override suspend fun prepared(playerId: String): Int? = if (gone) null else preparedSts
        override suspend fun prepare(playerId: String, source: String, sts: Int) {
            prepares += playerId to sts
            gone = false
        }
        override suspend fun solve(playerId: String, n: String?, sig: String?): Solved {
            if (gone) throw NotPrepared(playerId)
            solves += Triple(playerId, n, sig)
            return Solved(n?.reversed(), sig?.reversed())
        }
    }

    /** An HTTP client that answers from [answer] (by URL), and keeps every request it got. */
    private class FakeHttp(val answer: (Request) -> Pair<Int, String>) {
        val requests = Collections.synchronizedList(mutableListOf<Request>())
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            val (code, body) = answer(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("text/plain".toMediaType())).build()
        }.build()
    }

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun findsThePlayerIdAndSignatureTimestamp() {
        assertEquals("05692067", PlayerScript.playerId(fixture("iframe_api.js")))
        assertEquals("5203c085", PlayerScript.playerId("x='https://www.youtube.com/s/player/5203c085/www-widgetapi.vflset'"))
        assertNull(PlayerScript.playerId("no player here, player/xyz/ either"))
        assertEquals(20788, PlayerScript.signatureTimestamp(fixture("player_script.js")))
        assertEquals(20733, PlayerScript.signatureTimestamp("sts:123,sts:20733"))
        assertNull(PlayerScript.signatureTimestamp("signatureTimestamp:207330"))
    }

    @Test
    fun aCipheredFormatGetsItsSignatureAndNewN() {
        val f = InnerTube.json.parseToJsonElement(
            """{"itag":251,"signatureCipher":"s=AB%3DCD&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fexpire%3D1%26n%3DabcXYZ%26sparams%3Dexpire%252Cn"}""",
        )
        val url = StreamUrl.of(f)!!
        assertEquals("https://rr1.googlevideo.com/videoplayback?expire=1&n=abcXYZ&sparams=expire%2Cn", url.url)
        assertEquals("AB=CD", url.s)
        assertEquals("sig", url.sp)
        assertEquals("abcXYZ", url.n)
        // n is replaced in place, the other parameters stay as they were, the signature is added (encoded).
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?expire=1&n=ZYXcba&sparams=expire%2Cn&sig=DC%3DBA",
            url.finish(Solved("ZYXcba", "DC=BA")),
        )
        // A signature that was not solved is no URL.
        assertFailsWith<IOException> { url.finish(Solved("ZYXcba", null)) }
    }

    @Test
    fun aPlainUrlKeepsItsParametersAndTakesTheNewN() {
        val f = InnerTube.json.parseToJsonElement("""{"itag":140,"url":"https://x/videoplayback?a=1&n=q-_q&b=2"}""")
        val url = StreamUrl.of(f)!!
        assertNull(url.s)
        assertEquals("https://x/videoplayback?a=1&n=Q&b=2", url.finish(Solved("Q", null)))
        // No n: nothing changes.
        assertEquals("https://x/videoplayback?a=1", StreamUrl("https://x/videoplayback?a=1", null, "signature").finish(Solved(null, null)))
        assertNull(StreamUrl.of(InnerTube.json.parseToJsonElement("""{"itag":140}""")))
        // A cipher without its url or signature is not usable.
        assertNull(StreamUrl.of(InnerTube.json.parseToJsonElement("""{"signatureCipher":"s=abc&sp=sig"}""")))
    }

    @Test
    fun theTvRequestIsTheSamsungTvsWithTheSignatureTimestamp() {
        val body = PlayerApi.requestBody("vid", PlayerClient.TV_SAMSUNG, "VISITOR", 20788)
        val client = body["context"]["client"]!!.jsonObject
        assertEquals("TVHTML5", client["clientName"].str)
        assertEquals("5.20260707", client["clientVersion"].str)
        assertEquals("Samsung", client["deviceMake"].str)
        assertEquals("UKS9800", client["deviceModel"].str)
        assertEquals("Tizen", client["osName"].str)
        assertEquals("2.4.0", client["osVersion"].str)
        assertEquals(PlayerClient.TV_SAMSUNG_UA, client["userAgent"].str)
        assertEquals("VISITOR", client["visitorData"].str)
        val ctx = body["playbackContext"]["contentPlaybackContext"]
        assertEquals(20788, ctx!!.jsonObject["signatureTimestamp"]!!.jsonPrimitive.int)
        assertEquals("HTML5_PREF_WANTS", ctx["html5Preference"].str)
        assertEquals(true, body["contentCheckOk"].bool)
        // The plain clients ask as before: an Apple device, no playback context.
        val vision = PlayerApi.requestBody("vid", PlayerClient.VISIONOS, "V", null)
        assertEquals("Apple", vision["context"]["client"]["deviceMake"].str)
        assertNull(vision["playbackContext"])
        // A client without device fields sends none.
        val embedded = PlayerApi.requestBody("vid", PlayerClient.WEB_EMBEDDED, "V", 1)["context"]["client"]!!.jsonObject
        assertFalse("deviceMake" in embedded || "deviceModel" in embedded || "osName" in embedded)
    }

    @Test
    fun theTvRequestCarriesTheAccountAndItsOrigin() {
        val session = Session("SAPISID=abc123", sessionIndex = 1)
        val h = PlayerApi.requestHeaders(PlayerClient.TV_SAMSUNG, "VISITOR", session, 1_700_000_000).toMap()
        assertEquals(PlayerClient.TV_SAMSUNG_UA, h["User-Agent"])
        assertEquals("7", h["X-YouTube-Client-Name"])
        assertEquals("5.20260707", h["X-YouTube-Client-Version"])
        assertEquals("https://www.youtube.com", h["Origin"])
        assertEquals("https://www.youtube.com/", h["Referer"])
        assertEquals("https://www.youtube.com", h["X-Origin"])
        assertEquals("SAPISID=abc123", h["Cookie"])
        assertEquals("1", h["X-Goog-AuthUser"])
        assertEquals(session.authorization("https://www.youtube.com", 1_700_000_000), h["Authorization"])
        // The plain clients' headers are as before.
        val plain = PlayerApi.requestHeaders(PlayerClient.VISIONOS, "V", null, 1).toMap()
        assertFalse("Referer" in plain || "X-Origin" in plain || "Cookie" in plain)
        // YouTube Music's web player signs for music.youtube.com.
        val music = PlayerApi.requestHeaders(PlayerClient.WEB_REMIX, "V", session, 1_700_000_000).toMap()
        assertEquals(session.authorization("https://music.youtube.com", 1_700_000_000), music["Authorization"])
    }

    @Test
    fun aNewPlayerIsDownloadedOncePreparedAndKeptForAnHour() = runBlocking {
        var now = 0L
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                else -> 404 to ""
            }
        }
        val solver = FakeSolver()
        val scripts = PlayerScript(http.client, solver) { now }
        assertEquals(PlayerScript.Player("05692067", 20788), scripts.current())
        assertEquals(listOf("05692067" to 20788), solver.prepares)
        assertEquals("/s/player/05692067/tv-player-ias.vflset/tv-player-ias.js", http.requests.last().url.encodedPath)
        // Within the hour, nothing is asked again.
        now = PlayerScript.CHECK_EVERY_MS - 1
        scripts.current()
        assertEquals(2, http.requests.size)
        // After it, the version is checked; one the solver has kept is not downloaded again.
        solver.preparedSts = 20788
        now = PlayerScript.CHECK_EVERY_MS + 1
        assertTrue(scripts.stale)
        assertEquals(PlayerScript.Player("05692067", 20788), scripts.current())
        assertEquals(2, http.requests.size, "a prepared player is used at once")
        scripts.warm()
        assertFalse(scripts.stale)
        assertEquals(3, http.requests.size)
        assertEquals(1, solver.prepares.size)
    }

    @Test
    fun aPlayerWhoseFilesVanishedIsPreparedAgain() = runBlocking {
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                else -> 404 to ""
            }
        }
        val solver = FakeSolver()
        val scripts = PlayerScript(http.client, solver) { 0L }
        val player = scripts.current()
        assertEquals(1, solver.prepares.size)
        // The system cleared the cache within the hour: the solve prepares it again and goes on.
        solver.gone = true
        assertEquals(Solved("cba", null), scripts.solve(player, "abc", null))
        assertEquals(2, solver.prepares.size)
        assertEquals(player, scripts.current())
    }

    @Test
    fun aLateSolveWithTheOldPlayerDoesNotThrowAwayAFreshOne() = runBlocking {
        val http = FakeHttp { req ->
            if (req.url.toString() == PlayerScript.IFRAME_API) 200 to fixture("iframe_api.js") else 200 to fixture("player_script.js")
        }
        val solver = FakeSolver()
        val scripts = PlayerScript(http.client, solver) { 0L }
        val old = scripts.current()
        solver.gone = true
        scripts.solve(old, "abc", null)
        assertEquals(2, solver.prepares.size)
        // Still holding the old one, and told its files are gone: the fresh one stays.
        solver.gone = true
        assertFailsWith<NotPrepared> { scripts.solve(old, "abc", null) }
        assertTrue(scripts.ready)
        assertEquals(2, solver.prepares.size)
    }

    @Test
    fun theDesktopScriptIsTheFallbackAndAFailureWaitsTenMinutes() = runBlocking {
        var now = 0L
        var desktop = 200
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("/base.js") -> desktop to fixture("player_script.js")
                else -> 404 to ""
            }
        }
        val solver = FakeSolver()
        val scripts = PlayerScript(http.client, solver) { now }
        assertEquals(20788, scripts.current().sts)
        assertTrue(http.requests.last().url.encodedPath.endsWith("/player_ias.vflset/en_US/base.js"))

        val failing = PlayerScript(http.client, FakeSolver()) { now }
        desktop = 500
        assertFailsWith<IOException> { failing.current() }
        val asked = http.requests.size
        desktop = 200
        assertFailsWith<IOException> { failing.current() }
        assertEquals(asked, http.requests.size)
        now = PlayerScript.RETRY_AFTER_MS + 1
        assertEquals(20788, failing.current().sts)
    }

    @Test
    fun aPhoneStartedOfflineAsksForTheVersionAgainSoon() = runBlocking {
        var now = 0L
        var offline = true
        val http = FakeHttp { req ->
            when {
                offline -> 500 to ""
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                else -> 200 to fixture("player_script.js")
            }
        }
        val scripts = PlayerScript(http.client, FakeSolver()) { now }
        assertFailsWith<IOException> { scripts.current() }
        offline = false
        now = PlayerScript.VERSION_RETRY_MS - 1
        assertFailsWith<IOException> { scripts.current() }
        assertEquals(1, http.requests.size)
        now = PlayerScript.VERSION_RETRY_MS + 1
        assertEquals(20788, scripts.current().sts)
    }

    @Test
    fun aCheckThatFailsKeepsThePlayerThereIsForTenMinutes() = runBlocking {
        var now = 0L
        var offline = false
        val http = FakeHttp { req ->
            when {
                offline -> 500 to ""
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                else -> 200 to fixture("player_script.js")
            }
        }
        val scripts = PlayerScript(http.client, FakeSolver()) { now }
        val player = scripts.current()
        offline = true
        now = PlayerScript.CHECK_EVERY_MS + 1
        scripts.warm()
        assertEquals(player, scripts.current())
        val asked = http.requests.size
        now += PlayerScript.RETRY_AFTER_MS - 1
        scripts.warm()
        assertEquals(player, scripts.current())
        assertEquals(asked, http.requests.size)
        now += 2
        scripts.warm()
        assertEquals(player, scripts.current())
        assertEquals(asked + 1, http.requests.size)
    }

    @Test
    fun anUploadIsAskedForAsTheTvSignedInWithItsUrlSolved() = runBlocking {
        val cipher = "s=SIG123&sp=sig&url=" + java.net.URLEncoder.encode("https://rr1.googlevideo.com/videoplayback?id=1&n=nnnn&c=TVHTML5", Charsets.UTF_8)
        val player = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","contentLength":"4000","approxDurationMs":"200000","signatureCipher":"$cipher"}]}}"""
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                req.url.encodedPath == "/youtubei/v1/player" -> 200 to player
                else -> 404 to ""
            }
        }
        val solver = FakeSolver()
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val resolver = StreamResolver(api, scripts = PlayerScript(http.client, solver))
        val r = resolver.resolve("upload1", uploaded = true) as Resolved.File
        assertEquals(Source.TvSignedIn, r.source)
        assertEquals("https://rr1.googlevideo.com/videoplayback?id=1&n=nnnn&c=TVHTML5&sig=321GIS", r.stream.url)
        assertEquals(PlayerClient.TV_SAMSUNG_UA, r.stream.userAgent)
        assertEquals(4000, r.stream.size)
        assertTrue(r.stream.opus)
        // Asked straight as the TV (no anonymous try first), with the account and the timestamp.
        val asks = http.requests.filter { it.url.encodedPath == "/youtubei/v1/player" }
        assertEquals(1, asks.size)
        assertEquals("7", asks[0].header("X-YouTube-Client-Name"))
        assertEquals("SAPISID=abc123", asks[0].header("Cookie"))
        val body = InnerTube.json.parseToJsonElement(asks[0].bodyText())
        assertEquals(20788L, body["playbackContext"]["contentPlaybackContext"]["signatureTimestamp"].long)
        assertEquals(listOf(Triple("05692067", "nnnn", "SIG123")), solver.solves)

        // A fresh URL after a 403 comes from the same client.
        val again = resolver.refresh("upload1", Source.TvSignedIn, 4000)
        assertEquals(r.stream.url, again.url)
        assertEquals(2, http.requests.count { it.url.encodedPath == "/youtubei/v1/player" })
    }

    @Test
    fun signedInTheTvsComeFirstAndTheWebPlayersLast() = runBlocking {
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                req.url.encodedPath == "/youtubei/v1/player" -> 200 to """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}"""
                else -> 404 to ""
            }
        }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val resolver = StreamResolver(api, scripts = PlayerScript(http.client, FakeSolver()))
        assertFailsWith<IOException> { resolver.resolve("upload1", uploaded = true) }
        val asked = http.requests.filter { it.url.encodedPath == "/youtubei/v1/player" }.map { it.header("User-Agent") }
        assertEquals(
            listOf(
                // The Samsung TV is asked once more after an UNPLAYABLE.
                PlayerClient.TV_SAMSUNG_UA, PlayerClient.TV_SAMSUNG_UA,
                PlayerClient.TV_COBALT_UA,
                // visionOS and iOS Producer are not asked for an upload: they never serve one.
                PlayerClient.WEB_EMBEDDED_UA,
                PlayerClient.WEB_UA,
            ),
            asked,
        )
        assertEquals(
            listOf(Source.TvSignedIn, Source.TvCobaltSignedIn, Source.VisionOsSignedIn, Source.IosProducerSignedIn, Source.WebEmbeddedSignedIn, Source.WebMusicSignedIn),
            StreamResolver.SIGNED_IN_ORDER.map { it.source },
        )
        assertEquals(
            listOf(Source.VisionOsSignedIn, Source.IosProducerSignedIn),
            StreamResolver.SIGNED_IN_ORDER.filter { !it.uploads }.map { it.source },
        )
    }

    @Test
    fun aWebStreamCutOffPartWayGoesOnToTheNextClient() = runBlocking {
        val url = "https://rr1.googlevideo.com/videoplayback?id=1&n=nnnn"
        val player = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","contentLength":"4000","approxDurationMs":"200000","url":"$url"}]}}"""
        val refusedAnswer = """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}"""
        val http = FakeHttp { req ->
            when {
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                req.url.encodedPath == "/youtubei/v1/player" ->
                    // Only the web players play it (as for an account the TVs refuse).
                    if (req.header("User-Agent") in setOf(PlayerClient.WEB_EMBEDDED_UA, PlayerClient.WEB_UA)) 200 to player else 200 to refusedAnswer
                else -> 404 to ""
            }
        }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val resolver = StreamResolver(api, scripts = PlayerScript(http.client, FakeSolver()))
        val first = resolver.resolve("upload1", uploaded = true) as Resolved.File
        assertEquals(Source.WebEmbeddedSignedIn, first.source)
        assertEquals(PlayerClient.WEB_EMBEDDED_UA, first.stream.userAgent)
        // A fresh URL comes from the same client.
        resolver.refresh("upload1", Source.WebEmbeddedSignedIn, 4000)
        assertEquals(PlayerClient.WEB_EMBEDDED_UA, http.requests.last { it.url.encodedPath == "/youtubei/v1/player" }.header("User-Agent"))
        // Its file stopped part way even with fresh URLs (the player notes the refusal): the
        // next try is YouTube Music's web player, then nothing, never the same client again.
        resolver.noteRefusal("upload1", Source.WebEmbeddedSignedIn)
        val second = resolver.resolve("upload1", uploaded = true) as Resolved.File
        assertEquals(Source.WebMusicSignedIn, second.source)
        resolver.noteRefusal("upload1", Source.WebMusicSignedIn)
        val before = http.requests.count { it.header("User-Agent") == PlayerClient.WEB_EMBEDDED_UA || it.header("User-Agent") == PlayerClient.WEB_UA }
        assertFailsWith<IOException> { resolver.resolve("upload1", uploaded = true) }
        assertEquals(before, http.requests.count { it.header("User-Agent") == PlayerClient.WEB_EMBEDDED_UA || it.header("User-Agent") == PlayerClient.WEB_UA })
    }

    @Test
    fun signedOutAnUploadNeedsTheAccount() = runBlocking {
        val http = FakeHttp { 404 to "" }
        val resolver = StreamResolver(InnerTube(http.client), scripts = PlayerScript(http.client, FakeSolver()))
        assertFailsWith<NeedsAccount> { resolver.resolve("upload1", uploaded = true) }
        assertTrue(http.requests.isEmpty())
    }
}
