package io.github.grapedjuice.ytmrs.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.transfer.exportAction
import kotlinx.coroutines.flow.first

/** The Library's chips. Albums, Artists and Uploads come from the account, so only show signed in. */
enum class LibChip(val label: Int, val needsAccount: Boolean) {
    Playlists(R.string.lib_playlists, false),
    Songs(R.string.lib_songs, false),
    Downloaded(R.string.lib_downloaded, false),
    Albums(R.string.lib_albums, true),
    Artists(R.string.lib_artists, true),

    /** Only there while podcasts are shown. */
    Podcasts(R.string.podcasts, true),
    Uploads(R.string.lib_uploads, true);

    /** A list of songs, not of playlists or the like. */
    val songs: Boolean get() = this == Songs || this == Downloaded || this == Uploads

    /** It can be picked: some are the account's, and Podcasts can be turned off. */
    fun there(signedIn: Boolean, podcasts: Boolean): Boolean = (signedIn || !needsAccount) && (podcasts || this != Podcasts)

    /** What its order is kept by ([ListSorts]). */
    val sortId: String get() = "lib-$name"
}

/** How the Library is ordered: as added (newest first), or by name. */
enum class LibSort(val label: Int) {
    Recent(R.string.sort_recent), Name(R.string.sort_name), MostPlayed(R.string.sort_most_played), Played(R.string.sort_recently_played),
}

/**
 * What has played on this phone, for Most played and Recently played: each song's plays
 * and how recently it played (0 is the last song), summed or taken over an album's, an
 * artist's or a playlist's songs. Things never played keep their order, after the rest.
 */
class Plays(history: List<Track>, private val counts: Map<String, Int>) {
    private val rank = HashMap<String, Int>()
    private val groupPlays = HashMap<String, Int>()
    private val groupRank = HashMap<String, Int>()

    init {
        history.forEachIndexed { i, t ->
            rank.putIfAbsent(t.id, i)
            val n = counts[t.id] ?: 1
            for (g in listOfNotNull(t.album?.id) + t.artists.mapNotNull { it.id }) {
                groupPlays.merge(g, n, Int::plus)
                groupRank.putIfAbsent(g, i)
            }
        }
    }

    fun plays(ids: List<String>): Int = ids.sumOf { counts[it] ?: 0 }

    fun last(ids: List<String>): Int = ids.minOfOrNull { rank[it] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE

    fun plays(c: Card): Int = when (val t = c.target) {
        is io.github.grapedjuice.ytmrs.innertube.Target.Song -> counts[t.track.id] ?: 0
        is io.github.grapedjuice.ytmrs.innertube.Target.Album -> groupPlays[t.id] ?: 0
        is io.github.grapedjuice.ytmrs.innertube.Target.Artist -> groupPlays[t.id] ?: 0
        is io.github.grapedjuice.ytmrs.innertube.Target.Playlist -> 0
    }

    fun last(c: Card): Int = when (val t = c.target) {
        is io.github.grapedjuice.ytmrs.innertube.Target.Song -> rank[t.track.id] ?: Int.MAX_VALUE
        is io.github.grapedjuice.ytmrs.innertube.Target.Album -> groupRank[t.id] ?: Int.MAX_VALUE
        is io.github.grapedjuice.ytmrs.innertube.Target.Artist -> groupRank[t.id] ?: Int.MAX_VALUE
        is io.github.grapedjuice.ytmrs.innertube.Target.Playlist -> Int.MAX_VALUE
    }

    /** [l] in [sort]'s order; [name], [plays] and [last] read one item. Recently added keeps [l]'s own order. */
    fun <T> order(l: List<T>, sort: LibSort, name: (T) -> String, plays: (T) -> Int, last: (T) -> Int): List<T> = when (sort) {
        LibSort.Recent -> l
        LibSort.Name -> l.map { SongList.fold(name(it)) to it }.sortedBy { it.first }.map { it.second }
        LibSort.MostPlayed -> l.sortedByDescending(plays)
        LibSort.Played -> l.sortedBy(last)
    }
}

/** One playlist-like row of the Library: Liked songs, history, a playlist (the phone's or the account's), an album, an artist. */
private class LibItem(
    val key: String,
    val title: String,
    val sub: String,
    val thumbs: List<Thumb>,
    val round: Boolean = false,
    /** Drawn instead of a cover. */
    val art: (@Composable (Modifier) -> Unit)? = null,
    val pinned: Boolean = false,
    /** All of it is downloaded. */
    val onPhone: Boolean = false,
    /** It loads after the rows over it, and comes in when it is there. */
    val late: Boolean = false,
    val onLong: (() -> Unit)? = null,
    /** Opens it; the [Origin] is where its cover was, for the flight into the page. */
    val open: (Origin?) -> Unit,
)

/**
 * The Library: its title, chips (Playlists, Songs, and Albums and Artists while signed in),
 * a sort button and a grid/list switch, "Find in library", then the list. Liked songs is
 * always first, pinned. It opens the way it was left ([LibraryViews]).
 */
@Composable
fun LibraryScreen(model: AppModel, state: PlayerState, list: LazyListState) = Box(Modifier.fillMaxSize()) { Library(model, state, list) }

/** The list and what floats over it, side by side in the page's box ([FlyHandle] has to be the list's brother). */
@Composable
private fun BoxScope.Library(model: AppModel, state: PlayerState, list: LazyListState) {
    val ui = LocalUi.current
    val lib = model.library
    val account by model.account.state.collectAsState()
    val signedIn = account is AccountState.SignedIn
    val localLiked by lib.local.likedTracks.collectAsState()
    val localPlaylists by lib.playlists.all.collectAsState()
    val history by lib.history.collectAsState()
    val remote by lib.remote.collectAsState()
    val podcasts by model.contentPrefs.podcasts.collectAsState()
    val left by lib.view.view.collectAsState()
    // A chip the app opened itself, in place of the one picked last: that one is kept.
    var instead by rememberSaveable { mutableStateOf<LibChip?>(null) }
    val chip = LibView.shown(instead ?: left.chip, signedIn, podcasts)
    // Each chip has its own order, kept for next time.
    val sorts by lib.sorts.sorts.collectAsState()
    val sort = ListSorts.of(sorts, chip.sortId)?.let { name -> LibSort.entries.firstOrNull { it.name == name } } ?: LibSort.Recent
    // Songs being picked in a list of them; another chip ends it.
    val picks = remember(chip) { SongPicks() }
    val glow = remember { RowGlow() }
    val grid = left.grid == true
    val find = rememberTextFieldState()
    val q = find.text.toString().trim()
    val content = LocalContentFilter.current.withVideos()
    val online by model.services.online.collectAsState()
    val downloaded by ui.offline.index.entries.collectAsState()
    val uploads by lib.uploads.collectAsState()
    // The progress is read where it is drawn; here only what comes and goes.
    val uploading = lib.uploader.state.collectAsState()
    val arrivals = lib.arrivals.collectAsState()
    val deletion = lib.deletion.collectAsState()
    val uploadRows by remember { derivedStateOf { UploadRows(uploading.value, arrivals.value, deletion.value) } }
    val songFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { ui.upload(it) }
    // Opened on a chip from outside (the app icon's shortcut).
    LaunchedEffect(Unit) {
        model.libraryChip.collect { c ->
            if (c == null) return@collect
            model.libraryChip.value = null
            instead = c
        }
    }
    // Opened to find something Search found nowhere.
    LaunchedEffect(Unit) {
        model.libraryFind.collect { wanted ->
            if (wanted == null) return@collect
            model.libraryFind.value = null
            find.setTextAndPlaceCursorAtEnd(wanted)
        }
    }
    LaunchedEffect(chip, signedIn) { if (chip == LibChip.Uploads) lib.loadUploads() }
    // The songs were picked further down: how far it is, and Stop, are at the top.
    LaunchedEffect(uploadRows.deletion) { if (chip == LibChip.Uploads && uploadRows.deletion != null) list.animateScrollToItem(0) }
    // Again after the library was cleared for another account.
    LaunchedEffect(chip, remote.podcasts) { if (chip == LibChip.Podcasts && remote.podcasts is Load.Loading) lib.loadPodcasts() }

    // What isn't loaded and can't be, with no network, shows the downloads instead. A loaded part stays.
    val kept = rememberOnDownloads()
    val likedIds by ui.offline.likedIds.ids.collectAsState()
    val phonePlaylists = localPlaylists.isNotEmpty()
    val shown = remember(remote, uploads, signedIn, online, localLiked, kept, likedIds, phonePlaylists) {
        shownLibrary(remote, uploads, signedIn, online, localLiked, kept, likedIds, phonePlaylists)
    }
    val likedLoad = shown.liked
    val playlistsLoad = shown.playlists
    val albumsLoad = shown.albums
    val artistsLoad = shown.artists
    val podcastsLoad = shown.podcasts
    val uploadsLoad = shown.uploads
    // The chip shows downloads, and whether there are any of its kind.
    val downloadsShown = chip in shown.off
    // The Downloads playlist's songs.
    val onPhone = remember(downloaded, content) { content.tracks(downloaded.map { it.track }) }
    val noneKept = chip in shown.none && !(chip == LibChip.Playlists && onPhone.isNotEmpty())
    val retry: () -> Unit = {
        when (chip) {
            LibChip.Podcasts -> lib.loadPodcasts(again = true)
            LibChip.Uploads -> lib.loadUploads(again = true)
            else -> lib.loadRemote()
        }
    }
    // Offline with none of them: say so, with the way to try again.
    val nothingKept: @Composable () -> Unit = { NothingKept(retry.takeIf { signedIn }) }
    val likedCount = (likedLoad as? Load.Ready)?.value?.size
    val counts by model.services.history.counts.collectAsState()
    // Plays are this phone's own, signed in or not.
    val plays = remember(history, counts) { Plays(history, counts) }

    fun matches(vararg s: String?) = q.isEmpty() || s.any { it?.contains(q, ignoreCase = true) == true }

    // A chip of songs: all of them in its order, then the ones found.
    val chipSongs = remember(chip, likedLoad, downloaded, uploadsLoad, content, sort, plays) {
        when (chip) {
            LibChip.Songs -> (likedLoad as? Load.Ready)?.value.orEmpty()
            LibChip.Downloaded -> downloaded.map { it.track }
            LibChip.Uploads -> (uploadsLoad as? Load.Ready)?.value.orEmpty()
            else -> emptyList<Track>()
        }
            // YouTube can list a song twice, and a list may not have a key twice.
            .distinctBy { it.id }
            .filter { content.shows(it) }
            .let { l -> plays.order(l, sort, { it.title }, { plays.plays(listOf(it.id)) }, { plays.last(listOf(it.id)) }) }
    }
    val songs = remember(chipSongs, q) { chipSongs.filter { matches(it.title, it.artistLine, it.album?.name) } }
    // What playing one of them names.
    val source = if (chip == LibChip.Songs) PlaySource(SourceKind.Playlist, stringResource(R.string.liked_songs)) else PlaySource(SourceKind.Songs, stringResource(chip.label))
    val pick = { t: Track -> if (picks.on) Pick(t.id in picks.keys) { picks.toggle(t.id) } else null }

    // Picking a chip cascades its rows in, once they are there.
    val ready = when (chip) {
        LibChip.Playlists, LibChip.Downloaded -> true
        LibChip.Songs -> likedLoad is Load.Ready
        LibChip.Albums -> albumsLoad is Load.Ready
        LibChip.Artists -> artistsLoad is Load.Ready
        LibChip.Podcasts -> podcastsLoad is Load.Ready
        LibChip.Uploads -> uploadsLoad is Load.Ready
    }
    val cascade = rememberCascade(if (ready) chip else null)
    // With no connection and nothing to show on the chip it was left on, the Library opens on what plays without one.
    // Once each time the network goes: a chip picked by hand after that stays.
    var lookedOffline by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(online) {
        if (online) {
            lookedOffline = false
            return@LaunchedEffect
        }
        if (lookedOffline) return@LaunchedEffect
        // At a cold start who is signed in is still being read.
        val signed = model.account.state.first { it != AccountState.Loading } is AccountState.SignedIn
        ui.offline.index.loaded()
        ui.offline.lists.loaded()
        ui.offline.likedIds.loaded()
        lib.playlists.loaded.await()
        lib.local.loaded.await()
        val there = OnDownloads(ui.offline.index.entries.value, ui.offline.lists.entries.value)
        val nothing = nothingToShow(
            LibView.shown(instead ?: lib.view.view.value.chip, signed, model.contentPrefs.podcasts.value),
            signed, lib.remote.value, lib.uploads.value, there,
            ui.offline.likedIds.ids.value,
            phonePlaylists = lib.playlists.all.value.isNotEmpty(),
            localLiked = lib.local.likedTracks.value.map { it.id },
        )
        if (nothing) instead = LibChip.Downloaded
        lookedOffline = true
    }
    // A part that failed for want of a network is asked for again as its chip is opened with one.
    LaunchedEffect(chip) {
        val part = when (chip) {
            LibChip.Playlists -> remote.playlists
            LibChip.Songs -> remote.liked
            LibChip.Albums -> remote.albums
            LibChip.Artists -> remote.artists
            LibChip.Podcasts -> remote.podcasts
            LibChip.Uploads -> uploads
            LibChip.Downloaded -> null
        }
        if (online && (part as? Load.Failed)?.message == R.string.error_offline) lib.retryFailed()
    }
    // The account's playlists come in under Liked songs and History, which are always there.
    val playlistsIn = rememberArrival(!signedIn || playlistsLoad is Load.Ready)
    // "Find in library" found nothing: its one way on is to look at everything again.
    val notFound: @Composable () -> Unit = { NothingFound(stringResource(R.string.nothing_found)) { find.clearText() } }
    val phone = remember(downloaded) { ListsOnPhone(downloaded) }
    // What each row is found by when they are sorted by name, for the letter beside the handle.
    val names = remember { RowNames() }
    LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = if (picks.on) pageEndPadding() else dockPadding()) {
        names.set(1, if (chip.songs) songs.map { it.title } else emptyList())
        item(key = "top") {
            Column(Modifier.statusBarsPadding().padding(top = 20.dp)) {
                PageTitle(stringResource(R.string.nav_library))
                val chips = LibChip.entries.filter { it.there(signedIn, podcasts) }
                val chipRow = rememberLazyListState()
                // Opened on a chip further along than the row shows: that one comes into view.
                LaunchedEffect(chip) {
                    val seen = snapshotFlow { chipRow.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
                    val at = chips.indexOf(chip)
                    if (at >= 0 && seen.none { it.index == at }) chipRow.scrollToItem(at)
                }
                LazyRow(
                    state = chipRow,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
                ) {
                    items(chips) { c ->
                        FilterChip(stringResource(c.label), c == chip) {
                            instead = null
                            lib.view.setChip(c)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // With large text or on a narrow screen Import goes under the order; 14 apart, their 48 dp of touch don't overlap.
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        HeadPill(Icons.Sort, stringResource(sort.label)) {
                            val next = LibSort.entries[(sort.ordinal + 1) % LibSort.entries.size]
                            lib.sorts.set(chip.sortId, next.name.takeIf { next != LibSort.Recent })
                        }
                        if (chip == LibChip.Playlists) {
                            val said = stringResource(R.string.import_playlists)
                            HeadPill(Icons.PlaylistAdd, stringResource(R.string.import_short), Modifier.semantics { contentDescription = said; role = Role.Button }) { ui.go(Route.Import) }
                        }
                        if (chip == LibChip.Uploads) {
                            val said = stringResource(R.string.upload_songs)
                            HeadPill(Icons.Upload, stringResource(R.string.upload_short), Modifier.semantics { contentDescription = said; role = Role.Button }) { ui.pickUploads { songFiles.launch(SONG_FILES) } }
                        }
                    }
                    if (!chip.songs) {
                        IconButton(if (grid) Icons.ListIcon else Icons.Grid, stringResource(R.string.grid_or_list), { lib.view.setGrid(!grid) }, iconSize = 20.dp)
                    } else if (songs.isNotEmpty()) {
                        SelectButton { picks.start() }
                    }
                }
                Spacer(Modifier.height(6.dp))
                // Offline animation banner is displayed at the top of AppScreen.
                // OfflineStatus from upstream is intentionally omitted so we don't duplicate the video banner.
                FindBox(find, R.string.find_in_library, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth())
            }
        }
        when (chip) {
            LibChip.Playlists -> {
                val items = buildList {
                    // In the grid, New playlist is the first tile.
                    if (grid && q.isEmpty()) {
                        add(
                            LibItem(
                                "new", ui.string(R.string.new_playlist), "", emptyList(),
                                art = { m ->
                                    Box(m.background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Plus, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(36.dp))
                                    }
                                },
                            ) { ui.newPlaylist(null) },
                        )
                    }
                    if (matches(ui.string(R.string.liked_songs))) {
                        add(
                            LibItem(
                                "liked", ui.string(R.string.liked_songs),
                                likedCount?.let { ui.string(R.string.auto_playlist_count, ui.plural(R.plurals.songs_count, it, it)) } ?: ui.string(R.string.auto_playlist),
                                emptyList(), art = { m -> LikedArt(m) }, pinned = true,
                                onPhone = (likedLoad as? Load.Ready)?.value?.let(phone::all) ?: phone.list("LM"),
                                onLong = {
                                    val songs = (likedLoad as? Load.Ready)?.value.orEmpty()
                                    val name = ui.string(R.string.liked_songs)
                                    ui.openActions(songsMenu(ui, name, songs, PlaySource(SourceKind.Playlist, name, if (signedIn) "LM" else null)) { m -> LikedArt(m) })
                                },
                            ) { ui.go(Route.Liked) },
                        )
                    }
                    // Nothing to open before the first download.
                    if (onPhone.isNotEmpty() && matches(ui.string(R.string.shortcut_downloads))) {
                        add(
                            LibItem(
                                "downloads", ui.string(R.string.shortcut_downloads),
                                ui.string(R.string.auto_playlist_count, ui.plural(R.plurals.songs_count, onPhone.size, onPhone.size)),
                                emptyList(), art = { m -> DownloadsArt(m) }, onPhone = phone.all(onPhone),
                                onLong = {
                                    val name = ui.string(R.string.shortcut_downloads)
                                    ui.openActions(songsMenu(ui, name, onPhone, PlaySource(SourceKind.Playlist, name)) { m -> DownloadsArt(m) })
                                },
                            ) { ui.go(Route.Downloads) },
                        )
                    }
                    if (matches(ui.string(R.string.history))) {
                        add(
                            LibItem(
                                "history", ui.string(R.string.history),
                                ui.string(R.string.auto_playlist_count, ui.plural(R.plurals.songs_count, history.size, history.size)),
                                emptyList(), art = { m -> HistoryArt(m) },
                                onLong = {
                                    val name = ui.string(R.string.history)
                                    ui.openActions(songsMenu(ui, name, history, PlaySource(SourceKind.Songs, name)) { m -> HistoryArt(m) })
                                },
                            ) { ui.go(Route.History) },
                        )
                    }
                    if (signedIn || LibChip.Playlists in shown.off) {
                        val cards = (playlistsLoad as? Load.Ready)?.value.orEmpty().filter { matches(it.title, it.detail) }
                        // "Liked Music" is the card above.
                        addAll(sorted(cards.filter { (it.target as? io.github.grapedjuice.ytmrs.innertube.Target.Playlist)?.id != "LM" }, sort, plays).map { cardItem(it, ui, phone.card(it), late = true) })
                    }
                    // Signed in, the phone has some too: from before, or imported to it. They come after the account's.
                    if (!signedIn || playlistsLoad is Load.Ready) {
                        val ps = localPlaylists.filter { p -> matches(p.name) || p.tracks.any { matches(it.title, it.artistLine) } }
                        val ordered = plays.order(ps.sortedByDescending { it.created }, sort, { it.name }, { p -> plays.plays(p.tracks.map { it.id }) }, { p -> plays.last(p.tracks.map { it.id }) })
                        addAll(
                            ordered.map { p ->
                                LibItem(
                                    p.id, p.name,
                                    ui.string(if (signedIn) R.string.phone_playlist_count else R.string.playlist_count, ui.plural(R.plurals.songs_count, p.tracks.size, p.tracks.size)),
                                    emptyList(), art = { m -> CollageArt(p.tracks, m) }, onPhone = phone.all(p.tracks), late = signedIn,
                                    onLong = { ui.openActions(localPlaylistMenu(ui, lib, p)) },
                                ) { ui.go(Route.LocalPlaylist(p.id)) }
                            },
                        )
                    }
                }
                // Liked songs first, as pinned; New playlist after the lists.
                names.set(items, grid)
                libItems(items, grid, cascade, playlistsIn)
                if (signedIn) loadState(playlistsLoad, grid = grid) { lib.loadRemote() }
                if (items.isEmpty() && (!signedIn || playlistsLoad is Load.Ready)) {
                    item(key = "none") { notFound() }
                } else if (!grid) {
                    item(key = "new") { NewPlaylistRow { ui.newPlaylist(null) } }
                }
                if (noneKept && q.isEmpty()) item(key = "offline-none") { nothingKept() }
            }
            LibChip.Songs -> {
                items(songs.size, key = { "s-" + songs[it].id }, contentType = { "song" }) { i ->
                    val t = songs[i]
                    Box(Modifier.cascade(cascade, i)) { Glow(glow, i); SongRow(t, t.id == state.mediaId, onClick = { ui.player.play(songs, i, source) }, pick = pick(t), onSelect = { picks.start(t.id) }) }
                }
                if (songs.isEmpty() && likedLoad is Load.Ready) item(key = "none") { if (noneKept) nothingKept() else if (q.isEmpty()) NoSongs(Icons.Heart, stringResource(R.string.no_liked_yet), stringResource(R.string.no_liked_songs)) else notFound() }
                loadState(likedLoad, songs = true) { lib.loadRemote() }
            }
            LibChip.Downloaded -> {
                if (downloaded.isNotEmpty()) {
                    names.first++
                    item(key = "dl-head") {
                        DownloadedHead(downloaded.size, songs.size, onPlay = { if (songs.isNotEmpty()) ui.player.playAll(songs, source) }, onShuffle = { if (songs.isNotEmpty()) ui.player.playAll(songs.shuffled(), source) })
                    }
                }
                items(songs.size, key = { "d-" + songs[it].id }, contentType = { "song" }) { i ->
                    val t = songs[i]
                    Box(Modifier.cascade(cascade, i)) { Glow(glow, i); SongRow(t, t.id == state.mediaId, onClick = { ui.player.play(songs, i, source) }, onRemove = { ui.removeDownload(t) }, pick = pick(t), onSelect = { picks.start(t.id) }) }
                }
                if (songs.isEmpty()) item(key = "none") { if (q.isEmpty() || downloaded.isEmpty()) NoSongs(Icons.Download, stringResource(R.string.no_downloads_yet), stringResource(R.string.no_downloads)) else notFound() }
            }
            LibChip.Uploads -> {
                val load = uploadsLoad ?: Load.Loading
                names.first += uploadRows.size
                uploadRows.addTo(this, lib, uploading)
                items(songs.size, key = { "u-" + songs[it].id }, contentType = { "song" }) { i ->
                    val t = songs[i]
                    Box(Modifier.cascade(cascade, i)) { Glow(glow, i); SongRow(t, t.id == state.mediaId, onClick = { ui.player.play(songs, i, source) }, pick = pick(t), onSelect = { picks.start(t.id) }) }
                }
                // With songs on their way or being processed it isn't empty.
                val coming = uploadRows.busy || uploadRows.arriving > 0
                if (songs.isEmpty() && load is Load.Ready && !(coming && q.isEmpty())) item(key = "none") { if (noneKept) nothingKept() else if (q.isEmpty()) EmptyPage(Icons.Upload, stringResource(R.string.no_uploads_yet), stringResource(R.string.no_uploads), action = stringResource(R.string.check_again)) { lib.loadUploads(again = true) } else notFound() }
                loadState(load, songs = true) { lib.loadUploads(again = true) }
            }
            LibChip.Albums -> {
                val cards = sorted((albumsLoad as? Load.Ready)?.value.orEmpty().filter { matches(it.title, it.detail) }, sort, plays)
                val items = cards.map { cardItem(it, ui, phone.card(it)) }
                names.set(items, grid)
                libItems(items, grid, cascade)
                if (cards.isEmpty() && albumsLoad is Load.Ready) item(key = "none") { if (noneKept) nothingKept() else if (q.isEmpty()) NoSongs(Icons.Disc, stringResource(R.string.no_albums_yet), stringResource(R.string.no_albums), R.string.find_albums) else notFound() }
                loadState(albumsLoad, grid = grid) { lib.loadRemote() }
            }
            LibChip.Artists -> {
                val cards = sorted((artistsLoad as? Load.Ready)?.value.orEmpty().filter { matches(it.title) }, sort, plays)
                val items = cards.map { cardItem(it, ui) }
                names.set(items, grid)
                libItems(items, grid, cascade)
                if (cards.isEmpty() && artistsLoad is Load.Ready) item(key = "none") { if (noneKept) nothingKept() else if (q.isEmpty()) NoSongs(Icons.User, stringResource(R.string.no_artists_yet), stringResource(R.string.no_artists), R.string.find_artists) else notFound() }
                loadState(artistsLoad, grid = grid, round = true) { lib.loadRemote() }
            }
            LibChip.Podcasts -> {
                val cards = sorted((podcastsLoad as? Load.Ready)?.value.orEmpty().filter { matches(it.title, it.detail) }, sort, plays)
                val items = cards.map { cardItem(it, ui, phone.card(it)) }
                names.set(items, grid)
                libItems(items, grid, cascade)
                if (cards.isEmpty() && podcastsLoad is Load.Ready) item(key = "none") { if (noneKept) nothingKept() else if (q.isEmpty()) NoSongs(Icons.Mic, stringResource(R.string.no_podcasts_yet), stringResource(R.string.no_podcasts), R.string.find_podcasts) else notFound() }
                loadState(podcastsLoad, grid = grid) { lib.loadPodcasts(again = true) }
            }
        }
    }
    FlyHandle(
        list, top = statusTop() + 12.dp, bottom = dockHeight() + (if (picks.on) 66.dp else 8.dp),
        letter = if (sort == LibSort.Name) ({ i -> names.at(i)?.let { Flight.letter(it) } }) else null,
    )
    DockFade()
    // In a chip of songs, whose rows start after the title (and Downloaded's own head, or what is being uploaded).
    val firstSong = when {
        chip == LibChip.Downloaded && downloaded.isNotEmpty() -> 2
        chip == LibChip.Uploads -> 1 + uploadRows.size
        else -> 1
    }
    val playingRow = remember(songs, state.mediaId) { songs.indexOfFirst { it.id == state.mediaId } }
    GoToPlaying(
        list, firstSong until firstSong + songs.size, if (chip.songs) playingRow else -1, playingRow, glow, statusTop(),
        show = !picks.on, onShown = { ui.floatingPlay = it },
    )
    val picked = remember(chipSongs, picks.keys) { chipSongs.filter { it.id in picks.keys } }
    PickBar(
        picks, here = ui.nav.top.route is Route.Root && ui.nav.tab == Tab.Library, picked, remember(songs) { songs.map { it.id } }, source,
        download = chip != LibChip.Downloaded,
        remove = when (chip) {
            // Unliking needs the account: not on the downloads.
            LibChip.Songs -> if (downloadsShown) null else ({ l -> ui.unlikeAll(l) })
            LibChip.Downloaded -> ({ l -> ui.removeDownloads(l.map { it.id }, ui.plural(R.plurals.remove_n_downloads_body, l.size, l.size)) })
            // Deleting needs the account too, and the downloaded uploads show without it.
            // Picked songs already on their way out come first.
            LibChip.Uploads -> if (downloadsShown || uploadRows.deletion != null) null else ({ l -> ui.deleteUploads(l) })
            else -> null
        },
    )
}

/** A pill over the list: the order, Import, Upload. */
@Composable
private fun HeadPill(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Drawn 34 tall, taps land in 48; the press shows on the drawn pill.
    val press = remember { MutableInteractionSource() }
    Box(modifier.minTouchTarget().clickable(interactionSource = press, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 34.dp)
                .chipBox(false, press, Modifier.clip(Ytm.corners.button(17)).background(Ytm.surface).indication(press, LocalIndication.current))
                .padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = Ytm.text, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = Ytm.text, style = tight(13.sp, lookWeight(FontWeight.Bold)))
        }
    }
}

/** The names of the Library's rows, from the item [first] on: noted as the list is put together, read while its handle is dragged. */
private class RowNames {
    var first = 1
    private var names: List<String?> = emptyList()

    fun set(first: Int, names: List<String?>) {
        this.first = first
        this.names = names
    }

    /** [items] as rows, or two to a row in the [grid]. The app's own lists stand first in any order, so they have no letter. */
    fun set(items: List<LibItem>, grid: Boolean) {
        first = 1
        names = items.filterIndexed { i, _ -> !grid || i % 2 == 0 }.map { if (it.key in OWN) null else it.title }
    }

    fun at(item: Int): String? = names.getOrNull(item - first)

    private companion object {
        val OWN = setOf("new", "liked", "downloads", "history")
    }
}

/** [l] in its order, each once: a card can be on two of the account's pages, and a list may not have a key twice. */
private fun sorted(l: List<Card>, sort: LibSort, plays: Plays): List<Card> = plays.order(l.distinctBy { it.target.listKey }, sort, { it.title }, plays::plays, plays::last)

private fun cardItem(c: Card, ui: Ui, onPhone: Boolean = false, late: Boolean = false): LibItem = LibItem(
    key = "c-" + c.target.hashCode() + c.title,
    title = c.title,
    sub = c.detail,
    thumbs = c.thumbs,
    round = c.round,
    onPhone = onPhone,
    late = late,
    // A long press (or its ⋮) opens the card's menu, as everywhere else.
    onLong = { ui.openCardMenu(c) },
) { o -> openCard(c, ui, o) }

/** The shape of what a part will show while it loads, or why it did not. */
private fun LazyListScope.loadState(l: Load<*>, songs: Boolean = false, grid: Boolean = false, round: Boolean = false, retry: () -> Unit) {
    when (l) {
        is Load.Loading -> skeletonItem { LibrarySkeleton(songs, grid, round) }
        is Load.Failed -> item(key = "failed") { Failed(l.message, onRetry = retry) }
        is Load.Ready -> {}
    }
}

/** [items] as rows or in the [grid], coming in with [cascade]; those that load [LibItem.late], with [arrival] too. */
private fun LazyListScope.libItems(items: List<LibItem>, grid: Boolean, cascade: Cascade, arrival: Cascade? = null) {
    fun entrance(item: LibItem, i: Int): Modifier =
        if (item.late && arrival != null) Modifier.cascade(cascade, i).arrive(arrival, i) else Modifier.cascade(cascade, i)
    if (!grid) {
        items(items.size, key = { "r-" + items[it].key }, contentType = { "row" }) { i -> Box(entrance(items[i], i)) { LibRow(items[i]) } }
        return
    }
    val rows = (items.size + 1) / 2
    items(rows, key = { "g-" + items[it * 2].key }, contentType = { "grid" }) { r ->
        Row(entrance(items[r * 2], r).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (c in 0 until 2) {
                val it = items.getOrNull(r * 2 + c)
                if (it == null) Spacer(Modifier.weight(1f)) else LibTile(it, Modifier.weight(1f))
            }
        }
    }
}

/**
 * Where [it]'s cover was ([at]), for its flight into the page, with the URL it was shown from
 * ([px] pixels); none for drawn art or round photos.
 */
private fun origin(it: LibItem, at: androidx.compose.ui.geometry.Rect, radiusDp: Float, px: Int): Origin? =
    if (it.art != null || it.round || it.thumbs.isEmpty() || at.width <= 0f) null else Origin(at, io.github.grapedjuice.ytmrs.innertube.coverUrl(it.thumbs, px), radiusDp)

/** A grid tile's width: two to a row, 16 at the sides and 12 between. */
@Composable
private fun libTileWidth(): androidx.compose.ui.unit.Dp = (windowWidth() - 44.dp) / 2

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibRow(it: LibItem) {
    val spot = remember { CoverSpot() }
    val px = coverPx(56.dp)
    val corners = Ytm.corners
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).combinedClickable(onLongClick = it.onLong, onClick = { it.open(origin(it, spot.box(), 14f * corners.thumb, px)) }).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = if (it.round) CircleShape else Ytm.corners.thumb(14)
        val art = it.art
        if (art != null) art(Modifier.size(56.dp).clip(shape)) else Cover(it.thumbs, 56.dp, Modifier.size(56.dp).onPlaced { lc -> spot.at = lc }, shape)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(it.title, color = Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(15.sp, lookWeight(FontWeight.SemiBold), (-0.005).em))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (it.pinned) {
                    Icon(Icons.Pin, contentDescription = stringResource(R.string.pinned), tint = Ytm.accentText, modifier = Modifier.size(13.dp).graphicsLayer { rotationZ = 30f })
                    Spacer(Modifier.width(5.dp))
                }
                if (it.onPhone) OnPhoneMark()
                if (it.sub.isNotEmpty()) Text(it.sub, color = Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(13.sp, FontWeight.Normal))
            }
        }
        val more = it.onLong
        if (more != null) RowMore(more) else Spacer(Modifier.width(12.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibTile(it: LibItem, modifier: Modifier) {
    val spot = remember { CoverSpot() }
    val px = coverPx(libTileWidth())
    val corners = Ytm.corners
    Column(modifier.clip(corners.cardPress(20)).combinedClickable(onLongClick = it.onLong, onClick = { it.open(origin(it, spot.box(), 20f * corners.card, px)) }), horizontalAlignment = if (it.round) Alignment.CenterHorizontally else Alignment.Start) {
        val shape = if (it.round) CircleShape else corners.card(20)
        val m = Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)
        val art = it.art
        if (art != null) art(m) else Cover(it.thumbs, libTileWidth(), m.onPlaced { lc -> spot.at = lc }, shape)
        Spacer(Modifier.height(9.dp))
        Text(it.title, color = Ytm.text, fontSize = 14.5.sp, fontWeight = lookWeight(FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (it.round) TextAlign.Center else TextAlign.Start)
        if ((it.sub.isNotEmpty() || it.pinned || it.onPhone) && !it.round) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (it.pinned) {
                    Icon(Icons.Pin, contentDescription = stringResource(R.string.pinned), tint = Ytm.accentText, modifier = Modifier.size(13.dp).graphicsLayer { rotationZ = 30f })
                    Spacer(Modifier.width(5.dp))
                }
                if (it.onPhone) OnPhoneMark()
                if (it.sub.isNotEmpty()) Text(it.sub, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NewPlaylistRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(Ytm.corners.thumb(14)).background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
            Icon(Icons.Plus, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.new_playlist), color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.SemiBold)))
    }
}

/** Downloaded's head: how many songs and how much room they take (or how far downloading is, with Cancel), Play and Shuffle. */
@Composable
private fun DownloadedHead(count: Int, shown: Int, onPlay: () -> Unit, onShuffle: () -> Unit) {
    val ui = LocalUi.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val entries by ui.offline.index.entries.collectAsState()
    var bytes by remember { mutableStateOf<Long?>(null) }
    // Again once removed files are gone from the disk (that lands after the list changes).
    val removed by ui.offline.removed.collectAsState()
    LaunchedEffect(entries, removed) { bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ui.offline.bytes() } }
    val songs = pluralString(R.plurals.songs_count, count, count)
    val states by ui.offline.states.collectAsState()
    val pending = entries.filter { states[it.id]?.status.let { s -> s == io.github.grapedjuice.ytmrs.player.DownloadStatus.Queued || s == io.github.grapedjuice.ytmrs.player.DownloadStatus.Downloading } }
    val notMet by ui.offline.notMet.collectAsState()
    // Those of Smart downloads wait for Wi-Fi with Wi-Fi only off too.
    val smartHeld by ui.offline.smartHeld.collectAsState()
    val going = pending.filter { !(it.auto && smartHeld) }
    val waiting = io.github.grapedjuice.ytmrs.player.Offline.waitingText(notMet)
        ?: if (going.isEmpty()) io.github.grapedjuice.ytmrs.player.R.string.download_waiting_wifi else null
    val summary = if (pending.isNotEmpty() && waiting != null) {
        stringResource(waiting)
    } else if (pending.isNotEmpty()) {
        pluralString(R.plurals.toast_downloading, going.size, going.size)
    } else if (shown != count) {
        // Found in library (or explicit ones hidden): the songs listed, not the whole set's size.
        pluralString(R.plurals.songs_count, shown, shown)
    } else {
        bytes?.let { stringResource(R.string.downloads_summary, songs, android.text.format.Formatter.formatShortFileSize(context, it)) } ?: songs
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PlayPill(enabled = shown > 0, onClick = onPlay)
        Spacer(Modifier.width(8.dp))
        Text(summary, color = Ytm.dim, style = tight(13.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (pending.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.cancel_download), { ui.cancelDownloads(pending.map { it.id }) }, iconSize = 20.dp)
        IconButton(Icons.Shuffle, stringResource(R.string.shuffle), onShuffle, iconSize = 22.dp, enabled = shown > 0, tonal = true)
    }
}

/** No connection: a line saying that songs on the phone still play; [onClick] (Home's) opens the downloaded ones. */
@Composable
fun OfflineNotice(onClick: (() -> Unit)? = null) {
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth().clip(Ytm.corners.panel(16))
            .background(Ytm.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.WifiOff, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.offline_notice), color = Ytm.text, style = tight(13.sp, FontWeight.Medium))
    }
}

/** A filter chip: 36 high, the selected one in the chip colors; [end] stands after its label. */
@Composable
internal fun FilterChip(label: String, on: Boolean, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    // Drawn 36 tall (taller with large text), taps land in 48; the press shows on the drawn chip.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Tab, onClick = onClick).semantics { selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 36.dp)
                .chipBox(on, press, Modifier.clip(CircleShape).background(if (on) Ytm.chipSelBg else Ytm.surface).indication(press, LocalIndication.current))
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChipCheck(on)
                Text(label, color = if (on) Ytm.chipSelFg else Ytm.text, style = tight(13.5.sp, lookWeight(FontWeight.Bold)), maxLines = 1)
                end?.invoke()
            }
        }
    }
}

/** Before the line of a list that is on the phone as a whole: an arrow down in a small circle of the accent. */
@Composable
private fun OnPhoneMark() {
    val said = stringResource(R.string.downloaded)
    Box(Modifier.size(15.dp).background(Ytm.accent, CircleShape).semantics { contentDescription = said }, contentAlignment = Alignment.Center) {
        Icon(ArrowDown, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(10.dp))
    }
    Spacer(Modifier.width(5.dp))
}

/** The download arrow with thicker lines, to be seen this small. */
private val ArrowDown = icon("on_phone", "M12 15V3", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "M7 10l5 5 5-5", width = 3f)

/** Liked songs' art: a white heart on a pink-to-violet gradient. */
@Composable
fun LikedArt(modifier: Modifier) {
    Box(modifier.background(Brush.linearGradient(listOf(LikedPink, LikedViolet))), contentAlignment = Alignment.Center) {
        Icon(Icons.HeartFilled, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize(0.42f))
    }
}

private val LikedPink = Color(0xFFFF5C8A)
private val LikedViolet = Color(0xFF9B6BFF)

/** What it has under the status bar: at the right it is half way to its second color. */
private val LikedTop = UnderBar.Painted(LikedPink, Palette.mix(LikedPink, LikedViolet, 0.5f))

/** The Downloads playlist's art: the arrow on the accent's soft color. */
@Composable
private fun DownloadsArt(modifier: Modifier) {
    Box(modifier.background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
        Icon(Icons.Download, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.fillMaxSize(0.42f))
    }
}

/** Recently played's art: the clock on the accent's soft color. */
@Composable
fun HistoryArt(modifier: Modifier) {
    Box(modifier.background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
        Icon(Icons.History, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.fillMaxSize(0.42f))
    }
}

/** A playlist's art: its first four covers in a square, or the first one, or a music note. */
@Composable
fun CollageArt(tracks: List<Track>, modifier: Modifier) {
    val covers = collageOf(tracks)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
    val full = maxWidth
    when {
        covers.size >= 4 -> Column(Modifier.fillMaxSize()) {
            for (r in 0 until 2) {
                Row(Modifier.weight(1f)) {
                    for (c in 0 until 2) Cover(covers[r * 2 + c], full / 2, Modifier.weight(1f).fillMaxSize(), RoundedCornerShape(0.dp))
                }
            }
        }
        covers.isNotEmpty() -> Cover(covers[0], maxWidth, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
        else -> Box(Modifier.fillMaxSize().background(Ytm.surface2), contentAlignment = Alignment.Center) {
            Icon(Icons.ListMusic, contentDescription = null, tint = Ytm.dim, modifier = Modifier.fillMaxSize(0.42f))
        }
    }
    }
}

/** The covers of [CollageArt], each once. */
private fun collageOf(tracks: List<Track>): List<List<Thumb>> = tracks.map { it.thumbs }.filter { it.isNotEmpty() }.distinctBy { it.firstOrNull()?.url }

/** What [CollageArt] has under the status bar at the top of a page. */
internal fun collageTop(tracks: List<Track>): UnderBar? {
    val covers = collageOf(tracks)
    fun url(i: Int) = covers.getOrNull(i)?.let { coverUrl(it, 256) }
    val first = url(0) ?: return null
    return if (covers.size >= 4) url(1)?.let { UnderBar.TwoCovers(first, it) } else UnderBar.OneCover(first)
}

/** An automatic list's menu (Liked songs, Recently played), under its row's [art]: Play, Shuffle, Play next, Add to queue. */
private fun songsMenu(ui: Ui, name: String, songs: List<Track>, source: PlaySource, art: @Composable (Modifier) -> Unit): ActionMenu {
    val any = songs.isNotEmpty()
    return ActionMenu(
        name, ui.plural(R.plurals.songs_count, songs.size, songs.size), emptyList(), false,
        listOf(
            Action(Icons.Play, ui.string(R.string.play), any, MenuPart.Top) { ui.player.playAll(songs, source) },
            Action(Icons.Shuffle, ui.string(R.string.shuffle), any, MenuPart.Top) { ui.player.playAll(songs.shuffled(), source) },
            Action(Icons.ListStart, ui.string(R.string.play_next), any, MenuPart.Top) { ui.queueTracks(songs, source, name, next = true) },
            Action(Icons.ListPlus, ui.string(R.string.add_to_queue), any, MenuPart.Top) { ui.queueTracks(songs, source, name, next = false) },
        ),
        art,
    )
}

/** A phone playlist's menu: Play, Shuffle, Play next, Add to queue, Download, then Rename and Delete. */
private fun localPlaylistMenu(ui: Ui, lib: LibraryModel, p: LocalPlaylist): ActionMenu {
    val any = p.tracks.isNotEmpty()
    val source = PlaySource(SourceKind.Playlist, p.name)
    return ActionMenu(
        title = p.name,
        subtitle = ui.plural(R.plurals.songs_count, p.tracks.size, p.tracks.size),
        thumbs = emptyList(),
        round = false,
        art = { m -> CollageArt(p.tracks, m) },
        actions = listOf(
            Action(Icons.Play, ui.string(R.string.play), any, MenuPart.Top) { ui.player.playAll(p.tracks, source) },
            Action(Icons.Shuffle, ui.string(R.string.shuffle), any, MenuPart.Top) { ui.player.playAll(p.tracks.shuffled(), source) },
            Action(Icons.ListStart, ui.string(R.string.play_next), any, MenuPart.Top) { ui.queueTracks(p.tracks, source, p.name, next = true) },
            Action(Icons.ListPlus, ui.string(R.string.add_to_queue), any, MenuPart.Top) { ui.queueTracks(p.tracks, source, p.name, next = false) },
            Action(Icons.Download, ui.string(R.string.download), enabled = any) { ui.download(p.tracks) },
            ui.exportAction(p.name, any) { p.tracks },
        ) + editActions(ui, lib, p),
    )
}

/** Rename and Delete (Delete has Undo). */
private fun editActions(ui: Ui, lib: LibraryModel, p: LocalPlaylist): List<Action> = listOf(
    Action(Icons.Pencil, ui.string(R.string.rename)) {
        ui.askName(NameAsk(ui.string(R.string.rename_playlist), p.name, ui.string(R.string.save)) { lib.playlists.rename(p.id, it) })
    },
    Action(Icons.Trash, ui.string(R.string.delete_playlist), part = MenuPart.Away) {
        if (ui.nav.top.route == Route.LocalPlaylist(p.id)) ui.nav.pop()
        lib.playlists.delete(p.id)
        ui.toast(ui.string(R.string.toast_playlist_deleted, p.name), { lib.playlists.restore(p) })
    },
)

/** Liked songs: the phone's (swipe one away to unlike it), or the account's while signed in. */
@Composable
fun LikedPage(entry: Entry, model: AppModel) {
    val ui = LocalUi.current
    val lib = model.library
    val account by model.account.state.collectAsState()
    val signedIn = account is AccountState.SignedIn
    val local by lib.local.likedTracks.collectAsState()
    val remote by lib.remote.collectAsState()
    // With no network and the list not loaded: the liked songs that are on the phone.
    val online by model.services.online.collectAsState()
    val kept = rememberOnDownloads()
    val likedIds by ui.offline.likedIds.ids.collectAsState()
    val off = signedIn && offlinePart(remote.liked, online)
    val down = remember(kept, likedIds, off) { if (off) kept.liked(likedIds) else emptyList() }
    ReloadWhenBack(signedIn && remote.liked is Load.Failed) { lib.retryFailed() }
    // Offline, the playable list comes from the saved ids, even beyond the preview.
    val preview = remote.likedPreview?.takeIf { signedIn && down.isEmpty() }
    val load: Load<List<Track>> = when {
        !signedIn -> Load.Ready(local)
        down.isNotEmpty() && remote.likedPreview == null -> Load.Ready(down)
        !online && remote.liked is Load.Failed -> Load.Failed(R.string.error_offline)
        else -> remote.liked
    }
    val tracks = down.ifEmpty { preview ?: (load as? Load.Ready)?.value }
    val title = stringResource(R.string.liked_songs)
    val meta = tracks?.let {
        val kind = stringResource(R.string.auto_playlist)
        if (preview != null) kind else "$kind · ${pluralString(R.plurals.songs_count, it.size, it.size)}"
    }.orEmpty()
    val c = tracks?.let { l ->
        Collection(
            title = title, thumbs = emptyList(), by = emptyList(), meta = meta, description = null,
            tracks = l, numbered = false, more = emptyList(),
            source = PlaySource(SourceKind.Playlist, title, if (signedIn) "LM" else null),
            sortId = "LM",
            radio = null,
            shareUrl = null,
            art = { m -> LikedArt(m) },
            artTop = LikedTop,
            // Unliking needs the account: not on the downloads.
            editing = if (down.isEmpty()) Editing(remove = { _, t -> ui.toggleLike(t) }, removeAll = { l -> ui.unlikeAll(l) }, move = null) else null,
            empty = stringResource(R.string.no_liked_songs),
            emptyTitle = stringResource(R.string.no_liked_yet),
            emptyIcon = Icons.Heart,
            download = if (preview != null) null else Downloadable(if (signedIn) "LM" else null) { l },
            downloadsOnly = down.isNotEmpty(),
        )
    }
    // A previous account's selection and asynchronously sorted rows belong to that account.
    val epoch by model.account.epoch.collectAsState()
    androidx.compose.runtime.key(epoch, down.isNotEmpty()) {
        CollectionScreen(
            entry, title, emptyList(), c, load,
            hasMore = preview != null, failedMore = remote.likedPreview != null && load is Load.Failed,
            busy = preview != null && load is Load.Loading,
            onMore = { lib.retryFailed() }, onRetry = { lib.loadRemote() }, preview = preview != null,
        )
    }
}

/** Every downloaded song as one playlist, the latest first: swipe one away to take it off the phone. */
@Composable
fun DownloadsPage(entry: Entry, model: AppModel) {
    val ui = LocalUi.current
    val ready by ui.offline.ready.collectAsState()
    val downloaded by ui.offline.index.entries.collectAsState()
    val online by model.services.online.collectAsState()
    val content = LocalContentFilter.current.withVideos()
    val tracks = remember(downloaded, content) { content.tracks(downloaded.map { it.track }) }
    val title = stringResource(R.string.shortcut_downloads)
    val c = if (!ready) null else Collection(
        title = title, thumbs = emptyList(), by = emptyList(),
        meta = listOf(stringResource(R.string.auto_playlist), pluralString(R.plurals.songs_count, tracks.size, tracks.size)).joinToString(" · "),
        description = null, tracks = tracks, numbered = false, more = emptyList(),
        source = PlaySource(SourceKind.Playlist, title),
        sortId = "downloads",
        radio = null, shareUrl = null,
        art = { m -> DownloadsArt(m) },
        editing = Editing(
            remove = { _, t -> ui.removeDownload(t) },
            removeAll = { l -> ui.removeDownloads(l.map { it.id }, ui.plural(R.plurals.remove_n_downloads_body, l.size, l.size)) },
            move = null,
        ),
        empty = stringResource(R.string.no_downloads),
        emptyTitle = stringResource(R.string.no_downloads_yet),
        emptyIcon = Icons.Download,
        // Trying again what failed doesn't make the songs of Smart downloads the listener's own.
        download = Downloadable(null, removeBody = pluralString(R.plurals.remove_all_downloads_body, tracks.size, tracks.size), asked = true) {
            val smart = downloaded.filter { it.auto }.mapTo(HashSet()) { it.id }
            tracks.filter { it.id !in smart }
        },
        downloadsOnly = !online,
    )
    val load: Load<Unit> = if (ready) Load.Ready(Unit) else Load.Loading
    CollectionScreen(entry, title, emptyList(), c, load, hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = {})
}

/** A playlist on the phone: swipe a song away (with Undo), drag its grip to move it, rename or delete it from the menu. */
@Composable
fun LocalPlaylistPage(entry: Entry, route: Route.LocalPlaylist, model: AppModel) {
    val ui = LocalUi.current
    val lib = model.library
    val all by lib.playlists.all.collectAsState()
    val p = all.firstOrNull { it.id == route.id }
    val c = p?.let { pl ->
        Collection(
            title = pl.name, thumbs = emptyList(), by = emptyList(),
            meta = listOf(stringResource(R.string.kind_playlist), pluralString(R.plurals.songs_count, pl.tracks.size, pl.tracks.size)).joinToString(" · "),
            description = null, tracks = pl.tracks, numbered = false, more = emptyList(),
            source = PlaySource(SourceKind.Playlist, pl.name),
            sortId = pl.id,
            radio = null, shareUrl = null,
            art = { m -> CollageArt(pl.tracks, m) },
            artTop = remember(pl.tracks) { collageTop(pl.tracks) },
            editing = Editing(
                remove = { _, t ->
                    // By the song, which a playlist holds once: the row swiped is the song removed,
                    // and Undo puts that song back where it was.
                    val at = lib.playlists.removeSong(pl.id, t.id) ?: return@Editing
                    ui.toast(ui.string(R.string.toast_removed_from_playlist, pl.name), { lib.playlists.insert(pl.id, at, t) })
                },
                removeAll = { l ->
                    val gone = lib.playlists.removeSongs(pl.id, l.mapTo(HashSet()) { it.id })
                    if (gone.isNotEmpty()) ui.toast(ui.plural(R.plurals.toast_n_removed, gone.size, gone.size, pl.name), { lib.playlists.insertAll(pl.id, gone) })
                },
                move = { from, to -> lib.playlists.move(pl.id, from, to) },
            ),
            extra = editActions(ui, lib, pl),
            empty = stringResource(R.string.playlist_empty),
            download = Downloadable(null) { pl.tracks },
            tintFromSongs = true,
        )
    }
    // Deleted (or not read yet): nothing to show but the header.
    val load: Load<Unit> = if (p != null) Load.Ready(Unit) else Load.Loading
    CollectionScreen(entry, p?.name.orEmpty(), emptyList(), c, load, hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = {})
}
