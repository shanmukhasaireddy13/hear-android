package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.math.abs

/**
 * Finds lyrics for a song from the sources that need no sign-in or web view: Better Lyrics
 * (through our own caching proxy, see [LyricsProxy]: its own, BiniLyrics, LRCLib, KuGou and QQ
 * Music), Unison (word- or line-timed, or plain) and YouTube Music's own Lyrics tab (line-timed
 * and plain, see [LyricsYoutube]), all at once, each failing on its own. lrclib.net itself is
 * asked when Better Lyrics brought nothing from it, and for the original of a slowed or sped up
 * song without timed lyrics. NetEase Cloud Music is asked only while it is switched on.
 */
class LyricsClient(
    private val api: InnerTube,
    private val http: OkHttpClient = api.http,
    private val cache: LyricsCache = MemoryLyricsCache(),
    /** lrclib.net asks clients to say who they are. */
    private val userAgent: String = "Hear (https://github.com/shanmukhasaireddy13/hear-android)",
    private val unisonUrl: String = UNISON_API,
    private val lrclibUrl: String = LRCLIB_SEARCH,
    proxyUrl: String = LyricsProxy.URL,
    /** What this build sends the proxy with a request, if it was given a key. */
    access: LyricsAccess? = null,
    /** How long the first lyrics wait for better ones before they are shown (ms). */
    private val graceMs: Long = 1500,
    /** How long lrclib.net waits for Better Lyrics, which may bring its lyrics along (ms). */
    private val streamWaitMs: Long = 2500,
    private val neteaseUrl: String = NETEASE,
    /** Whether NetEase Cloud Music is asked too: only while one of its sources is on. */
    private val netease: () -> Boolean = { false },
) {
    private val proxy = LyricsProxy(http, proxyUrl, userAgent, access)

    /** What the cache has for a song; nothing when NetEase is on and was not asked then. */
    fun cached(videoId: String): LyricsSet? = cache.get(videoId)?.takeIf { it.netease || !netease() }

    /**
     * The lyrics of [track] from every source that has some. [durationSec] is the song's
     * length when the track does not carry it. A set where every source answered, and the
     * length is known, is remembered in the cache; of others the cache may keep what came, and they are asked again next time.
     *
     * A slow source holds nothing back: what has come goes to [onPart] after a moment, and
     * again as more comes, each time as an `incomplete` set.
     */
    suspend fun fetch(track: Track, durationSec: Int? = track.duration, onPart: (LyricsSet) -> Unit = {}): LyricsSet {
        cached(track.id)?.let { return it }
        val withNetease = netease()
        val (bare, main) = TitleClean.lyricsNames(track)
        val q = LyricsQuery(track.id, track.title, track.artistLine, track.album?.name, durationSec, bare, main)
        val durMs = (durationSec ?: 0) * 1000
        val got = Gathered(onPart)
        coroutineScope {
            val grace = launch {
                delay(graceMs)
                got.show()
            }
            coroutineScope {
                val stream = launch {
                    got.ask {
                        val s = proxy.fetch(q)
                        if (!s.clean) got.failed()
                        got.stream(s.sources)
                    }
                }
                launch {
                    withTimeoutOrNull(streamWaitMs) { stream.join() }
                    if (!got.hasLrclib) got.ask { got.add(lrclib(bare, main, durMs)) }
                }
                launch { got.ask { got.add(unison(q)) } }
                launch { got.ask { youtube(track.id, durMs, got) } }
                if (withNetease) launch { got.ask { got.add(netease(q)) } }
            }
            LyricsRetime.lookup(q, got.sources())?.let { (title, edit) ->
                got.ask { got.add(listOfNotNull(LyricsRetime.fromLrclib(searchLrclib(title, main), title, main, edit, q.duration!!.toDouble()))) }
            }
            grace.cancelAndJoin()
        }
        val set = LyricsSet(got.sources(), incomplete = !got.complete, netease = withNetease)
        if (durMs > 0) if (got.complete) cache.put(track.id, set) else cache.putPart(track.id, set)
        return set
    }

    /**
     * Looks lyrics up by a typed [title] and [artist] (and album and length, when given), for the
     * song [videoId]: from every source at once, one result each, best first. Neither reads nor
     * writes the cache. Throws when nothing was found because a source did not answer, which is
     * not the same as there being none.
     */
    suspend fun search(videoId: String, title: String, artist: String, album: String? = null, durationSec: Int? = null): List<Lyrics> {
        val song = title.trim()
        val by = artist.trim()
        val q = LyricsQuery(videoId, song, by, album?.trim()?.takeIf { it.isNotEmpty() }, durationSec?.takeIf { it > 0 })
        val found = ArrayList<Lyrics>()
        var failure: Exception? = null
        suspend fun ask(what: suspend () -> List<Lyrics>) {
            try {
                val l = what()
                synchronized(found) { found += l }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(found) { failure = e }
            }
        }
        coroutineScope {
            launch {
                ask {
                    val s = proxy.fetch(q)
                    if (!s.clean && s.sources.isEmpty()) throw IOException("no answer")
                    s.sources
                }
            }
            launch { ask { unison(q) } }
            launch { ask { if (song.isEmpty()) emptyList() else fromLrclibSearch(searchLrclib(song, by, q.album), q.duration) } }
            if (netease()) launch { ask { netease(q) } }
        }
        val usable = found.filter { it.usable }
        if (usable.isEmpty()) failure?.let { throw it }
        return usable.sortedBy { it.provider.ordinal }.distinctBy { it.provider }
    }

    /** What the sources have brought so far. */
    private class Gathered(private val onPart: (LyricsSet) -> Unit) {
        private var stream = emptyList<Lyrics>()
        private val others = ArrayList<Lyrics>()
        private var showing = false

        /** Every source answered, if only that it has none. */
        @get:Synchronized
        var complete = true
            private set

        @get:Synchronized
        val hasLrclib: Boolean get() = stream.any { it.provider.lrclib }

        @Synchronized
        fun failed() {
            complete = false
        }

        /** Best first. Better Lyrics' LRCLib goes before one asked for meanwhile. */
        @Synchronized
        fun sources(): List<Lyrics> =
            (stream + if (hasLrclib) others.filter { !it.provider.lrclib } else others).sortedBy { LyricsProvider.ORDER.indexOf(it.provider) }

        @Synchronized
        fun stream(l: List<Lyrics>) {
            stream = l
            part()
        }

        @Synchronized
        fun add(l: List<Lyrics>) {
            others += l
            part()
        }

        /** From here on, what has come is shown. */
        @Synchronized
        fun show() {
            showing = true
            part()
        }

        private fun part() {
            if (!showing) return
            val set = LyricsSet(sources(), incomplete = true)
            if (set.best != null) onPart(set)
        }

        suspend fun ask(what: suspend () -> Unit) {
            try {
                what()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed()
            }
        }
    }

    /** YouTube Music's own lyrics, timed and plain at once: one that fails leaves the other's. */
    private suspend fun youtube(videoId: String, durMs: Int, got: Gathered) {
        val tab = LyricsYoutube.tab(api, videoId) ?: return
        coroutineScope {
            launch { got.ask { got.add(listOfNotNull(LyricsYoutube.askSynced(http, tab, durMs))) } }
            launch { got.ask { got.add(listOfNotNull(LyricsYoutube.askPlain(api, tab))) } }
        }
    }

    private suspend fun get(url: okhttp3.HttpUrl): okhttp3.Response? {
        val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
        val resp = http.newCall(req).await(10_000)
        if (resp.code == 404) {
            resp.close()
            return null
        }
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw ApiError(code, "")
        }
        return resp
    }

    private suspend fun unison(q: LyricsQuery): List<Lyrics> {
        val url = unisonUrl.toHttpUrl().newBuilder()
            .addQueryParameter("v", q.videoId)
            .addQueryParameter("song", q.song)
            .addQueryParameter("artist", q.artist)
            .addQueryParameter("duration", (q.duration ?: 0).toString())
            .apply { if (q.album != null) addQueryParameter("album", q.album) }
            .build()
        val resp = get(url) ?: return emptyList()
        val body = resp.use { it.body.wholeText() }
        return fromUnison(InnerTube.json.parseToJsonElement(body)["data"], q.videoId, (q.duration ?: 0) * 1000)
    }

    /** The best match by bare title and first artist: within 3 s of the song's length, synced over plain. */
    private suspend fun lrclib(title: String, artist: String, durMs: Int): List<Lyrics> {
        if (title.isEmpty() || artist.isEmpty() || durMs == 0) return emptyList()
        return fromLrclib(searchLrclib(title, artist), durMs)
    }

    private suspend fun searchLrclib(title: String, artist: String, album: String? = null): List<JsonElement> {
        val url = lrclibUrl.toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .apply {
                if (artist.isNotEmpty()) addQueryParameter("artist_name", artist)
                if (album != null) addQueryParameter("album_name", album)
            }
            .build()
        val resp = get(url) ?: return emptyList()
        val body = resp.use { it.body.wholeText() }
        return InnerTube.json.parseToJsonElement(body).items
    }

    private suspend fun neteaseGet(path: String, vararg query: Pair<String, String>): JsonElement {
        val url = (neteaseUrl + path).toHttpUrl().newBuilder().apply { for ((k, v) in query) addQueryParameter(k, v) }.build()
        val req = Request.Builder().url(url).header("Referer", NETEASE).header("User-Agent", "Mozilla/5.0").build()
        http.newCall(req).await(4_000).use { resp ->
            if (!resp.isSuccessful) throw ApiError(resp.code, "")
            return InnerTube.json.parseToJsonElement(resp.body.wholeText())
        }
    }

    /**
     * NetEase Cloud Music: the song [LyricsNetease.matches] picks, then its lyrics in every timing
     * it has. A single can have its lyrics line by line where the album has each word timed: up to
     * two more releases are asked for those, and only their word timing is taken.
     */
    private suspend fun netease(q: LyricsQuery): List<Lyrics> = coroutineScope {
        val durMs = (q.duration ?: return@coroutineScope emptyList()) * 1000
        if (q.mainArtist.isBlank()) return@coroutineScope emptyList()
        // Searched by the title before its translation: with both it finds nothing.
        val name = LyricsNetease.titleBeforeTranslation(q.bareSong) ?: q.bareSong
        val found = neteaseGet("/api/cloudsearch/pc", "s" to "$name ${q.mainArtist}", "type" to "1", "limit" to "10")
        val ids = LyricsNetease.matches(found["result"]["songs"], q.bareSong, q.mainArtist, durMs)
        suspend fun lyrics(id: Long) =
            LyricsNetease.lyrics(neteaseGet("/api/song/lyric/v1", "id" to id.toString(), "lv" to "-1", "tv" to "-1", "rv" to "-1", "yv" to "-1"), durMs)
        val first = lyrics(ids.firstOrNull() ?: return@coroutineScope emptyList())
        if (first.any { it.provider == LyricsProvider.NeteaseWord }) return@coroutineScope first
        val word = ids.drop(1).take(2).map { id ->
            async {
                try {
                    lyrics(id).firstOrNull { it.provider == LyricsProvider.NeteaseWord }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }.awaitAll().firstNotNullOfOrNull { it }
        first + listOfNotNull(word)
    }

    companion object {
        const val NETEASE = "https://music.163.com"
        const val UNISON_API = "https://unison.betterlyrics.org/lyrics"
        const val LRCLIB_SEARCH = "https://lrclib.net/api/search"

        private fun nonBlank(v: JsonElement?): String? = v.str?.takeIf { it.isNotBlank() }

        /** A Unison answer's `data`: TTML (word or line timed), LRC (`richsync` is word timed) or plain text. */
        fun fromUnison(data: JsonElement?, videoId: String, durMs: Int): List<Lyrics> {
            val format = data["format"].str
            val text = data["lyrics"].str
            if (format == null || text == null) return emptyList()
            val lyrics: Lyrics? = when (format) {
                "ttml" -> {
                    val t = LyricsParse.ttml(text, durMs)
                    make(if (t.wordSynced) LyricsProvider.UnisonRich else LyricsProvider.UnisonSynced, t.lines, t.language, t.songwriters)
                }
                "lrc" -> make(
                    if (data["syncType"].str == "richsync") LyricsProvider.UnisonWord else LyricsProvider.UnisonSynced,
                    LyricsParse.lrc(text, durMs), data["language"].str, LyricsParse.lrcSongwriters(text),
                )
                "plain" -> make(LyricsProvider.UnisonPlain, LyricsParse.plain(text), null, emptyList())
                else -> null
            }
            // Who submitted them goes with the link to their page: both or neither.
            val name = nonBlank(data["submitter"]["displayName"])
            val key = nonBlank(data["submitter"]["keyId"])
            val named = name != null && key != null
            val credit = UnisonCredit(nonBlank(data["videoId"]) ?: videoId, name.takeIf { named }, key.takeIf { named })
            return listOfNotNull(lyrics?.copy(credit = credit))
        }

        /** lrclib.net's hits: the closest in length (within 3 s) that is not an instrumental, one with synced lyrics first. */
        fun fromLrclib(hits: List<JsonElement>, durMs: Int): List<Lyrics> {
            fun off(h: JsonElement) = h["duration"].double?.let { abs((it * 1000).toInt() - durMs) } ?: Int.MAX_VALUE
            val best = hits.filter { it["instrumental"].bool != true && off(it) <= 3000 }
                .minWithOrNull(compareBy<JsonElement>({ nonBlank(it["syncedLyrics"]) == null }, { off(it) }))
                ?: return emptyList()
            return lrclibHit(best, durMs)
        }

        /** The hits of a search by hand: as [fromLrclib] when the length was given, else the first with lyrics, one with synced lyrics before others. */
        fun fromLrclibSearch(hits: List<JsonElement>, durationSec: Int?): List<Lyrics> {
            if (durationSec != null && durationSec > 0) return fromLrclib(hits, durationSec.coerceAtMost(86_400) * 1000)
            val best = hits.filter { it["instrumental"].bool != true && (nonBlank(it["syncedLyrics"]) != null || nonBlank(it["plainLyrics"]) != null) }
                .minByOrNull { if (nonBlank(it["syncedLyrics"]) == null) 1 else 0 } ?: return emptyList()
            return lrclibHit(best, ((best["duration"].double ?: 0.0) * 1000).toInt())
        }

        private fun lrclibHit(best: JsonElement, durMs: Int): List<Lyrics> {
            val out = mutableListOf<Lyrics>()
            nonBlank(best["syncedLyrics"])?.let { t ->
                make(LyricsProvider.LrclibSynced, LyricsParse.lrc(t, durMs), null, LyricsParse.lrcSongwriters(t))?.let { out += it }
            }
            nonBlank(best["plainLyrics"])?.let { t ->
                make(LyricsProvider.LrclibPlain, LyricsParse.plain(t), null, emptyList())?.let { out += it }
            }
            return out
        }

        private val LyricsProvider.lrclib: Boolean get() = this == LyricsProvider.LrclibSynced || this == LyricsProvider.LrclibPlain

        internal fun make(provider: LyricsProvider, lines: List<LyricLine>, language: String?, writers: List<String>): Lyrics? =
            if (lines.isEmpty()) null else Lyrics(lines, LyricsParse.deriveSync(lines), provider, language, writers)
    }
}
