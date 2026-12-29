package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Premium check's two requests once one of them is of no more use, and what is remembered of it. */
class PremiumCheckTest {
    private val logo = "/youtubei/v1/browse"
    private val menu = "/youtubei/v1/account/account_menu"
    private val pagePath = "/"

    private val page = """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""

    private fun logoAnswer(premium: Boolean) =
        """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"${if (premium) "YOUTUBE_PREMIUM_LOGO" else "YOUTUBE_LOGO"}"}}}}}}"""

    private fun menuAnswer(premium: Boolean): String {
        val link = if (premium) "SPmemberships" else "SPunlimited"
        return """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{}},"sections":[{"multiPageMenuSectionRenderer":{"items":[
            {"compactLinkRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"$link"}}}}]}}]}}}}]}"""
    }

    private val session = Session("SAPISID=abc123", visitorData = "VISITOR")

    /**
     * The requests for the paths in [hangs] get their headers and then a body that only a cancel
     * ends; the others are answered once every one of those is being read.
     */
    private inner class Hanging(private val hangs: Set<String>) {
        val reading = CountDownLatch(hangs.size)

        /** For each body that was left: whether the request was cancelled. */
        val cut = CopyOnWriteArrayList<Boolean>()
        private val cancelled = ConcurrentHashMap<Call, CountDownLatch>()
        val paths = CopyOnWriteArrayList<String>()

        private fun cancelledOf(call: Call) = cancelled.getOrPut(call) { CountDownLatch(1) }

        private fun endless(call: Call): ResponseBody = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                reading.countDown()
                // Ends here without a cancel only so that a failing test ends.
                cut += cancelledOf(call).await(10, TimeUnit.SECONDS)
                throw IOException("cut off")
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() = Unit
        }.buffer().asResponseBody()

        val client: OkHttpClient = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) = cancelledOf(call).countDown()
            })
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val first = path !in paths
                paths += path
                val body = if (path in hangs && first) {
                    endless(chain.call())
                } else {
                    if (path != pagePath) reading.await(10, TimeUnit.SECONDS)
                    val text = when (path) {
                        logo -> logoAnswer(true)
                        menu -> menuAnswer(true)
                        else -> page
                    }
                    text.toResponseBody("text/plain".toMediaType())
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body(body).build()
            }
            .build()
    }

    // On threads of its own: a body is read on the thread that asked.
    private fun yesBeside(hanging: String) = runBlocking(Dispatchers.IO) {
        val http = Hanging(setOf(hanging))
        val api = InnerTube(http.client)
        assertTrue(api.isPremium(session))
        assertEquals(listOf(true), http.cut.toList())
    }

    @Test
    fun theLogosYesCutsOffTheMenuBeingRead() = yesBeside(menu)

    @Test
    fun theMenusYesCutsOffTheLogoBeingRead() = yesBeside(logo)

    @Test
    fun aYesCutsOffThePageTheMenuWaitsForAndItIsReadAgainAtOnce() = runBlocking(Dispatchers.IO) {
        val http = Hanging(setOf(pagePath))
        val api = InnerTube(http.client)
        assertTrue(api.isPremium(session))
        assertEquals(listOf(true), http.cut.toList())
        // A cancel is no failure of the network, which would be waited out.
        assertEquals("VIS", api.visitorData())
        assertEquals(2, http.paths.count { it == pagePath })
    }

    @Test
    fun aCancelFromOutsideCutsOffBoth() = runBlocking(Dispatchers.IO) {
        val http = Hanging(setOf(logo, menu))
        val api = InnerTube(http.client)
        val asking = launch { api.isPremium(session) }
        assertTrue(http.reading.await(10, TimeUnit.SECONDS))
        asking.cancelAndJoin()
        assertEquals(listOf(true, true), http.cut.toList())
    }

    /** A Premium check that answers 404 until it [works], and then not before [gate] opens. */
    private inner class Checks(scriptWaitMs: Long = 600_000, restricted: Boolean = false) {
        var now = 0L
        @Volatile var works = false
        @Volatile var gate = CountDownLatch(1)

        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val check = path == logo || path == menu
            if (check && works) gate.await(30, TimeUnit.SECONDS)
            val itag = if (request.header("User-Agent") == PlayerClient.WEB_UA) 774 else 251
            val text = when {
                request.url.toString() == PlayerScript.IFRAME_API -> "player\\/abcdef12\\/"
                path.startsWith("/s/player/") -> "signatureTimestamp:20000"
                path == logo -> logoAnswer(true)
                path == menu -> menuAnswer(true)
                path == "/youtubei/v1/player" && restricted && request.header("User-Agent") == PlayerClient.VISIONOS_UA ->
                    """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm your age"}}"""
                path == "/youtubei/v1/player" -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":$itag,"mimeType":"audio/webm",
                    "contentLength":"4000","approxDurationMs":"200000","url":"https://rr1.googlevideo.com/videoplayback?itag=$itag"}]}}"""
                else -> page
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (check && !works) 404 else 200).message("")
                .body(text.toResponseBody("text/plain".toMediaType())).build()
        }.build()
        private val scripts = PlayerScript(client, object : ChallengeSolver {
            override suspend fun prepared(playerId: String): Int? = null
            override suspend fun prepare(playerId: String, source: String, sts: Int) {}
            override suspend fun solve(playerId: String, n: String?, sig: String?) = Solved(n, sig)
        })
        init {
            runBlocking { scripts.current() }
        }

        // A wait far longer than the test gives itself.
        val resolver = StreamResolver(InnerTube(client).also { it.account = session }, clock = { now }, scripts = scripts, scriptWaitMs = scriptWaitMs)
            .also { it.wantNow = { Want.High } }

        /** The check works from here on, asked anew, and answers only once [song] has run up to its wait. */
        suspend fun askedAsTheCheckComesBack(song: String): Int = coroutineScope {
            now += StreamResolver.PREMIUM_RETRY_MS + 1
            works = true
            val asked = async(start = CoroutineStart.UNDISPATCHED) { resolver.resolve(song) }
            gate.countDown()
            (asked.await() as Resolved.File).stream.itag
        }
    }

    @Test
    fun whileTheCheckFailsASongsFirstAskDoesNotWaitButTheNextDoes() = runBlocking {
        val checks = Checks()
        assertFalse(checks.resolver.isPremium(session))
        checks.now = StreamResolver.PREMIUM_RETRY_MS + 1
        checks.works = true
        val first = withTimeout(20_000) { checks.resolver.resolve("song1") } as Resolved.File
        assertEquals(251, first.stream.itag)
        assertTrue(first.provisional)
        assertEquals(774, checks.askedAsTheCheckComesBack("song1"))
    }

    @Test
    fun aSongThatWaitedForAFailedCheckWaitsAgain() = runBlocking {
        val checks = Checks()
        assertEquals(251, (checks.resolver.resolve("song1") as Resolved.File).stream.itag)
        assertEquals(774, checks.askedAsTheCheckComesBack("song1"))
    }

    @Test
    fun aSongWhoseCheckWasNotAnsweredInTimeWaitsAgain() = runBlocking {
        // No time at all is waited, so the check held at the gate is not answered in time.
        val checks = Checks(scriptWaitMs = 0)
        checks.works = true
        assertEquals(251, (checks.resolver.resolve("song1") as Resolved.File).stream.itag)
        // It comes to nothing.
        checks.works = false
        checks.gate.countDown()
        assertFalse(checks.resolver.isPremium(session))
        checks.gate = CountDownLatch(1)
        // From here on a wait is far longer than the test gives itself.
        StreamResolver::class.java.getDeclaredField("scriptWaitMs").apply { isAccessible = true }.setLong(checks.resolver, 600_000)
        assertEquals(774, checks.askedAsTheCheckComesBack("song1"))
    }

    @Test
    fun aSongOnlyTheAccountPlaysDoesNotSitThroughACheckThatKeepsHanging() = runBlocking {
        val checks = Checks(restricted = true)
        assertFalse(checks.resolver.isPremium(session))
        checks.now = StreamResolver.PREMIUM_RETRY_MS + 1
        checks.works = true
        // The gate stays shut: the check is still hanging when the song is had.
        val found = withTimeout(20_000) { checks.resolver.resolve("song1") } as Resolved.File
        assertEquals(251, found.stream.itag)
        assertTrue(found.provisional, "asked for again when lined up")
        checks.gate.countDown()
    }

    @Test
    fun withPremiumKnownASongsFirstAskWaitsThoughTheCheckFailedLately() = runBlocking {
        val checks = Checks()
        checks.resolver.premiumKnown = { true }
        assertFalse(checks.resolver.isPremium(session))
        // Known from before is no answer: a failed check still gives the standard file.
        assertEquals(251, (checks.resolver.resolve("song1") as Resolved.File).stream.itag)
        assertEquals(774, checks.askedAsTheCheckComesBack("song2"))
    }

    /** Both requests say [premium], as it is when they are made; a no waits for [gate]. */
    private inner class Account {
        @Volatile var premium = false
        val gate = CountDownLatch(1)
        val asked = CountDownLatch(2)

        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val says = premium
            if (!says && path != pagePath) {
                asked.countDown()
                gate.await(10, TimeUnit.SECONDS)
            }
            val text = when (path) {
                logo -> logoAnswer(says)
                menu -> menuAnswer(says)
                else -> page
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(text.toResponseBody("text/plain".toMediaType())).build()
        }.build()

        val resolver = StreamResolver(InnerTube(client).also { it.account = session }, clock = { 0L })
    }

    @Test
    fun aForgottenNoIsAskedAgain() = runBlocking {
        val account = Account().apply { gate.countDown() }
        assertFalse(account.resolver.isPremium(session))
        account.premium = true
        assertFalse(account.resolver.isPremium(session), "kept")
        account.resolver.forgetPremium()
        assertTrue(account.resolver.mayHavePremium())
        assertTrue(account.resolver.isPremium(session))
    }

    @Test
    fun aNoThatComesAfterItWasForgottenIsNotFiled() = runBlocking {
        val account = Account()
        val before = async(Dispatchers.IO) { account.resolver.isPremium(session) }
        assertTrue(account.asked.await(10, TimeUnit.SECONDS))
        account.premium = true
        account.resolver.forgetPremium()
        // Not the check under way: a new one.
        assertTrue(account.resolver.isPremium(session))
        account.gate.countDown()
        assertFalse(before.await())
        assertTrue(account.resolver.mayHavePremium())
        assertTrue(account.resolver.isPremium(session))
    }
}
