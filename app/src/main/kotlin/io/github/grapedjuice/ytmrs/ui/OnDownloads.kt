package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Downloaded
import io.github.grapedjuice.ytmrs.player.DownloadedList
import io.github.grapedjuice.ytmrs.player.DownloadedListsJson
import io.github.grapedjuice.ytmrs.player.SavedKind

/** A part of the library or a page shows the downloads: it isn't loaded, and there is no network. */
internal fun offlinePart(part: Load<*>?, online: Boolean): Boolean =
    part !is Load.Ready && (!online || (part as? Load.Failed)?.message == R.string.error_offline)

/** The list a card opens, for its record; [tracks] when all of its songs are known. Null for what has none. */
internal fun Card.asDownloadedList(tracks: List<Track> = emptyList()): DownloadedList? {
    val (id, kind) = when (val t = target) {
        is Target.Album -> t.id to SavedKind.Album
        is Target.Playlist -> t.id to if (Podcasts.isShow(t.id)) SavedKind.Podcast else SavedKind.Playlist
        is Target.Song, is Target.Artist -> return null
    }
    // Liked songs has a list of its own.
    if (DownloadedListsJson.key(id) == "LM") return null
    return DownloadedList(DownloadedListsJson.key(id), kind, title, detail, thumbs, tracks.map { it.id }.distinct(), complete = tracks.isNotEmpty())
}

/** A list as the downloads make it up; [whole] when its record says that all its songs are among them. */
internal class DownloadedPage(val title: String, val thumbs: List<Thumb>, val by: List<Link>, val tracks: List<Track>, val kind: SavedKind, val whole: Boolean = false)

/**
 * The downloads as the library's lists, for when there is no network: the finished songs of
 * [entries], put together by their albums and artists and by the [records] of what was
 * downloaded. Lists with the latest download come first.
 */
internal class OnDownloads(entries: List<Downloaded>, private val records: List<DownloadedList>) {
    // All made when first asked for: online the library asks for none of it.
    private val done by lazy { entries.filter { it.size > 0 }.sortedByDescending { it.at } }
    private val byId by lazy { done.associateBy { it.id } }
    private val songs: List<Track> by lazy { done.map { it.track } }

    private fun recorded(r: DownloadedList): List<Track> = r.tracks.mapNotNull { byId[it]?.track }.distinctBy { it.id }

    private fun whole(r: DownloadedList): Boolean = r.complete && r.tracks.isNotEmpty() && r.tracks.all { it in byId }

    /** The show an episode is of. */
    private fun showOf(t: Track): Link? = (t.artists + listOfNotNull(t.album)).firstOrNull { Podcasts.isShow(it.id) }

    /** An album downloaded as its playlist is that album. */
    private fun albumOf(r: DownloadedList): String? = when {
        r.kind == SavedKind.Album -> r.id
        r.kind == SavedKind.Playlist && r.id.startsWith("OLAK") -> recorded(r).mapNotNull { it.album?.id }.distinct().singleOrNull()
        else -> null
    }

    private val albumPages: Map<String, DownloadedPage> by lazy {
        val found = LinkedHashMap<String, LinkedHashMap<String, Track>>()
        val about = HashMap<String, DownloadedList>()
        // An album's own record before its playlist's.
        for (r in records.sortedBy { it.kind != SavedKind.Album }) {
            val id = albumOf(r) ?: continue
            val tracks = recorded(r)
            if (tracks.isEmpty()) continue
            about.getOrPut(id) { r }
            val list = found.getOrPut(id) { LinkedHashMap() }
            for (t in tracks) list.putIfAbsent(t.id, t)
        }
        for (t in songs) {
            val id = t.album?.id?.takeIf { !Podcasts.isShow(it) } ?: continue
            found.getOrPut(id) { LinkedHashMap() }.putIfAbsent(t.id, t)
        }
        found.mapValues { (id, list) ->
            val tracks = list.values.toList()
            val r = about[id]
            DownloadedPage(
                title = r?.title?.ifBlank { null } ?: tracks.firstNotNullOfOrNull { t -> t.album?.takeIf { it.id == id }?.name }.orEmpty(),
                thumbs = r?.thumbs?.ifEmpty { null } ?: tracks.first().thumbs,
                by = tracks.first().artists,
                tracks = tracks,
                kind = SavedKind.Album,
                whole = r != null && whole(r),
            )
        }
    }

    private val showPages: Map<String, DownloadedPage> by lazy {
        val found = LinkedHashMap<String, LinkedHashMap<String, Track>>()
        val about = records.filter { it.kind == SavedKind.Podcast }.associateBy { it.id }
        for (r in about.values) for (t in recorded(r)) found.getOrPut(r.id) { LinkedHashMap() }.putIfAbsent(t.id, t)
        for (t in songs) showOf(t)?.id?.let { found.getOrPut(it) { LinkedHashMap() }.putIfAbsent(t.id, t) }
        found.mapValues { (id, list) ->
            val tracks = list.values.toList()
            val r = about[id]
            DownloadedPage(
                title = r?.title?.ifBlank { null } ?: showOf(tracks.first())?.name.orEmpty(),
                thumbs = r?.thumbs?.ifEmpty { null } ?: tracks.first().thumbs,
                by = emptyList(),
                tracks = tracks,
                kind = SavedKind.Podcast,
                whole = r != null && whole(r),
            )
        }
    }

    private fun card(id: String, p: DownloadedPage, detail: String = ""): Card {
        val target = if (p.kind == SavedKind.Album) Target.Album(id) else Target.Playlist(id)
        val kind = when (p.kind) {
            SavedKind.Album -> ItemKind.Album
            SavedKind.Playlist -> ItemKind.Playlist
            SavedKind.Podcast -> ItemKind.Podcast
        }
        val links = if (p.kind == SavedKind.Album) p.by else emptyList()
        return Card(p.title, detail, p.thumbs, target, round = false, links = links, kind = kind, detail = detail)
    }

    private fun cards(pages: Map<String, DownloadedPage>, detail: (String, DownloadedPage) -> String): List<Card> =
        pages.entries.sortedByDescending { (_, p) -> p.tracks.maxOf { byId.getValue(it.id).at } }.map { (id, p) -> card(id, p, detail(id, p)) }

    /** Each album with a song on the phone, showing the ones there are. */
    val albums: List<Card> by lazy { cards(albumPages) { _, p -> p.by.joinToString(", ") { it.name } } }

    val podcasts: List<Card> by lazy { cards(showPages) { _, _ -> "" } }

    /** The playlists that were downloaded. */
    val playlists: List<Card> by lazy {
        val own = records.filter { it.kind == SavedKind.Playlist && it.id != "LM" && albumOf(it) == null }
        val pages = own.mapNotNull { r -> recordPage(r)?.let { r.id to it } }.toMap()
        val details = own.associate { it.id to it.subtitle }
        cards(pages) { id, _ -> details[id].orEmpty() }
    }

    private val byArtist: Map<String, List<Track>> by lazy {
        val found = LinkedHashMap<String, LinkedHashMap<String, Track>>()
        for (t in songs) {
            for (a in t.artists) {
                val id = a.id?.takeIf { !Podcasts.isShow(it) } ?: continue
                found.getOrPut(id) { LinkedHashMap() }.putIfAbsent(t.id, t)
            }
        }
        found.mapValues { it.value.values.toList() }
    }

    private fun artistName(id: String): String = byArtist[id]?.firstNotNullOfOrNull { t -> t.artists.firstOrNull { it.id == id }?.name }.orEmpty()

    val artists: List<Card> by lazy {
        byArtist.map { (id, tracks) -> Card(artistName(id), "", tracks.first().thumbs, Target.Artist(id), round = true, kind = ItemKind.Artist) }
    }

    /** The songs among [ids] (the account's likes, newest first) that are on the phone. */
    fun liked(ids: List<String>): List<Track> = ids.mapNotNull { byId[it]?.track }.distinctBy { it.id }

    val uploads: List<Track> by lazy { songs.filter { it.uploaded } }

    private fun recordPage(r: DownloadedList): DownloadedPage? {
        val tracks = recorded(r)
        if (tracks.isEmpty()) return null
        return DownloadedPage(r.title, r.thumbs.ifEmpty { tracks.first().thumbs }, emptyList(), tracks, r.kind, whole(r))
    }

    /** The album, playlist or show [id], or null when nothing of it is on the phone. */
    fun page(id: String): DownloadedPage? {
        val key = DownloadedListsJson.key(id)
        albumPages[key]?.let { return it }
        showPages[key]?.let { return it }
        records.firstOrNull { it.id == key }?.let { r -> recordPage(r)?.let { return it } }
        // Downloaded before there were records: what was asked for with it.
        val with = done.filter { it.listId?.let(DownloadedListsJson::key) == key }.map { it.track }
        return if (with.isEmpty()) null else DownloadedPage("", with.first().thumbs, emptyList(), with, SavedKind.Playlist)
    }

    /** The songs on the phone by the artist [id], under the artist's name. */
    fun artist(id: String): DownloadedPage? {
        val tracks = byArtist[id] ?: return null
        return DownloadedPage(artistName(id), tracks.first().thumbs, emptyList(), tracks, SavedKind.Playlist)
    }

    /** The downloaded albums the artist [id] has a song on. */
    fun artistAlbums(id: String): List<Card> = albums.filter { c ->
        val album = (c.target as Target.Album).id
        albumPages[album]?.tracks?.any { t -> t.artists.any { it.id == id } } == true
    }
}
