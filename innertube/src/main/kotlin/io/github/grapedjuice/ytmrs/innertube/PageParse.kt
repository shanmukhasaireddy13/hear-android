package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import java.util.Base64

/**
 * Pure parsers for the pages beyond home and search. Same discipline as [Parse]: nothing
 * here touches the network, and anything keyed on text is keyed on ids and types, not on
 * the words of one language (where English words are the only hint, the code says so).
 */
object PageParse {
    // ------------------------------------------------------------------ shared

    /** The sections of a browse answer, whichever way the page wraps them. */
    fun sectionList(v: JsonElement?): JsonElement? {
        val single = v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]
        if (!single.isNull) return single
        val plain = v["contents"]["sectionListRenderer"]
        if (!plain.isNull) return plain
        return v["continuationContents"]["sectionListContinuation"]
    }

    private fun browseRef(endpoint: JsonElement?): BrowseRef? {
        val ep = endpoint["browseEndpoint"]
        val id = ep["browseId"].str?.takeIf { it.isNotEmpty() } ?: return null
        return BrowseRef(id, ep["params"].str, Parse.pageType(endpoint))
    }

    /** A shelf header's "More" link, else its title's link. */
    fun moreRef(header: JsonElement?): BrowseRef? =
        browseRef(header["moreContentButton"]["buttonRenderer"]["navigationEndpoint"])
            ?: browseRef(header["title"]["runs"][0]["navigationEndpoint"])

    fun watchRef(endpoint: JsonElement?): WatchRef? {
        val ep = endpoint["watchPlaylistEndpoint"].let { if (it.isNull) endpoint["watchEndpoint"] else it }
        if (ep.isNull) return null
        val ref = WatchRef(ep["videoId"].str, ep["playlistId"].str, ep["params"].str)
        return ref.takeIf { it.videoId != null || it.playlistId != null }
    }

    /** The header of an album or playlist page; your own playlists wrap it in an editable one. */
    private fun header(two: JsonElement?): JsonElement? {
        val c = two["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]
        return listOf(c["musicResponsiveHeaderRenderer"], c["musicEditablePlaylistDetailHeaderRenderer"]["header"]["musicResponsiveHeaderRenderer"])
            .firstOrNull { !it.isNull }
    }

    /** Your own playlists have the editable header. */
    private fun owned(two: JsonElement?): Boolean =
        !two["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]["musicEditablePlaylistDetailHeaderRenderer"].isNull

    private class Actions(val play: WatchRef?, val shuffle: WatchRef?, val mix: WatchRef?, val downloadId: String?)

    /** Play, Shuffle and Start mix from a header's buttons, found by id and icon, not by label. */
    private fun actions(h: JsonElement?): Actions {
        val buttons = h["buttons"].items
        val play = buttons.firstNotNullOfOrNull { watchRef(it["musicPlayButtonRenderer"]["playNavigationEndpoint"]) }
        val menu = buttons.flatMap { it["menuRenderer"]["items"].items }.map { it["menuNavigationItemRenderer"] }
        val shuffle = menu.firstOrNull { it["icon"]["iconType"].str == "MUSIC_SHUFFLE" }?.let { watchRef(it["navigationEndpoint"]) }
        val mix = menu.firstNotNullOfOrNull { m ->
            watchRef(m["navigationEndpoint"])?.takeIf { it.playlistId?.startsWith("RDAMPL") == true || m["icon"]["iconType"].str == "MIX" }
        }
        val download = buttons.firstNotNullOfOrNull { it["downloadButtonRenderer"]["command"]["offlinePlaylistEndpoint"]["playlistId"].str }
        return Actions(play, shuffle, mix, download)
    }

    private fun isYear(s: String): Boolean = s.length >= 4 && s.take(4).all { it in '0'..'9' } && s.drop(4) in setOf("", "年", "년")

    /** The whole number a text starts with, grouped by commas, dots or spaces: "1,046 tracks". */
    fun leadingInt(s: String): Long? {
        var i = s.indexOfFirst { it in '0'..'9' }
        if (i < 0) return null
        val digits = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            when {
                c in '0'..'9' -> digits.append(c)
                (c == ',' || c == '.' || c == ' ' || c == ' ' || c == ' ') && s.getOrNull(i + 1)?.let { it in '0'..'9' } == true -> {}
                else -> break
            }
            i++
        }
        return digits.toString().toLongOrNull()
    }

    /** How many songs a header's second subtitle says: by the word in English, by position elsewhere. */
    fun songCount(subtitle: JsonElement?): Long? {
        val parts = Parse.runs(subtitle).mapNotNull { it["text"].str }.filter { it.trim() != "•" }
        val part = parts.firstOrNull { p -> listOf("song", "track", "episode", "video").any { p.contains(it) } }
            ?: parts.getOrNull(if (parts.size == 3) 1 else 0)
            ?: return null
        return leadingInt(part)
    }

    private fun description(h: JsonElement?): String? =
        Parse.text(h["description"]["musicDescriptionShelfRenderer"]["description"])

    // ------------------------------------------------------------------ album

    fun album(v: JsonElement?, id: String): AlbumPage? {
        val two = v["contents"]["twoColumnBrowseResultsRenderer"]
        val h = header(two) ?: return null
        val title = Parse.text(h["title"]) ?: return null
        val words = Parse.runs(h["subtitle"]).mapNotNull { it["text"].str?.trim() }.filter { it.isNotEmpty() && it != "•" }
        // English words are the only kind hint there is; any other language's release reads as an album.
        val kind = when (words.firstOrNull()?.lowercase()) {
            "single" -> ItemKind.Single
            "ep" -> ItemKind.Ep
            else -> ItemKind.Album
        }
        val year = words.lastOrNull { isYear(it) }?.take(4)?.toIntOrNull()
        val artists = Parse.links(h["straplineTextOne"])
        val thumbs = Parse.thumbs(h["thumbnail"]["musicThumbnailRenderer"])
        val self = Link(title, id)
        val sections = two["secondaryContents"]["sectionListRenderer"]["contents"].items
        val rows = sections.flatMap { it["musicShelfRenderer"]["contents"].items }
        val tracks = rows.mapNotNull { Parse.listItem(it["musicResponsiveListItemRenderer"]) }.mapIndexed { i, t ->
            t.copy(
                // A song without its number (or with "0") is numbered by its place.
                trackNr = t.trackNr ?: (i + 1),
                artists = t.artists.ifEmpty { artists },
                thumbs = t.thumbs.ifEmpty { thumbs },
                album = t.album ?: self,
            )
        }
        val a = actions(h)
        return AlbumPage(
            id = id,
            title = title,
            kind = kind,
            year = year,
            artists = artists,
            thumbs = thumbs,
            description = description(h),
            explicit = Parse.explicit(h["subtitleBadge"]),
            tracks = tracks,
            durationSec = tracks.sumOf { it.duration ?: 0 },
            playlistId = a.play?.playlistId ?: a.downloadId,
            shuffle = a.shuffle,
            mix = a.mix,
            more = sections.mapNotNull { Parse.shelf(it) },
            artistThumbs = Parse.thumbs(h["straplineThumbnail"]["musicThumbnailRenderer"]),
        )
    }

    // ------------------------------------------------------------------ playlist

    /** A page's song rows, or a show's episodes, and its next token. */
    private fun songRows(items: List<JsonElement>): TrackPage = TrackPage(
        items.mapNotNull { Parse.listItem(it["musicResponsiveListItemRenderer"]) ?: Podcasts.episode(it["musicMultiRowListItemRenderer"]) },
        Parse.itemToken(items),
    )

    fun playlist(v: JsonElement?, id: String): PlaylistPage? {
        val two = v["contents"]["twoColumnBrowseResultsRenderer"]
        val h = header(two) ?: return null
        val title = Parse.text(h["title"]) ?: return null
        val content = two["secondaryContents"]["sectionListRenderer"]["contents"][0]
        val shelf = content["musicPlaylistShelfRenderer"].let { if (it.isNull) content["musicShelfRenderer"] else it }
        val first = songRows(shelf["contents"].items)
        val token = first.continuation ?: Parse.continuation(shelf)
        val avatars = h["facepile"]["avatarStackViewModel"]
        val ownerName = avatars["text"]["content"].str
        val owners = if (ownerName != null) {
            val ownerId = avatars["rendererContext"]["commandContext"]["onTap"]["innertubeCommand"]["browseEndpoint"]["browseId"].str
            listOf(Link(ownerName, ownerId))
        } else {
            Parse.links(h["straplineTextOne"])
        }
        val thumbs = Parse.thumbs(h["thumbnail"]["musicThumbnailRenderer"]).ifEmpty {
            Parse.thumbs(h["thumbnail"]["croppedSquareThumbnailRenderer"])
        }
        val a = actions(h)
        return PlaylistPage(
            id = id.removePrefix("VL"),
            title = title,
            owners = owners,
            thumbs = thumbs,
            // Without a count (a show never has one) it is known once there is no more to load:
            // the first page's rows are not all of them.
            count = songCount(h["secondSubtitle"]) ?: first.tracks.size.toLong().takeIf { it > 0 && token == null },
            durationSec = first.tracks.sumOf { it.duration ?: 0 },
            description = description(h),
            tracks = first.tracks,
            continuation = token,
            shuffle = a.shuffle,
            mix = a.mix,
            owned = owned(two),
        )
    }

    /**
     * An artist's songs in the account's library ([isLibraryArtist]), under the artist's name: a
     * plain list, with a "Shuffle all" row before the songs. Null when the answer is no page at all.
     */
    fun libraryArtist(v: JsonElement?, id: String): PlaylistPage? {
        val sections = sectionList(v)
        if (sections.isNull) return null
        val shelf = sections["contents"].items.map { it["musicShelfRenderer"] }.firstOrNull { !it.isNull }
        val first = songRows(shelf["contents"].items)
        val token = first.continuation ?: Parse.continuation(shelf)
        val name = Parse.text(v["header"]["musicHeaderRenderer"]["title"]).orEmpty()
        return PlaylistPage(
            id = id,
            title = name,
            owners = if (name.isEmpty()) emptyList() else listOf(Link(name, id.removePrefix("MPLA"))),
            // The page has no picture of its own.
            thumbs = first.tracks.firstOrNull()?.thumbs.orEmpty(),
            // It doesn't say how many there are: known once there is no more to load.
            count = first.tracks.size.toLong().takeIf { token == null },
            durationSec = first.tracks.sumOf { it.duration ?: 0 },
            description = null,
            tracks = first.tracks,
            continuation = token,
            shuffle = null,
            mix = null,
        )
    }

    /** A later page of a playlist: the items to append, or the continued shelf. */
    fun playlistMore(v: JsonElement?): TrackPage {
        val appended = v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"]
        if (!appended.isNull) return songRows(appended.items)
        val cont = v["continuationContents"]
        val shelf = cont["musicPlaylistShelfContinuation"].let { if (it.isNull) cont["musicShelfContinuation"] else it }
        val page = songRows(shelf["contents"].items)
        return page.copy(continuation = page.continuation ?: Parse.continuation(shelf))
    }

    // ------------------------------------------------------------------ artist

    /** The kind of release a "More" link's params ask for: 1 albums, 2 singles and EPs (a small protobuf). */
    private fun releaseKind(params: String?): Int? {
        val raw = params?.replace("%3D", "=")?.takeIf { it.isNotEmpty() } ?: return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(raw.trimEnd('=')) }.getOrNull() ?: return null
        val i = bytes.indices.firstOrNull { it + 3 < bytes.size && bytes[it] == 0x7a.toByte() && bytes[it + 2] == 0x08.toByte() } ?: return null
        return bytes[i + 3].toInt()
    }

    fun artist(v: JsonElement?, id: String): ArtistPage? {
        val h = listOf("musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer").map { v["header"][it] }.firstOrNull { !it.isNull } ?: return null
        val name = Parse.text(h["title"]) ?: return null
        val sub = h["subscriptionButton"]["subscribeButtonRenderer"]
        val subsText = Parse.text(sub["subscriberCountText"]) ?: Parse.text(sub["shortSubscriberCountText"])
        val banner = Parse.thumbs(h["thumbnail"]["musicThumbnailRenderer"]).sortedBy { it.width }
        val self = Link(name, id)
        var description = Parse.text(h["description"])
        var views: String? = null
        var topSongs: List<Track> = emptyList()
        var topMore: BrowseRef? = null
        var topFound = false
        val shelves = mutableListOf<ArtistShelf>()
        for (s in sectionList(v)["contents"].items) {
            val shelf = s["musicShelfRenderer"]
            if (!shelf.isNull && !topFound) {
                topFound = true
                topSongs = shelf["contents"].items.mapNotNull { Parse.listItem(it["musicResponsiveListItemRenderer"]) }
                topMore = browseRef(shelf["bottomEndpoint"]) ?: browseRef(shelf["title"]["runs"][0]["navigationEndpoint"])
                continue
            }
            val about = s["musicDescriptionShelfRenderer"]
            if (!about.isNull) {
                if (description == null) description = Parse.text(about["description"])
                if (views == null) views = Parse.text(about["subheader"])
            }
            val carousel = s["musicCarouselShelfRenderer"]
            if (carousel.isNull) continue
            val header = carousel["header"]["musicCarouselShelfBasicHeaderRenderer"]
            // "From your library", in any language: its title leads to all of the artist's songs in the account's library.
            val library = browseRef(header["title"]["runs"][0]["navigationEndpoint"])?.takeIf { isLibraryArtist(it.browseId) }
            val title = Parse.text(header["title"]) ?: continue
            val cards = carousel["contents"].items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }
            if (cards.isEmpty()) continue
            if (library != null) {
                shelves += ArtistShelf(ArtistShelfKind.Library, title, cards, library)
                continue
            }
            val more = moreRef(header)
            val kind = when (cards.first().target) {
                is Target.Album -> {
                    val byParams = releaseKind(more?.params)
                    val single = when (byParams) {
                        2 -> true
                        1 -> false
                        // English only: a shelf titled "Singles & EPs", or cards that say so.
                        else -> title.startsWith("Single", ignoreCase = true) || cards.any { it.kind == ItemKind.Single || it.kind == ItemKind.Ep }
                    }
                    if (single) ArtistShelfKind.Singles else ArtistShelfKind.Albums
                }
                is Target.Song -> ArtistShelfKind.Videos
                is Target.Playlist -> ArtistShelfKind.Playlists
                is Target.Artist -> ArtistShelfKind.Artists
            }
            val filled = if (kind == ArtistShelfKind.Albums || kind == ArtistShelfKind.Singles) {
                cards.map { c -> if (c.links.isEmpty()) c.copy(links = listOf(self)) else c }
            } else {
                cards
            }
            shelves += ArtistShelf(kind, title, filled, more)
        }
        val topPlaylist = topMore?.let { m -> m.browseId.removePrefix("VL").takeIf { m.pageType == "MUSIC_PAGE_TYPE_PLAYLIST" || m.browseId.startsWith("VL") } }
        return ArtistPage(
            id = id,
            name = name,
            banner = banner,
            bannerUrl = banner.lastOrNull()?.url,
            description = description,
            subscribers = subsText?.let { Parse.count(it) },
            subscribersText = subsText,
            monthlyAudience = Parse.text(h["monthlyListenerCount"]),
            views = views,
            channelId = sub["channelId"].str,
            play = topPlaylist?.let { WatchRef(playlistId = it) },
            shuffle = watchRef(h["playButton"]["buttonRenderer"]["navigationEndpoint"]),
            radio = watchRef(h["startRadioButton"]["buttonRenderer"]["navigationEndpoint"]),
            topSongs = topSongs,
            topSongsMore = topMore,
            shelves = shelves,
            subscribed = sub["subscribed"].bool ?: false,
        )
    }

    // ------------------------------------------------------------------ grids and browse pages

    private fun gridNext(grid: JsonElement?): String? =
        Parse.continuation(grid) ?: Parse.itemToken(grid["items"].items)

    /**
     * The cards of a grid page (an artist's releases, new releases) and the token for the next
     * page. A page without a grid falls back to its carousels; a continuation answer is
     * read as one.
     */
    fun gridPage(v: JsonElement?): CardPage {
        val appended = v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"]
        if (!appended.isNull) {
            val items = appended.items
            return CardPage(items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }, Parse.itemToken(items))
        }
        val cont = v["continuationContents"]["gridContinuation"]
        if (!cont.isNull) {
            val items = cont["items"].items
            return CardPage(
                items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) },
                Parse.continuation(cont) ?: Parse.itemToken(items),
            )
        }
        val sections = sectionList(v)["contents"].items
        val grids = sections.map { it["gridRenderer"] }.filter { !it.isNull }
        val cards = grids.flatMap { g -> g["items"].items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) } }.toMutableList()
        var token = grids.firstNotNullOfOrNull { gridNext(it) }
        if (cards.isEmpty()) {
            for (c in sections.map { it["musicCarouselShelfRenderer"]["contents"].items }) {
                cards += c.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }
                token = token ?: Parse.itemToken(c)
            }
        }
        return CardPage(cards, token)
    }

    /** An artist's releases page: albums only, each once. */
    fun releases(v: JsonElement?, artist: Link?): CardPage {
        val page = gridPage(v)
        val seen = HashSet<String>()
        val cards = page.cards.filter { (it.target as? Target.Album)?.let { a -> seen.add(a.id) } == true }
            .map { c -> if (artist != null && c.links.isEmpty()) c.copy(links = listOf(artist)) else c }
        return CardPage(cards, page.continuation)
    }

    /** Shelves and grids of any browse page. */
    fun browsePage(v: JsonElement?): BrowsePage {
        val sec = sectionList(v)
        val title = listOf("musicHeaderRenderer", "musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer", "musicDetailHeaderRenderer")
            .firstNotNullOfOrNull { Parse.text(v["header"][it]["title"]) }
        val shelves = mutableListOf<Shelf>()
        var token = Parse.continuation(sec)
        for (s in sec["contents"].items) {
            when {
                !s["musicCarouselShelfRenderer"].isNull -> Parse.shelf(s)?.let { shelves += it }
                !s["gridRenderer"].isNull -> {
                    val g = s["gridRenderer"]
                    val cards = g["items"].items.mapNotNull { Parse.twoRow(it["musicTwoRowItemRenderer"]) }
                    if (cards.isNotEmpty()) {
                        shelves += Shelf(
                            title = Parse.text(g["header"]["gridHeaderRenderer"]["title"]).orEmpty(),
                            kind = ShelfKind.Cards(cards),
                        )
                    }
                    token = token ?: gridNext(g)
                }
                !s["musicShelfRenderer"].isNull -> {
                    val sh = s["musicShelfRenderer"]
                    val tracks = sh["contents"].items.mapNotNull { Parse.listItem(it["musicResponsiveListItemRenderer"]) }
                    if (tracks.isNotEmpty()) {
                        shelves += Shelf(
                            title = Parse.text(sh["title"]).orEmpty(),
                            kind = ShelfKind.Songs(tracks, 4),
                            more = browseRef(sh["bottomEndpoint"]),
                        )
                    }
                }
            }
        }
        return BrowsePage(title, shelves, token)
    }

    // ------------------------------------------------------------------ moods, charts, new releases

    fun moods(v: JsonElement?): List<MoodGroup> = sectionList(v)["contents"].items.mapNotNull { s ->
        val g = s["gridRenderer"]
        val title = Parse.text(g["header"]["gridHeaderRenderer"]["title"]) ?: return@mapNotNull null
        val moods = g["items"].items.mapNotNull { i ->
            val b = i["musicNavigationButtonRenderer"]
            val params = b["clickCommand"]["browseEndpoint"]["params"].str ?: return@mapNotNull null
            val name = Parse.text(b["buttonText"]) ?: return@mapNotNull null
            Mood(name, params, b["solid"]["leftStripeColor"].long ?: 0xFF000000L)
        }
        MoodGroup(title, moods).takeIf { moods.isNotEmpty() }
    }

    fun charts(v: JsonElement?): Charts {
        val top = mutableListOf<Track>()
        val playlists = mutableListOf<Card>()
        val artists = mutableListOf<Card>()
        val albums = mutableListOf<Card>()
        for (s in sectionList(v)["contents"].items) {
            for (i in s["musicCarouselShelfRenderer"]["contents"].items.filter { !Parse.isVideo(it) }) {
                val card = Parse.twoRow(i["musicTwoRowItemRenderer"])
                if (card != null) {
                    if (card.target is Target.Playlist) playlists += card
                    continue
                }
                val r = i["musicResponsiveListItemRenderer"]
                val listed = Parse.listCard(r)
                when {
                    listed?.target is Target.Artist -> artists += listed
                    listed?.target is Target.Album -> albums += listed
                    listed != null -> {}
                    top.size < 100 -> Parse.listItem(r)?.let { top += it }
                }
            }
        }
        return Charts(top, playlists, artists, albums)
    }

    // ------------------------------------------------------------------ up next

    private fun panelRenderer(item: JsonElement?): JsonElement? {
        val wrapped = item["playlistPanelVideoWrapperRenderer"]["primaryRenderer"]["playlistPanelVideoRenderer"]
        return (if (wrapped.isNull) item["playlistPanelVideoRenderer"] else wrapped).takeIf { !it.isNull }
    }

    fun upNext(v: JsonElement?): UpNext {
        val panel = Parse.watchNextPanel(v)
        val (items, token) = Parse.panelPage(panel)
        val contents = panel["contents"].items
        val renderers = contents.mapNotNull { panelRenderer(it) }.filter { Parse.panelItem(it) != null }
        val selected = renderers.indexOfFirst { it["selected"].bool == true }
        val autoplay = contents.firstNotNullOfOrNull {
            watchRef(it["automixPreviewVideoRenderer"]["content"]["automixPlaylistVideoRenderer"]["navigationEndpoint"])
        }
        val tabs = v["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"].items
        val ids = tabs.mapNotNull { it["tabRenderer"]["endpoint"]["browseEndpoint"]["browseId"].str }
        val playlistId = panel["playlistId"].str
        return UpNext(
            tracks = items.map { it.first },
            selected = selected,
            continuation = token,
            playlistId = playlistId,
            radio = playlistId?.startsWith("RD") == true,
            autoplay = autoplay,
            lyricsId = ids.firstOrNull { it.startsWith("MPLY") },
            relatedId = ids.firstOrNull { it.startsWith("MPTR") },
        )
    }

    fun upNextMore(v: JsonElement?): UpNextPage {
        val (items, token) = Parse.panelPage(v["continuationContents"]["playlistPanelContinuation"])
        return UpNextPage(items.map { it.first }, token)
    }

    // ------------------------------------------------------------------ lyrics tab

    /** The plain text of a Lyrics tab page and its "Source: ..." line. Null: the song has none. */
    fun lyricsTab(v: JsonElement?): Pair<String, String?>? {
        val shelves = v["contents"]["sectionListRenderer"]["contents"].items.map { it["musicDescriptionShelfRenderer"] }.filter { !it.isNull }
        val text = shelves.joinToString("") { Parse.text(it["description"]).orEmpty() }
            .replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return null
        return text to shelves.firstNotNullOfOrNull { Parse.text(it["footer"]) }
    }

    /** A song's `next` answer's tab ids, for lyrics and related. */
    fun tabIds(v: JsonElement?): List<String> =
        v["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"].items
            .mapNotNull { it["tabRenderer"]["endpoint"]["browseEndpoint"]["browseId"].str }
}
