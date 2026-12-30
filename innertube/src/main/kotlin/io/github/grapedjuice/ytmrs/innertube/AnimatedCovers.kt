package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

/** A song to find an animated cover for. */
data class CoverSong(
    val id: String,
    val title: String,
    /** The name of the song's first artist alone, not the whole line of them. */
    val artist: String,
    /** Without it no clip is looked for: it could be the one of another album. */
    val album: String?,
)

/** How much the folder of clips may hold. */
private const val FOLDER_BYTES = 150L * 1024 * 1024

/** No clip is this long: a wrong answer must not fill the phone. */
private const val CLIP_BYTES = 32L * 1024 * 1024

/**
 * Animated covers: the short looping clips Apple Music shows in place of some albums' covers.
 * Found by searching Apple Music's catalogue for the song. What was found is remembered in the
 * file `index`, the clips themselves are kept in the folder `clips`. Both may be deleted at any time.
 */
class AnimatedCovers internal constructor(
    http: OkHttpClient,
    index: File,
    clips: File,
    /** The time in ms. */
    private val now: () -> Long,
    folderBytes: Long,
    clipBytes: Long,
) {
    constructor(http: OkHttpClient, index: File, clips: File, now: () -> Long = System::currentTimeMillis) :
        this(http, index, clips, now, FOLDER_BYTES, CLIP_BYTES)

    private val apple = CoverSearch(http, now)
    private val known = CoverIndex(index)
    private val files = CoverClips(http, clips, now, folderBytes, clipBytes)

    /**
     * The address (HLS) of the clip that stands in for the cover of [song], or null when it has
     * none: what was found before, else Apple Music's. When Apple can't be asked, the clip known
     * from before stays however old it is, and nothing is remembered.
     */
    suspend fun find(song: CoverSong): String? {
        val album = song.album
        // Without the album a clip can't be told from another album's.
        if (album.isNullOrBlank() || song.artist.isBlank()) return null
        return withContext(Dispatchers.IO) {
            val at = now()
            val before = known.get(song.id)
            if (before != null && before.isFresh(at)) return@withContext before.clip
            try {
                val clip = apple.clip(song, album)
                known.put(song.id, CoverIndex.Entry(clip, at))
                clip
            } catch (_: IOException) {
                // Told to stop, not broken.
                ensureActive()
                known.get(song.id)?.clip
            }
        }
    }

    /**
     * The clip at [url], from [find], as a whole MP4 on the phone, in the rendition for a cover
     * [side] px across. Null when it did not load. The file may be removed once other clips were
     * loaded after it: ask again rather than keeping it.
     */
    suspend fun load(url: String, side: Int): File? = files.load(url, side)

    /**
     * The clip of [song] that [load] left on the phone for [side], or null. Asks nobody, and only
     * the song's id counts: how long ago the clip was found doesn't matter.
     */
    suspend fun kept(song: CoverSong, side: Int): File? = withContext(Dispatchers.IO) {
        known.get(song.id)?.clip?.let { files.kept(it, side) }
    }
}

/**
 * Asks for [url] as a browser would and hands the answer to [read], which may block. Cancelling the
 * coroutine drops the connection, also halfway through the answer.
 */
internal suspend fun <T> OkHttpClient.readAnswer(
    url: HttpUrl,
    timeoutMs: Long,
    headers: List<Pair<String, String>> = emptyList(),
    read: (Response) -> T,
): T {
    val request = Request.Builder().url(url).header("User-Agent", InnerTube.WEB_UA).apply { for ((k, v) in headers) header(k, v) }.build()
    val call = newCall(request)
    return call.await(timeoutMs).use { r -> call.reading { read(r) } }
}

/** Looks songs up in Apple Music's catalogue, with the token its web player uses. */
internal class CoverSearch(private val http: OkHttpClient, private val now: () -> Long) {
    /** [expires] is in seconds, as the token has it. */
    class Token(val jwt: String, val expires: Long)

    /** Held while the token is fetched: the others wait for it. */
    private val lock = Mutex()
    private var held: Token? = null

    /** When there was no token to be had, or Apple refused it (s). */
    private var deniedAt: Long? = null

    /**
     * The clip of [song] from [album], or null when Apple answered and has none. Throws an
     * [IOException] when that can't be told, as something could not be asked.
     */
    suspend fun clip(song: CoverSong, album: String): String? {
        val jwt = token()
        val search = SEARCH.newBuilder()
            .addQueryParameter("term", CoverMatch.term(song.artist, CoverMatch.cleanTitle(song.title), album))
            .addQueryParameter("types", "songs")
            .addQueryParameter("limit", "10")
            .addQueryParameter("extend", "editorialVideo")
            .addQueryParameter("include", "albums")
            .build()
        val results = ask(search, jwt)["results"] as? JsonObject ?: throw IOException("Apple Music: no results in the answer")
        // No songs at all leaves the list out.
        val hits = results["songs"]["data"].items.map { CoverMatch.Hit(it) }
        val albums = HashSet<String>()
        var failure: IOException? = null
        for (hit in CoverMatch.candidates(hits, song.title, song.artist, album)) {
            val a = hit.json["attributes"]
            CoverMatch.motion(a["editorialVideo"])?.let { return it }
            // The song's album has the clip, more often than the song itself. Search results seldom
            // carry the album's link: its id is also in the song's own web address.
            val id = hit.json["relationships"]["albums"]["data"][0]["id"].str ?: a["url"].str?.let(CoverMatch::albumId) ?: continue
            // Several hits can be on one album.
            if (!albums.add(id)) continue
            try {
                val url = ALBUMS.newBuilder().addPathSegment(id).addQueryParameter("extend", "editorialVideo").build()
                val data = ask(url, jwt)["data"] as? JsonArray ?: throw IOException("Apple Music: no album in the answer")
                CoverMatch.motion(data.items.firstOrNull()["attributes"]["editorialVideo"])?.let { return it }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Apple has no such album: that is an answer, and there is no clip.
                if (e !is ApiError || e.status != 404) failure = e
            }
        }
        if (failure != null) throw failure
        return null
    }

    private suspend fun ask(url: HttpUrl, jwt: String): JsonElement {
        val headers = listOf("Authorization" to "Bearer $jwt", "Origin" to "https://music.apple.com", "Referer" to "https://music.apple.com/")
        val text: String? = http.readAnswer(url, API_MS, headers) { r ->
            when {
                r.code == 401 || r.code == 403 -> null
                !r.isSuccessful -> throw ApiError(r.code, "Apple Music")
                else -> r.body.wholeText()
            }
        }
        if (text == null) {
            refused(jwt)
            throw IOException("Apple Music: token refused")
        }
        return try {
            InnerTube.json.parseToJsonElement(text)
        } catch (e: IllegalArgumentException) {
            throw IOException("Apple Music: not JSON", e)
        }
    }

    private suspend fun refused(jwt: String) = lock.withLock {
        // Another one may have been fetched meanwhile.
        if (held?.jwt == jwt) {
            held = null
            deniedAt = now() / 1000
        }
    }

    /** The token Apple Music's web player sends, from its own script. */
    private suspend fun token(): String = lock.withLock {
        val at = now() / 1000
        val old = held
        if (old != null && at + 60 < old.expires) return@withLock old.jwt
        val denied = deniedAt
        if (denied != null && at - denied in 0L until BACK_OFF_S) throw IOException("Apple Music: no token for now")
        val fresh = fetchToken(at)
        held = fresh
        deniedAt = if (fresh == null) at else null
        fresh?.jwt ?: throw IOException("Apple Music: no token in its pages")
    }

    /** Null when Apple's pages came and none had a token; throws when one of them did not come. */
    private suspend fun fetchToken(at: Long): Token? {
        val home = page(BROWSE)
        var failure: IOException? = null
        for (script in scripts(home)) {
            val url = BROWSE.resolve(script) ?: continue
            try {
                tokenIn(page(url), at)?.let { return it }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                failure = e
            }
        }
        if (failure != null) throw failure
        return null
    }

    /** A page's text whatever its status: an error page was answered too, and has no token. */
    private suspend fun page(url: HttpUrl): String = http.readAnswer(url, PAGE_MS) { it.body.wholeText() }

    companion object {
        /** Leads on to another page: the client follows. */
        private val BROWSE = "https://music.apple.com/us/browse".toHttpUrl()
        private val SEARCH = "https://amp-api.music.apple.com/v1/catalog/us/search".toHttpUrl()
        private val ALBUMS = "https://amp-api.music.apple.com/v1/catalog/us/albums".toHttpUrl()
        private const val PAGE_MS = 20_000L
        private const val API_MS = 15_000L

        /** How long Apple is left alone once it had no token, or refused the one it gave (s). */
        private const val BACK_OFF_S = 30 * 60L

        private fun places(text: String, what: String): Sequence<Int> =
            generateSequence(text.indexOf(what)) { text.indexOf(what, it + what.length) }.takeWhile { it >= 0 }

        /** The paths of the web player's scripts in its page: `/assets/index~<hash>.js`. */
        fun scripts(html: String): List<String> = places(html, "/assets/index")
            .map { at ->
                val end = html.indexOfAny(charArrayOf('"', '\''), at)
                html.substring(at, if (end < 0) html.length else end)
            }
            .filter { it.endsWith(".js") }.distinct().toList()

        /** The first token in a script that is still good at [at] (s). */
        fun tokenIn(js: String, at: Long): Token? = places(js, "eyJ").mapNotNull { from ->
            var end = from
            while (end < js.length && isTokenChar(js[end])) end++
            val jwt = js.substring(from, end)
            val expires = if (jwt.count { it == '.' } == 2) jwtExpiry(jwt) else null
            if (expires != null && expires > at) Token(jwt, expires) else null
        }.firstOrNull()

        private fun isTokenChar(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_' || c == '.'

        /** When [jwt] expires (s), if it reads. */
        fun jwtExpiry(jwt: String): Long? = try {
            val payload = Base64.getUrlDecoder().decode(jwt.split('.').getOrNull(1).orEmpty().trimEnd('='))
            InnerTube.json.parseToJsonElement(payload.decodeToString())["exp"].long
        } catch (_: IllegalArgumentException) {
            // Neither Base64 nor JSON.
            null
        }
    }
}

/** What was found for each song, kept in [file]. Once that is deleted, what it had is forgotten too. */
internal class CoverIndex(private val file: File) {
    /** The clip's address, null when there was none, and when it was looked up (ms). */
    class Entry(val clip: String?, val at: Long) {
        /** Found clips are trusted for a month (links do move), misses for a few days. */
        fun isFresh(now: Long): Boolean {
            val age = now - at
            return age < (if (clip != null) FOUND_MS else MISS_MS)
        }
    }

    /** Held while writing too, so the file ends up with the latest. */
    private val lock = Mutex()
    private var songs: HashMap<String, Entry>? = null

    /** Whether the file was there when it was last read or written. */
    private var onDisk = false

    suspend fun get(id: String): Entry? = lock.withLock { loaded()[id] }

    suspend fun put(id: String, entry: Entry) = lock.withLock {
        do {
            val all = loaded()
            all[id] = entry
            if (all.size > MOST) {
                val oldest = all.entries.sortedWith(compareBy<Map.Entry<String, Entry>>({ it.value.at }, { it.key })).take(all.size - MOST).map { it.key }
                for (k in oldest) all.remove(k)
            }
        } while (!write(all))
    }

    private fun isGone(): Boolean = onDisk && !file.exists()

    private fun loaded(): HashMap<String, Entry> {
        val here = songs
        if (here != null && !isGone()) return here
        onDisk = file.exists()
        return read().also { songs = it }
    }

    private fun read(): HashMap<String, Entry> {
        val out = HashMap<String, Entry>()
        val saved = try {
            InnerTube.json.parseToJsonElement(file.readText()) as? JsonObject
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            // Damaged: start again.
            null
        }
        for ((id, e) in saved.orEmpty()) {
            val at = e["at"].long ?: continue
            out[id] = Entry(e["clip"].str, at)
        }
        return out
    }

    /** False when the file was deleted just now: [all] is out of date then. */
    private fun write(all: Map<String, Entry>): Boolean {
        val text = buildJsonObject {
            for ((id, e) in all) {
                putJsonObject(id) {
                    put("clip", e.clip)
                    put("at", e.at)
                }
            }
        }.toString()
        val tmp = File("${file.path}.tmp")
        try {
            file.absoluteFile.parentFile?.mkdirs()
            tmp.writeText(text)
            if (isGone()) {
                tmp.delete()
                return false
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            onDisk = true
        } catch (_: IOException) {
            // Still known until the app is closed.
            tmp.delete()
        }
        return true
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val FOUND_MS = 30 * DAY_MS
        const val MISS_MS = 3 * DAY_MS
        const val MOST = 3000
    }
}
