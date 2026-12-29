package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** High quality audio (Premium's 256 kbps), the play report and the account's queue, against canned answers. */
class HighQualityTest {
    private companion object {
        /** A wait no fake answer outlasts, for where the wait itself is not what is tested. */
        const val UNHURRIED_MS = 60_000L
    }

    private fun fixture(name: String) = HighQualityTest::class.java.getResource("/fixtures/$name")!!.readText()

    /** Preparing a player waits for [gate], when there is one. */
    private class FakeSolver(private val gate: CompletableDeferred<Unit>? = null) : ChallengeSolver {
        override suspend fun prepared(playerId: String): Int? = null
        override suspend fun prepare(playerId: String, source: String, sts: Int) {
            gate?.await()
        }
        override suspend fun solve(playerId: String, n: String?, sig: String?): Solved = Solved(n, sig)
    }

    private class FakeHttp(val answer: (Request) -> Pair<Int, String>) {
        /** Counted while late requests of a dropped Premium check may still be added. */
        val requests = CopyOnWriteArrayList<Request>()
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

    private val membershipsLink = """{"icon":{"iconType":"MONETIZATION_ON"},"navigationEndpoint":{"browseEndpoint":{"browseId":"SPmemberships"}}}"""
    private val offerLink = """{"icon":{"iconType":"UNLIMITED"},"navigationEndpoint":{"browseEndpoint":{"browseId":"SPunlimited"}}}"""
    private val settingsLink = """{"icon":{"iconType":"SETTINGS"},"navigationEndpoint":{"signalNavigationEndpoint":{}}}"""

    /** YouTube Music's account menu with these links, [signedIn] with the account's header. */
    private fun menuAnswer(vararg links: String, signedIn: Boolean = true): String {
        val header = if (signedIn) """"header":{"activeAccountHeaderRenderer":{"accountName":{"runs":[{"text":"Me"}]}}},""" else ""
        val items = links.joinToString(",") { """{"compactLinkRenderer":$it}""" }
        return """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{$header"sections":[{"multiPageMenuSectionRenderer":{"items":[$items]}}]}}}}]}"""
    }

    private fun Request.isMenu() = url.encodedPath == "/youtubei/v1/account/account_menu"

    private fun FakeHttp.logoAsks() = requests.count { it.url.encodedPath == "/youtubei/v1/browse" }

    private fun FakeHttp.menuAsks() = requests.count { it.isMenu() }

    private val session = Session("SAPISID=abc123", visitorData = "VISITOR")

    /** Both Premium checks: a null answer is a request that fails. */
    private fun checks(logo: String?, menu: String?) = FakeHttp { req ->
        when {
            req.isPage() -> 200 to page
            req.url.encodedPath == "/youtubei/v1/browse" -> logo?.let { 200 to it } ?: (404 to "")
            req.isMenu() -> menu?.let { 200 to it } ?: (404 to "")
            else -> 404 to ""
        }
    }

    private fun premium(http: FakeHttp) = runBlocking { InnerTube(http.client).isPremium(session) }

    /**
     * Premium's web player has 774; the other clients only the usual ones. The account menu
     * answers once the logo was asked: the first yes ends the Premium check, and a logo request
     * still on its way then would not be counted yet.
     */
    private fun server(premium: Boolean, webFails: Boolean = false, webItags: IntArray = intArrayOf(774, 141, 251, 140)): FakeHttp {
        val logoAsked = CountDownLatch(1)
        return FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
                req.url.encodedPath.endsWith("player_script.js") || req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
                req.url.encodedPath == "/youtubei/v1/browse" -> {
                    logoAsked.countDown()
                    200 to premiumAnswer(premium)
                }
                req.isMenu() -> {
                    logoAsked.await(30, TimeUnit.SECONDS)
                    200 to if (premium) menuAnswer(membershipsLink) else menuAnswer(offerLink)
                }
                req.url.encodedPath == "/youtubei/v1/player" ->
                    if (req.header("User-Agent") == PlayerClient.WEB_UA) {
                        if (webFails) 200 to """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}""" else 200 to playerAnswer(*webItags)
                    } else {
                        200 to playerAnswer(251, 140, 139)
                    }
                else -> 404 to ""
            }
        }
    }

    private fun resolver(http: FakeHttp, signedIn: Boolean = true, warmed: Boolean = true): StreamResolver {
        val api = InnerTube(http.client)
        if (signedIn) api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val scripts = PlayerScript(http.client, FakeSolver())
        if (warmed) runBlocking { scripts.current() }
        return StreamResolver(api, scripts = scripts, scriptWaitMs = UNHURRIED_MS)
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
    fun aFailedPremiumCheckIsAskedAgainAfterAShortWhile() = runBlocking {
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
        assertEquals(1, http.logoAsks())
        assertEquals(1, http.menuAsks())
        now = StreamResolver.PREMIUM_RETRY_MS + 1
        assertTrue(res.isPremium(session))
        assertEquals(2, http.logoAsks())
    }

    @Test
    fun aPremiumAnswerThatCantBeReadCountsAsAFailedCheck() = runBlocking {
        var now = 0L
        var broken = true
        val http = FakeHttp { req -> 200 to if (req.isPage()) page else if (broken) "<html>not JSON</html>" else premiumAnswer(true) }
        val api = InnerTube(http.client)
        val session = Session("SAPISID=abc123", visitorData = "VISITOR")
        val res = StreamResolver(api, clock = { now })
        assertFalse(res.isPremium(session))
        broken = false
        now = StreamResolver.PREMIUM_RETRY_MS - 1
        assertFalse(res.isPremium(session))
        assertEquals(1, http.logoAsks())
        assertEquals(1, http.menuAsks())
        now = StreamResolver.PREMIUM_RETRY_MS + 1
        assertTrue(res.isPremium(session))
        assertEquals(2, http.logoAsks())
    }

    @Test
    fun aPremiumAnswerIsNotSharedByAccountsInTheSameSlot() = runBlocking {
        var premium = true
        val http = FakeHttp { req -> 200 to if (req.isPage()) page else if (req.isMenu()) menuAnswer(offerLink) else premiumAnswer(premium) }
        val res = StreamResolver(InnerTube(http.client))
        assertTrue(res.isPremium(Session("SAPISID=a", visitorData = "V", user = "a")))
        premium = false
        assertFalse(res.isPremium(Session("SAPISID=b", visitorData = "V", user = "b")))
        assertEquals(2, http.logoAsks())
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
        val req = http.requests.single { it.url.encodedPath == "/youtubei/v1/browse" }
        assertEquals("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", req.url.toString())
        assertTrue(req.bodyText().contains("FEwhat_to_watch"))
    }

    @Test
    fun musicPremiumAloneIsPremium() {
        val http = checks(premiumAnswer(false), menuAnswer(membershipsLink, settingsLink))
        assertTrue(premium(http))
        val req = http.requests.single { it.isMenu() }
        assertEquals("music.youtube.com", req.url.host)
        assertTrue(req.header("Authorization")!!.startsWith("SAPISIDHASH"))
        assertTrue(req.bodyText().contains("WEB_REMIX"))
        assertTrue(req.bodyText().contains("\"hl\":\"en\""))
    }

    @Test
    fun theMenuSaysNoToAFreeAccountACountryWithoutTheOfferAndASignedOutAnswer() {
        val free = listOf(
            menuAnswer(offerLink, settingsLink),
            menuAnswer(offerLink, membershipsLink),
            menuAnswer(settingsLink),
            menuAnswer(membershipsLink, signedIn = false),
        )
        for (menu in free) assertFalse(premium(checks(premiumAnswer(false), menu)), menu)
    }

    @Test
    fun theMenusLinksAreToldByIdOrAddressToo() {
        fun says(vararg links: String) = AccountParse.musicPremium(InnerTube.json.parseToJsonElement(menuAnswer(*links)))
        assertEquals(true, says("""{"navigationEndpoint":{"urlEndpoint":{"url":"https://www.youtube.com/paid_memberships"}}}"""))
        assertEquals(false, says(membershipsLink, """{"navigationEndpoint":{"urlEndpoint":{"url":"https://music.youtube.com/music_premium"}}}"""))
        assertEquals(false, says(membershipsLink, """{"navigationEndpoint":{"browseEndpoint":{"browseId":"SPunlimited"}}}"""))
        assertNull(AccountParse.musicPremium(InnerTube.json.parseToJsonElement(premiumAnswer(true))))
    }

    @Test
    fun aCheckThatCantBeReadBesideANoIsAFailureNotANo() {
        assertFailsWith<java.io.IOException> { premium(checks(premiumAnswer(false), "{}")) }
        assertFailsWith<java.io.IOException> { premium(checks(premiumAnswer(false), "<html>not JSON</html>")) }
        assertFailsWith<java.io.IOException> { premium(checks(premiumAnswer(false), null)) }
        assertFailsWith<java.io.IOException> { premium(checks(null, menuAnswer(offerLink))) }
        assertFailsWith<java.io.IOException> { premium(checks(null, null)) }
        assertTrue(premium(checks(null, menuAnswer(membershipsLink))))
    }

    @Test
    fun anUnreadableMenuIsAskedAgainAfterAShortWhile() = runBlocking {
        var now = 0L
        var menu = "{}"
        val http = FakeHttp { req -> 200 to if (req.isPage()) page else if (req.isMenu()) menu else premiumAnswer(false) }
        val res = StreamResolver(InnerTube(http.client), clock = { now })
        assertFalse(res.isPremium(session))
        menu = menuAnswer(membershipsLink)
        now = StreamResolver.PREMIUM_RETRY_MS - 1
        assertFalse(res.isPremium(session))
        assertEquals(1, http.menuAsks())
        now = StreamResolver.PREMIUM_RETRY_MS + 1
        assertTrue(res.isPremium(session))
        assertEquals(2, http.menuAsks())
    }

    @Test
    fun aMenuThatFailsIsAskedOnlyOnce() = runBlocking {
        var now = 0L
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.isMenu() -> 503 to ""
                else -> 200 to premiumAnswer(false)
            }
        }
        val api = InnerTube(http.client)
        assertFailsWith<java.io.IOException> { api.isPremium(session) }
        assertEquals(1, http.menuAsks())
        val res = StreamResolver(api, clock = { now })
        assertFalse(res.isPremium(session))
        assertEquals(2, http.menuAsks())
        now = StreamResolver.PREMIUM_RETRY_MS - 1
        assertFalse(res.isPremium(session))
        assertEquals(2, http.menuAsks())
        now = StreamResolver.PREMIUM_RETRY_MS + 1
        assertFalse(res.isPremium(session))
        assertEquals(3, http.menuAsks())
    }

    @Test
    fun theMenuIsAskedForTheSessionsAccountSlotAndChannel() {
        val http = checks(premiumAnswer(false), menuAnswer(membershipsLink))
        val brand = Session("SAPISID=abc123", sessionIndex = 2, pageId = "1234", visitorData = "VISITOR")
        assertTrue(runBlocking { InnerTube(http.client).isPremium(brand) })
        val req = http.requests.single { it.isMenu() }
        assertEquals("2", req.header("X-Goog-AuthUser"))
        assertEquals("1234", req.header("X-Goog-PageId"))
    }

    @Test
    fun theLogosYesDoesNotWaitForTheMenu() {
        val release = CountDownLatch(1)
        val http = FakeHttp { req ->
            if (req.isPage()) return@FakeHttp 200 to page
            if (req.isMenu()) release.await(30, TimeUnit.SECONDS)
            200 to premiumAnswer(true)
        }
        val from = TimeSource.Monotonic.markNow()
        assertTrue(premium(http))
        assertTrue(from.elapsedNow() < 20_000.milliseconds)
        release.countDown()
    }

    @Test
    fun theLogoAndTheMenuAreAskedAtOnce() {
        val menuAsked = CountDownLatch(1)
        val logoSawIt = CountDownLatch(1)
        val together = AtomicBoolean()
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.isMenu() -> {
                    menuAsked.countDown()
                    // Not answered before the logo has seen it asked, so its yes can't come first.
                    logoSawIt.await(30, TimeUnit.SECONDS)
                    200 to menuAnswer(membershipsLink)
                }
                else -> {
                    // Asked one after the other, the menu would not come while this waits.
                    together.set(menuAsked.await(10, TimeUnit.SECONDS))
                    logoSawIt.countDown()
                    200 to premiumAnswer(false)
                }
            }
        }
        assertTrue(premium(http))
        assertTrue(together.get())
    }

    @Test
    fun premiumLiteIsNotPremium() {
        val lite = """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"YOUTUBE_PREMIUM_LOGO"},"tooltipText":{"runs":[{"text":"YouTube Premium Lite Home"}]}}}}}}"""
        assertFalse(premium(checks(lite, menuAnswer(offerLink, membershipsLink))))
    }

    @Test
    fun aWebPlayerStreamBelowTwoFiftySixIsDropped() = runBlocking {
        for (uploaded in listOf(false, true)) {
            val http = server(premium = true, webItags = intArrayOf(251, 140))
            val r = resolver(http).resolveFile("song1", Want.High, uploaded)
            assertEquals(251, r.stream.itag)
            assertEquals(if (uploaded) Source.TvSignedIn else Source.VisionOs, r.source)
            assertEquals(Want.Play, r.want)
            assertEquals(1, http.webPlayerAsks())
        }
    }

    @Test
    fun aRefusedFilePutsOtherSongsOnHlsForTenMinutes() = runBlocking {
        var now = 0L
        val player = """{"playabilityStatus":{"status":"OK"},"streamingData":{
            "hlsManifestUrl":"https://manifest.googlevideo.com/master.m3u8","adaptiveFormats":[${formats(251, 140)}]}}"""
        val master = "#EXTM3U\n#EXT-X-MEDIA:URI=\"https://manifest.googlevideo.com/234.m3u8\",TYPE=AUDIO,GROUP-ID=\"234\"\n"
        val media = "#EXTM3U\n#EXTINF:5.0,\nhttps://rr1.googlevideo.com/segment\n#EXT-X-ENDLIST\n"
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.encodedPath == "/youtubei/v1/player" -> 200 to player
                req.url.encodedPath == "/master.m3u8" -> 200 to master
                req.url.encodedPath == "/234.m3u8" -> 200 to media
                else -> 404 to ""
            }
        }
        val res = StreamResolver(InnerTube(http.client), clock = { now })
        suspend fun itag() = (res.resolve("song2") as Resolved.File).stream.itag
        assertEquals(251, itag(), "nothing refused yet")
        assertFalse(res.onHls)
        res.noteRefusal("song1", Source.VisionOs)
        now = StreamResolver.REFUSAL_KEPT_MS - 1
        assertTrue(res.onHls)
        assertTrue(res.resolve("song2") is Resolved.Hls)
        now = StreamResolver.REFUSAL_KEPT_MS
        assertFalse(res.onHls)
        assertEquals(251, itag())
        // Another refusal starts the ten minutes over.
        res.noteRefusal("song1", Source.VisionOs)
        now += StreamResolver.REFUSAL_KEPT_MS / 2
        res.noteRefusal("song3", Source.VisionOs)
        val latest = now
        now = latest + StreamResolver.REFUSAL_KEPT_MS - 1
        assertTrue(res.resolve("song2") is Resolved.Hls)
        now = latest + StreamResolver.REFUSAL_KEPT_MS
        assertEquals(251, itag())
    }

    @Test
    fun aSongCutOffSignedOutIsPlayedAsTheAccount() = runBlocking {
        val res = resolver(server(premium = false))
        assertEquals(Source.VisionOs, res.resolve("song1").source)
        assertTrue(res.noteRefusal("song1", Source.VisionOs))
        // The signed-in clients, which have Opus, before iOS Producer's AAC.
        val tv = res.resolve("song1") as Resolved.File
        assertEquals(Source.TvSignedIn, tv.source)
        assertTrue(tv.stream.opus)
        assertTrue(res.noteRefusal("song1", Source.TvSignedIn))
        assertFalse(res.noteRefusal("song1", Source.TvSignedIn), "known already")
        assertEquals(Source.TvCobaltSignedIn, res.resolve("song1").source)
        // Each client refuses it once at most: then there is nothing left to try.
        for (client in StreamResolver.SIGNED_IN_ORDER) res.noteRefusal("song1", client.source)
        assertEquals(Source.IosProducer, res.resolve("song1").source)
        assertTrue(res.noteRefusal("song1", Source.IosProducer))
        assertFailsWith<java.io.IOException> { res.resolve("song1") }
        assertEquals(Source.VisionOs, res.resolve("song2").source)
    }

    /** A resolver asked for High whose player script is prepared only once [gate] is done. */
    private fun slow(
        http: FakeHttp,
        gate: CompletableDeferred<Unit>,
        waitMs: Long,
        log: (String) -> Unit = {},
        scripts: PlayerScript = PlayerScript(http.client, FakeSolver(gate)),
        timer: TimeSource = TimeSource.Monotonic,
    ): StreamResolver {
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val res = StreamResolver(api, scripts = scripts, log = log, scriptWaitMs = waitMs, timer = timer)
        res.wantNow = { Want.High }
        return res
    }

    private fun FakeHttp.scriptAsks() = requests.count { it.url.toString() == PlayerScript.IFRAME_API }

    @Test
    fun aSongWaitsForAPlayerScriptThatIsReadyInTime() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val res = slow(server(premium = true), gate, waitMs = 30_000)
        launch {
            delay(50)
            gate.complete(Unit)
        }
        val r = res.resolve("song1") as Resolved.File
        assertEquals(774, r.stream.itag)
        assertFalse(r.provisional)
    }

    @Test
    fun aSongThatCantWaitPlaysStandardAndALaterOneIsHigh() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val said = mutableListOf<String>()
        val http = server(premium = true)
        val scripts = PlayerScript(http.client, FakeSolver(gate))
        val res = slow(http, gate, waitMs = 2_000, log = { said += it }, scripts = scripts)
        // Premium is answered already, so only the script is short of time, on any machine.
        assertTrue(res.isPremium(session))
        val first = res.resolve("song1") as Resolved.File
        assertEquals(251, first.stream.itag)
        assertTrue(first.provisional)
        assertEquals(listOf("song1: standard quality instead of High: script not ready"), said)
        // The warm-up was not cancelled by the wait that was given up.
        gate.complete(Unit)
        withTimeout(20_000) { while (!scripts.ready) delay(10) }
        val next = res.resolve("song2") as Resolved.File
        assertEquals(774, next.stream.itag)
        assertEquals(1, http.scriptAsks())
    }

    /** As [server], with each Premium check answered only after [hold]. */
    private fun held(premium: Boolean, hold: () -> Unit): FakeHttp {
        val server = server(premium)
        return FakeHttp { req ->
            if (req.url.encodedPath == "/youtubei/v1/browse" || req.isMenu()) hold()
            server.answer(req)
        }
    }

    @Test
    fun aHangingPremiumCheckIsGivenUpOnAndALaterSongIsHigh() = runBlocking {
        val answered = CountDownLatch(1)
        val said = mutableListOf<String>()
        val http = held(premium = true) { answered.await(30, TimeUnit.SECONDS) }
        val scripts = PlayerScript(http.client, FakeSolver())
        val res = slow(http, CompletableDeferred(Unit), waitMs = 2_000, log = { said += it }, scripts = scripts)
        val first = res.resolve("song1") as Resolved.File
        assertEquals(251, first.stream.itag)
        assertTrue(first.provisional)
        assertEquals(listOf("song1: standard quality instead of High: Premium check not answered yet"), said)
        answered.countDown()
        // The next song comes once both are there, however long the machine takes.
        assertTrue(res.isPremium(session))
        scripts.current()
        assertEquals(774, (res.resolve("song2") as Resolved.File).stream.itag)
        assertEquals(1, http.logoAsks(), "the check that was given up on was not made again")
    }

    @Test
    fun thePremiumCheckAndThePlayerScriptShareOneWait() = runBlocking {
        val said = mutableListOf<String>()
        // A clock of its own: the Premium check takes up the whole wait by it, and no real time.
        val time = TestTimeSource()
        val waiting = CountDownLatch(1)
        val timer = object : TimeSource {
            override fun markNow(): TimeMark = time.markNow().also { waiting.countDown() }
        }
        val http = held(premium = true) {
            waiting.await(30, TimeUnit.SECONDS)
            synchronized(time) { time += 60.seconds }
        }
        val res = slow(http, CompletableDeferred(), waitMs = 60_000, log = { said += it }, timer = timer)
        // With a wait of its own the script would be waited for 60 s.
        assertEquals(251, (withTimeout(20_000) { res.resolve("song1") } as Resolved.File).stream.itag)
        assertEquals(listOf("song1: standard quality instead of High: script not ready"), said)
    }

    @Test
    fun aSongVisionOsRefusedDoesNotWaitLongForTheTvs() = runBlocking {
        val http = server(premium = false)
        val res = slow(http, CompletableDeferred(), waitMs = 500)
        res.noteRefusal("song1", Source.VisionOs)
        val r = withTimeout(20_000) { res.resolve("song1") }
        assertEquals(Source.VisionOsSignedIn, r.source)
        assertTrue(http.requests.none { it.header("User-Agent") == PlayerClient.TV_SAMSUNG_UA })
    }

    @Test
    fun aSongVisionOsRefusedAsksTheTvFirstWithTheScriptReady() = runBlocking {
        val res = resolver(server(premium = false))
        res.noteRefusal("song1", Source.VisionOs)
        assertEquals(Source.TvSignedIn, res.resolve("song1").source)
    }

    /** Only the Samsung TV plays; everything else answers [otherwise]. */
    private fun tvOnly(otherwise: String) = FakeHttp { req ->
        when {
            req.isPage() -> 200 to page
            req.url.toString() == PlayerScript.IFRAME_API -> 200 to fixture("iframe_api.js")
            req.url.encodedPath.endsWith("player_script.js") || req.url.encodedPath.endsWith("tv-player-ias.js") -> 200 to fixture("player_script.js")
            req.url.encodedPath != "/youtubei/v1/player" -> 404 to ""
            req.header("User-Agent") == PlayerClient.TV_SAMSUNG_UA -> 200 to playerAnswer(251)
            else -> 200 to """{"playabilityStatus":{"status":"$otherwise","reason":"no"}}"""
        }
    }

    @Test
    fun whereOnlyTheTvPlaysItTheScriptIsStillWaitedFor() = runBlocking {
        // Refused by visionOS lately, or saying now that it needs an account.
        for (refused in listOf(true, false)) {
            val gate = CompletableDeferred<Unit>()
            val res = slow(tvOnly(if (refused) "UNPLAYABLE" else "LOGIN_REQUIRED"), gate, waitMs = 0)
            res.wantNow = { Want.Play }
            if (refused) res.noteRefusal("song1", Source.VisionOs)
            launch {
                delay(300)
                gate.complete(Unit)
            }
            assertEquals(Source.TvSignedIn, res.resolve("song1").source)
        }
    }

    @Test
    fun aWebPlayerThatTimesOutOrFailsForNowIsAskedForAgain() = runBlocking {
        val server = server(premium = true)
        var web: () -> Pair<Int, String> = { 503 to "" }
        val res = resolver(FakeHttp { req -> if (req.header("User-Agent") == PlayerClient.WEB_UA) web() else server.answer(req) })
        res.wantNow = { Want.High }
        assertTrue(res.resolve("song1").provisional, "a server's error")
        web = { throw InterruptedIOException("timeout") }
        assertTrue(res.resolve("song1").provisional, "a timeout")
        web = { 200 to """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}""" }
        assertFalse(res.resolve("song1").provisional, "turned down")
        web = { 200 to playerAnswer(251, 140) }
        assertFalse(res.resolve("song1").provisional, "nothing at 256 kbps")
    }

    @Test
    fun aWebPlayerTheNetworkLosesIsAskedForAgain() = runBlocking {
        val server = server(premium = true)
        var web: () -> Pair<Int, String> = { throw UnknownHostException("music.youtube.com") }
        val res = resolver(FakeHttp { req -> if (req.header("User-Agent") == PlayerClient.WEB_UA) web() else server.answer(req) })
        res.wantNow = { Want.High }
        assertTrue(res.resolve("song1").provisional, "an unknown host")
        web = { throw IOException("unexpected end of stream") }
        assertTrue(res.resolve("song1").provisional, "a dropped connection")
        web = { 403 to "" }
        assertFalse(res.resolve("song1").provisional, "a request turned down")
        web = { 200 to playerAnswer() }
        assertFalse(res.resolve("song1").provisional, "no format")
    }

    @Test
    fun aWebStreamTheScriptCantSolveIsNotAskedForAgain() = runBlocking {
        val http = server(premium = true)
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val solver = object : ChallengeSolver by FakeSolver() {
            override suspend fun solve(playerId: String, n: String?, sig: String?): Solved = throw IOException("player script: no")
        }
        val scripts = PlayerScript(http.client, solver)
        scripts.current()
        val res = StreamResolver(api, scripts = scripts, scriptWaitMs = UNHURRIED_MS)
        res.wantNow = { Want.High }
        val r = res.resolve("song1") as Resolved.File
        assertEquals(251, r.stream.itag)
        assertFalse(r.provisional)
        assertEquals(1, http.webPlayerAsks())
    }

    @Test
    fun aWebPlayerAskedTooOftenOrRefusedLatelyIsAskedForAgain() = runBlocking {
        val server = server(premium = true)
        val res = resolver(FakeHttp { req -> if (req.header("User-Agent") == PlayerClient.WEB_UA) 429 to "" else server.answer(req) })
        res.wantNow = { Want.High }
        assertTrue(res.resolve("song1").provisional, "asked too often")
        res.noteRefusal("song2", Source.WebMusicSignedIn)
        assertTrue(res.resolve("song2").provisional, "refused for ten minutes")
    }

    @Test
    fun premiumOnlySaidByHandNeverGetsTheWebPlayersStandardFile() = runBlocking {
        val res = resolver(server(premium = true, webItags = intArrayOf(251, 140)))
        res.premiumByHand = { true }
        res.noteRefusal("song1", Source.VisionOs)
        assertEquals(Source.TvSignedIn, res.resolveFile("song1", Want.High).source)
    }

    /** As [server], with visionOS answering [status]. */
    private fun visionOsSays(status: String, web: String? = null): FakeHttp {
        val server = server(premium = true)
        return FakeHttp { req ->
            when (req.header("User-Agent")) {
                PlayerClient.VISIONOS_UA -> 200 to """{"playabilityStatus":{"status":"$status","reason":"no"}}"""
                PlayerClient.WEB_UA -> web?.let { 200 to it } ?: server.answer(req)
                else -> server.answer(req)
            }
        }
    }

    @Test
    fun aSongOnlyTheAccountPlaysWaitsForHighWhenItWasOnlyNotReady() = runBlocking {
        for (status in listOf("LOGIN_REQUIRED", "UNPLAYABLE")) {
            val gate = CompletableDeferred<Unit>()
            val res = slow(visionOsSays(status), gate, waitMs = 0)
            launch {
                delay(200)
                gate.complete(Unit)
            }
            val r = res.resolve("song1") as Resolved.File
            assertEquals(774, r.stream.itag, status)
            assertEquals(Source.WebMusicSignedIn, r.source)
            assertFalse(r.provisional)
        }
    }

    @Test
    fun aSongOnlyTheAccountPlaysAsksForHighOnceWhenTurnedDown() = runBlocking {
        val http = visionOsSays("LOGIN_REQUIRED", web = """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}""")
        val res = resolver(http)
        res.wantNow = { Want.High }
        assertEquals(Source.TvSignedIn, res.resolve("song1").source)
        assertEquals(1, http.webPlayerAsks())
    }

    @Test
    fun anUploadDoesNotWaitLongForThePremiumCheck() = runBlocking {
        val answered = CountDownLatch(1)
        val res = slow(held(premium = true) { answered.await(30, TimeUnit.SECONDS) }, CompletableDeferred(Unit), waitMs = 500)
        val r = withTimeout(20_000) { res.resolve("up", uploaded = true) } as Resolved.File
        assertEquals(Source.TvSignedIn, r.source)
        assertTrue(r.provisional)
        answered.countDown()
    }

    /** visionOS refused song1: the TVs time out, iOS Producer plays it when [ios] is true, the web players always do. */
    private fun refusedPath(tvTimesOut: Boolean, ios: Boolean): Pair<FakeHttp, StreamResolver> {
        val server = server(premium = false)
        val no = """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}"""
        val http = FakeHttp { req ->
            val ua = req.header("User-Agent")
            when {
                req.url.encodedPath != "/youtubei/v1/player" -> server.answer(req)
                ua == PlayerClient.TV_SAMSUNG_UA && tvTimesOut -> throw InterruptedIOException("timeout")
                ua == PlayerClient.IOS_PRODUCER_UA && req.header("Cookie") == null && ios -> 200 to playerAnswer(140)
                ua == PlayerClient.WEB_EMBEDDED_UA -> 200 to playerAnswer(251)
                else -> 200 to no
            }
        }
        val res = resolver(http)
        res.noteRefusal("song1", Source.VisionOs)
        return http to res
    }

    private fun FakeHttp.asksAs(ua: String) = requests.count { it.header("User-Agent") == ua }

    @Test
    fun aRefusedSongGoesToIosProducerAfterTheFirstTimeout() = runBlocking {
        val (http, res) = refusedPath(tvTimesOut = true, ios = true)
        assertEquals(Source.IosProducer, res.resolve("song1").source)
        assertEquals(1, http.asksAs(PlayerClient.TV_SAMSUNG_UA))
        assertEquals(0, http.asksAs(PlayerClient.TV_COBALT_UA))
        assertEquals(0, http.asksAs(PlayerClient.WEB_EMBEDDED_UA))
    }

    @Test
    fun aDownloadOfARefusedSongAsksOnAfterATimeout() = runBlocking {
        val (http, res) = refusedPath(tvTimesOut = true, ios = true)
        assertEquals(Source.IosProducer, res.resolveFile("song1", Want.Play).source)
        assertEquals(1, http.asksAs(PlayerClient.TV_COBALT_UA))
    }

    @Test
    fun withoutPremiumTheWebPlayersComeAfterIosProducer() = runBlocking {
        val (http, res) = refusedPath(tvTimesOut = false, ios = true)
        assertEquals(Source.IosProducer, res.resolve("song1").source)
        assertEquals(0, http.asksAs(PlayerClient.WEB_EMBEDDED_UA))
        val (_, without) = refusedPath(tvTimesOut = false, ios = false)
        assertEquals(Source.WebEmbeddedSignedIn, without.resolve("song1").source)
    }

    @Test
    fun aPlayerScriptThatFailedIsWarmedUpAgain() = runBlocking {
        var now = 0L
        var down = true
        val server = server(premium = true)
        val http = FakeHttp { req -> if (down && req.url.toString() == PlayerScript.IFRAME_API) 500 to "" else server.answer(req) }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val res = StreamResolver(api, scripts = PlayerScript(http.client, FakeSolver()) { now }, scriptWaitMs = 30_000)
        res.wantNow = { Want.High }
        assertTrue(res.resolve("song1").provisional)
        down = false
        now = PlayerScript.VERSION_RETRY_MS + 1
        assertEquals(774, (res.resolve("song2") as Resolved.File).stream.itag)
        assertEquals(2, http.scriptAsks())
    }

    @Test
    fun aStalePlayerIsUsedAtOnceAndCheckedInTheBackground() = runBlocking {
        var now = 0L
        val held = CountDownLatch(1)
        val server = server(premium = true)
        var hold = false
        val http = FakeHttp { req ->
            if (hold && req.url.toString() == PlayerScript.IFRAME_API) held.await(30, TimeUnit.SECONDS)
            server.answer(req)
        }
        val api = InnerTube(http.client)
        api.account = Session("SAPISID=abc123", visitorData = "VISITOR")
        val scripts = PlayerScript(http.client, FakeSolver()) { now }
        scripts.current()
        val res = StreamResolver(api, scripts = scripts, scriptWaitMs = UNHURRIED_MS)
        res.wantNow = { Want.High }
        hold = true
        now = PlayerScript.CHECK_EVERY_MS + 1
        val r = withTimeout(20_000) { res.resolve("song1") } as Resolved.File
        assertEquals(774, r.stream.itag)
        held.countDown()
        withTimeout(20_000) { while (scripts.stale) delay(10) }
        assertEquals(2, http.scriptAsks())
    }

    @Test
    fun aCancelledSongLeavesTheWarmUpRunning() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val http = server(premium = true)
        val res = slow(http, gate, waitMs = 30_000)
        val song = launch { res.resolve("song1") }
        withTimeout(20_000) { while (http.scriptAsks() == 0) delay(10) }
        song.cancelAndJoin()
        gate.complete(Unit)
        assertEquals(774, (res.resolve("song2") as Resolved.File).stream.itag)
        assertEquals(1, http.scriptAsks())
    }

    @Test
    fun aCancelledSongLeavesThePremiumCheckRunning() = runBlocking {
        val answered = CountDownLatch(1)
        val http = held(premium = true) { answered.await(30, TimeUnit.SECONDS) }
        val res = slow(http, CompletableDeferred(Unit), waitMs = 30_000)
        val song = launch { res.resolve("song1") }
        withTimeout(20_000) { while (http.logoAsks() == 0) delay(10) }
        song.cancelAndJoin()
        answered.countDown()
        assertEquals(774, (res.resolve("song2") as Resolved.File).stream.itag)
        assertEquals(1, http.logoAsks())
    }

    @Test
    fun aDownloadWaitsForThePlayerScriptHoweverLongItTakes() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val res = slow(server(premium = true), gate, waitMs = 0)
        launch {
            delay(100)
            gate.complete(Unit)
        }
        assertEquals(774, res.resolveFile("song1", Want.High).stream.itag)
    }

    @Test
    fun withoutPremiumThePlayerScriptIsNeitherWaitedForNorFetched() = runBlocking {
        val said = mutableListOf<String>()
        val http = server(premium = false)
        val res = slow(http, CompletableDeferred(), waitMs = 30_000, log = { said += it })
        res.warmHigh()
        val r = res.resolve("song1") as Resolved.File
        assertEquals(251, r.stream.itag)
        assertFalse(r.provisional)
        assertEquals(251, res.resolveFile("song2", Want.High).stream.itag)
        assertEquals(0, http.scriptAsks())
        assertEquals("song1: standard quality instead of High: not Premium", said.first())
    }

    @Test
    fun aSongWithPremiumUnknownIsAskedForAgain() = runBlocking {
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.encodedPath == "/youtubei/v1/player" -> 200 to playerAnswer(251, 140)
                else -> 500 to ""
            }
        }
        val res = resolver(http, warmed = false)
        res.wantNow = { Want.High }
        assertTrue(res.resolve("song1").provisional)
        assertTrue(res.mayHavePremium(), "not said not to")
    }

    @Test
    fun theSwitchCountsAsPremiumWithoutAsking() = runBlocking {
        val http = server(premium = false)
        val res = resolver(http)
        res.premiumByHand = { true }
        assertEquals(774, res.resolveFile("song1", Want.High).stream.itag)
        assertEquals(0, http.logoAsks())
        // Signed out there is no account for it to be about.
        val out = resolver(server(premium = false), signedIn = false)
        out.premiumByHand = { true }
        assertFalse(out.mayHavePremium())
        assertEquals(251, out.resolveFile("song1", Want.High).stream.itag)
    }

    @Test
    fun anAccountMayHavePremiumUntilItIsSaidNotTo() = runBlocking {
        assertFalse(resolver(server(premium = true), signedIn = false).mayHavePremium())
        val res = resolver(server(premium = false))
        assertTrue(res.mayHavePremium())
        res.resolveFile("song1", Want.High)
        assertFalse(res.mayHavePremium())
    }

    @Test
    fun whereVisionOsIsOutTheWebPlayersOpusIsTakenOverAac() = runBlocking {
        val res = resolver(server(premium = true, webItags = intArrayOf(251, 140)))
        res.noteRefusal("song1", Source.VisionOs)
        // Refused itself, and another song while songs are on HLS.
        for (id in listOf("song1", "song2")) {
            val r = res.resolveFile(id, Want.High)
            assertEquals(Source.WebMusicSignedIn, r.source)
            assertEquals(251, r.stream.itag)
            assertEquals(Want.Play, r.want, "not kept as a 256 kbps file")
        }
    }

    @Test
    fun aSongCutOffSignedOutHasNowhereElseToGoWithoutAnAccount() = runBlocking {
        val http = server(premium = false)
        val res = resolver(http, signedIn = false)
        res.noteRefusal("song1", Source.VisionOs)
        res.noteRefusal("song1", Source.IosProducer)
        assertFailsWith<java.io.IOException> { res.resolve("song1") }
        assertTrue(http.requests.none { it.url.encodedPath == "/youtubei/v1/player" && it.header("Cookie") != null })
    }

    @Test
    fun aSongOnlyIosProducerPlaysIsNotAskedForAgainOnceCutOff() = runBlocking {
        val http = FakeHttp { req ->
            when {
                req.isPage() -> 200 to page
                req.url.encodedPath != "/youtubei/v1/player" -> 404 to ""
                req.header("User-Agent") == PlayerClient.IOS_PRODUCER_UA -> 200 to playerAnswer(140)
                else -> 200 to """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"no"}}"""
            }
        }
        val res = resolver(http, signedIn = false, warmed = false)
        assertEquals(Source.IosProducer, res.resolve("song1").source)
        assertTrue(res.noteRefusal("song1", Source.IosProducer))
        assertFailsWith<Refused> { res.resolve("song1") }
        assertEquals(1, http.requests.count { it.header("User-Agent") == PlayerClient.IOS_PRODUCER_UA })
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
