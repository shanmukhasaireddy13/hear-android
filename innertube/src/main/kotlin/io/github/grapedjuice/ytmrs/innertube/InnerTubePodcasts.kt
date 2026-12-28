package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Podcasts: a show is a playlist whose page lists episodes, and an episode plays as a song does,
 * its show standing where a song's artist would.
 */
object Podcasts {
    private const val SHOW = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
    private const val SHOW_PREFIX = "MPSP"

    /** The account's own list of new episodes from the shows it saved. */
    const val NEW = "RDPN"

    /** The account's own list of episodes kept for later. */
    const val LATER = "SE"

    /**
     * Whether podcasts are shown (Settings, Content, Show podcasts). Off, shows and episodes are
     * left out wherever YouTube Music lists them, and so is Home's Podcasts chip.
     */
    @Volatile
    var shown = false

    /** A show's page: what an episode names where a song names its artist. */
    fun isShow(id: String?): Boolean = id != null && id.startsWith(SHOW_PREFIX)

    /** Whether the playlist [id] lists episodes: a show, or one of the account's own two lists of them. */
    fun listsEpisodes(id: String): Boolean = isShow(id) || id == NEW || id == LATER

    /**
     * A show's page id is "MPSP" and its playlist's id. It is kept whole, since that page is what
     * lists the episodes; this is the playlist's own id, for what YouTube takes that by (a link).
     */
    fun listId(id: String): String = id.removePrefix(SHOW_PREFIX)

    /** Whether [link], a run of a text or a row's endpoint, opens a show's page. */
    internal fun opensShow(link: JsonElement?): Boolean = Parse.pageType(link) == SHOW

    /** The shows named in a line of text, each linked to its page. */
    internal fun shows(v: JsonElement?): List<Link> =
        Parse.runs(v).filter(::opensShow).map { Link(it["text"].str.orEmpty(), Parse.browseId(it)) }

    /** An episode as Home's Podcasts feed and a show's page list it. */
    internal fun episode(r: JsonElement?): Track? {
        val id = r["onTap"]["watchEndpoint"]["videoId"].str ?: return null
        val title = Parse.text(r["title"]) ?: return null
        val length = Parse.runs(r["playbackProgress"]["musicPlaybackProgressRenderer"]["durationText"])
            .firstNotNullOfOrNull { run -> run["text"].str?.let(::spokenDuration) }
        return Track(
            id, title, artists = shows(r["secondTitle"]), duration = length, thumbs = Parse.thumbs(r["thumbnail"]["musicThumbnailRenderer"]),
            published = published(Parse.text(r["subtitle"])),
        )
    }

    /** The date in an episode's line, "Aug 19" or "128K views • 2d ago": the last of its parts. */
    internal fun published(line: String?): String? = line?.substringAfterLast('•')?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * An episode in search results: "Episode • Dec 28, 2025 • its show" where a song has its
     * artists, which is what [Parse.listItem] would take the date for. Episodes show no plays.
     */
    internal fun episodeRow(r: JsonElement?): Track? = Parse.listItem(r)?.copy(
        artists = shows(r["flexColumns"][1]["musicResponsiveListItemFlexColumnRenderer"]["text"]),
        album = null,
        plays = null,
        musicVideo = false,
        video = false,
    )

    /** A search answer's episodes, and the token for the page after them. */
    internal fun episodePage(v: JsonElement?): SearchPage {
        val (rows, token) = Parse.searchPageRows(v)
        return SearchPage(rows.mapNotNull { episodeRow(it["musicResponsiveListItemRenderer"]) }, token)
    }

    /**
     * "3 hr 36 min", "49 min", "1 hr", "45 sec", and as some other languages write them
     * ("7 分 49 秒", "1 Std. 5 Min."), in seconds.
     */
    internal fun spokenDuration(s: String): Int? {
        val words = s.split(' ', '\u00a0', '\u202f').filter { it.isNotEmpty() }
        if (words.size < 2) return null
        var total = 0
        for (pair in words.chunked(2)) {
            // A word left over at the end says nothing.
            if (pair.size < 2) break
            val n = pair[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            total += n * when (pair[1].trimEnd('.')) {
                "hr", "hrs", "hour", "hours", "h", "Std", "時間", "시간", "ч" -> 3600
                "min", "mins", "Min", "分", "분", "мин" -> 60
                "sec", "secs", "s", "Sek", "秒", "초", "сек" -> 1
                else -> return null
            }
        }
        return total
    }
}

/** The show this is an episode of, linked to its page; null for a song. */
val Track.show: Link? get() = artists.firstOrNull { Podcasts.isShow(it.id) }

/** A podcast's episode, not a song. */
val Track.episode: Boolean get() = show != null

/**
 * The podcast shows saved to the library, after the account's own lists (New episodes, Episodes
 * for later), as YouTube Music has them. Signed in only.
 */
suspend fun InnerTube.savedPodcasts(): List<Card> {
    val first = PageParse.gridPage(callSignedIn("browse", buildJsonObject { put("browseId", "FEmusic_library_non_music_audio_list") }))
    return allCards(first) { t -> AccountParse.gridMore(callSignedIn("browse", buildJsonObject { put("continuation", t) })) }
}
