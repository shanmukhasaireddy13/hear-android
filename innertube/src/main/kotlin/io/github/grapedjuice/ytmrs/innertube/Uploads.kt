package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The account's uploads: Library › Uploads, and an uploaded album's or artist's own page.
 * Only the account that uploaded them can see these pages, so they are asked for signed in.
 */
object Uploads {
    /** The browse ids of the uploads pages start with this. */
    const val PREFIX = "FEmusic_library_privately_owned_"

    /** Library › Uploads' songs. */
    const val TRACKS = PREFIX + "tracks"

    /** Pages of continuations read after the first; the website stops about there too. */
    const val MAX_PAGES = 20

    /**
     * The page type an uploads link opens: an uploaded artist's ("…artist_detail…") or album's
     * ("…release_detail…"). Their links do not always carry it (an artist's is often UNKNOWN).
     */
    fun pageType(id: String?): String? {
        val rest = id?.removePrefix(PREFIX)?.takeIf { it.length < id.length } ?: return null
        return when {
            rest.startsWith("artist_detail") -> "MUSIC_PAGE_TYPE_ARTIST"
            rest.startsWith("release_detail") -> "MUSIC_PAGE_TYPE_ALBUM"
            else -> null
        }
    }

    /** An uploaded artist's or album's page (not Library › Uploads' own tabs). */
    fun uploaded(id: String?): Boolean = pageType(id) != null

    fun isAlbum(id: String?): Boolean = pageType(id) == "MUSIC_PAGE_TYPE_ALBUM"

    fun isArtist(id: String?): Boolean = pageType(id) == "MUSIC_PAGE_TYPE_ARTIST"

    /** The body that deletes an upload by its entity id. */
    fun deleteBody(entityId: String): JsonObject = buildJsonObject { put("entityId", entityId) }

    /**
     * The songs shelf of a page of uploads: in one column (Library › Uploads, the older album
     * page), or beside the header as albums now have it.
     */
    fun shelf(v: JsonElement?): JsonElement? {
        val single = v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"].items
            .flatMap { it["tabRenderer"]["content"]["sectionListRenderer"]["contents"].items }
        val beside = v["contents"]["twoColumnBrowseResultsRenderer"]["secondaryContents"]["sectionListRenderer"]["contents"].items
        return (single + beside).map { it["musicShelfRenderer"] }.firstOrNull { !it.isNull }
    }

    fun rows(shelf: JsonElement?): List<Track> = shelf["contents"].items.mapNotNull { row(it["musicResponsiveListItemRenderer"]) }

    /**
     * An uploaded song's row: the usual song row, or for a row that names its song only in its
     * menu (Play next, Add to queue), the id from there. Its menu's Delete carries the entity
     * id that deletes it.
     */
    fun row(r: JsonElement?): Track? {
        val menu = r["menu"]["menuRenderer"]["items"].items
        val t = Parse.listItem(r) ?: run {
            val id = menu.firstNotNullOfOrNull { i ->
                i["menuServiceItemRenderer"]["serviceEndpoint"]["queueAddEndpoint"]["queueTarget"]["videoId"].str
                    ?: i["menuNavigationItemRenderer"]["navigationEndpoint"]["watchEndpoint"]["videoId"].str
            } ?: return null
            val o = r as? JsonObject ?: return null
            Parse.listItem(JsonObject(o + ("playlistItemData" to buildJsonObject { put("videoId", id) })))
        } ?: return null
        val entity = menu.firstNotNullOfOrNull { i ->
            i["menuNavigationItemRenderer"]["navigationEndpoint"]["confirmDialogEndpoint"]["content"]["confirmDialogRenderer"]["confirmButton"]["buttonRenderer"]["command"]["musicDeletePrivatelyOwnedEntityCommand"]["entityId"].str
        }
        return if (entity != null) t.copy(uploadEntity = entity) else t
    }

    /** A continuation page of uploads, and the token for the next. */
    fun more(v: JsonElement?): TrackPage {
        val more = v["continuationContents"]["musicShelfContinuation"]
        return TrackPage(rows(more), Parse.continuation(more))
    }

    private fun isYear(s: String): Boolean = s.length >= 4 && s.take(4).all { it in '0'..'9' } && s.drop(4) in setOf("", "年", "년")

    /**
     * An uploaded album and the token for more of its songs. Its header is the one albums had
     * before 2024 ("Album • Artist • 2020" under the title), or the one they have now.
     */
    fun album(v: JsonElement?, id: String): Pair<AlbumPage, String?>? {
        val two = v["contents"]["twoColumnBrowseResultsRenderer"]
        val h = listOf(
            v["header"]["musicDetailHeaderRenderer"],
            two["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicResponsiveHeaderRenderer"],
        ).firstOrNull { !it.isNull } ?: return null
        val title = Parse.text(h["title"]) ?: return null
        val parts = Parse.links(h["subtitle"]).filter { it.name.isNotEmpty() }.toMutableList()
        // The first unlinked word is the kind ("Album"); English is the only hint there is.
        val kind = parts.firstOrNull()?.takeIf { it.id == null && !isYear(it.name) }?.let { parts.removeAt(0).name }
        val itemKind = when (kind?.lowercase()) {
            "single" -> ItemKind.Single
            "ep" -> ItemKind.Ep
            else -> ItemKind.Album
        }
        val year = parts.indexOfFirst { isYear(it.name) }.takeIf { it >= 0 }?.let { parts.removeAt(it).name.take(4).toIntOrNull() }
        val strapline = Parse.links(h["straplineTextOne"])
        val artists = strapline.ifEmpty { parts }
        val thumb = h["thumbnail"]
        val thumbs = Parse.thumbs(if (thumb["croppedSquareThumbnailRenderer"].isNull) thumb["musicThumbnailRenderer"] else thumb["croppedSquareThumbnailRenderer"])
        val self = Link(title, id)
        val shelf = shelf(v)
        val tracks = rows(shelf).map { albumSong(it, thumbs, artists, self) }
        val page = AlbumPage(
            id = id,
            title = title,
            kind = itemKind,
            year = year,
            artists = artists,
            thumbs = thumbs,
            description = Parse.text(h["description"]) ?: Parse.text(h["description"]["musicDescriptionShelfRenderer"]["description"]),
            explicit = false,
            tracks = tracks,
            durationSec = tracks.sumOf { it.duration ?: 0 },
            playlistId = null,
            shuffle = null,
            mix = null,
            more = emptyList(),
        )
        return page to Parse.continuation(shelf)
    }

    /** What a row of an album leaves out (its artists, cover, album), the album's header says. */
    fun albumSong(t: Track, thumbs: List<Thumb>, artists: List<Link>, album: Link): Track =
        t.copy(artists = t.artists.ifEmpty { artists }, thumbs = t.thumbs.ifEmpty { thumbs }, album = t.album ?: album)

    /**
     * An uploaded artist's page (their name, and your songs by them) and the token for more
     * of the songs. The name is the header's, else the one the songs give the artist.
     */
    fun artist(v: JsonElement?, id: String): Pair<ArtistPage, String?>? {
        val shelf = shelf(v)
        val top = rows(shelf)
        val name = (v["header"] as? JsonObject)?.values?.firstNotNullOfOrNull { Parse.text(it["title"]) }
            ?: top.flatMap { it.artists }.firstOrNull { it.id == id }?.name
            ?: top.firstOrNull()?.artists?.firstOrNull()?.name
            ?: return null
        val page = ArtistPage(
            id = id,
            name = name,
            banner = emptyList(),
            bannerUrl = null,
            description = null,
            subscribers = null,
            subscribersText = null,
            monthlyAudience = null,
            channelId = null,
            play = null,
            shuffle = null,
            radio = null,
            topSongs = top,
            topSongsMore = null,
            shelves = emptyList(),
        )
        return page to Parse.continuation(shelf)
    }
}
