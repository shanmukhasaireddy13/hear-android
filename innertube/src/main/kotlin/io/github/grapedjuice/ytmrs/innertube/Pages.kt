package io.github.grapedjuice.ytmrs.innertube

// Models of the pages beyond home and search: albums, playlists, artists, the up-next
// queue, mood and genre pages, charts and new releases. None of them holds text of ours:
// kinds are enums for the app to name, everything else is what YouTube Music sent.

/** What a Play, Shuffle or Radio button starts: a `watch` endpoint's ids. */
data class WatchRef(val videoId: String? = null, val playlistId: String? = null, val params: String? = null)

/** A page behind a "More" or "Show all" link. [pageType] is YouTube's own (`MUSIC_PAGE_TYPE_...`). */
data class BrowseRef(val browseId: String, val params: String? = null, val pageType: String? = null)

/** An album, single or EP. */
data class AlbumPage(
    /** The `MPRE...` browse id the page was asked for. */
    val id: String,
    val title: String,
    /** [ItemKind.Album], [ItemKind.Single] or [ItemKind.Ep]. */
    val kind: ItemKind,
    val year: Int?,
    val artists: List<Link>,
    val thumbs: List<Thumb>,
    val description: String?,
    val explicit: Boolean,
    /** Rows with the album's artists, cover and album filled in where the rows leave them out. */
    val tracks: List<Track>,
    /** The sum of the tracks' lengths, in seconds. */
    val durationSec: Int,
    /** The album's playlist (`OLAK5uy_...`): "play all". */
    val playlistId: String?,
    val shuffle: WatchRef?,
    /** "Start mix". */
    val mix: WatchRef?,
    /** "Other versions", "More from the artist" and the like, as the page lists them. */
    val more: List<Shelf>,
    /** The artist's round photo beside their name, when the page has one. */
    val artistThumbs: List<Thumb> = emptyList(),
) {
    val trackCount: Int get() = tracks.size
}

/** A playlist or mix: its header and first page of tracks. */
data class PlaylistPage(
    /** The playlist id without `VL`. */
    val id: String,
    val title: String,
    /** Who made it, with a channel id when the page links one. */
    val owners: List<Link>,
    val thumbs: List<Thumb>,
    /** The count the header gives. Without one, the tracks loaded, or null while there are more to load. */
    val count: Long?,
    /** The loaded tracks' lengths, in seconds. */
    val durationSec: Int,
    val description: String?,
    val tracks: List<Track>,
    /** The token for the next page, or null when this is all of it. */
    val continuation: String?,
    val shuffle: WatchRef?,
    val mix: WatchRef?,
    /** One of the signed-in account's own playlists: the page has the editable header. */
    val owned: Boolean = false,
)

/**
 * Joining a playlist's pages. A later page can bring rows already shown (YouTube sometimes
 * answers a continuation with the list from the top), so only rows not seen yet are kept.
 * A row is known by its playlist entry id when it has one, so a song deliberately added
 * twice shows twice; by its video id otherwise.
 */
object PlaylistPaging {
    /** The rows of [page] not in [seen] (which gains them), each once. */
    fun fresh(page: List<Track>, seen: MutableSet<String>): List<Track> = page.filter { seen.add(key(it)) }

    /** What tells one row from another. */
    fun key(t: Track): String = t.setVideoId?.let { "set:$it" } ?: t.id
}

/** One more page of a playlist. */
data class TrackPage(val tracks: List<Track>, val continuation: String?)

/** One more page of cards (search results, an artist's releases). */
data class CardPage(val cards: List<Card>, val continuation: String?)

enum class ArtistShelfKind {
    Albums, Singles, Videos, Playlists, Artists, Other,

    /** Some of the artist's songs and albums in the account's library ("From your library"); signed in only. */
    Library,
}

/** One shelf of an artist page. */
data class ArtistShelf(
    val kind: ArtistShelfKind,
    val title: String,
    val cards: List<Card>,
    /** Where "More" goes: a release grid (`MPAD...` with params) or a playlist. */
    val more: BrowseRef?,
)

data class ArtistPage(
    val id: String,
    val name: String,
    /** The header image at every size YouTube lists, smallest first. */
    val banner: List<Thumb>,
    /** The widest of [banner]: the full-bleed header. */
    val bannerUrl: String?,
    val description: String?,
    /** The subscriber count, as a number and as the page writes it. */
    val subscribers: Long?,
    val subscribersText: String?,
    /** "40M monthly audience" as the page writes it, when it has one. */
    val monthlyAudience: String?,
    /** The About section's view count as the page writes it ("38,933,506,696 views"). */
    val views: String? = null,
    val channelId: String?,
    /** Play: the top songs' playlist. */
    val play: WatchRef?,
    val shuffle: WatchRef?,
    val radio: WatchRef?,
    val topSongs: List<Track>,
    /** "Show all" under the top songs (a `VL...` browse id). */
    val topSongsMore: BrowseRef?,
    val shelves: List<ArtistShelf>,
    /** The signed-in account subscribes to the artist. */
    val subscribed: Boolean = false,
) {
    fun shelf(kind: ArtistShelfKind): ArtistShelf? = shelves.firstOrNull { it.kind == kind }
}

/** The songs after the current one, and what else the song's page links to. */
data class UpNext(
    val tracks: List<Track>,
    /** The index in [tracks] of the song the page was asked for, or -1. */
    val selected: Int,
    /** The token for more of the queue (a radio goes on without end). */
    val continuation: String?,
    /** The queue's playlist: an album or playlist, or a radio (`RDAMVM...`). */
    val playlistId: String?,
    /** The queue is a radio: all of it is YouTube's own autoplay. */
    val radio: Boolean,
    /** What plays when a playlist's own songs run out: its autoplay radio. */
    val autoplay: WatchRef?,
    /** The Lyrics tab's browse id (`MPLY...`). */
    val lyricsId: String?,
    /** The Related tab's browse id (`MPTR...`). */
    val relatedId: String?,
)

/** More of a queue. */
data class UpNextPage(val tracks: List<Track>, val continuation: String?)

/** Any browse page made of shelves and grids (a mood's page, a "More" page, Related). */
data class BrowsePage(
    val title: String?,
    val shelves: List<Shelf>,
    val continuation: String?,
)

data class Mood(val title: String, val params: String, /** 0xAARRGGBB. */ val color: Long)

data class MoodGroup(val title: String, val moods: List<Mood>)

data class Charts(
    /** The most played songs, when the page has them (at most 100). */
    val top: List<Track>,
    val playlists: List<Card>,
    val artists: List<Card>,
    val albums: List<Card>,
)
