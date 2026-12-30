package io.github.grapedjuice.ytmrs.innertube

data class Thumb(val url: String, val width: Int, val height: Int)

/** A name, and the page it opens (a browse id) when it is linked. */
data class Link(val name: String, val id: String? = null)

/** A song or video. */
data class Track(
    val id: String,
    val title: String,
    val artists: List<Link> = emptyList(),
    val album: Link? = null,
    /** Seconds. */
    val duration: Int? = null,
    val thumbs: List<Thumb> = emptyList(),
    val trackNr: Int? = null,
    val plays: Long? = null,
    /** An official music video. */
    val musicVideo: Boolean = false,
    /** Any kind of video, not a song. */
    val video: Boolean = false,
    val explicit: Boolean = false,
    /**
     * This entry's own id in a playlist (`playlistSetVideoId`): a song added to a playlist twice
     * has one id but two of these. Null outside playlists.
     */
    val setVideoId: String? = null,
    /**
     * What deletes this song from the account's uploads (its `entityId`), when it is one of
     * them; null for any other song.
     */
    val uploadEntity: String? = null,
    /** When an episode came out, in YouTube's words ("Aug 19", "2d ago"). Only from a list of episodes, and not kept: it is said anew each time. */
    val published: String? = null,
) {
    /** One of the account's own uploads. */
    val uploaded: Boolean get() = uploadEntity != null || Uploads.uploaded(album?.id) || artists.any { Uploads.uploaded(it.id) }

    val artistLine: String get() = artists.joinToString(", ") { it.name }
}

/** What a card or shelf item opens. */
sealed interface Target {
    data class Song(val track: Track) : Target
    data class Album(val id: String) : Target
    data class Playlist(val id: String) : Target
    data class Artist(val id: String) : Target
}

/** What a card, row or page is. The app maps it to its own words; the module has none. */
enum class ItemKind { Song, Video, Album, Single, Ep, Playlist, Artist, Podcast, Episode, Other }

data class Card(
    val title: String,
    /**
     * The line under the title. For rows that open a page (search results) it holds "Playlist"
     * or "Artist" in English where YouTube gave no kind; use [kind] and [detail] instead.
     */
    @property:Deprecated("Use kind (for the type) and detail (the text YouTube sent); this one has English words in it.")
    val subtitle: String,
    val thumbs: List<Thumb>,
    val target: Target,
    /** Drawn as a circle: an artist. */
    val round: Boolean,
    val links: List<Link> = emptyList(),
    /** A song card's album, the browse id its menu offers. */
    val album: String? = null,
    /** What the card opens. */
    val kind: ItemKind = ItemKind.Other,
    /** The line under the title as YouTube sent it, with no words of ours added. */
    val detail: String = "",
)

sealed interface ShelfKind {
    data class Cards(val cards: List<Card>) : ShelfKind
    data class Songs(val tracks: List<Track>, val rows: Int) : ShelfKind
}

data class Shelf(
    val title: String,
    val strapline: String? = null,
    val strapThumb: String? = null,
    /** The account's own shelf ("Listen again"). */
    val own: Boolean = false,
    val kind: ShelfKind,
    /** Where the shelf's "More" or title link goes. */
    val more: BrowseRef? = null,
)

data class Chip(val title: String, val params: String?, val selected: Boolean)

data class HomePage(val chips: List<Chip>, val shelves: List<Shelf>, val continuation: String?)

data class Suggestion(val text: String, /** Removes this past search from the account's history. */ val forget: String? = null)

/** What a search answers about the words typed, when it took them for a misspelling. */
sealed interface Spelling {
    val words: String

    /** The results are for these words instead. */
    data class ShowingFor(override val words: String) : Spelling

    /** The results are for the words typed; these may have been meant. */
    data class DidYouMean(override val words: String) : Spelling
}

/** Where a search looks, as the tabs over music.youtube.com's results do: all of it, or only the account's library or uploads. */
enum class SearchScope { Everywhere, Library, Uploads }

/**
 * A search's own answer, before the searches of each kind: its Top result (what the words most likely
 * mean), the spelling it went by, and the artists, albums and playlists it ranked for them.
 */
data class SearchLead(
    val top: Card? = null,
    val spelling: Spelling? = null,
    val artists: List<Card> = emptyList(),
    val albums: List<Card> = emptyList(),
    val playlists: List<Card> = emptyList(),
)

/** One page of a filtered search, with the token for the next. */
data class SearchPage(
    val tracks: List<Track>,
    val continuation: String?,
    /** What the search says about the words typed. */
    val spelling: Spelling? = null,
)

/** Everything a search shows: its own answer, and one filtered search per kind. */
data class SearchResults(
    val query: String,
    val songs: List<Track>,
    val albums: List<Card>,
    val artists: List<Card>,
    val playlists: List<Card>,
    val videos: List<Track>,
    /** Shows and episodes: only asked for while podcasts are shown ([Podcasts.shown]). */
    val podcasts: List<Card> = emptyList(),
    val episodes: List<Track> = emptyList(),
    val spelling: Spelling? = null,
    /** YouTube Music's own Top result. */
    val lead: Card? = null,
    /** Listeners' playlists, on a shelf of their own; only when the search's own answer ranked no playlists. */
    val community: List<Card> = emptyList(),
    val scope: SearchScope = SearchScope.Everywhere,
    /** Whether the search's own answer came. Without it there is no [lead], though YouTube Music may well have one. */
    val answered: Boolean = true,
) {
    /** The words the spelling offers, or says it looked for instead. */
    val corrected: String? get() = spelling?.words

    val isEmpty: Boolean
        get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() && videos.isEmpty() && podcasts.isEmpty() && episodes.isEmpty() &&
            lead == null && community.isEmpty()

    /** The Top result; without one, the first artist when the query names one, otherwise the first song. */
    val top: Card?
        get() {
            lead?.let { return it }
            artists.firstOrNull()?.takeIf { names(query, it.title) }?.let { return it }
            val t = songs.firstOrNull() ?: return null
            return Card(t.title, t.artistLine, t.thumbs, Target.Song(t), round = false, links = t.artists, kind = if (t.video) ItemKind.Video else ItemKind.Song, detail = t.artistLine)
        }
}

/**
 * Whether [query] is [name], whatever its case, spaces and punctuation ("new jeans" is "NewJeans"). A name
 * of only symbols has nothing left to compare without them, and is compared as typed.
 */
private fun names(query: String, name: String): Boolean {
    fun bare(s: String): String {
        val kept = s.filter { it.isLetterOrDigit() || it.category == CharCategory.NON_SPACING_MARK || it.category == CharCategory.COMBINING_SPACING_MARK }
        return if (kept.any { it.isLetterOrDigit() }) kept else ""
    }
    val typed = bare(query)
    val called = bare(name)
    return if (typed.isEmpty() || called.isEmpty()) name.equals(query.trim(), ignoreCase = true) else typed.equals(called, ignoreCase = true)
}

/** Smallest thumbnail at least [minPx] wide, else the widest. */
fun pickThumb(thumbs: List<Thumb>, minPx: Int): Thumb? =
    thumbs.filter { it.width >= minPx }.minByOrNull { it.width } ?: thumbs.maxByOrNull { it.width }

/**
 * Asks Google's image CDN for a [px] square size, so covers are sharp where drawn without
 * downloading huge originals. Other hosts are returned unchanged.
 */
fun sized(url: String, px: Int): String {
    if (!url.contains("googleusercontent.com") && !url.contains("ggpht.com")) return url
    val i = url.lastIndexOf('=')
    if (i < 0) return url
    // A square one that asked to be cropped to fill keeps that, or it comes back in its
    // own shape and is drawn stretched.
    val crop = squareCrop(url.substring(i + 1))
    return url.substring(0, i) + "=w$px-h$px" + (if (crop) "-p" else "") + "-l90-rj"
}

/** Whether image options like `w120-h120-p-l90-rj` or `s120-c-k-no` ask for a square crop. */
private fun squareCrop(opts: String): Boolean {
    val parts = opts.split('-')
    if (parts.none { it == "p" || it == "c" }) return false
    fun num(prefix: Char) = parts.firstNotNullOfOrNull { p -> p.takeIf { it.startsWith(prefix) }?.drop(1)?.toIntOrNull() }
    val s = parts.any { it.startsWith('s') && it.drop(1).toIntOrNull() != null }
    val w = num('w')
    val h = num('h')
    return s || (w != null && h != null && w == h)
}

/** A YouTube video thumbnail's largest size. Not every video has it; keep the listed one as fallback. */
fun ytimgMax(url: String): String? {
    val rest = url.substringAfter("i.ytimg.com/vi/", "").takeIf { it.isNotEmpty() } ?: return null
    val id = rest.substringBefore('/').takeIf { it.isNotEmpty() } ?: return null
    return "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
}

/** The sizes covers are asked for in, in pixels. A drawn size rounds up to one, so screens share downloads and cache entries. */
private val COVER_BUCKETS = intArrayOf(256, 544, 1200)

/** The cover size to ask for when a cover is drawn [px] pixels wide: 256, 544 or 1200. */
fun coverBucket(px: Int): Int = COVER_BUCKETS.firstOrNull { it >= px } ?: COVER_BUCKETS.last()

/** The cover URL to load for [thumbs] drawn about [px] pixels wide. */
fun coverUrl(thumbs: List<Thumb>, px: Int): String? = coverUrls(thumbs, px).firstOrNull()

/**
 * The cover URLs to try for [thumbs] drawn about [px] pixels wide, best first. Google's image
 * CDN is asked for the size bucket. A video thumbnail drops the query that asks for a small
 * cropped copy and asks for a 16:9 size with no black bars (the full 1280 one above 320 px,
 * the 320 one below), then the 4:3 480 one every video has, then the listed one.
 */
fun coverUrls(thumbs: List<Thumb>, px: Int): List<String> {
    val bucket = coverBucket(px)
    val listed = pickThumb(thumbs, minOf(bucket, 544))?.url ?: return emptyList()
    val (base, name) = ytimgParts(listed) ?: return listOf(sized(listed, bucket))
    val first = when {
        bucket <= 320 -> "mqdefault.jpg"
        // Listed, so it is there; as large as the full one.
        name == "hq720.jpg" -> name
        else -> "maxresdefault.jpg"
    }
    return (coverFallbacks(base + first) + (base + name) + listed).distinct()
}

/**
 * The URLs to try, in order, for a cover asked for as [url]: a video thumbnail's larger or
 * smaller 16:9 size that is missing for some videos falls back to the 4:3 480 one every video
 * has. Any other URL is only itself.
 */
fun coverFallbacks(url: String): List<String> {
    val (base, name) = ytimgParts(url) ?: return listOf(url)
    if (url.contains('?')) return listOf(url)
    return when (name) {
        "maxresdefault.jpg", "hq720.jpg", "sddefault.jpg", "mqdefault.jpg" -> listOf(url, base + "hqdefault.jpg")
        else -> listOf(url)
    }
}

/**
 * Whether [url] is a video thumbnail in 4:3 with black bars above and below a 16:9 picture:
 * it is drawn from its middle three quarters.
 */
fun ytimgLetterboxed(url: String): Boolean {
    if (url.contains('?')) return false
    val name = ytimgParts(url)?.second ?: return false
    return name == "hqdefault.jpg" || name == "sddefault.jpg" || name == "default.jpg"
}

/** Whether [url] is a video's thumbnail (any size), which may have black bars around the picture. */
fun ytimgVideoThumb(url: String): Boolean = ytimgParts(url) != null

/** A video thumbnail URL's folder (`https://i.ytimg.com/vi/<id>/`) and file name, without the query; null for other URLs. */
private fun ytimgParts(url: String): Pair<String, String>? {
    if (!url.contains("ytimg.com/")) return null
    val rest = url.substringAfter("ytimg.com/vi/", "").ifEmpty { url.substringAfter("ytimg.com/vi_webp/", "") }
    if (rest.isEmpty()) return null
    val id = rest.substringBefore('/').takeIf { it.isNotEmpty() && it.length < rest.length } ?: return null
    val name = rest.substringAfter('/').substringBefore('?').substringBefore('#').replace(".webp", ".jpg")
    if (name.isEmpty() || name.contains('/')) return null
    return "https://i.ytimg.com/vi/$id/" to name
}

/**
 * Whether the playlist [id] is an endless mix ("RD..." radios and "My Mix"), not a list with an
 * end. YouTube Music's own playlists ("RDCLAK5uy_...") start with RD too but are fixed lists.
 */
fun isEndlessMix(id: String): Boolean = id.startsWith("RD") && !id.startsWith("RDCLAK") && id != Podcasts.NEW

/**
 * Whether the playlist [id] is an artist's songs in the account's library ("MPLA" and their
 * channel), the page behind "From your library" on theirs. It opens and plays as a playlist, but
 * only the account sees it: it can't be saved, shared or pinned.
 */
fun isLibraryArtist(id: String): Boolean = id.startsWith("MPLA")
