package io.github.grapedjuice.ytmrs.player.elsewhere

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.albumsNamed
import io.github.grapedjuice.ytmrs.innertube.await
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.player.transfer.ImportMatch
import io.github.grapedjuice.ytmrs.player.transfer.Pace
import io.github.grapedjuice.ytmrs.player.transfer.SongFinder
import io.github.grapedjuice.ytmrs.player.transfer.WantedSong
import io.github.grapedjuice.ytmrs.player.transfer.YtmSongSearch
import kotlinx.serialization.json.JsonElement
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.Inet4Address
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** What a link to another music service names. */
sealed interface ElsewhereLink {
    data class SpotifyTrack(val id: String) : ElsewhereLink
    data class SpotifyAlbum(val id: String) : ElsewhereLink

    /** A whole playlist: for the import page. */
    data class SpotifyPlaylist(val id: String) : ElsewhereLink

    /** [country] is the store the link is from: ids can differ between them. */
    data class AppleSong(val id: String, val country: String) : ElsewhereLink
    data class AppleAlbum(val id: String, val country: String) : ElsewhereLink
    data class Shazam(val id: String) : ElsewhereLink
    data class TikTokVideo(val user: String, val id: String) : ElsewhereLink

    /** A sound, by the name in its link: its page says no more without a browser. */
    data class TikTokSound(val name: String) : ElsewhereLink

    /** A short link, which only says what it stands for when it is asked. */
    data class Short(val url: String) : ElsewhereLink
}

/** What such a link is on YouTube Music. */
sealed interface ElsewhereFound {
    /** Surely the song. */
    data class Song(val track: Track) : ElsewhereFound

    /** Surely the album. */
    data class Page(val target: Target) : ElsewhereFound

    /** Nothing surely it: what to search for. */
    data class Search(val query: String) : ElsewhereFound

    /** A whole playlist, by its own [link]: one to import. */
    data class Playlist(val link: String) : ElsewhereFound

    /** The link can't be read, or names no song (a video's own sound). */
    data object Nothing : ElsewhereFound
}

/** Reads links to other music services: the same rules the desktop app reads them by. */
object ElsewhereLinks {
    private val EDGE = charArrayOf('<', '>', '(', ')', '"', '\'', ',', '.', '!', ';')

    /** The link in [word], if it is one of these services'. Look-alike hosts, ports and sign-ins in the address are not. */
    fun parse(word: String): ElsewhereLink? {
        val w = word.trim(*EDGE)
        SPOTIFY_URI.matchEntire(w)?.let { m ->
            val kind = m.groupValues[1].lowercase()
            val id = m.groupValues[2]
            return when (kind) {
                "track" -> ElsewhereLink.SpotifyTrack(id)
                "album" -> ElsewhereLink.SpotifyAlbum(id)
                "playlist" -> ElsewhereLink.SpotifyPlaylist(id)
                else -> null
            }
        }
        val scheme = w.indexOf("://")
        if (scheme >= 0 && !w.take(scheme).equals("https", ignoreCase = true) && !w.take(scheme).equals("http", ignoreCase = true)) return null
        val rest = (if (scheme >= 0) w.substring(scheme + 3) else w).substringBefore('#')
        val address = rest.substringBefore('?')
        val query = rest.substringAfter('?', "")
        if ('/' !in address) return null
        val full = address.substringBefore('/').lowercase()
        val host = full.removePrefix("www.").let { if (it == full) full.removePrefix("m.") else it }
        return parse(host, address.substringAfter('/').split('/').filter { it.isNotEmpty() }, query)
    }

    private fun parse(host: String, path: List<String>, query: String): ElsewhereLink? = when (host) {
        "open.spotify.com" -> path.filter { !it.startsWith("intl-") && it != "embed" }.let { p ->
            // /user/<username>/playlist/<id> is still used by older Spotify share links.
            if (p.size == 4 && p[0] == "user" && p[2] == "playlist" && spotifyId(p[3])) {
                return@let ElsewhereLink.SpotifyPlaylist(p[3])
            }
            val id = p.getOrNull(1)?.takeIf { p.size == 2 && spotifyId(it) }
            when {
                id == null -> null
                p[0] == "track" -> ElsewhereLink.SpotifyTrack(id)
                p[0] == "album" -> ElsewhereLink.SpotifyAlbum(id)
                p[0] == "playlist" -> ElsewhereLink.SpotifyPlaylist(id)
                else -> null
            }
        }
        "spotify.link", "spotify.app.link" -> code(path)?.let { ElsewhereLink.Short("https://$host/$it") }
        "music.apple.com", "geo.music.apple.com" -> apple(path, query)
        "shazam.com" -> {
            // Perhaps after a language: /de-de/song/<id>/<name>.
            val first = path.firstOrNull().orEmpty()
            val language = first !in SHAZAM_KINDS && first.length <= 5 && first.all { it in 'a'..'z' || it in 'A'..'Z' || it == '-' }
            val p = if (language) path.drop(1) else path
            p.getOrNull(1)?.takeIf { p[0] in SHAZAM_KINDS && digits(it) }?.let { ElsewhereLink.Shazam(it) }
        }
        "tiktok.com" -> when {
            path.size == 3 && path[1] == "video" && path[0].startsWith('@') && handle(path[0].drop(1)) && digits(path[2]) ->
                ElsewhereLink.TikTokVideo(path[0].drop(1), path[2])
            path.size == 2 && path[0] == "music" -> soundName(path[1])?.let { ElsewhereLink.TikTokSound(it) }
            path.size == 2 && path[0] == "t" -> code(path.drop(1))?.let { ElsewhereLink.Short("https://www.tiktok.com/t/$it/") }
            else -> null
        }
        "vm.tiktok.com", "vt.tiktok.com" -> code(path)?.let { ElsewhereLink.Short("https://$host/$it/") }
        else -> null
    }

    private fun apple(path: List<String>, query: String): ElsewhereLink? {
        val store = path.firstOrNull()?.takeIf { it.length == 2 && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' } }
        val p = if (store != null) path.drop(1) else path
        val country = store?.lowercase() ?: "us"
        // album/<name>/<id> or album/<id>, the same for song.
        val id = p.lastOrNull()?.takeIf { digits(it) && p.size <= 3 } ?: return null
        return when (p[0]) {
            "song" -> ElsewhereLink.AppleSong(id, country)
            "album" -> {
                val song = query.split('&').firstOrNull { it.startsWith("i=") }?.drop(2)?.takeIf(::digits)
                if (song != null) ElsewhereLink.AppleSong(song, country) else ElsewhereLink.AppleAlbum(id, country)
            }
            else -> null
        }
    }

    internal fun digits(s: String): Boolean = s.length in 1..20 && s.all { it in '0'..'9' }

    private fun plain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    internal fun spotifyId(s: String): Boolean = s.length == 22 && s.all(::plain)

    /** A short link's code, when it is all there is in [path]. */
    private fun code(path: List<String>): String? = path.singleOrNull()?.takeIf { it.length in 4..32 && it.all { c -> plain(c) || c == '-' || c == '_' } }

    private val SPOTIFY_URI = Regex("""spotify:(?:user:[^:\s]+:)?(track|album|playlist):([A-Za-z0-9]{22})""", RegexOption.IGNORE_CASE)

    private fun handle(s: String): Boolean = s.length in 1..40 && s.all { plain(it) || it == '_' || it == '.' }

    /** A sound's name from its link's `Never-Gonna-Give-You-Up-6705100960446122754`. */
    private fun soundName(slug: String): String? {
        val cut = slug.lastIndexOf('-')
        if (cut < 0 || !digits(slug.substring(cut + 1))) return null
        // Names in other scripts come percent-encoded.
        val name = try {
            URLDecoder.decode(slug.take(cut), "UTF-8")
        } catch (_: IllegalArgumentException) {
            return null
        }
        return name.replace('-', ' ').split(' ').filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null }
    }

    private val SHAZAM_KINDS = setOf("song", "track")
}

/**
 * Songs and albums linked from other services, found on YouTube Music. The link's public page is
 * read for the title, the artists and the length, and those are searched for. Only those services'
 * own addresses are asked, over https, with a short timeout and a cap on how much is read; a
 * redirect anywhere else is refused, and so is an address on this phone or its local network.
 */
class Elsewhere(http: OkHttpClient, private val api: InnerTube) {
    private val http = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(PublicDns(http.dns))
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val finder = SongFinder(YtmSongSearch(api), Pace())

    /** What [link] is on YouTube Music. Throws an [IOException] when the network fails. Off the main thread. */
    suspend fun find(link: ElsewhereLink): ElsewhereFound = when (val r = read(link)) {
        is ElsewhereRead.Song -> {
            val hit = finder.find(r.song)
            // Asked for by its id, it comes in the app's language.
            if (hit != null && hit.sure) ElsewhereFound.Song(inOwnWords(hit.track)) else ElsewhereFound.Search(ImportMatch.queries(r.song).first())
        }
        is ElsewhereRead.Album -> {
            val query = "${r.title} ${r.artist}"
            val card = api.albumsNamed(query).firstOrNull { AlbumMatch.same(it.title, it.subtitle, r.title, r.artist) }
            if (card != null) ElsewhereFound.Page(card.target) else ElsewhereFound.Search(query)
        }
        is ElsewhereRead.Name -> ElsewhereFound.Search(r.query)
        is ElsewhereRead.Playlist -> ElsewhereFound.Playlist(r.link)
        null -> ElsewhereFound.Nothing
    }

    private suspend fun inOwnWords(t: Track): Track = try {
        api.song(t.id) ?: t
    } catch (_: IOException) {
        t
    }

    /** What the link's page says it is; null when it names no song. */
    private suspend fun read(asked: ElsewhereLink): ElsewhereRead? {
        var link = asked
        // A short link's page is kept for when it is the page wanted (a TikTok video's).
        var page: String? = null
        if (link is ElsewhereLink.Short) {
            val (at, body) = get(link.url) ?: return null
            page = body
            link = ElsewhereLinks.parse(at.toString())?.takeIf { it !is ElsewhereLink.Short } ?: return null
        }
        return when (link) {
            is ElsewhereLink.SpotifyTrack -> spotifySong(link.id)
            is ElsewhereLink.SpotifyAlbum -> ElsewhereParse.spotifyAlbum(get("https://open.spotify.com/embed/album/${link.id}")?.second)
            is ElsewhereLink.SpotifyPlaylist -> ElsewhereRead.Playlist("https://open.spotify.com/playlist/${link.id}")
            is ElsewhereLink.AppleSong -> apple(link.id, link.country)
            is ElsewhereLink.AppleAlbum -> apple(link.id, link.country)
            is ElsewhereLink.Shazam -> {
                val v = ElsewhereParse.json(get("https://amp.shazam.com/discovery/v5/en/US/web/-/track/${link.id}")?.second)
                // Apple's details have the length, which makes the match surer.
                val more = v["trackadamid"].str?.takeIf(ElsewhereLinks::digits)?.let { try { apple(it, "us") } catch (_: IOException) { null } }
                more as? ElsewhereRead.Song ?: ElsewhereParse.shazam(v)
            }
            is ElsewhereLink.TikTokVideo -> when (val s = ElsewhereParse.tikTok(page ?: get("https://www.tiktok.com/@${link.user}/video/${link.id}")?.second)) {
                is TikTokSound.Apple -> apple(s.id, "us")
                is TikTokSound.Spotify -> spotifySong(s.id)
                is TikTokSound.Named -> ElsewhereRead.Song(s.song)
                null -> null
            }
            is ElsewhereLink.TikTokSound -> link.name.takeUnless(ElsewhereParse::ownSound)?.let { ElsewhereRead.Name(it) }
            is ElsewhereLink.Short -> null
        }
    }

    private suspend fun spotifySong(id: String): ElsewhereRead? = ElsewhereParse.spotifySong(get("https://open.spotify.com/embed/track/$id")?.second)

    private suspend fun apple(id: String, country: String): ElsewhereRead? =
        ElsewhereParse.apple(ElsewhereParse.json(get("https://itunes.apple.com/lookup?id=$id&country=$country")?.second))

    /** The page at [url] and the address it ended up at; null when the service has none there, or sends elsewhere. */
    private suspend fun get(url: String): Pair<HttpUrl, String>? {
        var at = url.toHttpUrlOrNull() ?: return null
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(at)) return null
            http.newCall(Request.Builder().url(at).header("User-Agent", UA).build()).await(TIMEOUT_MS).use { r ->
                if (r.isRedirect) {
                    at = r.header("Location")?.let { at.resolve(it) } ?: return null
                    return@repeat
                }
                if (r.code != 200) return null
                val source = r.body.source()
                // Reads one byte past the cap, to tell a page that is too big.
                if (source.request(MAX_BYTES + 1)) return null
                return at to source.buffer.readUtf8()
            }
        }
        return null
    }

    /** The system's lookup, without addresses on this phone or a local network. */
    private class PublicDns(private val base: Dns) : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            base.lookup(hostname).filter { isPublic(it) }.ifEmpty { throw UnknownHostException("$hostname has no public address") }
    }

    internal companion object {
        /** A TikTok page is about 450 KB; the rest are far smaller. */
        const val MAX_BYTES = 2L shl 20
        const val MAX_REDIRECTS = 5
        const val TIMEOUT_MS = 10_000L

        /** TikTok answers a browser with the video's details, and a client it does not know without. */
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

        val HOSTS = setOf(
            "open.spotify.com", "spotify.link", "spotify.app.link", "itunes.apple.com", "amp.shazam.com", "www.tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com",
        )

        fun allowed(url: HttpUrl): Boolean = url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.host in HOSTS

        /** Whether [a] is on the internet. */
        fun isPublic(a: InetAddress): Boolean {
            val b = a.address.map { it.toInt() and 0xff }
            if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            return if (a is Inet4Address) b[0] != 0 && b[0] != 255 && !(b[0] == 100 && b[1] in 64..127) else b[0] and 0xfe != 0xfc
        }
    }
}

/** What a page was found to name. */
internal sealed interface ElsewhereRead {
    data class Song(val song: WantedSong) : ElsewhereRead
    data class Album(val title: String, val artist: String) : ElsewhereRead

    /** Only a name to search for. */
    data class Name(val query: String) : ElsewhereRead
    data class Playlist(val link: String) : ElsewhereRead
}

/** The song in a TikTok video: the id of what was heard in it, or its name. */
internal sealed interface TikTokSound {
    data class Apple(val id: String) : TikTokSound
    data class Spotify(val id: String) : TikTokSound
    data class Named(val song: WantedSong) : TikTokSound
}

internal object ElsewhereParse {
    fun json(text: String?): JsonElement? = text?.let { runCatching { InnerTube.json.parseToJsonElement(it) }.getOrNull() }

    /** The JSON in the page's script with [id]. */
    private fun script(html: String?, id: String): JsonElement? {
        val open = "<script id=\"$id\" type=\"application/json\">"
        if (html == null) return null
        val from = html.indexOf(open).takeIf { it >= 0 } ?: return null
        val to = html.indexOf("</script>", from).takeIf { it >= 0 } ?: return null
        return json(html.substring(from + open.length, to))
    }

    private fun spotify(html: String?): JsonElement? = script(html, "__NEXT_DATA__")["props"]["pageProps"]["state"]["data"]["entity"]

    fun spotifySong(html: String?): ElsewhereRead? {
        val e = spotify(html)
        return song(e["name"].str ?: e["title"].str, e["artists"].items.mapNotNull { it["name"].str }, e["duration"].long?.let(::seconds))
    }

    fun spotifyAlbum(html: String?): ElsewhereRead? {
        val e = spotify(html)
        return album(e["name"].str ?: e["title"].str, e["subtitle"].str)
    }

    /** The song or album in an iTunes Lookup answer. */
    fun apple(v: JsonElement?): ElsewhereRead? {
        val r = v["results"][0]
        return when (r["wrapperType"].str) {
            "track" -> song(r["trackName"].str, listOfNotNull(r["artistName"].str), r["trackTimeMillis"].long?.let(::seconds))
            "collection" -> album(r["collectionName"].str, r["artistName"].str)
            else -> null
        }
    }

    fun shazam(v: JsonElement?): ElsewhereRead? = song(v["title"].str, listOfNotNull(v["subtitle"].str), null)

    /** The sound a TikTok video's page names; null for the video's own. */
    fun tikTok(html: String?): TikTokSound? {
        val music = script(html, "__UNIVERSAL_DATA_FOR_REHYDRATION__")["__DEFAULT_SCOPE__"]["webapp.video-detail"]["itemInfo"]["itemStruct"]["music"]
        val ids = music["tt2dsp"]["tt_to_dsp_song_infos"].items.mapNotNull { it["SongId"].str }
        ids.firstOrNull(ElsewhereLinks::digits)?.let { return TikTokSound.Apple(it) }
        ids.firstOrNull(ElsewhereLinks::spotifyId)?.let { return TikTokSound.Spotify(it) }
        val title = music["title"].str ?: return null
        if (music["original"].bool == true || ownSound(title)) return null
        val named = song(title, listOfNotNull(music["authorName"].str), null) as? ElsewhereRead.Song ?: return null
        return TikTokSound.Named(named.song)
    }

    /** "original sound - someone": a video's own sound, which no service knows as a song. */
    fun ownSound(name: String): Boolean = name.trim().lowercase().let { n -> listOf("original sound", "son original", "sonido original").any { n.startsWith(it) } }

    /** Milliseconds to the nearest second. */
    private fun seconds(ms: Long): Int = ((ms.coerceAtLeast(0) + 500) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private fun song(name: String?, artists: List<String>, seconds: Int?): ElsewhereRead? {
        val n = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val a = artists.map { it.trim() }.filter { it.isNotEmpty() }
        return if (a.isEmpty()) null else ElsewhereRead.Song(WantedSong(n, a, duration = seconds))
    }

    private fun album(title: String?, artist: String?): ElsewhereRead? {
        val t = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return artist?.trim()?.takeIf { it.isNotEmpty() }?.let { ElsewhereRead.Album(t, it) }
    }
}

internal object AlbumMatch {
    /**
     * An album result with the title, credited to the artist. Another edition, or a credit that
     * only has the artist's name in it ("Rick Astley Tribute Band"), is not surely it.
     */
    fun same(hitTitle: String, hitSubtitle: String, title: String, artist: String): Boolean {
        val t = ImportMatch.norm(title)
        val a = ImportMatch.norm(artist)
        if (t.isEmpty() || a.isEmpty() || ImportMatch.norm(hitTitle) != t) return false
        // "Album • Rick Astley • 1987": one of the parts is the credit as a whole
        // ("Tyler, The Creator & Kali Uchis") or has the artist alone in it.
        return hitSubtitle.split('•', '·').any { part -> ImportMatch.norm(part) == a || part.split(",", "&", " and ", " x ").any { ImportMatch.norm(it) == a } }
    }
}
