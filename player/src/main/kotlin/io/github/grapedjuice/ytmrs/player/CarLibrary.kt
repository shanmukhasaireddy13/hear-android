package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.PlaylistPage
import io.github.grapedjuice.ytmrs.innertube.PlaylistPaging
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The songs of a list, all of them ([CarFilter] says which the car has), and what the queue says it
 * plays from. [own]: the listener put it together. [more]: the list goes on past [tracks].
 */
internal class CarSongs(val tracks: List<Track>, val source: PlaySource?, val own: Boolean = false, val more: Boolean = false)

/** One group of what the car lists for a search, under the string [title]: songs, or else cards. */
internal class SearchGroup(val title: Int, val songs: List<Track> = emptyList(), val cards: List<Card> = emptyList())

private const val SONGS_FOUND = 20
private const val CARDS_FOUND = 6

/**
 * What [r] found, in the groups and the order the car lists them. YouTube Music's Top result, when
 * [limits] offers it, is first in its group, and that group goes first.
 */
internal fun searchGroups(r: SearchResults, limits: CarFilter): List<SearchGroup> {
    val lead = r.lead?.takeIf { limits.offers(it) }
    val song = (lead?.target as? Target.Song)?.track
    fun cards(title: Int, found: List<Card>, top: Card?) =
        SearchGroup(title, cards = (listOfNotNull(top) + found.filter { it.target != top?.target }).take(CARDS_FOUND))
    val groups = listOf(
        SearchGroup(R.string.car_songs, songs = (listOfNotNull(song) + r.songs.filter { limits.offers(it) && it.id != song?.id }).take(SONGS_FOUND)),
        cards(R.string.car_artists, r.artists, lead?.takeIf { it.target is Target.Artist }),
        cards(R.string.car_albums, r.albums, lead?.takeIf { it.target is Target.Album }),
        cards(R.string.car_playlists, (r.playlists + r.community).distinctBy { it.target }, lead?.takeIf { it.target is Target.Playlist }),
    )
    val first = when (lead?.target) {
        null -> null
        is Target.Song -> R.string.car_songs
        is Target.Artist -> R.string.car_artists
        is Target.Album -> R.string.car_albums
        is Target.Playlist -> R.string.car_playlists
    }
    // The sort keeps the order of the others.
    return groups.filter { it.songs.isNotEmpty() || it.cards.isNotEmpty() }.sortedByDescending { it.title == first }
}

/**
 * What the car browses: Home, the library, the liked songs and the downloads, and the lists in
 * them. It asks YouTube Music only for what the car opens. Signed out, or with no connection,
 * it has what is on the phone. Nothing here belongs to a screen, so it works with the app closed.
 */
internal class CarLibrary(private val context: Context, private val services: YtmServices, scope: CoroutineScope) {
    private val api get() = services.api
    private val items = CarItems(context, services)
    private val now = { SystemClock.elapsedRealtime() }
    private val lists = KeptAnswers<CarSongs>(scope, 8, now)
    private val cards = KeptAnswers<List<Card>>(scope, 3, now)
    private val homes = KeptAnswers<List<Shelf>>(scope, 1, now)
    private val artists = KeptAnswers<ArtistPage>(scope, 4, now)
    private val searches = KeptAnswers<SearchResults>(scope, 4, now)

    private val signedIn: Boolean get() = api.account != null

    /** What is left out now. Read it once the settings are ([settled]). */
    val limits: CarFilter
        get() = CarFilter(services.playbackPrefs.hideExplicit.value, services.hidden.state.value, services.lists.hideVideos.on.value, services.lists.hideShorts.on.value)

    /** Asked again next time: the list or folder [node], or everything. */
    fun forget(node: String? = null) {
        lists.forget(node)
        cards.forget(node)
        if (node == null || node == CarIds.HOME) homes.forget()
        if (node == null) {
            artists.forget()
            searches.forget()
        }
    }

    // ------------------------------------------------------------------ nodes

    /** What is in [node]. */
    suspend fun children(node: String): List<MediaItem> {
        settled()
        return when (CarIds.kind(node)) {
            CarIds.ROOT -> listOf(CarIds.HOME, CarIds.LIBRARY, CarIds.LIKED, CarIds.DOWNLOADS).map { fixed(it) }
            CarIds.HOME -> home()
            // The account's albums and artists; the phone keeps none of its own.
            CarIds.LIBRARY -> listOfNotNull(CarIds.RECENT, CarIds.PLAYLISTS, CarIds.ALBUMS.takeIf { signedIn }, CarIds.ARTISTS.takeIf { signedIn }).map { fixed(it) }
            CarIds.PLAYLISTS -> phonePlaylists().map { phoneNode(it) } + accountPlaylists(quiet = true).map { items.card(it, node) }
            CarIds.ALBUMS -> saved(CarIds.ALBUMS).map { items.card(it, node) }
            CarIds.ARTISTS -> saved(CarIds.ARTISTS).map { items.card(it, node) }
            CarIds.ARTIST -> artist(node)
            CarIds.SEARCH -> found(CarIds.key(node))
            else -> withShuffle(node, limits.songs(songs(node)))
        }
    }

    /** The node [id] itself. */
    suspend fun node(id: String): MediaItem = when {
        id == CarIds.ROOT -> items.node(id, context.applicationInfo.loadLabel(context.packageManager).toString())
        title(id) != 0 -> fixed(id)
        CarIds.kind(id) == CarIds.SEARCH -> items.node(id, CarIds.key(id))
        else -> items.node(id, songs(id).source?.name.orEmpty())
    }

    /** The song [id] of [list], or null when there is no such thing. */
    suspend fun song(list: String, id: String): MediaItem? = track(list, id)?.let { items.song(list, it) }

    /** One of the tree's own nodes. */
    private fun fixed(id: String): MediaItem = items.node(
        id, context.getString(title(id)),
        icon = when (id) {
            CarIds.HOME -> R.drawable.ic_car_home
            CarIds.LIBRARY -> R.drawable.ic_car_library
            CarIds.LIKED -> R.drawable.ic_ctl_like
            CarIds.DOWNLOADS -> R.drawable.ic_download
            else -> 0
        },
        type = when (id) {
            CarIds.PLAYLISTS -> MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
            CarIds.ALBUMS -> MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
            CarIds.ARTISTS -> MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS
            CarIds.LIKED, CarIds.DOWNLOADS, CarIds.RECENT -> MediaMetadata.MEDIA_TYPE_PLAYLIST
            else -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
        },
    )

    /** The name of one of the tree's own nodes, 0 for any other. */
    private fun title(id: String): Int = when (id) {
        CarIds.HOME -> R.string.car_home
        CarIds.LIBRARY -> R.string.car_library
        CarIds.LIKED -> R.string.car_liked
        CarIds.DOWNLOADS -> R.string.car_downloads
        CarIds.RECENT -> R.string.car_recent
        CarIds.PLAYLISTS -> R.string.car_playlists
        CarIds.ALBUMS -> R.string.car_albums
        CarIds.ARTISTS -> R.string.car_artists
        else -> 0
    }

    private fun phoneNode(p: PhonePlaylist): MediaItem =
        items.node(CarIds.list(CarIds.LOCAL, p.id), p.name, cover = p.tracks.firstOrNull()?.let { coverUrl(it.thumbs, 544) }, type = MediaMetadata.MEDIA_TYPE_PLAYLIST)

    /** [tracks] of [list], under a row that shuffles them when there is more than one. */
    private fun withShuffle(list: String, tracks: List<Track>, group: String? = null): List<MediaItem> =
        listOfNotNull(items.shuffle(list, group).takeIf { tracks.size > 1 }) + tracks.map { items.song(list, it, group) }

    /** Home's shelves under each other, each with its title. With none to be had, what is on the phone. */
    private suspend fun home(): List<MediaItem> {
        var failed: Exception? = null
        val loaded: List<Shelf> = if (!services.online.value) emptyList() else try {
            shelves()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = e
            emptyList()
        }
        val limits = limits
        val rows = loaded.flatMap { s ->
            when (val k = s.kind) {
                is ShelfKind.Songs -> k.tracks.filter { limits.offers(it) }.map { items.song(CarIds.HOME, it, s.title) }
                is ShelfKind.Cards -> k.cards.filter { limits.offers(it) }.map { items.card(it, CarIds.HOME, s.title) }
            }
        }
        if (rows.isNotEmpty()) return rows
        val onPhone = listOf(CarIds.RECENT, CarIds.DOWNLOADS).flatMap { list -> withShuffle(list, limits.songs(songs(list)).take(ON_PHONE), context.getString(title(list))) }
        if (onPhone.isEmpty()) failed?.let { throw it }
        return onPhone
    }

    private suspend fun shelves(): List<Shelf> {
        val found = homes.get(CarIds.HOME, KEEP_MS) {
            var page = api.home()
            val all = page.shelves.toMutableList()
            var more = 0
            while (all.size < SHELVES && more < MORE_HOME) {
                more++
                page = api.homeMore(page.continuation ?: break)
                all += page.shelves
            }
            all.take(SHELVES)
        }
        return limits.shelves(found)
    }

    private suspend fun artist(node: String): List<MediaItem> {
        val page = artistPage(CarIds.key(node))
        val releases = page.shelves.filter { it.kind == ArtistShelfKind.Albums || it.kind == ArtistShelfKind.Singles || it.kind == ArtistShelfKind.Playlists }
        return withShuffle(node, limits.songs(songs(node)), context.getString(R.string.car_songs)) + releases.flatMap { s -> s.cards.map { items.card(it, node, s.title) } }
    }

    private suspend fun artistPage(id: String): ArtistPage = artists.get(id, KEEP_MS) { api.artist(id) }

    // ------------------------------------------------------------------ songs

    /** The songs of [list], as many as the car lists ([CarPages.MOST]); [everything] has the rest. */
    suspend fun songs(list: String): CarSongs =
        // Home's shelves are kept already, and what is left out of them can change meanwhile. So is a search, when it may be.
        if (list == CarIds.HOME || CarIds.kind(list) == CarIds.SEARCH) read(list) else lists.get(list, if (CarIds.kind(list) in ON_THE_PHONE) SOON_MS else KEEP_MS) { read(list) }

    private suspend fun read(list: String): CarSongs {
        settled()
        val id = CarIds.key(list)
        return when (CarIds.kind(list)) {
            CarIds.LIKED -> {
                val name = context.getString(R.string.car_liked)
                if (signedIn) {
                    start(ACCOUNT_LIKES).let { (tracks, page) -> CarSongs(tracks, PlaySource(SourceKind.Playlist, name, ACCOUNT_LIKES), own = true, more = page.continuation != null) }
                } else {
                    // Likes from an old version have only an id until the Library fills them in.
                    CarSongs(services.library?.phoneLikes().orEmpty().filter { it.title.isNotEmpty() }, PlaySource(SourceKind.Playlist, name), own = true)
                }
            }
            CarIds.DOWNLOADS -> {
                // The list is read from disk as the service starts.
                withTimeoutOrNull(READ_MS) { services.offline.index.entries.first { it.isNotEmpty() } }
                CarSongs(services.offline.index.entries.value.filter { it.size > 0 }.map { it.track }, PlaySource(SourceKind.Songs, context.getString(R.string.car_downloads)), own = true)
            }
            CarIds.RECENT -> {
                withTimeoutOrNull(READ_MS) { services.history.tracks.first { it.isNotEmpty() } }
                CarSongs(services.history.tracks.value.take(CarPages.MOST), PlaySource(SourceKind.Songs, context.getString(R.string.car_recent)), own = true)
            }
            CarIds.LOCAL -> phonePlaylists().firstOrNull { it.id == id }.let { CarSongs(it?.tracks.orEmpty(), it?.let { p -> PlaySource(SourceKind.Playlist, p.name) }, own = true) }
            CarIds.PLAYLIST -> start(id).let { (tracks, page) -> CarSongs(tracks, PlaySource(SourceKind.Playlist, page.title, id), own = page.owned, more = page.continuation != null) }
            CarIds.ALBUM -> api.album(id).let { CarSongs(it.tracks, PlaySource(SourceKind.Album, it.title, id, it.artists)) }
            CarIds.ARTIST -> artistPage(id).let { CarSongs(it.topSongs, PlaySource(SourceKind.Artist, it.name, it.id, listOf(Link(it.name, it.id)))) }
            CarIds.HOME -> limits.let { l -> CarSongs(shelves().flatMap { songsOf(it) }.filter { l.offers(it) }, null) }
            // The Top result's song is one of them, so a press finds it.
            CarIds.SEARCH -> search(id).let { r ->
                val top = (r.lead?.target as? Target.Song)?.track
                CarSongs(listOfNotNull(top) + r.songs.filter { it.id != top?.id }, null)
            }
            else -> CarSongs(emptyList(), null)
        }
    }

    private fun songsOf(s: Shelf): List<Track> = when (val k = s.kind) {
        is ShelfKind.Songs -> k.tracks
        is ShelfKind.Cards -> k.cards.mapNotNull { (it.target as? Target.Song)?.track }
    }

    /** The first pages' songs of the playlist [id], and its first page, with where the list goes on after them. */
    private suspend fun start(id: String): Pair<List<Track>, PlaylistPage> {
        val first = api.playlistStart(id)
        val tracks = first.tracks.toMutableList()
        val seen = tracks.mapTo(HashSet()) { PlaylistPaging.key(it) }
        var token = first.continuation
        // So that empty pages that lead back to one another end the list.
        val asked = HashSet<String>()
        while (token != null && tracks.size < CarPages.MOST && asked.size < InnerTube.MAX_PLAYLIST_PAGES) {
            asked.add(token)
            val page = api.playlistMore(token)
            val fresh = PlaylistPaging.fresh(page.tracks, seen)
            // A page of nothing but unavailable songs comes in empty, and the list goes on.
            if (fresh.isEmpty() && page.tracks.isNotEmpty()) break
            tracks += fresh
            token = page.continuation?.takeIf { it !in asked }
        }
        return tracks to first.copy(continuation = token)
    }

    /** All of [list], to shuffle: a long playlist to its end, and more of an artist than the top songs. */
    private suspend fun everything(list: String): CarSongs {
        val first = songs(list)
        val all = try {
            when (CarIds.kind(list)) {
                CarIds.LIKED -> if (first.more) api.playlist(ACCOUNT_LIKES).tracks else null
                CarIds.PLAYLIST -> if (first.more) api.playlist(CarIds.key(list)).tracks else null
                CarIds.ARTIST -> artistPage(CarIds.key(list)).play?.playlistId?.let { api.queue(it) }
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What the car shows is there already.
            null
        }
        return if (all.isNullOrEmpty()) first else CarSongs(all, first.source, first.own)
    }

    private suspend fun track(list: String, id: String): Track? =
        songs(list).tracks.firstOrNull { it.id == id } ?: if (services.online.value) api.song(id) else null

    // ------------------------------------------------------------------ playing

    /** What a press in the car plays, or null when it is not there any more. */
    suspend fun pressed(play: CarPlay): CarFound? {
        settled()
        if (play.song == null) {
            val all = everything(play.list)
            val tracks = limits.songs(all)
            return CarFound(if (play.shuffle) tracks.shuffled() else tracks, source = all.source, whole = true)
        }
        if (play.radio) return alone(play.list, play.song)
        val all = songs(play.list)
        val tracks = limits.songs(all)
        val at = tracks.indexOfFirst { it.id == play.song }
        // The list is another one by now: the song alone, then.
        if (at < 0) return alone(play.list, play.song)
        return CarFound(tracks, at, all.source)
    }

    private suspend fun alone(list: String, id: String): CarFound? = track(list, id)?.takeIf { limits.allows(it) }?.let { CarFound.withRadio(it) }

    /** All of [list], from its first song. */
    suspend fun whole(list: String): CarFound = songs(list).let { CarFound(limits.songs(it), source = it.source, whole = true) }

    // ------------------------------------------------------------------ search

    /** Everything found for [query]; with no connection, only the downloads that match. */
    suspend fun search(query: String): SearchResults {
        val q = query.trim()
        if (q.isEmpty() || !services.online.value) return SearchResults(q, downloads(q), emptyList(), emptyList(), emptyList(), emptyList())
        // Without its own answer there may be a Top result still: the next time asks again.
        return searches.get(q, KEEP_MS, keep = { it.answered }) { api.search(q) }
    }

    private suspend fun downloads(query: String): List<Track> {
        val words = SpokenNames.words(query)
        if (words.isEmpty()) return emptyList()
        return songs(CarIds.DOWNLOADS).tracks.filter { t ->
            SpokenNames.words("${t.title} ${t.artistLine} ${t.album?.name.orEmpty()}").let { has -> words.all { w -> has.any { it.startsWith(w) } } } ||
                // A name written with other spaces: "new jeans" is NewJeans.
                (t.artists.map { it.name } + t.title + t.album?.name.orEmpty()).any { SpokenNames.same(it, query) }
        }
    }

    /** What [query] found, as the car lists it. */
    suspend fun found(query: String): List<MediaItem> {
        settled()
        val r = search(query)
        val list = CarIds.list(CarIds.SEARCH, query.trim())
        return searchGroups(r, limits).flatMap { g ->
            val title = context.getString(g.title)
            g.songs.map { items.song(list, it, title) } + g.cards.map { items.card(it, list, title) }
        }
    }

    // ------------------------------------------------------------------ the library's lists

    suspend fun phonePlaylists(): List<PhonePlaylist> = services.library?.phonePlaylists().orEmpty()

    /** The account's playlists, none while signed out. With [quiet] they are left out when they do not load. */
    suspend fun accountPlaylists(quiet: Boolean): List<Card> {
        if (!signedIn) return emptyList()
        return try {
            saved(CarIds.PLAYLISTS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (quiet && phonePlaylists().isNotEmpty()) emptyList() else throw e
        }
    }

    private suspend fun saved(folder: String): List<Card> = cards.get(folder, KEEP_MS) {
        when (folder) {
            CarIds.PLAYLISTS -> api.savedPlaylists()
            CarIds.ALBUMS -> api.savedAlbums()
            else -> api.subscribedArtists()
        }
    }

    // ------------------------------------------------------------------ what is left out

    /** Waits for what the lists depend on: the account, the settings and what is hidden. The service may only just have started. */
    suspend fun settled() {
        services.accountLoaded.await()
        services.playbackPrefs.loaded.await()
        services.hidden.loaded.await()
        services.lists.loaded.await()
    }

    private companion object {
        /** The account's liked songs, as a playlist. */
        const val ACCOUNT_LIKES = "LM"

        /** Lists the phone keeps, which change as one listens. */
        val ON_THE_PHONE = setOf(CarIds.RECENT, CarIds.DOWNLOADS, CarIds.LOCAL)

        /** How long an answer is good for: YouTube Music's, and the phone's own. */
        const val KEEP_MS = 10 * 60_000L
        const val SOON_MS = 5_000L

        /** How long a list may take to be read from the phone's disk before it counts as empty. */
        const val READ_MS = 1_000L

        const val SHELVES = 8
        const val MORE_HOME = 2

        /** Songs of each kind Home has with no connection. */
        const val ON_PHONE = 50
    }
}
