package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WORD_TTML =
    """<tt xmlns="http://www.w3.org/ns/ttml"><body dur="20.0"><div><p begin="1.0" end="3.0"><span begin="1.0" end="2.0">Hi</span> <span begin="2.0" end="3.0">you</span></p></div></body></tt>"""
private const val LINE_TTML = """<tt xmlns="http://www.w3.org/ns/ttml"><body dur="20.0"><div><p begin="1.0" end="3.0">Hi you</p></div></body></tt>"""

/** One provider's event. */
private fun event(provider: String, vararg results: Pair<String, String>): String {
    val data = buildJsonObject {
        put("provider", provider)
        putJsonObject("results") { for ((k, v) in results) put(k, v) }
    }
    return "event: provider\ndata: $data\n\n"
}

private fun inJson(key: String, text: String) = buildJsonObject { put(key, JsonPrimitive(text)) }.toString()

private const val META = "event: metadata\ndata: {\"song\":\"Song\",\"artist\":\"Artist\",\"duration\":\"20\"}\n\n"
private const val DONE = "event: done\ndata: {}\n\n"

class LyricsStreamTest {
    private val q = LyricsQuery("v", "Song", "Artist", null, 200)

    private fun keys(body: String) = LyricsStream.parse(body, q).map { it.provider.key }

    @Test
    fun aStreamIsCleanWithItsEventsAndNoError() {
        assertTrue(LyricsStream.clean("event: metadata\ndata: {\"song\":\"a\"}\n\nevent: done\ndata: {}\n\n"))
        assertTrue(LyricsStream.clean(DONE))
        assertTrue(LyricsStream.clean("event: done\r\ndata: {}\r\n\r\n"))
        assertFalse(LyricsStream.clean("event: error\ndata: {\"message\":\"rate limited\"}\n\n"))
        assertFalse(LyricsStream.clean("event: metadata\ndata: {}\n\nevent: error\ndata: {}\n\n"))
        assertFalse(LyricsStream.clean(""))
        assertFalse(LyricsStream.clean("<html>busy</html>"))
    }

    @Test
    fun onlyAStreamIsUsedAndABrokenProxyIsLeftAlone() {
        assertEquals(LyricsStream.Answer.Use, LyricsStream.answer(200))
        assertEquals(LyricsStream.Answer.Refused, LyricsStream.answer(400))
        for (s in listOf(404, 429, 502, 503, 500, 401, 403, 411, 413, 204, 302, 308)) assertEquals(LyricsStream.Answer.None, LyricsStream.answer(s), "$s")
        // Only a request with the key can have it refused.
        for (s in listOf(401, 403)) assertEquals(LyricsStream.Answer.KeyRefused, LyricsStream.answer(s, keyed = true), "$s")
        for (s in listOf(404, 429, 502, 503, 500, 411, 413, 302, 308)) assertEquals(LyricsStream.Answer.None, LyricsStream.answer(s, keyed = true), "$s")
        assertEquals(LyricsStream.Answer.Use, LyricsStream.answer(200, keyed = true))
        assertEquals(LyricsStream.Answer.Refused, LyricsStream.answer(400, keyed = true))
        for (s in listOf(404, 500, 502, 503)) assertTrue(LyricsStream.downFor(s), "$s")
        for (s in listOf(200, 400, 403, 429)) assertFalse(LyricsStream.downFor(s), "$s")
        assertEquals(60, LyricsStream.limitedFor(null))
        assertEquals(60, LyricsStream.limitedFor("soon"))
        assertEquals(120, LyricsStream.limitedFor("120"))
        assertEquals(3600, LyricsStream.limitedFor("999999"))
        assertEquals(1, LyricsStream.limitedFor("-5"))
    }

    @Test
    fun theFormHasWhatIsKnownAsItIsAndNoToken() {
        assertEquals(
            listOf("videoId", "song", "duration", "album", "alwaysFetchMetadata"),
            LyricsStream.form(LyricsQuery("v", "s", "", "al", 200, "s", "a")).map { it.first },
        )
        assertEquals(
            listOf("videoId" to "v", "song" to "Déjà  Vu (Official Video)", "artist" to "Ａ, B", "duration" to "61", "alwaysFetchMetadata" to "false"),
            LyricsStream.form(LyricsQuery("v", "Déjà  Vu (Official Video)", "Ａ, B", null, 61, "Déjà Vu", "Ａ")),
        )
        assertEquals(listOf("videoId", "alwaysFetchMetadata"), LyricsStream.form(LyricsQuery("v", "", "", null, 0)).map { it.first })
    }

    @Test
    fun everyProviderOfTheStreamIsRead() {
        val qrc = "[1000,2000]Get(1000,500) (1500,10)Lucky(1510,490)\n[4000,900]now(4000,900)"
        val body = META +
            event("lrclib", "synced" to "[00:01.00]one", "plain" to "one\ntwo") +
            event("kugou", "lyrics" to inJson("lyrics", "[00:02.00]kugou")) +
            event("qq", "lyrics" to inJson("lyrics", qrc)) +
            event("golyrics", "lyrics" to inJson("ttml", WORD_TTML)) +
            event("binimum", "lyrics" to LINE_TTML) + DONE
        val got = LyricsStream.parse(body, q).associateBy { it.provider }
        assertEquals(
            setOf(
                LyricsProvider.LrclibSynced, LyricsProvider.LrclibPlain, LyricsProvider.LegatoSynced,
                LyricsProvider.PortatoRich, LyricsProvider.BetterRich, LyricsProvider.BiniSynced,
            ),
            got.keys,
        )
        assertEquals(LyricsSync.Word, got.getValue(LyricsProvider.BetterRich).sync)
        assertEquals(LyricsSync.Word, got.getValue(LyricsProvider.PortatoRich).sync)
        assertEquals(LyricsSync.Line, got.getValue(LyricsProvider.BiniSynced).sync)
        assertEquals("Hi you", got.getValue(LyricsProvider.BetterRich).lines.first().text)
        // The stream's own length (20 s) ends the last line, not the 200 s asked with.
        assertEquals(20_000, got.getValue(LyricsProvider.LrclibSynced).lines.last().endMs)
    }

    @Test
    fun betterLyricsComesAsJsonOrAsItIsAndTellsWordsFromLines() {
        assertEquals(listOf("bLyrics-richsynced"), keys(event("golyrics", "lyrics" to WORD_TTML)))
        assertEquals(listOf("bLyrics-synced"), keys(event("golyrics", "lyrics" to inJson("ttml", LINE_TTML))))
        assertEquals(listOf("binimum-richsynced"), keys(event("binimum", "lyrics" to WORD_TTML)))
        assertEquals(listOf("binimum-synced"), keys(event("binimum", "lyrics" to WORD_TTML, "timingType" to "line")))
        assertEquals(listOf("binimum-richsynced"), keys(event("binimum", "lyrics" to LINE_TTML, "timingType" to "syllable")))
    }

    @Test
    fun theSameProviderAgainReplacesItsEarlierLyrics() {
        val got = LyricsStream.parse(event("lrclib", "plain" to "old") + event("lrclib", "plain" to "new"), q)
        assertEquals(listOf("new"), got.single().lines.map { it.text })
    }

    @Test
    fun windowsLineEndsAndBrokenEventsAreFine() {
        val good = event("lrclib", "plain" to "la")
        assertEquals(listOf("lrclib-plain"), keys((META + good + DONE).replace("\n", "\r\n")))
        assertEquals(listOf("lrclib-plain"), keys("event: provider\ndata: {broken\n\ndata: [DONE]\n\n" + event("kugou", "lyrics" to "not json") + event("golyrics", "lyrics" to "<tt") + good))
        assertEquals(emptyList(), keys("<html>busy</html>"))
    }

    /**
     * Those lyrics may only be kept for 30 days from when they were fetched, which nothing here
     * looks at: so they are not read, and none is ever kept.
     */
    @Test
    fun spicyLyricsAreNeverTakenFromTheStream() {
        val body = "event: provider\ndata: {\"provider\":\"spicy\",\"results\":{\"lyrics\":\"{}\",\"timingType\":\"line\",\"fetchedAt\":1700000000}}\n\n$DONE"
        assertTrue(LyricsStream.parse(body, q).isEmpty())
    }

    @Test
    fun anUncleanStreamStillShowsItsLyrics() {
        val body = META + "event: error\ndata: {\"message\":\"kugou failed\"}\n\n" + event("lrclib", "plain" to "one\ntwo")
        assertFalse(LyricsStream.clean(body))
        assertEquals(listOf("lrclib-plain"), keys(body))
    }

    // ------------------------------------------------------------------ QRC

    @Test
    fun qrcDropsTheTitleAndReadsSyllables() {
        val xml = "<Lyric_1 LyricContent=\"[ti:x]\n[0,6350]Song - Artist(0,198)\n[1000,2000]Get(1000,500) (1500,10)Lucky(1510,490)\n\"/>"
        val sung = LyricsQrc.parse(xml, 3000, "Song", "Artist").filter { !it.instrumental }
        assertEquals(1, sung.size)
        assertEquals("Get Lucky", sung[0].text)
        assertEquals(1510, sung[0].words[2].startMs)
    }

    @Test
    fun qrcSingersBecomeAgentsAndCreditsGo() {
        val text = "[0,900]作词：(0,300)A/B(300,600)\n" +
            "[1000,900]Anna(1000,100):(1100,100)hello (1200,300)there(1500,400)\n" +
            "[2000,900]again(2000,900)\n" +
            "[3000,900]合：(3000,100)la (3100,300)la(3400,500)\n" +
            "[4000,900]12:(4000,100)"
        val l = LyricsQrc.parse(text, 5000, "Other", "Someone")
        assertEquals(listOf("hello there", "again", "la la", ""), l.map { it.text })
        assertEquals(listOf("v1", "v1", "v1000", "v2"), l.map { it.agent })
        // The line begins where the singing does, without the name.
        assertEquals(1200 to 1900, l[0].startMs to l[0].endMs)
        assertEquals(listOf("A", "B"), LyricsQrc.songwriters(text))
    }

    @Test
    fun qrcFillsInMissingLengthsAndSurvivesJunk() {
        val l = LyricsQrc.parse("[1000,0]one(1000,0)\n[3000,0]two (3000,400)(aside) three(3400,0)\nnoise\n[x,y]z", 5000, "", "")
        assertEquals(listOf(1000 to 3000, 3000 to 5000), l.map { it.startMs to it.endMs })
        assertEquals(3000, l[0].words.single().endMs)
        assertEquals("two (aside) three", l[1].text)
        assertEquals(5000, l[1].words.last().endMs)
        assertTrue(LyricsQrc.parse("", 5000, "", "").isEmpty())
        assertTrue(LyricsQrc.parse("[99999999999,1]a(1,99999999999)", 5000, "", "").isEmpty())
    }

    // ------------------------------------------------------------------ the shared parsers

    @Test
    fun anAbsurdLrcOffsetStopsAtTheEndsInsteadOfWrapping() {
        for (off in listOf("+99999999999", "-99999999999", "1e300", "-Infinity")) {
            assertEquals(2, LyricsParse.lrc("[offset:$off]\n[00:01.00]<00:01.00>one <00:01.50>two\n[00:05.00]three", 10_000).size, off)
        }
        assertEquals(1000 - Int.MAX_VALUE, LyricsParse.lrc("[offset:+99999999999]\n[00:01.00]one", 10_000)[0].startMs)
        assertEquals(Int.MAX_VALUE, LyricsParse.lrc("[offset:-99999999999]\n[00:01.00]one", 10_000)[0].startMs)
    }

    @Test
    fun ttmlWithEntitiesOfItsOwnIsNotRead() {
        val secret = kotlin.io.path.createTempFile().toFile().apply { writeText("secret"); deleteOnExit() }
        val xxe = "<?xml version=\"1.0\"?><!DOCTYPE tt [<!ENTITY x SYSTEM \"${secret.toURI()}\">]>" + LINE_TTML.replace("Hi", "&x;")
        assertTrue(LyricsParse.ttml(xxe, 0).lines.isEmpty())
        val laughs = "<!doctype tt [<!entity a \"ha\"><!entity b \"&a;&a;\">]>" + LINE_TTML.replace("Hi", "&b;")
        assertTrue(LyricsParse.ttml(laughs, 0).lines.isEmpty())
        // The ones XML has are fine, and so are prefixes the file never declares.
        assertEquals("Hi & you", LyricsParse.ttml(LINE_TTML.replace("Hi you", "Hi &amp; you"), 0).lines[0].text)
        assertEquals("v1", LyricsParse.ttml(LINE_TTML.replace("<p ", "<p ttm:agent=\"v1\" "), 0).lines[0].agent)
        assertTrue(LyricsParse.ttml(LINE_TTML + " ".repeat(5 * 1024 * 1024), 0).lines.isEmpty())
    }

    // ------------------------------------------------------------------ order and age

    @Test
    fun theProvidersKeepTheirOrder() {
        assertEquals(
            listOf(
                "bLyrics-richsynced", "unison-richsynced", "binimum-richsynced", "unison-wordsynced", "portato-richsynced",
                "netease-wordsynced", "bLyrics-synced", "unison-synced", "binimum-synced", "lrclib-synced", "legato-synced", "netease-synced", "original-retimed",
                "yt-synced",
                "unison-plain", "lrclib-plain", "netease-plain", "yt-lyrics",
            ),
            LyricsProvider.ORDER.map { it.key },
        )
    }

    @Test
    fun lyricsAreKeptFourWeeksAndNoneThreeDays() {
        val day = 24L * 3600
        val found = KeptLyrics("v", 1000, LyricsSet(LyricsStream.parse(event("lrclib", "plain" to "la"), q)), KeptLyrics.VERSION)
        assertTrue(found.good(1000 + 28 * day - 1))
        assertFalse(found.good(1000 + 28 * day))
        assertTrue(KeptLyrics.FOUND_S < 30 * day)
        val none = KeptLyrics("v", 1000, LyricsSet(), KeptLyrics.VERSION)
        assertTrue(none.good(1000 + 3 * day - 1))
        assertFalse(none.good(1000 + 3 * day))
        assertFalse(found.copy(version = KeptLyrics.VERSION + 1).good(1000))
        val text = InnerTube.json.encodeToString(KeptLyrics.serializer(), found)
        assertEquals(found, InnerTube.json.decodeFromString(KeptLyrics.serializer(), text))
    }

    @Test
    fun whatVersionOneKeptIsGoodOnlyForWordsTimedInAnotherFormatThanLrc() {
        fun of(p: LyricsProvider, sync: LyricsSync = p.sync) = Lyrics(listOf(LyricLine(1000, 2000, "la")), sync, p)
        fun kept(vararg l: Lyrics) = KeptLyrics("v", 1000, LyricsSet(l.toList()), 1)
        assertTrue(kept(of(LyricsProvider.BetterRich)).good(1000))
        for (p in listOf(LyricsProvider.UnisonWord, LyricsProvider.LrclibSynced, LyricsProvider.BetterSynced, LyricsProvider.YoutubePlain)) {
            assertFalse(kept(of(p)).good(1000), p.key)
        }
        assertFalse(kept().good(1000))
        // Said to be word-timed, but only its lines are.
        assertFalse(kept(of(LyricsProvider.BetterRich, LyricsSync.Line)).good(1000))
        // Whatever is best, what counts is what the listener sees.
        val both = kept(of(LyricsProvider.BetterRich), of(LyricsProvider.YoutubePlain))
        assertTrue(both.good(1000))
        assertFalse(both.good(1000) { id, set -> set.get(LyricsProvider.YoutubePlain).takeIf { id == "v" } })
        assertFalse(both.good(1000 + KeptLyrics.FOUND_S))
        // The others are only for want of something newer, and no longer than those.
        val plain = kept(of(LyricsProvider.YoutubePlain))
        assertTrue(plain.young(1000 + KeptLyrics.FOUND_S - 1))
        assertFalse(plain.young(1000 + KeptLyrics.FOUND_S))
        assertFalse(plain.copy(version = KeptLyrics.VERSION + 1).young(1000))
    }

    // ------------------------------------------------------------------ speed edits

    @Test
    fun speedMarkersLeaveTheOriginalTitle() {
        for ((title, original, edit) in listOf(
            Triple("Apple Vines (Slowed Down)", "Apple Vines", LyricsRetime.Edit.Slowed),
            Triple("Song [SLOWED]", "Song", LyricsRetime.Edit.Slowed),
            Triple("Song { Slowed + Reverb }", "Song", LyricsRetime.Edit.Slowed),
            Triple("Song <Super Slowed>", "Song", LyricsRetime.Edit.Slowed),
            Triple("Song ［Sped Up］", "Song", LyricsRetime.Edit.SpedUp),
            Triple("Song 【Speed UP】", "Song", LyricsRetime.Edit.SpedUp),
            Triple("Song (Nightcore)", "Song", LyricsRetime.Edit.SpedUp),
            Triple("Song (Daycore)", "Song", LyricsRetime.Edit.Slowed),
            Triple("NIGHTCORE - Song", "Song", LyricsRetime.Edit.SpedUp),
            Triple("Song — DAYCORE", "Song", LyricsRetime.Edit.Slowed),
            Triple("Song (slowed) (2009 Remaster)", "Song (2009 Remaster)", LyricsRetime.Edit.Slowed),
        )) assertEquals(original to edit, LyricsRetime.originalTitle(title), title)
        for (title in listOf("Song (Reverb)", "Song (Remix)", "Song (Nightcore Remix)", "Slow", "Nightcore", "Nightcore Love", "(Slowed)")) {
            assertNull(LyricsRetime.originalTitle(title), title)
        }
    }

    private fun hit(title: String, artist: String, duration: Double?, line: String) = buildJsonObject {
        put("trackName", title)
        put("artistName", artist)
        if (duration != null) put("duration", duration)
        put("syncedLyrics", line)
    }

    @Test
    fun theOriginalsLengthIsTheOneMostUploadsShare() {
        val lengths = listOf(174.0, 159.0, 159.36, 159.0, 159.386, 159.0, 159.381, 190.0, 159.0, 159.0)
        val hits = listOf(
            hit("Apple Vines (Paused)", "The Autocollants", 159.386, "[00:05.00]Wrong title"),
            hit("Apple Vines", "Other Artist", 159.0, "[00:05.00]Wrong artist"),
            hit("Apple Vines", "The Autocollants", null, "[00:05.00]No duration"),
        ) + lengths.mapIndexed { i, d -> hit("apple  vines", "THE AUTOCOLLANTS", d, if (i == 1) "[00:10.00]First sheet" else "[00:15.00]Other sheet") }
        val l = LyricsRetime.fromLrclib(hits, "Apple Vines", "The Autocollants", LyricsRetime.Edit.Slowed, 167.8)!!
        assertEquals(LyricsProvider.OriginalRetimed, l.provider)
        assertEquals(LyricsSync.Line, l.sync)
        assertEquals("First sheet", l.lines[0].text)
        assertEquals(10_553 to 167_800, l.lines[0].startMs to l.lines[0].endMs)
        // The 190 s one would fit this marker, but the original's length does not.
        assertNull(LyricsRetime.fromLrclib(hits, "Apple Vines", "The Autocollants", LyricsRetime.Edit.SpedUp, 167.8))
        val near = listOf(130.0, 130.0, 120.5, 120.0, 119.6).map { hit("Song", "Artist", it, "[00:01.00]la") }
        assertEquals(1245, LyricsRetime.fromLrclib(near, "Song", "Artist", LyricsRetime.Edit.Slowed, 150.0)!!.lines[0].startMs)
    }

    @Test
    fun theSpeedAgreesWithTheMarkerAndChangesEnough() {
        for (d in listOf(102.0, 130.0, 200.0)) assertEquals(d / 100, LyricsRetime.Edit.Slowed.ratio(d, 100.0))
        for (d in listOf(80.0, 100.0, 101.9, 200.1)) assertNull(LyricsRetime.Edit.Slowed.ratio(d, 100.0))
        for (d in listOf(50.0, 80.0, 98.0)) assertEquals(d / 100, LyricsRetime.Edit.SpedUp.ratio(d, 100.0))
        for (d in listOf(49.9, 98.1, 100.0, 120.0)) assertNull(LyricsRetime.Edit.SpedUp.ratio(d, 100.0))
    }

    @Test
    fun retimingScalesLinesWordsAndRomanization() {
        val l = LyricsRetime.scaled(LyricLine(1001, 1500, "la", listOf(LyricWord(1100, 1499, "la")), romanWords = listOf(LyricWord(1099, 1349, "la"))), 1.2)
        assertEquals(1201 to 1800, l.startMs to l.endMs)
        assertEquals(LyricWord(1320, 1799, "la"), l.words[0])
        assertEquals(LyricWord(1319, 1619, "la"), l.romanWords[0])
    }

    @Test
    fun theOriginalIsLookedForOnlyWithoutUsableTimedLyrics() {
        val slowed = LyricsQuery("v", "Song (Slowed)", "Artist", null, 180)
        fun lyrics(line: LyricLine, sync: LyricsSync) = Lyrics(listOf(line), sync, LyricsProvider.LrclibSynced)
        val plain = lyrics(LyricLine(0, 0, "plain"), LyricsSync.None)
        val quiet = lyrics(LyricLine(1000, 9000, "", instrumental = true), LyricsSync.Line)
        assertNotNull(LyricsRetime.lookup(slowed, listOf(plain, quiet)))
        for (s in listOf(LyricsSync.Line, LyricsSync.Word)) assertNull(LyricsRetime.lookup(slowed, listOf(lyrics(LyricLine(1000, 1500, "exact"), s))))
        // YouTube Music's times can be the original's, and the retimed ones go before them.
        val youtube = lyrics(LyricLine(1000, 1500, "original's"), LyricsSync.Line).copy(provider = LyricsProvider.YoutubeSynced)
        assertNotNull(LyricsRetime.lookup(slowed, listOf(youtube)))
        assertNull(LyricsRetime.lookup(slowed.copy(bareSong = "Song"), emptyList()))
        assertNull(LyricsRetime.lookup(slowed.copy(duration = null), emptyList()))
    }

    // ------------------------------------------------------------------ the sources together

    /** Answers every request itself: nothing here reaches the network. */
    private class Net(val proxy: (Request) -> Response) : Interceptor {
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
        var unison = """{"data":{"format":"plain","lyrics":"from unison"}}"""
        var lrclib = buildJsonArray { add(buildJsonObject { put("duration", 200.0); put("syncedLyrics", "[00:01.00]from lrclib") }) }.toString()

        override fun intercept(chain: Interceptor.Chain): Response {
            val r = chain.request()
            asked += r.url.host
            return when (r.url.host) {
                "proxy.test" -> proxy(r)
                "unison.test" -> reply(r, 200, unison)
                "lrclib.test" -> reply(r, 200, lrclib)
                "netease.test" -> reply(r, 200, if (r.url.encodedPath.endsWith("/v1")) NETEASE_LYRICS else NETEASE_SONGS)
                // YouTube Music: its page has the visitor id, and the song has no Lyrics tab.
                else -> reply(r, 200, if (r.method == "GET") """{"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"x"}""" else "{}")
            }
        }

        fun count(host: String) = synchronized(asked) { asked.count { it == host } }
    }

    private companion object {
        const val NETEASE_SONGS = """{"result":{"songs":[{"name":"Song","ar":[{"name":"Artist"}],"dt":200000,"id":7}]}}"""
        const val NETEASE_LYRICS = """{"yrc":{"lyric":"[1000,900](1000,900,0)from netease"}}"""

        fun reply(r: Request, code: Int, body: String, vararg headers: Pair<String, String>): Response =
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody("text/plain".toMediaType()))
                .apply { for ((k, v) in headers) header(k, v) }.build()
    }

    private fun client(net: Net, cache: LyricsCache = MemoryLyricsCache(), grace: Long = 20, wait: Long = 100, netease: () -> Boolean = { false }): LyricsClient {
        val http = OkHttpClient.Builder().addInterceptor(net).build()
        return LyricsClient(
            InnerTube(http = http), http, cache, unisonUrl = "http://unison.test/lyrics", lrclibUrl = "http://lrclib.test/api/search",
            proxyUrl = "http://proxy.test/", graceMs = grace, streamWaitMs = wait, neteaseUrl = "http://netease.test", netease = netease,
        )
    }

    @Test
    fun whatCameIsKeptWhenASourceFails() = runBlocking<Unit> {
        val parts = HashMap<String, LyricsSet>()
        val cache = object : LyricsCache {
            override fun get(videoId: String): LyricsSet? = null
            override fun put(videoId: String, set: LyricsSet) = error("a source is missing")
            override fun putPart(videoId: String, set: LyricsSet) {
                parts[videoId] = set
            }
        }
        val set = client(Net { r -> reply(r, 500, "") }, cache).fetch(track)
        assertTrue(set.incomplete && set.best != null)
        assertEquals(mapOf(track.id to set), parts)
    }

    @Test
    fun neteaseIsAskedOnlyWhileItIsOn() = runBlocking<Unit> {
        val net = Net { r -> reply(r, 200, META + DONE) }
        val cache = MemoryLyricsCache()
        var on = false
        val c = client(net, cache) { on }
        assertNull(c.fetch(track).get(LyricsProvider.NeteaseWord))
        assertEquals(0, net.count("netease.test"))
        assertNotNull(c.cached("v"))
        // Switched on, what was kept without it is asked for again.
        on = true
        assertNull(c.cached("v"))
        assertEquals("from netease", c.fetch(track).best!!.lines.first { !it.instrumental }.text)
        assertEquals(2, net.count("netease.test"))
        assertNotNull(c.cached("v"))
        on = false
        assertNotNull(c.cached("v"))
    }

    @Test
    fun aSearchByHandAsksEverySourceAndKeepsNothing() = runBlocking<Unit> {
        val net = Net { r -> reply(r, 200, META + event("golyrics", "lyrics" to WORD_TTML) + DONE) }
        val cache = MemoryLyricsCache()
        val c = client(net, cache)
        // Without a length, LRCLib's first hit is taken.
        val got = c.search("v", " Song ", "", durationSec = null)
        assertEquals(listOf(LyricsProvider.BetterRich, LyricsProvider.LrclibSynced, LyricsProvider.UnisonPlain), got.map { it.provider })
        assertNull(cache.get("v"))
        // With one, only a hit of about that length.
        assertEquals(listOf(LyricsProvider.BetterRich, LyricsProvider.UnisonPlain), c.search("v", "Song", "Artist", durationSec = 100).map { it.provider })
    }

    @Test
    fun aSearchThatNobodyAnsweredIsNotNoLyrics() = runBlocking<Unit> {
        val net = Net { throw IOException("unreachable") }
        net.unison = """{"data":null}"""
        net.lrclib = "[]"
        assertTrue(runCatching { client(net).search("v", "Song", "Artist") }.exceptionOrNull() is IOException)
        val none = Net { r -> reply(r, 200, META + DONE) }
        none.unison = """{"data":null}"""
        none.lrclib = "[]"
        assertTrue(client(none).search("v", "Song", "Artist").isEmpty())
    }

    private val track = Track("v", "Song", listOf(Link("Artist")), duration = 200)

    @Test
    fun theProxyIsAskedWithTheFormAndLrclibOnlyWhenItBroughtNone() = runBlocking<Unit> {
        var sent: Request? = null
        val net = Net { r -> sent = r; reply(r, 200, META + event("lrclib", "synced" to "[00:01.00]streamed") + DONE) }
        val cache = MemoryLyricsCache()
        val set = client(net, cache, wait = 5000).fetch(track)
        assertEquals("http://proxy.test/v2/lyrics", sent!!.url.toString())
        assertEquals("POST", sent!!.method)
        assertTrue(sent!!.header("User-Agent")!!.startsWith("Hear"))
        val form = sent!!.body as FormBody
        assertEquals(listOf("videoId", "song", "artist", "duration", "alwaysFetchMetadata"), (0 until form.size).map(form::name))
        assertEquals("streamed", set.get(LyricsProvider.LrclibSynced)!!.lines.first { !it.instrumental }.text)
        assertEquals(0, net.count("lrclib.test"))
        assertFalse(set.incomplete)
        assertEquals(set, cache.get("v"))

        val without = Net { r -> reply(r, 200, META + event("golyrics", "lyrics" to WORD_TTML) + DONE) }
        val more = client(without, wait = 5000).fetch(track)
        assertEquals(1, without.count("lrclib.test"))
        assertEquals(LyricsProvider.BetterRich, more.best!!.provider)
        assertNotNull(more.get(LyricsProvider.LrclibSynced))
    }

    @Test
    fun aDeadProxyCostsOnlyItsOwnLyricsAndIsNotAskedAgain() = runBlocking<Unit> {
        for (broken in listOf<(Request) -> Response>({ throw IOException("unreachable") }, { reply(it, 503, "") }, { reply(it, 404, "") }, { reply(it, 429, "", "Retry-After" to "90") })) {
            val net = Net(broken)
            val cache = MemoryLyricsCache()
            val c = client(net, cache)
            val set = c.fetch(track)
            assertEquals(listOf(LyricsProvider.LrclibSynced, LyricsProvider.UnisonPlain), set.sources.map { it.provider })
            assertTrue(set.incomplete)
            assertNull(cache.get("v"))
            c.fetch(track)
            assertEquals(1, net.count("proxy.test"))
            assertEquals(2, net.count("unison.test"))
        }
    }

    @Test
    fun anAnswerThatIsNotCleanIsShownButNotKept() = runBlocking<Unit> {
        val cache = MemoryLyricsCache()
        val set = client(Net { r -> reply(r, 200, "event: error\ndata: {}\n\n" + event("golyrics", "lyrics" to WORD_TTML)) }, cache).fetch(track)
        assertEquals(LyricsProvider.BetterRich, set.best!!.provider)
        assertTrue(set.incomplete)
        assertNull(cache.get("v"))
    }

    @Test
    fun aConfirmedNoneIsKept() = runBlocking<Unit> {
        val net = Net { r -> reply(r, 200, META + DONE) }.apply { unison = "{}"; lrclib = "[]" }
        val cache = MemoryLyricsCache()
        val set = client(net, cache).fetch(track)
        assertTrue(set.sources.isEmpty() && !set.incomplete)
        assertNotNull(cache.get("v"))
        // Without the song's length only plain lyrics are found, so nothing is confirmed.
        val blind = MemoryLyricsCache()
        client(net, blind).fetch(track.copy(duration = null))
        assertNull(blind.get("v"))
    }

    @Test
    fun aSlowProxyHoldsNothingBack() = runBlocking<Unit> {
        val net = Net { r ->
            Thread.sleep(1500)
            reply(r, 200, META + event("golyrics", "lyrics" to WORD_TTML) + event("lrclib", "synced" to "[00:01.00]streamed") + DONE)
        }
        val parts = Collections.synchronizedList(ArrayList<Pair<Long, LyricsSet>>())
        val t0 = System.nanoTime()
        val set = client(net).fetch(track) { parts += (System.nanoTime() - t0) / 1_000_000 to it }
        assertTrue(parts.isNotEmpty() && parts.first().first < 1200, "${parts.map { it.first }}")
        assertTrue(parts.all { it.second.incomplete })
        assertTrue(parts.any { it.second.best!!.provider == LyricsProvider.LrclibSynced && it.first < 1400 })
        assertFalse(set.incomplete)
        assertEquals(LyricsProvider.BetterRich, set.best!!.provider)
        // Both brought LRCLib's: the stream's is the one kept.
        assertEquals("streamed", set.sources.single { it.provider == LyricsProvider.LrclibSynced }.lines.first { !it.instrumental }.text)
    }

    @Test
    fun theProxyIsAskedAgainOnceItsMinuteIsOver() = runBlocking<Unit> {
        var now = 0L
        val net = Net { r -> reply(r, 502, "") }
        val proxy = LyricsProxy(OkHttpClient.Builder().addInterceptor(net).build(), "http://proxy.test/", "Aeri") { now }
        assertFalse(proxy.fetch(q).clean)
        now = 59_999
        proxy.fetch(q)
        assertEquals(1, net.count("proxy.test"))
        now = 60_000
        proxy.fetch(q)
        assertEquals(2, net.count("proxy.test"))
    }

    @Test
    fun aRefusedRequestFailsWithoutMarkingTheProxyDown() = runBlocking<Unit> {
        val net = Net { r -> reply(r, 400, "") }
        val proxy = LyricsProxy(OkHttpClient.Builder().addInterceptor(net).build(), "http://proxy.test/", "Aeri")
        repeat(2) { assertFailsWith<ApiError> { proxy.fetch(q) } }
        assertEquals(2, net.count("proxy.test"))
    }

    @Test
    fun aSlowedSongTakesTheOriginalsLyrics() = runBlocking<Unit> {
        val net = Net { r -> reply(r, 200, META + DONE) }.apply {
            unison = "{}"
            lrclib = buildJsonArray { add(hit("Song", "Artist", 160.0, "[00:10.00]original")) }.toString()
        }
        val set = client(net).fetch(track.copy(title = "Song (Slowed)"))
        assertEquals(LyricsProvider.OriginalRetimed, set.best!!.provider)
        assertEquals(12_500, set.best!!.lines.first { !it.instrumental }.startMs)
        // Its choruses too, when the original's are written once with all of their times.
        val hits = listOf(hit("Song", "Artist", 160.0, "[00:20]Verse\n[00:10][00:40]Chorus"))
        val l = LyricsRetime.fromLrclib(hits, "Song", "Artist", LyricsRetime.Edit.Slowed, 200.0)!!
        assertEquals(listOf(12_500 to "Chorus", 25_000 to "Verse", 50_000 to "Chorus"), l.lines.filter { !it.instrumental }.map { it.startMs to it.text })
    }
}
