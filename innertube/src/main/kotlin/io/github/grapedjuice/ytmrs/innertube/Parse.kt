package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong

/**
 * Pure parsers from InnerTube JSON to the model. No network: everything here is
 * unit-testable on a [JsonElement].
 */
object Parse {
    private const val ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
    private const val USER_CHANNEL = "MUSIC_PAGE_TYPE_USER_CHANNEL"
    private const val ALBUM = "MUSIC_PAGE_TYPE_ALBUM"
    private const val AUDIOBOOK = "MUSIC_PAGE_TYPE_AUDIOBOOK"
    private const val PLAYLIST = "MUSIC_PAGE_TYPE_PLAYLIST"
    private const val EPISODE_VIDEO = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"

    // ------------------------------------------------------------------ helpers

    fun runs(v: JsonElement?): List<JsonElement> = v["runs"].items

    /** All runs' text joined; null when empty. */
    fun text(v: JsonElement?): String? = runs(v).mapNotNull { it["text"].str }.joinToString("").ifEmpty { null }

    fun thumbs(r: JsonElement?): List<Thumb> = r["thumbnail"]["thumbnails"].items.mapNotNull { t ->
        val url = t["url"].str ?: return@mapNotNull null
        Thumb(url, (t["width"].long ?: 0).toInt(), (t["height"].long ?: 0).toInt())
    }

    fun pageType(v: JsonElement?): String? {
        val nav = if (v["navigationEndpoint"].isNull) v else v["navigationEndpoint"]
        return nav["browseEndpoint"]["browseEndpointContextSupportedConfigs"]["browseEndpointContextMusicConfig"]["pageType"].str
    }

    fun browseId(run: JsonElement?): String? = run["navigationEndpoint"]["browseEndpoint"]["browseId"].str

    /** The first `musicVideoType` found depth-first under these parts. */
    fun videoType(parts: List<JsonElement?>): String? {
        fun find(v: JsonElement?): String? = when (v) {
            is JsonObject -> v["musicVideoType"].str ?: v.values.firstNotNullOfOrNull { find(it) }
            is JsonArray -> v.firstNotNullOfOrNull { find(it) }
            else -> null
        }
        return parts.firstNotNullOfOrNull { find(it) }
    }

    /** A video of any kind (an official music video, an upload), not a song. */
    fun hasVideo(parts: List<JsonElement?>): Boolean =
        videoType(parts) in setOf("MUSIC_VIDEO_TYPE_OMV", "MUSIC_VIDEO_TYPE_UGC", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC")

    fun musicVideo(parts: List<JsonElement?>): Boolean = videoType(parts) == "MUSIC_VIDEO_TYPE_OMV"

    /** An item that plays as a video. Radios, and shelves of songs, drop these. */
    fun isVideo(item: JsonElement?): Boolean {
        val two = item["musicTwoRowItemRenderer"]
        val row = item["musicResponsiveListItemRenderer"]
        return hasVideo(listOf(two["navigationEndpoint"], row["overlay"], row["flexColumns"][0], item["navigationEndpoint"]))
    }

    fun explicit(badges: JsonElement?): Boolean =
        badges.items.any { it["musicInlineBadgeRenderer"]["icon"]["iconType"].str == "MUSIC_EXPLICIT_BADGE" }

    fun looksLikeDuration(s: String): Boolean =
        s.contains(':') && s.split(':').all { p -> p.isNotEmpty() && p.all { it in '0'..'9' } }

    /** "m:ss" or "h:mm:ss" to seconds. */
    fun parseDuration(s: String): Int? {
        var acc = 0
        for (p in s.split(':')) acc = acc * 60 + (p.trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null)
        return acc
    }

    /**
     * "3.6B plays", "40.1M", "12K", and as other languages write them ("966万", "1,2 Mio.")
     * to the number. A comma or dot before three digits groups thousands; before fewer it
     * is the decimal point. A fraction with no unit after it is no count.
     */
    fun count(s: String): Long? = countAndRest(s)?.first

    /** [count], when the text holds no other number (dates are not counts). */
    fun loneCount(s: String): Long? = countAndRest(s)?.takeIf { (_, rest) -> rest.none { it in '0'..'9' } }?.first

    private fun countAndRest(input: String): Pair<Long, String>? {
        val start = input.indexOfFirst { it in '0'..'9' }
        if (start < 0) return null
        val s = input.substring(start)
        val num = StringBuilder()
        var fraction = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            var digitsAfter = 0
            while (i + 1 + digitsAfter < s.length && s[i + 1 + digitsAfter] in '0'..'9') digitsAfter++
            when {
                c in '0'..'9' -> num.append(c)
                (c == ',' || c == '.') && !fraction && digitsAfter == 3 -> {}
                (c == ',' || c == '.') && !fraction && digitsAfter > 0 -> {
                    fraction = true
                    num.append('.')
                }
                else -> break
            }
            i++
        }
        val unit = s.substring(i).trimStart(' ', ' ', ' ')
        val words = unit.split(Regex("[\\s.]+")).filter { it.isNotEmpty() }
        val word = words.getOrElse(0) { "" }
        val next = words.getOrNull(1)
        val mult = when (unit.firstOrNull()) {
            '万', '萬', '만' -> 1e4
            '億', '亿', '억' -> 1e8
            else -> when {
                word == "mil" && next == "M" -> 1e9
                word == "M" && next in setOf("pemutaran", "ditonton", "kali", "x", "pendengar", "subscriber") -> 1e9
                word in setOf("K", "k", "Tsd", "mil", "mila", "tys", "тыс", "rb", "Rb") -> 1e3
                word in setOf("M", "Mio", "mi", "Mln", "mln", "млн", "jt", "Jt") -> 1e6
                word in setOf("B", "Mrd", "Md", "bi", "Mld", "mld", "млрд", "mlr", "Mlr") -> 1e9
                fraction -> return null
                else -> 1.0
            }
        }
        val n = num.toString().toDoubleOrNull() ?: return null
        return (n * mult).roundToLong() to s.substring(i)
    }

    /**
     * The run at [i] goes between names rather than being one: unlinked, and either no
     * letters or digits (",", "&", "•") or a word between two linked names ("und", "et").
     */
    fun joinsNames(all: List<JsonElement>, i: Int): Boolean {
        fun linked(j: Int) = all.getOrNull(j)?.let { !it["navigationEndpoint"].isNull } ?: false
        val text = all[i]["text"].str.orEmpty()
        return !linked(i) && (text.none { it.isLetterOrDigit() } || (i > 0 && linked(i - 1) && linked(i + 1)))
    }

    fun artistLinks(v: JsonElement?): List<Link> = runs(v)
        .filter { pageType(it) == ARTIST || pageType(it) == USER_CHANNEL }
        .map { Link(it["text"].str.orEmpty(), browseId(it)) }

    /** [artistLinks] as search answers have them: an upload's artist says what it is by its id, not always by its type. */
    private fun foundArtists(v: JsonElement?): List<Link> = runs(v)
        .filter { run ->
            val kind = Uploads.pageType(browseId(run)) ?: pageType(run)
            kind == ARTIST || kind == USER_CHANNEL
        }
        .map { Link(it["text"].str.orEmpty(), browseId(it)) }

    /** Names in a header strapline, linked when they are. */
    fun links(v: JsonElement?): List<Link> {
        val all = runs(v)
        return all.indices.filter { !joinsNames(all, it) }.mapNotNull { i ->
            all[i]["text"].str?.let { Link(it.trim(), browseId(all[i])) }
        }
    }

    /** The token of a list's "load more" row: its own command, or one of several it runs. */
    fun itemToken(items: List<JsonElement>): String? =
        items.firstNotNullOfOrNull { item ->
            val endpoint = item["continuationItemRenderer"]["continuationEndpoint"]
            endpoint["continuationCommand"]["token"].str
                ?: endpoint["commandExecutorCommand"]["commands"].items.firstNotNullOfOrNull { command ->
                    command["continuationCommand"].takeIf { it["request"].str == "CONTINUATION_REQUEST_TYPE_BROWSE" }["token"].str
                }
        }

    fun continuation(section: JsonElement?): String? = section["continuations"][0]["nextContinuationData"]["continuation"].str

    // ------------------------------------------------------------------ items

    /** A song row (search, playlists, Quick picks, albums). */
    fun listItem(r: JsonElement?): Track? {
        val cols = r["flexColumns"].items
        fun col(i: Int) = cols.getOrNull(i)?.get("musicResponsiveListItemFlexColumnRenderer")?.get("text")
        val title = text(col(0)) ?: return null
        val id = r["playlistItemData"]["videoId"].str
            ?: runs(col(0)).firstNotNullOfOrNull { it["navigationEndpoint"]["watchEndpoint"]["videoId"].str }
            ?: return null
        // The second column starts with the artists ("A & B", linked or not), then on search
        // rows " • Album • 3:22"; the rest hold plays, album and so on.
        val artists = mutableListOf<Link>()
        var album: Link? = null
        var duration: Int? = null
        var plays: Long? = null
        var inArtists = true
        val parts = listOf(r["overlay"], r["flexColumns"][0])
        val musicVideo = musicVideo(parts)
        val video = hasVideo(parts)
        for (c in 1 until cols.size) {
            val column = runs(col(c))
            for ((i, run) in column.withIndex()) {
                val name = run["text"].str.orEmpty()
                val linkId = browseId(run)
                // An upload's artist and album say what they are by their id, not always by their type.
                val kind = Uploads.pageType(linkId) ?: pageType(run)
                if (c == 1 && inArtists) {
                    val n = name.trim()
                    when {
                        n == "•" -> inArtists = false
                        joinsNames(column, i) -> {}
                        i == 0 && (n == "Song" || n == "Video" || n == "Episode") -> {}
                        (kind == null || kind == ARTIST || kind == USER_CHANNEL) && !looksLikeDuration(n) && !n.endsWith(" plays") ->
                            artists += Link(n, linkId)
                    }
                    if (inArtists) continue
                }
                when {
                    (kind == ARTIST || kind == USER_CHANNEL) -> {
                        if (artists.none { it.name == name }) artists += Link(name, linkId)
                    }
                    kind == ALBUM -> album = Link(name, linkId)
                    duration == null && looksLikeDuration(name) -> duration = parseDuration(name)
                    name.endsWith(" plays") -> plays = count(name)
                    // In another language: an unlinked count in a column of its own, or after
                    // the artists on a song's row (a video's is its views).
                    kind == null && plays == null && linkId == null && (c >= 2 || !video) -> plays = loneCount(name)
                }
            }
            inArtists = false
        }
        // Playlist and album rows carry the length in a fixed column.
        r["fixedColumns"][0]["musicResponsiveListItemFixedColumnRenderer"]["text"]["runs"][0]["text"].str
            ?.let { parseDuration(it) }?.let { duration = it }
        return Track(
            id = id,
            title = title,
            // An episode is by its show; the date before it is no artist.
            artists = Podcasts.shows(col(1)).ifEmpty { artists },
            album = album,
            duration = duration,
            thumbs = thumbs(r["thumbnail"]["musicThumbnailRenderer"]),
            // Some albums send "0" as the first song's number: not a real one.
            trackNr = text(r["index"])?.toIntOrNull()?.takeIf { it > 0 },
            plays = plays,
            musicVideo = musicVideo,
            video = video,
            explicit = explicit(r["badges"]),
            setVideoId = r["playlistItemData"]["playlistSetVideoId"].str,
        )
    }

    /** A song in a radio / up-next panel. */
    fun panelItem(r: JsonElement?): Track? {
        val id = r["videoId"].str ?: return null
        val title = text(r["title"]) ?: return null
        val byline = r["longBylineText"]
        // An episode names its show there.
        val artists = artistLinks(byline).ifEmpty { Podcasts.shows(byline) }.ifEmpty {
            listOfNotNull(runs(byline).firstOrNull()?.get("text").str?.let { Link(it) })
        }
        val album = runs(byline).firstOrNull { pageType(it) == ALBUM }?.let { Link(it["text"].str.orEmpty(), browseId(it)) }
        val nav = listOf(r["navigationEndpoint"])
        return Track(
            id = id,
            title = title,
            artists = artists,
            album = album,
            duration = text(r["lengthText"])?.let { parseDuration(it) },
            thumbs = thumbs(r),
            musicVideo = musicVideo(nav),
            video = hasVideo(nav),
            explicit = explicit(r["badges"]),
        )
    }

    /** What a browse endpoint opens. */
    fun target(nav: JsonElement?): Target? {
        val id = nav["browseEndpoint"]["browseId"].str ?: return null
        // Your uploads' own artist and album pages, whatever page type their links carry; Library
        // › Uploads' own tabs open another way.
        if (id.startsWith(Uploads.PREFIX)) {
            return when {
                Uploads.isAlbum(id) -> Target.Album(id)
                Uploads.isArtist(id) -> Target.Artist(id)
                else -> null
            }
        }
        return when (pageType(nav)) {
            ALBUM, AUDIOBOOK -> Target.Album(id)
            ARTIST, USER_CHANNEL -> Target.Artist(id)
            "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" -> Target.Artist(id.removePrefix("MPLA"))
            PLAYLIST -> Target.Playlist(id.removePrefix("VL"))
            // A show opens as the playlist it is, by its own page.
            else -> if (Podcasts.shown && Podcasts.opensShow(nav)) Target.Playlist(id) else null
        }
    }

    /** The album a song card's menu offers. */
    private fun menuAlbum(menu: JsonElement?): String? = menu["menuRenderer"]["items"].items
        .map { it["menuNavigationItemRenderer"] }
        .filter { pageType(it) == ALBUM }
        .firstNotNullOfOrNull { it["navigationEndpoint"]["browseEndpoint"]["browseId"].str?.takeIf { id -> id.isNotEmpty() } }

    /** A square or round card (album, playlist, artist, or a song shown as a card). */
    fun twoRow(r: JsonElement?): Card? {
        val title = text(r["title"]) ?: return null
        val subtitle = text(r["subtitle"]).orEmpty()
        val thumbs = thumbs(r["thumbnailRenderer"]["musicThumbnailRenderer"])
        val nav = r["navigationEndpoint"]
        val videoId = nav["watchEndpoint"]["videoId"].str
        val playlist = nav["watchPlaylistEndpoint"]["playlistId"].str
        val target = when {
            videoId != null -> Target.Song(
                Track(
                    id = videoId,
                    title = title,
                    artists = artistLinks(r["subtitle"]).ifEmpty { Podcasts.shows(r["subtitle"]) },
                    thumbs = thumbs,
                    musicVideo = musicVideo(listOf(nav)),
                    video = hasVideo(listOf(nav)),
                    explicit = explicit(r["subtitleBadges"]),
                ),
            )
            playlist != null -> Target.Playlist(playlist)
            else -> target(nav) ?: return null
        }
        val album = if (target is Target.Song) menuAlbum(r["menu"]) else null
        return Card(
            title, subtitle, thumbs, target, round = target is Target.Artist, links = artistLinks(r["subtitle"]), album = album,
            kind = kindOf(target, subtitle), detail = subtitle,
        )
    }

    /**
     * What a target is. An album is a single or an EP by the word that starts its line
     * (English only; other languages' releases read as albums).
     */
    fun kindOf(target: Target, detail: String): ItemKind = when (target) {
        is Target.Song -> if (target.track.episode) ItemKind.Episode else if (target.track.video) ItemKind.Video else ItemKind.Song
        is Target.Playlist -> if (Podcasts.isShow(target.id)) ItemKind.Podcast else ItemKind.Playlist
        is Target.Artist -> ItemKind.Artist
        is Target.Album -> when (detail.substringBefore(" • ").trim().lowercase()) {
            "single" -> ItemKind.Single
            "ep" -> ItemKind.Ep
            else -> ItemKind.Album
        }
    }

    /** A list row that opens a page rather than playing (album, artist, playlist search results). */
    fun listCard(r: JsonElement?): Card? {
        val target = target(r["navigationEndpoint"]) ?: return null
        fun col(i: Int) = r["flexColumns"][i]["musicResponsiveListItemFlexColumnRenderer"]["text"]
        val title = text(col(0)) ?: return null
        val detailCol = col(1)
        val line = runs(detailCol).mapNotNull { it["text"].str }.joinToString("")
        val parts = line.split(" • ").filter { it.isNotEmpty() }.toMutableList()
        // Artist rows lead with their kind, unlinked and in the language asked for.
        val unlinkedFirst = runs(detailCol).firstOrNull()?.let { it["navigationEndpoint"].isNull } ?: false
        if (target is Target.Artist && parts.size >= 2 && unlinkedFirst) parts.removeAt(0)
        // The detail is what YouTube sent; the old subtitle adds the English kind words.
        val subtitle = when {
            target is Target.Playlist -> (listOf("Playlist") + parts.filter { it != "Playlist" }).joinToString(" • ")
            target is Target.Artist && parts.isEmpty() -> "Artist"
            else -> parts.joinToString(" • ")
        }
        val detail = parts.filter { !(target is Target.Playlist && it == "Playlist") }.joinToString(" • ")
        return Card(
            title = title,
            subtitle = subtitle,
            thumbs = thumbs(r["thumbnail"]["musicThumbnailRenderer"]),
            target = target,
            round = target is Target.Artist,
            links = foundArtists(detailCol),
            kind = kindOf(target, detail),
            detail = detail,
        )
    }

    // ------------------------------------------------------------------ pages

    /** A shelf without its videos; with [videos], one that is nothing but videos keeps them. */
    fun shelf(s: JsonElement?, videos: Boolean = false, podcasts: Boolean = Podcasts.shown): Shelf? {
        val r = s["musicCarouselShelfRenderer"]
        if (r.isNull) return null
        val h = r["header"]["musicCarouselShelfBasicHeaderRenderer"]
        val title = text(h["title"]) ?: return null
        val all = r["contents"].items
        val items = all.filter { !isVideo(it) }.ifEmpty { if (videos) all else emptyList() }
        val kind: ShelfKind = if (podcasts && items.any { !it["musicMultiRowListItemRenderer"].isNull }) {
            val rows = r["numItemsPerColumn"].str?.toIntOrNull() ?: 3
            ShelfKind.Songs(items.mapNotNull { Podcasts.episode(it["musicMultiRowListItemRenderer"]) }, rows)
        } else if (items.any { !it["musicResponsiveListItemRenderer"].isNull }) {
            val rows = r["numItemsPerColumn"].str?.toIntOrNull() ?: 4
            ShelfKind.Songs(items.mapNotNull { listItem(it["musicResponsiveListItemRenderer"]) }, rows)
        } else {
            ShelfKind.Cards(items.mapNotNull { twoRow(it["musicTwoRowItemRenderer"]) })
        }
        val empty = when (kind) {
            is ShelfKind.Cards -> kind.cards.isEmpty()
            is ShelfKind.Songs -> kind.tracks.isEmpty()
        }
        if (empty) return null
        return Shelf(
            title = title,
            strapline = text(h["strapline"]),
            strapThumb = thumbs(h["thumbnail"]["musicThumbnailRenderer"]).firstOrNull()?.url,
            own = pageType(h["thumbnail"]["musicThumbnailRenderer"]["onTap"]) == USER_CHANNEL,
            kind = kind,
            more = PageParse.moreRef(h),
        )
    }

    /** Home's shelves, the ones of music videos and live performances among them. */
    fun shelves(contents: JsonElement?): List<Shelf> = contents.items.mapNotNull { shelf(it, videos = true) }

    /** Home's Podcasts chip: by its title in English, and in any language by what it selects. */
    private fun podcastsChip(c: JsonElement?): Boolean {
        val params = c["navigationEndpoint"]["browseEndpoint"]["params"].str.orEmpty()
        return text(c["text"]) == "Podcasts" ||
            (params.startsWith("ggNC") && params.removePrefix("ggNC").chunked(8).any { it == "SgQIDBAD" })
    }

    fun home(v: JsonElement?): HomePage {
        val sec = v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]
        val chips = sec["header"]["chipCloudRenderer"]["chips"].items
            .map { it["chipCloudChipRenderer"] }
            .filter { Podcasts.shown || !podcastsChip(it) }
            .mapNotNull { c ->
                val selected = c["isSelected"].bool ?: false
                // A selected chip's own endpoint re-selects it; deselecting returns to the default feed.
                val ep = if (selected) c["onDeselectedCommand"] else c["navigationEndpoint"]
                text(c["text"])?.let { Chip(it, ep["browseEndpoint"]["params"].str, selected) }
            }
        return HomePage(chips, shelves(sec["contents"]), continuation(sec))
    }

    fun homeMore(v: JsonElement?): HomePage {
        val sec = v["continuationContents"]["sectionListContinuation"]
        return HomePage(emptyList(), shelves(sec["contents"]), continuation(sec))
    }

    /** A search answer's rows and the token for the page after it. */
    fun searchPageRows(v: JsonElement?): Pair<List<JsonElement>, String?> {
        val rows = mutableListOf<JsonElement>()
        var token: String? = null
        val sections = v["contents"]["tabbedSearchResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"].items
        if (sections.isNotEmpty()) {
            for (s in sections) {
                val shelf = s["musicShelfRenderer"]
                if (shelf.isNull) continue
                val items = shelf["contents"].items
                rows += items
                token = token ?: continuation(shelf) ?: itemToken(items)
            }
            return rows to token
        }
        val appended = v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"].items
        if (appended.isNotEmpty()) return appended to itemToken(appended)
        val shelf = v["continuationContents"]["musicShelfContinuation"]
        if (!shelf.isNull) {
            val items = shelf["contents"].items
            return items to (continuation(shelf) ?: itemToken(items))
        }
        val sec = v["continuationContents"]["sectionListContinuation"]
        for (s in sec["contents"].items) {
            val sh = s["musicShelfRenderer"]
            val items = sh["contents"].items
            rows += items
            token = token ?: continuation(sh) ?: itemToken(items)
        }
        return rows to (token ?: continuation(sec))
    }

    fun trackPage(v: JsonElement?): SearchPage {
        val (rows, token) = searchPageRows(v)
        return SearchPage(rows.mapNotNull { listItem(it["musicResponsiveListItemRenderer"]) }, token, spelling(v))
    }

    /** What a search offers in place of what was typed ("Did you mean"), or says it looked for instead; null when neither. */
    fun spelling(v: JsonElement?): Spelling? {
        val sections = v["contents"]["tabbedSearchResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"].items
        return spellingOf(sections.flatMap { it["itemSectionRenderer"]["contents"].items })
    }

    private fun spellingOf(items: List<JsonElement>): Spelling? = items.mapNotNull { i ->
        val instead: Spelling? = text(i["showingResultsForRenderer"]["correctedQuery"])?.let { Spelling.ShowingFor(it) }
        instead ?: text(i["didYouMeanRenderer"]["correctedQuery"])?.let { Spelling.DidYouMean(it) }
    }.lastOrNull()

    /**
     * The unfiltered search's answer, from its picked tab (else its first): the Top result, the spelling, and
     * the rows that open a page, shelved in the order ranked. Listeners' profiles and podcast shows have no shelf.
     */
    fun lead(v: JsonElement?, podcasts: Boolean = Podcasts.shown): SearchLead {
        val tabs = v["contents"]["tabbedSearchResultsRenderer"]["tabs"].items.map { it["tabRenderer"] }
        val tab = tabs.firstOrNull { it["selected"].bool == true } ?: tabs.firstOrNull()
        var top: Card? = null
        val said = mutableListOf<JsonElement>()
        val artists = mutableListOf<Card>()
        val albums = mutableListOf<Card>()
        val playlists = mutableListOf<Card>()
        for (s in tab["content"]["sectionListRenderer"]["contents"].items) {
            if (top == null) top = topCard(s["musicCardShelfRenderer"], podcasts)
            for (i in s["itemSectionRenderer"]["contents"].items) {
                said += i
                val row = i["musicResponsiveListItemRenderer"]
                val shelf = when (pageType(row)) {
                    ARTIST -> artists
                    ALBUM, AUDIOBOOK -> albums
                    PLAYLIST -> playlists
                    else -> continue
                }
                listCard(row)?.let { shelf += it }
            }
        }
        return SearchLead(top, spellingOf(said), artists, albums, playlists)
    }

    /**
     * The Top result card: its title says where it goes (a song or video plays, anything else opens), its
     * subtitle what it is ("Album • Pink Floyd • 1973"). With podcasts off, a show or episode is none.
     */
    private fun topCard(r: JsonElement?, podcasts: Boolean): Card? {
        val title = text(r["title"]) ?: return null
        val run = r["title"]["runs"][0]["navigationEndpoint"]
        val nav = if (run.isNull) r["onTap"] else run
        val sub = r["subtitle"]
        val subtitle = text(sub).orEmpty()
        val thumbs = thumbs(r["thumbnail"]["musicThumbnailRenderer"])
        val shows = Podcasts.shows(sub)
        val artists = foundArtists(sub).ifEmpty { shows }
        val videoId = nav["watchEndpoint"]["videoId"].str
        val episode = videoId != null && (videoType(listOf(nav)) == EPISODE_VIDEO || shows.isNotEmpty())
        if (episode && !podcasts) return null
        val target = if (videoId != null) {
            Target.Song(
                Track(
                    id = videoId,
                    title = title,
                    artists = artists,
                    duration = runs(sub).mapNotNull { it["text"].str }.filter { looksLikeDuration(it) }.firstNotNullOfOrNull { parseDuration(it) },
                    thumbs = thumbs,
                    musicVideo = musicVideo(listOf(nav)),
                    video = hasVideo(listOf(nav)),
                    explicit = explicit(r["subtitleBadges"]),
                ),
            )
        } else {
            target(nav) ?: return null
        }
        if (!podcasts && target is Target.Playlist && Podcasts.isShow(target.id)) return null
        val album = if (target is Target.Song) menuAlbum(r["menu"]) else null
        return Card(
            title, subtitle, thumbs, target, round = target is Target.Artist, links = artists, album = album,
            kind = if (episode) ItemKind.Episode else kindOf(target, subtitle), detail = withoutKind(sub, episode),
        )
    }

    /**
     * A Top result's line without the kind word that leads it. That word is in the language asked for, so it
     * is told by its place: an unlinked first run, alone or followed by "•". An [episode] may start with its date
     * there instead, which has a number in it.
     */
    private fun withoutKind(v: JsonElement?, episode: Boolean): String {
        val all = runs(v)
        val first = all.firstOrNull()
        val kind = first != null && first["navigationEndpoint"].isNull && (all.size == 1 || all[1]["text"].str?.trim() == "•") &&
            !(episode && first["text"].str.orEmpty().any { it.isDigit() })
        return all.drop(if (kind) 2 else 0).mapNotNull { it["text"].str }.joinToString("")
    }

    /**
     * A search of the library or the uploads: rows that play (songs apart from videos, episodes while podcasts
     * are shown) and the pages found, by kind. Only the picked tab holds results; the others link to their own search.
     */
    fun scoped(v: JsonElement?, query: String, scope: SearchScope, podcasts: Boolean = Podcasts.shown): SearchResults {
        val tab = v["contents"]["tabbedSearchResultsRenderer"]["tabs"].items.map { it["tabRenderer"] }.firstOrNull { it["selected"].bool == true }
        val tracks = mutableListOf<Track>()
        val episodes = mutableListOf<Track>()
        val cards = mutableListOf<Card>()
        for (s in tab["content"]["sectionListRenderer"]["contents"].items) {
            for (i in s["musicShelfRenderer"]["contents"].items) {
                val r = i["musicResponsiveListItemRenderer"]
                if (!r["navigationEndpoint"].isNull) {
                    listCard(r)?.let { cards += it }
                } else if (videoType(listOf(r["overlay"], r["flexColumns"][0])) == EPISODE_VIDEO) {
                    if (podcasts) Podcasts.episodeRow(r)?.let { episodes += it }
                } else {
                    // An upload's row also holds what deletes it.
                    val track = if (scope == SearchScope.Uploads) Uploads.row(r) else listItem(r)
                    track?.let { tracks += it }
                }
            }
        }
        val (videos, songs) = tracks.partition { it.video }
        val (shows, playlists) = cards.filter { it.target is Target.Playlist }.partition { Podcasts.isShow((it.target as Target.Playlist).id) }
        return SearchResults(
            query = query,
            songs = songs,
            albums = cards.filter { it.target is Target.Album },
            artists = cards.filter { it.target is Target.Artist },
            playlists = playlists,
            videos = videos,
            podcasts = shows,
            episodes = episodes,
            scope = scope,
        )
    }

    fun cardRows(v: JsonElement?): List<Card> =
        searchPageRows(v).first.mapNotNull { listCard(it["musicResponsiveListItemRenderer"]) }

    /** Every item of a suggestions answer, in either of the layouts it comes in. */
    private fun suggestionItems(v: JsonElement?): List<JsonElement> = v["contents"].items.flatMap { section ->
        section["searchSuggestionsSectionRenderer"]["contents"].items +
            section["sectionListRenderer"]["contents"].items.flatMap { it["musicShelfRenderer"]["contents"].items }
    }

    fun suggestions(v: JsonElement?): List<Suggestion> = suggestionItems(v).mapNotNull { i ->
        val past = i["historySuggestionRenderer"]
        val r = if (past.isNull) i["searchSuggestionRenderer"] else past
        text(r["suggestion"])?.let { Suggestion(it, past["serviceEndpoint"]["feedbackEndpoint"]["feedbackToken"].str) }
    }

    /** What the typed words most likely mean, listed with the suggestions. */
    fun suggestedHits(v: JsonElement?, podcasts: Boolean = Podcasts.shown): List<Card> =
        suggestionItems(v).mapNotNull { suggestedHit(it["musicResponsiveListItemRenderer"], podcasts) }

    private fun suggestedHit(r: JsonElement?, podcasts: Boolean): Card? {
        listCard(r)?.let { return it }
        val detail = r["flexColumns"][1]["musicResponsiveListItemFlexColumnRenderer"]["text"]
        val detailRuns = runs(detail)
        // Episodes name their show where a song names its artists.
        if (detailRuns.any(Podcasts::opensShow)) {
            val e = Podcasts.episodeRow(r)?.takeIf { podcasts } ?: return null
            val line = detailRuns.mapNotNull { it["text"].str }.joinToString("")
            return Card(e.title, line, e.thumbs, Target.Song(e), round = false, links = e.artists, kind = ItemKind.Episode, detail = line)
        }
        var t = listItem(r) ?: return null
        // These rows lead with their kind ("Song • Daft Punk"), in the language asked for.
        val kind = detailRuns.getOrNull(0)
        val dot = detailRuns.getOrNull(1)
        if (kind != null && dot != null && kind["navigationEndpoint"].isNull && dot["text"].str?.trim() == "•") {
            val k = kind["text"].str.orEmpty()
            val first = t.artists.firstOrNull()
            if (first != null && first.id == null && first.name == k) t = t.copy(artists = t.artists.drop(1))
        }
        val subtitle = detailRuns.mapNotNull { it["text"].str }.joinToString("")
        return Card(t.title, subtitle, t.thumbs, Target.Song(t), round = false, links = t.artists, kind = if (t.video) ItemKind.Video else ItemKind.Song, detail = subtitle)
    }

    /** A radio page's tracks, each with whether it is a video, and the next token. */
    fun panelPage(panel: JsonElement?): Pair<List<Pair<Track, Boolean>>, String?> {
        val tracks = panel["contents"].items.mapNotNull { i ->
            val wrapped = i["playlistPanelVideoWrapperRenderer"]["primaryRenderer"]["playlistPanelVideoRenderer"]
            val r = if (wrapped.isNull) i["playlistPanelVideoRenderer"] else wrapped
            panelItem(r)?.let { it to hasVideo(listOf(r["navigationEndpoint"])) }
        }
        return tracks to panel["continuations"][0]["nextRadioContinuationData"]["continuation"].str
    }

    /** The first page of a `next` answer's queue. */
    fun watchNextPanel(v: JsonElement?): JsonElement? =
        v["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["musicQueueRenderer"]["content"]["playlistPanelRenderer"]

    /** A radio's songs without its videos; all of it when it holds only videos. */
    fun radioTracks(items: List<Pair<Track, Boolean>>): List<Track> {
        val songs = items.any { !it.second }
        return items.filter { !songs || !it.second }.map { it.first }
    }
}
