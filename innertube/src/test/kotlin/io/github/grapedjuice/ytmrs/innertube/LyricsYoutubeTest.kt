package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import okhttp3.Interceptor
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** YouTube Music's own lyrics: the Lyrics tab as the website and as the mobile app get it. */
class LyricsYoutubeTest {
    private fun json(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

    private fun cue(text: String, start: Any, end: Any) =
        """{"lyricLine":"$text","cueRange":{"startTimeMilliseconds":"$start","endTimeMilliseconds":"$end"}}"""

    /** The tab as the mobile app gets it. */
    private fun tab(vararg lines: String) =
        """{"contents":{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"timedLyricsModel":{"lyricsData":{"timedLyricsData":[${lines.joinToString(",")}]}}}}}}}}}"""

    /** Each line's start, length and text; a break has a note for one. */
    private fun lines(l: Lyrics?) = l?.lines?.map { Triple(it.startMs, it.endMs - it.startMs, if (it.instrumental) "♪" else it.text) }

    @Test
    fun aSongsLinesHaveTheirTimes() {
        val l = LyricsYoutube.synced(
            json(tab(cue("♪", 0, 18_870), cue("One", 18_870, 22_850), cue(" Two ", 22_850, 27_060), cue("♪", 27_060, 30_000), cue("Three", 30_000, 34_000))), 60_000,
        )!!
        assertEquals(LyricsProvider.YoutubeSynced to LyricsSync.Line, l.provider to l.sync)
        // A note is a stretch nobody sings over: a long one is a break.
        assertEquals(
            listOf(Triple(0, 18_870, "♪"), Triple(18_870, 3_980, "One"), Triple(22_850, 4_210, "Two"), Triple(30_000, 4_000, "Three"), Triple(34_000, 26_000, "♪")),
            lines(l),
        )
        assertEquals(
            listOf(Triple(0, 8_000, "♪"), Triple(8_000, 2_000, "Hi"), Triple(10_000, 10_000, "♪"), Triple(20_000, 2_000, "Yo"), Triple(22_000, 38_000, "♪")),
            lines(LyricsYoutube.synced(json(tab(cue("Hi", 8_000, 10_000), cue("♪", 10_000, 20_000), cue("Yo", 20_000, 22_000))), 60_000)),
        )
    }

    @Test
    fun linesWithoutTimesAreNotTimedLyrics() {
        // A music video's mostly come without.
        assertNull(LyricsYoutube.synced(json(tab("""{"lyricLine":"One"}""", """{"lyricLine":"Two"}""")), 60_000))
        // One is enough, whichever part of it is missing.
        for (bad in listOf(
            """{"lyricLine":"Two","cueRange":{"endTimeMilliseconds":"3000"}}""",
            """{"lyricLine":"Two","cueRange":{"startTimeMilliseconds":"2000"}}""",
            """{"cueRange":{"startTimeMilliseconds":"2000","endTimeMilliseconds":"3000"}}""",
            cue("Two", "soon", 3000),
        )) assertNull(LyricsYoutube.synced(json(tab(cue("One", 1000, 2000), bad)), 60_000), bad)
        // No tab for the mobile app at all, and one of nothing but notes.
        for (none in listOf("null", "{}", tab(), tab(cue("♪", 0, 60_000)))) assertNull(LyricsYoutube.synced(json(none), 60_000), none)
        assertNull(LyricsYoutube.synced(null, 60_000))
    }

    @Test
    fun timesPastTheSongsEndAreAnotherVersions() {
        val tab = json(tab(cue("One", 1000, 4000), cue("Two", 170_500, 174_400)))
        assertNull(LyricsYoutube.synced(tab, 156_000))
        // The length is in whole seconds, and 0 when it isn't known.
        for (songMs in listOf(170_000, 0)) assertNotNull(LyricsYoutube.synced(tab, songMs), "$songMs")
        assertNull(LyricsYoutube.synced(json(tab(cue("One", 1000, 4000), cue("Two", 61_000, 62_000))), 60_000))
        assertNotNull(LyricsYoutube.synced(json(tab(cue("One", 1000, 4000), cue("Two", 60_999, 62_000))), 60_000))
    }

    @Test
    fun theWebsitesPageIsPlainTextWithItsSource() {
        val l = LyricsYoutube.plain(json(PAGE))!!
        assertEquals(LyricsProvider.YoutubePlain to LyricsSync.None, l.provider to l.sync)
        assertEquals(listOf("One", "Two"), l.lines.map { it.text })
        assertEquals("Source: Somebody", l.source)
        assertNull(LyricsYoutube.plain(json("{}")))
    }

    // ------------------------------------------------------------------ asked for

    /** Answers every request itself, only YouTube Music with something: nothing here reaches the network. */
    private class Net(val page: Pair<Int, String>, val mobile: Pair<Int, String>, val next: Pair<Int, String> = 200 to NEXT) : Interceptor {
        val asked: MutableList<Request> = Collections.synchronizedList(ArrayList())

        override fun intercept(chain: Interceptor.Chain): Response {
            val r = chain.request()
            val (code, body) = when {
                r.url.host == "proxy.test" -> 200 to "event: done\ndata: {}\n\n"
                r.url.host == "lrclib.test" -> 200 to "[]"
                r.url.host != "music.youtube.com" -> 200 to "{}"
                r.method == "GET" -> 200 to """{"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"x"}"""
                else -> {
                    asked += r
                    when {
                        r.url.encodedPath.endsWith("/next") -> next
                        isMobile(r) -> mobile
                        else -> page
                    }
                }
            }
            if (code == 0) throw IOException("unreachable")
            return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private companion object {
        const val PAGE = """{"contents":{"sectionListRenderer":{"contents":[{"musicDescriptionShelfRenderer":{"description":{"runs":[{"text":"One\nTwo"}]},"footer":{"runs":[{"text":"Source: Somebody"}]}}}]}}}"""
        const val NEXT = """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
            {"tabRenderer":{"title":"Up next"}},{"tabRenderer":{"endpoint":{"browseEndpoint":{"browseId":"MPLYt_abc"}}}},{"tabRenderer":{"endpoint":{"browseEndpoint":{"browseId":"MPTRt_abc"}}}}]}}}}}"""

        fun isMobile(r: Request) = r.header("X-YouTube-Client-Name") == "21"

        fun body(r: Request): JsonElement = InnerTube.json.parseToJsonElement(Buffer().also { r.body!!.writeTo(it) }.readUtf8())
    }

    private val timed = tab(cue("One", 1000, 2000), cue("Two", 2000, 3000))
    private val track = Track("v", "Song", listOf(Link("Artist")), duration = 5)

    private fun client(net: Net, cache: LyricsCache, session: Session? = null): LyricsClient {
        val http = OkHttpClient.Builder().addInterceptor(net).build()
        return LyricsClient(
            InnerTube(http = http).also { it.account = session }, http, cache, unisonUrl = "http://unison.test/lyrics", lrclibUrl = "http://lrclib.test/api/search",
            proxyUrl = "http://proxy.test/", graceMs = 20, streamWaitMs = 100, neteaseUrl = "http://netease.test",
        )
    }

    @Test
    fun aRequestThatFailedLeavesTheOtherOnesLyrics() = runBlocking<Unit> {
        val synced = LyricsProvider.YoutubeSynced
        val plain = LyricsProvider.YoutubePlain
        val failed = 404 to ""
        for ((net, want) in listOf(
            Net(200 to PAGE, 200 to timed) to (listOf(synced, plain) to true),
            Net(200 to PAGE, failed) to (listOf(plain) to false),
            Net(200 to PAGE, 0 to "") to (listOf(plain) to false),
            Net(failed, 200 to timed) to (listOf(synced) to false),
            Net(200 to PAGE, 200 to "{}") to (listOf(plain) to true),
            // This version of the mobile app is no longer answered: nothing to wait for.
            Net(200 to PAGE, 400 to "{}") to (listOf(plain) to true),
            // The song has no Lyrics tab, or nobody could say.
            Net(200 to PAGE, 200 to timed, next = 200 to "{}") to (emptyList<LyricsProvider>() to true),
            Net(200 to PAGE, 200 to timed, next = failed) to (emptyList<LyricsProvider>() to false),
        )) {
            val cache = MemoryLyricsCache()
            val set = client(net, cache).fetch(track)
            assertEquals(want, set.sources.map { it.provider } to !set.incomplete)
            // A song is only kept with every answer in.
            assertEquals(want.second, cache.get("v") != null)
        }
    }

    @Test
    fun theTabIsAskedForAsNobody() = runBlocking<Unit> {
        val net = Net(200 to PAGE, 200 to timed)
        client(net, MemoryLyricsCache(), Session("SAPISID=made-up; SID=made-up")).fetch(track)
        assertEquals(3, net.asked.size)
        for (r in net.asked) {
            assertNull(r.header("Authorization"))
            assertFalse(r.header("Cookie").orEmpty().contains("made-up"))
        }
        val r = net.asked.single { isMobile(it) }
        assertNull(r.header("Cookie"))
        assertEquals("/youtubei/v1/browse", r.url.encodedPath)
        assertTrue(r.url.queryParameter("fields")!!.endsWith("/timedLyricsData(lyricLine,cueRange)"))
        assertEquals("MPLYt_abc", body(r)["browseId"].str)
        val app = body(r)["context"]["client"]
        assertEquals("ANDROID_MUSIC", app["clientName"].str)
        assertEquals(r.header("X-YouTube-Client-Version"), app["clientVersion"].str)
        assertTrue(r.header("User-Agent")!!.contains("/${app["clientVersion"].str} "))
    }
}
