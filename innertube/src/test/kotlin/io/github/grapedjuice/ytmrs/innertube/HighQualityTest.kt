package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** High quality audio (Premium's 256 kbps), the play report and the account's queue, against canned answers. */
class HighQualityTest {
    private fun fixture(name: String) = HighQualityTest::class.java.getResource("/fixtures/$name")!!.readText()

    private class FakeSolver : ChallengeSolver {
        override suspend fun prepared(playerId: String): Int? = null
        override suspend fun prepare(playerId: String, source: String, sts: Int) {}
        override suspend fun solve(playerId: String, n: String?, sig: String?): Solved = Solved(n, sig)
    }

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

    /** music.youtube.com's page, which holds the visitor id and client version. */
    private val page = """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""

    private fun Request.isPage() = url.host == "music.youtube.com" && url.encodedPath == "/"

    private fun Request.bodyText(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    private fun formats(vararg itags: Int) = itags.joinToString(",") { itag ->
        val mime = if (itag in PlayerApi.OPUS) "audio/webm; codecs=\\\"opus\\\"" else "audio/mp4; codecs=\\\"mp4a.40.2\\\""
        """{"itag":$itag,"mimeType":"$mime","contentLength":"4000","approxDurationMs":"200000","url":"https://rr1.googlevideo.com/videoplayback?id=1&itag=$itag&n=nnnn"}"""
    }

    private fun playerAnswer(vararg itags: Int) =
        """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[${formats(*itags)}]}}"""

    private fun premiumAnswer(premium: Boolean) =
        """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"${if (premium) "YOUTUBE_PREMIUM_LOGO" else "YOUTUBE_LOGO"}"}}}}}}"""

    /** Premium's web player has 774; the other clients only the usual ones. */
    private fun server(premium: Boolean, webFails: Boolean = false) = FakeHttp { req ->
        when {
            req.isPage() -> 200 to page
            req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
            req.url.encodedPath.endsWith("player_script.js") || req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
            req.url.encodedPath == "/youtubei/v1/browse" -> 200 to premiumAnswer(premium)
            req.url.encodedPath == "/youtubei/v1/player" ->
                if (req.header("User-Agent") == PlayerClient.WEB_UA) {
                    if (webFails) 200 to """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}""" else 200 to playerAnswer(774, 141, 251, 140)
                } else {
                    200 to playerAnswer(251, 140, 139)
                }
            else -> 404 to ""
        }
    }

    private fun resolver(http: FakeHttp, signedIn: Boolean = true, warmed: Boolean = true): StreamResolver {
        val api = InnerTube(http.client)
        if (signedIn) api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val scripts = PlayerScript(http.client, FakeSolver())
        if (warmed) runBlocking { scripts.current() }
        return StreamResolver(api, scripts = scripts)
    }

    @Test
    fun premiumGetsTheWebPlayersHighestStream() = runBlocking {
        val http = server(premium = true)
        val r = resolver(http).resolveFile("song1", Want.High) as Resolved.File
        assertEquals(774, r.stream.itag)
        assertEquals(Source.WebMusicSignedIn, r.source)
        assertEquals(Want.High, r.want)
        assertEquals(1, http.requests.count { it.url.encodedPath == "/youtubei/v1/browse" })
    }

    @Test
    fun theAnswerIsKeptPerSessionSoPremiumIsAskedOnce() = runBlocking {
        val http = server(premium = true)
        val res = resolver(http)
        res.resolveFile("song1", Want.High)
        res.resolveFile("song2", Want.High)
        assertEquals(1, http.requests.count { it.url.encodedPath == "/youtubei/v1/browse" })
    }

    @Test
    fun highAacTakesTheTwoFiftySixAac() = runBlocking {
        val r = resolver(server(premium = true)).resolveFile("song1", Want.HighAac) as Resolved.File
        assertEquals(141, r.stream.itag)
    }

    @Test
    fun anAccountWithoutPremiumPlaysStandardQuietly() = runBlocking {
        val http = server(premium = false)
        val r = resolver(http).resolveFile("song1", Want.High) as Resolved.File
        assertEquals(251, r.stream.itag)
        assertEquals(Want.Play, r.want)
        // The web player was never asked for the song.
        assertFalse(http.requests.any { it.url.encodedPath == "/youtubei/v1/player" && it.header("User-Agent") == PlayerClient.WEB_UA })
    }

    @Test
    fun signedOutPlaysStandardWithoutAskingAboutPremium() = runBlocking {
        val http = server(premium = true)
        val r = resolver(http, signedIn = false).resolveFile("song1", Want.High) as Resolved.File
        assertEquals(251, r.stream.itag)
        assertTrue(http.requests.none { it.url.encodedPath == "/youtubei/v1/browse" })
    }

    @Test
    fun aFailingWebPlayerFallsBackToStandard() = runBlocking {
        val r = resolver(server(premium = true, webFails = true)).resolveFile("song1", Want.High) as Resolved.File
        assertEquals(251, r.stream.itag)
        assertEquals(Want.Play, r.want)
    }

    private fun FakeHttp.webPlayerAsks() = requests.count { it.url.encodedPath == "/youtubei/v1/player" && it.header("User-Agent") == PlayerClient.WEB_UA }

    @Test
    fun aPremiumUploadGetsTheWebPlayersHighestStream() = runBlocking {
        val res = resolver(server(premium = true))
        res.wantNow = { Want.High }
        val r = res.resolve("up", uploaded = true) as Resolved.File
        assertEquals(774, r.stream.itag)
        assertEquals(Source.WebMusicSignedIn, r.source)
        assertEquals(Want.High, r.want)
        // A fresh URL after a 403 is the same file again.
        assertEquals(774, res.refresh("up", r.source, r.stream.size, r.want).itag)
    }

    @Test
    fun anUploadWithoutPremiumPlaysTheTvsStandard() = runBlocking {
        val http = server(premium = false)
        val r = resolver(http).resolveFile("up", Want.High, uploaded = true)
        assertEquals(251, r.stream.itag)
        assertEquals(Source.TvSignedIn, r.source)
        assertEquals(Want.Play, r.want)
        assertEquals(0, http.webPlayerAsks())
    }

    @Test
    fun anUploadInStandardQualityAsksTheTvAndNothingAboutPremium() = runBlocking {
        val http = server(premium = true)
        val r = resolver(http).resolveFile("up", Want.Play, uploaded = true)
        assertEquals(Source.TvSignedIn, r.source)
        assertTrue(http.requests.none { it.url.encodedPath == "/youtubei/v1/browse" })
        assertEquals(0, http.webPlayerAsks())
    }

    @Test
    fun anUploadTheWebPlayerFailsFallsBackToTheTv() = runBlocking {
        val http = server(premium = true, webFails = true)
        val r = resolver(http).resolveFile("up", Want.High, uploaded = true)
        assertEquals(251, r.stream.itag)
        assertEquals(Source.TvSignedIn, r.source)
        assertEquals(Want.Play, r.want)
        assertEquals(1, http.webPlayerAsks())
    }

    @Test
    fun anUploadTheWebPlayerRefusedLatelyGoesToTheTv() = runBlocking {
        val http = server(premium = true)
        val res = resolver(http)
        res.noteRefusal("up", Source.WebMusicSignedIn)
        val r = res.resolveFile("up", Want.High, uploaded = true)
        assertEquals(Source.TvSignedIn, r.source)
        assertEquals(Want.Play, r.want)
        assertEquals(0, http.webPlayerAsks())
    }

    @Test
    fun theFirstUploadWaitsForThePlayerScriptAndIsHighQuality() = runBlocking {
        val r = resolver(server(premium = true), warmed = false).resolveFile("up", Want.High, uploaded = true)
        assertEquals(774, r.stream.itag)
        assertEquals(Source.WebMusicSignedIn, r.source)
    }

    @Test
    fun aPlayerScriptThatCantBePreparedIsTriedOnceForAnUpload() = runBlocking {
        val http = FakeHttp { req ->
            if (req.url.encodedPath == "/youtubei/v1/browse") 200 to premiumAnswer(true) else if (req.isPage()) 200 to page else 500 to ""
        }
        assertFailsWith<java.io.IOException> { resolver(http, warmed = false).resolveFile("up", Want.High, uploaded = true) }
        assertEquals(1, http.requests.count { it.url.toString() == PlayerScript.IFRAME_API })
    }

    @Test
    fun aFailedPremiumCheckIsAskedAgainAfterFiveMinutes() = runBlocking {
        var now = 0L
        var fail = true
        val http = FakeHttp { req ->
            when {
                req.url.encodedPath == "/youtubei/v1/browse" -> if (fail) 500 to "" else 200 to premiumAnswer(true)
                else -> 404 to ""
            }
        }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val res = StreamResolver(api, clock = { now })
        val session = api.account!!
        assertFalse(res.isPremium(session))
        fail = false
        now = StreamResolver.PREMIUM_RETRY_MS - 1
        assertFalse(res.isPremium(session))
        assertEquals(1, http.requests.size)
        now = StreamResolver.PREMIUM_RETRY_MS + 1
        assertTrue(res.isPremium(session))
        assertEquals(2, http.requests.size)
    }

    @Test
    fun theHighItagOrdersAreTheDesktopsOwn() {
        assertEquals(listOf(774, 141, 251, 140, 139), PlayerApi.itagsFor(Want.High))
        assertEquals(listOf(141, 140, 139), PlayerApi.itagsFor(Want.HighAac))
        assertEquals(listOf(774, 251, 141, 140, 139), PlayerApi.itagsFor(Want.HighOpus))
        assertEquals(listOf(251, 140, 139), PlayerApi.itagsFor(Want.Play))
        assertEquals(Want.Play, Want.High.standard)
        assertEquals(Want.Aac, Want.HighAac.standard)
        assertEquals(Want.Play, Want.HighOpus.standard)
        assertTrue(Want.High.high && !Want.Play.high)
        assertTrue(774 in PlayerApi.OPUS)
    }

    @Test
    fun premiumIsReadFromTheLogoOrItsTooltip() = runBlocking {
        val tooltip = """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"X"},"tooltipText":{"runs":[{"text":"YouTube Premium Home"}]}}}}}}"""
        val http = FakeHttp { 200 to tooltip }
        val api = InnerTube(http.client)
        val s = Session("SAPISID=abc123", visitorData = "V")
        assertTrue(api.isPremium(s))
        val req = http.requests.single()
        assertEquals("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", req.url.toString())
        assertTrue(req.bodyText().contains("FEwhat_to_watch"))
    }

    @Test
    fun reportingAPlayPingsTheStatsUrlWithTheNonce() = runBlocking {
        val player = """{"playabilityStatus":{"status":"OK"},"playbackTracking":{
            "videostatsPlaybackUrl":{"baseUrl":"https://s.youtube.com/api/stats/playback?docid=abc"},
            "videostatsWatchtimeUrl":{"baseUrl":"https://s.youtube.com/api/stats/watchtime?docid=abc"},
            "videostatsScheduledFlushWalltimeSeconds":[10,20,30],"videostatsDefaultFlushIntervalSeconds":40}}"""
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.encodedPath == "/youtubei/v1/player" -> 200 to player
                req.url.host == "s.youtube.com" -> 204 to ""
                else -> 404 to ""
            }
        }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "V")
        val w = api.reportPlay("abc", 20788)
        val ask = http.requests.first { it.url.encodedPath == "/youtubei/v1/player" }
        assertEquals(20788L, InnerTube.json.parseToJsonElement(ask.bodyText())["playbackContext"]["contentPlaybackContext"]["signatureTimestamp"].long)
        val ping = http.requests.first { it.url.host == "s.youtube.com" }
        assertEquals("GET", ping.method)
        assertEquals("abc", ping.url.queryParameter("docid"))
        assertEquals("2", ping.url.queryParameter("ver"))
        assertEquals("WEB_REMIX", ping.url.queryParameter("c"))
        assertEquals(w.cpn, ping.url.queryParameter("cpn"))
        assertEquals("https://music.youtube.com", ping.header("Origin"))
        assertNotNull(ping.header("Authorization"))

        api.reportWatchtime(w, HeardRange(0.0, 10.0, false), 10.0)
        val rep = http.requests.last()
        assertEquals("/api/stats/watchtime", rep.url.encodedPath)
        assertEquals("10.000", rep.url.queryParameter("et"))
        assertEquals("playing", rep.url.queryParameter("state"))
        assertNull(rep.url.queryParameter("final"))
    }

    @Test
    fun aPlayWithoutAStatsUrlIsNoTracking() = runBlocking {
        val http = FakeHttp { req -> if (req.isPage()) 200 to page else 200 to """{"playabilityStatus":{"status":"UNPLAYABLE"}}""" }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "V")
        assertFailsWith<NoTracking> { api.reportPlay("abc", null) }
        assertEquals(1, http.requests.count { it.url.encodedPath == "/youtubei/v1/player" })
    }

    @Test
    fun theAccountsQueueIsAskedForWithTheGetQueueBody() = runBlocking {
        val http = FakeHttp { req -> if (req.isPage()) 200 to page else 200 to fixture("server_queue.json") }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "V")
        val q = api.serverQueue()!!
        assertEquals(1, q.index)
        val req = http.requests.single { it.url.encodedPath == "/youtubei/v1/next" }
        assertTrue(req.bodyText().contains("WATCH_NEXT_TYPE_GET_QUEUE"))
    }
}
