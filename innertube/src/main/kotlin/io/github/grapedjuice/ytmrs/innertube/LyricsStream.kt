package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import java.io.IOException

/** What a song's lyrics are looked up by. */
data class LyricsQuery(
    val videoId: String,
    /** The title, artists and album as YouTube gives them. */
    val song: String,
    val artist: String,
    val album: String?,
    /** Seconds; null when not known. */
    val duration: Int?,
    /** The title and artist to match by name alone (LRCLib): see [TitleClean.lyricsNames]. */
    val bareSong: String = song,
    val mainArtist: String = artist,
)

/** The Better Lyrics answer: a server-sent event for each of its providers. Pure functions. */
object LyricsStream {
    /** What to do with the proxy's answer. */
    enum class Answer {
        /** The stream. */
        Use,

        /** The request itself is bad. */
        Refused,

        /** The proxy does not take this build's key. */
        KeyRefused,

        /** No lyrics from it this time. */
        None,
    }

    /** The request's form. */
    fun form(q: LyricsQuery): List<Pair<String, String>> = buildList {
        add("videoId" to q.videoId)
        if (q.song.isNotEmpty()) add("song" to q.song)
        if (q.artist.isNotEmpty()) add("artist" to q.artist)
        if (q.duration != null && q.duration > 0) add("duration" to q.duration.toString())
        if (q.album != null) add("album" to q.album)
        add("alwaysFetchMetadata" to "false")
    }

    /** [keyed]: the request had this build's key with it, so a 401 (or a 403 from what is in front of the proxy) is about that. */
    fun answer(status: Int, keyed: Boolean = false): Answer = when (status) {
        200 -> Answer.Use
        400 -> Answer.Refused
        401, 403 -> if (keyed) Answer.KeyRefused else Answer.None
        else -> Answer.None
    }

    /** Whether a proxy that answered [status] is left alone for a while: not there, or broken. */
    fun downFor(status: Int): Boolean = status == 404 || status in 500..599

    /** How long (seconds) to ask nothing after a 429 that said [retryAfter]. */
    fun limitedFor(retryAfter: String?): Long = retryAfter?.trim()?.toLongOrNull()?.coerceIn(1, 3600) ?: 60

    /**
     * Whether a stream is a clean answer: one with its `metadata` or `done` event, and no
     * `error` event. An error also comes back as a 200, and would read as "no lyrics". Only the
     * caches go by this; what the stream holds is shown either way.
     */
    fun clean(body: String): Boolean {
        var answered = false
        for (line in body.lineSequence()) {
            if (!line.startsWith("event:")) continue
            when (line.substring(6).trim()) {
                "metadata", "done" -> answered = true
                "error" -> return false
            }
        }
        return answered
    }

    private fun json(s: String): JsonElement? = runCatching { InnerTube.json.parseToJsonElement(s) }.getOrNull()

    /** Every provider's lyrics out of a whole stream; one that comes again replaces its earlier lyrics. */
    fun parse(body: String, q: LyricsQuery): List<Lyrics> {
        val out = ArrayList<Lyrics>()
        var durMs = (q.duration ?: 0) * 1000
        var title = q.song
        var artist = q.artist
        fun put(p: LyricsProvider, lines: List<LyricLine>, language: String? = null, writers: List<String> = emptyList()) {
            val l = LyricsClient.make(p, lines, language, writers) ?: return
            out.removeAll { it.provider == p }
            out += l
        }
        for (block in body.replace("\r\n", "\n").split("\n\n")) {
            var event = ""
            val data = StringBuilder()
            for (line in block.split('\n')) {
                if (line.startsWith("event:")) {
                    event = line.substring(6).trim()
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim())
                }
            }
            if (data.isEmpty() || data.toString() == "[DONE]") continue
            val v = json(data.toString()) ?: continue
            if (event == "metadata") {
                (v["duration"].str?.toDoubleOrNull() ?: v["duration"].double)?.let { durMs = (it * 1000).toInt() }
                v["song"].str?.let { title = it }
                v["artist"].str?.let { artist = it }
                continue
            }
            val r = v["results"]
            fun text(key: String) = r[key].str?.takeIf { it.isNotEmpty() }
            // Some answer with the lyrics inside a JSON text.
            fun inner() = text("lyrics")?.let { json(it)["lyrics"].str }
            // One provider's lyrics that cannot be read cost only those.
            try {
                when (v["provider"].str) {
                    "lrclib" -> {
                        text("synced")?.let { put(LyricsProvider.LrclibSynced, LyricsParse.lrc(it, durMs), null, LyricsParse.lrcSongwriters(it)) }
                        text("plain")?.let { put(LyricsProvider.LrclibPlain, LyricsParse.plain(it)) }
                    }
                    "kugou" -> inner()?.let { put(LyricsProvider.LegatoSynced, LyricsParse.lrc(it, durMs), null, LyricsParse.lrcSongwriters(it)) }
                    "qq" -> inner()?.let { put(LyricsProvider.PortatoRich, LyricsQrc.parse(it, durMs, title, artist), null, LyricsQrc.songwriters(it)) }
                    "golyrics" -> text("lyrics")?.let { raw ->
                        val t = LyricsParse.ttml(json(raw)["ttml"].str ?: raw, durMs)
                        put(if (t.wordSynced) LyricsProvider.BetterRich else LyricsProvider.BetterSynced, t.lines, t.language, t.songwriters)
                    }
                    "binimum" -> text("lyrics")?.let { raw ->
                        val t = LyricsParse.ttml(raw, durMs)
                        val word = when (r["timingType"].str) {
                            "syllable" -> true
                            "line" -> false
                            else -> t.wordSynced
                        }
                        put(if (word) LyricsProvider.BiniRich else LyricsProvider.BiniSynced, t.lines, t.language, t.songwriters)
                    }
                    else -> {}
                }
            } catch (_: Exception) {
            }
        }
        return out
    }
}

/**
 * The lyrics proxy: a cache in front of Better Lyrics. An official build sends its key with each
 * request ([LyricsAccess]); a build without a key asks without. A proxy that is down, or says it is
 * asked too often, is left alone for a while, so it costs the next songs nothing.
 */
class LyricsProxy(
    private val http: OkHttpClient,
    private val url: String = URL,
    private val userAgent: String,
    /** What this build sends the proxy with a request, if it was given a key. */
    private val access: LyricsAccess? = null,
    /** A clock in ms that only goes forward. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** Its lyrics, and whether the answer was clean (see [LyricsStream.clean]). */
    class Got(val sources: List<Lyrics>, val clean: Boolean)

    @Volatile private var quietUntil = Long.MIN_VALUE

    /** The key was refused. It would be again, so the proxy is not asked any more. */
    @Volatile private var keyRefused = false

    /** For requests with the key, which is for the proxy's address alone: OkHttp would send it on to wherever a redirect points. */
    private val noRedirects by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    private fun quiet(seconds: Long) {
        quietUntil = clock() + seconds * 1000
    }

    /** The song's lyrics; nothing, and not clean, when the proxy cannot answer. Throws when it refuses the request. */
    suspend fun fetch(q: LyricsQuery): Got {
        val none = Got(emptyList(), false)
        if (keyRefused || clock() < quietUntil) return none
        val form = FormBody.Builder().apply { for ((k, v) in LyricsStream.form(q)) add(k, v) }.build()
        val address = url.toHttpUrl().newBuilder().addPathSegments("v2/lyrics").build()
        val keyed = access?.headers(address).orEmpty()
        val req = Request.Builder().url(address).header("User-Agent", userAgent)
            .apply { for ((k, v) in keyed) header(k, v) }.post(form).build()
        val resp = try {
            (if (keyed.isEmpty()) http else noRedirects).newCall(req).await(TIMEOUT_MS)
        } catch (_: IOException) {
            quiet(RETRY_S)
            return none
        }
        resp.use {
            when (LyricsStream.answer(it.code, keyed.isNotEmpty())) {
                LyricsStream.Answer.Refused -> throw ApiError(it.code, "")
                LyricsStream.Answer.KeyRefused -> {
                    keyRefused = true
                    return none
                }
                LyricsStream.Answer.None -> {
                    if (it.code == 429) {
                        quiet(LyricsStream.limitedFor(it.header("Retry-After")))
                    } else if (LyricsStream.downFor(it.code)) {
                        quiet(RETRY_S)
                    }
                    return none
                }
                LyricsStream.Answer.Use -> {
                    // An answer cut off is none.
                    val text = try {
                        bounded(it.body.source())
                    } catch (_: IOException) {
                        null
                    } ?: return none
                    return Got(LyricsStream.parse(text, q), LyricsStream.clean(text))
                }
            }
        }
    }

    private fun bounded(from: BufferedSource): String? {
        val b = Buffer()
        while (from.read(b, 64 * 1024) >= 0) if (b.size > MAX_BYTES) return null
        return b.readUtf8()
    }

    companion object {
        const val URL = "https://lyrics.aerimusic.app/"
        const val TIMEOUT_MS = 20_000L

        /** How long a proxy that failed is not asked again. */
        const val RETRY_S = 60L

        /** A longer answer is not lyrics. */
        private const val MAX_BYTES = 8L * 1024 * 1024
    }
}
