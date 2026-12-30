package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.PlaylistPaging
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.innertube.isLibraryArtist
import io.github.grapedjuice.ytmrs.innertube.show
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.grapedjuice.ytmrs.player.DownloadState
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import io.github.grapedjuice.ytmrs.player.DownloadedList
import io.github.grapedjuice.ytmrs.player.SavedKind
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.home.pinAction
import io.github.grapedjuice.ytmrs.ui.transfer.exportAction

/**
 * A list the user can change: swipe a song away, or drag its grip to move it. [remove] gets
 * the row's place and its song; the song is what counts, as the list may have changed since.
 */
class Editing(
    val remove: (index: Int, track: Track) -> Unit,
    /** Takes several songs out at once. */
    val removeAll: (List<Track>) -> Unit,
    val move: ((from: Int, to: Int) -> Unit)?,
)

/** Saving an album or someone else's playlist to the library: whether it is saved now, and what a tap does. */
class SaveToggle(val saved: Boolean, val toggle: () -> Unit)

/** A list that can be downloaded whole: its id ([listId], null for the phone's own), how to get every song, and its [card] for the record kept of it. [removeBody] is asked before all of it is taken off the phone, when naming the list says too little. [asked]: it is the downloads themselves, so every song in it was asked for already. */
class Downloadable(val listId: String?, val card: Card? = null, val removeBody: String? = null, val asked: Boolean = false, val all: suspend () -> List<Track>?)

/** What a collection page shows, whichever kind it is. */
data class Collection(
    val title: String,
    val thumbs: List<Thumb>,
    /** The people under the title: an album's artists, a playlist's owners. */
    val by: List<Link>,
    val meta: String,
    val description: String?,
    val tracks: List<Track>,
    val numbered: Boolean,
    val more: List<Shelf>,
    val source: PlaySource,
    /** One artist's songs, opened from that artist's page. */
    val oneArtist: Boolean = false,
    /** What the order the list was put in is kept by. */
    val sortId: String?,
    /** A mix to start for Radio, when the page links one. */
    val radio: String?,
    /** Null for what lives only on the phone. */
    val shareUrl: String?,
    /** The first artist's photo, drawn small and round before their name. */
    val byThumbs: List<Thumb> = emptyList(),
    /** Drawn instead of the cover (Liked songs' heart). */
    val art: (@Composable (Modifier) -> Unit)? = null,
    /** What [art] has under the status bar. */
    val artTop: UnderBar? = null,
    val editing: Editing? = null,
    /** More rows for the page's menu (Rename, Delete). */
    val extra: List<Action> = emptyList(),
    /** Shown when there are no songs, under [emptyIcon] and [emptyTitle]. */
    val empty: String? = null,
    val emptyTitle: String? = null,
    val emptyIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.ListMusic,
    /** Null for what can't be downloaded (a mix, uploads). */
    val download: Downloadable? = null,
    /** With no cover of its own, the page takes its color from the first song's. */
    val tintFromSongs: Boolean = false,
    /** Null where saving does not apply (signed out, your own playlist, a mix). */
    val save: SaveToggle? = null,
    /** A podcast's, or another list of episodes: none of them starts a radio, and their rows say when each came out and how long it is. */
    val episodes: Boolean = false,
    /** The page is made from the downloads, with no network: it has no radio to start. */
    val downloadsOnly: Boolean = false,
    /** The page as a card, to pin to the speed dial; null for what no card opens. */
    val pin: Card? = null,
)

/** An album, single or EP. */
@Composable
fun AlbumPage(entry: Entry, route: Route.Album, model: AppModel) {
    val src = remember(route.id) { model.pages.album(route.id) }
    val load by src.state.collectAsState()
    val page = (load as? Load.Ready)?.value
    val kindWord = page?.let { kindWord(it.kind) }
    val songs = page?.let { pluralString(R.plurals.songs_count, it.trackCount, it.trackCount) }
    val minutes = page?.let { durationWords(it.durationSec) }
    val uploaded = io.github.grapedjuice.ytmrs.innertube.Uploads.isAlbum(route.id)
    val ui = LocalUi.current
    val remote by ui.library.remote.collectAsState()
    val saved = if (uploaded) null else ui.editor.saved(io.github.grapedjuice.ytmrs.innertube.Target.Album(route.id), remote)
    val online by model.services.online.collectAsState()
    val kept = downloadedPage(load, online, route.id, route.title.orEmpty(), route.thumbs)
    ReloadWhenBack(load is Load.Failed) { src.load() }
    // The record of a downloaded album follows what it is now.
    LaunchedEffect(page) {
        if (page != null) {
            val by = page.artists.joinToString(", ") { it.name }
            ui.offline.seenLists(listOf(DownloadedList(route.id, SavedKind.Album, page.title, by, page.thumbs, page.tracks.map { it.id })))
        }
    }
    val c = kept ?: page?.let { p ->
        val pin = p.artists.joinToString(", ") { it.name }.let { by -> Card(p.title, by, p.thumbs, io.github.grapedjuice.ytmrs.innertube.Target.Album(route.id), round = false, links = p.artists, kind = p.kind, detail = by) }
        Collection(
            title = p.title,
            thumbs = p.thumbs,
            by = p.artists,
            meta = listOfNotNull(kindWord, p.year?.toString(), songs, minutes).joinToString(" · "),
            description = p.description,
            tracks = p.tracks,
            numbered = true,
            more = p.more,
            source = albumSource(p, route.id),
            sortId = route.id,
            radio = p.mix?.playlistId,
            // Only the account sees an uploaded album: nothing to share.
            shareUrl = if (uploaded) null else p.playlistId?.let { "https://music.youtube.com/playlist?list=$it" } ?: "https://music.youtube.com/browse/${route.id}",
            byThumbs = p.artistThumbs,
            download = Downloadable(route.id, pin) { p.tracks },
            // Saved by the album's own playlist; an album the page gives none for cannot be.
            save = if (saved != null && p.playlistId != null) SaveToggle(saved) { ui.saveAlbum(route.id, p, !saved) } else null,
            pin = pin,
        )
    }
    CollectionScreen(
        entry, route.title.orEmpty(), route.thumbs, c, if (kept != null) Load.Ready(Unit) else load,
        hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = { src.load() }, numbered = true,
    )
}

/** A playlist or mix, loaded a page at a time as it is scrolled. */
@Composable
fun PlaylistPage(entry: Entry, route: Route.Playlist, model: AppModel) {
    val src = remember(route.id) { model.pages.playlist(route.id) }
    val load by src.state.collectAsState()
    val paged = (load as? Load.Ready)?.value
    val show = Podcasts.isShow(route.id)
    val episodes = Podcasts.listsEpisodes(route.id)
    // How many episodes there are is not always said: then only once they are all loaded.
    val count = paged?.let { p -> (p.head.count ?: p.items.size.toLong().takeIf { !episodes || p.token == null })?.toInt() }
    val songs = count?.let { pluralString(if (episodes) R.plurals.episodes_count else R.plurals.songs_count, it, it) }
    // The length only once every song is loaded: a total of the first pages would grow as it scrolls.
    val minutes = paged?.takeIf { it.token == null }?.let { p -> p.items.sumOf { it.duration ?: 0 }.takeIf { it > 0 }?.let { durationWords(it) } }
    val playlistWord = stringResource(if (show) R.string.kind_podcast else R.string.kind_playlist)
    val ui = LocalUi.current
    val remote by ui.library.remote.collectAsState()
    val signedIn = ui.library.signedIn
    // Whether this one is saved is read off them.
    LaunchedEffect(show, remote.podcasts) { if (show && remote.podcasts is Load.Loading) ui.library.loadPodcasts() }
    val online by model.services.online.collectAsState()
    val kept = downloadedPage(load, online, route.id, route.title.orEmpty(), route.thumbs)
    ReloadWhenBack(load is Load.Failed) { src.load() }
    // The record of a downloaded list follows what it is now; its order only once all of it is here.
    LaunchedEffect(paged?.head, paged?.items) {
        val p = paged ?: return@LaunchedEffect
        if (route.id == "LM" || io.github.grapedjuice.ytmrs.innertube.isEndlessMix(route.id)) return@LaunchedEffect
        val by = p.head.owners.joinToString(", ") { it.name }
        val all = if (p.token == null) p.items.map { it.id } else emptyList()
        ui.offline.seenLists(listOf(DownloadedList(route.id, if (show) SavedKind.Podcast else SavedKind.Playlist, p.head.title, by, p.head.thumbs, all)))
    }
    // An artist's songs in the account's library, from their page: only the account sees it.
    val library = isLibraryArtist(route.id)
    val c = kept ?: paged?.let { p ->
        // The library's page is headed by the artist's name alone: theirs said what the list is.
        val h = if (library && route.title != null) p.head.copy(title = route.title) else p.head
        // One of the account's own playlists (not Liked Music or a mix): its songs can be taken out and moved, and it renamed or deleted.
        val own = signedIn && h.owned && PlaylistEditor.editable(route.id)
        val saved = if (signedIn && !h.owned && PlaylistEditor.editable(route.id) && !library && !io.github.grapedjuice.ytmrs.innertube.isEndlessMix(route.id)) {
            ui.editor.saved(io.github.grapedjuice.ytmrs.innertube.Target.Playlist(route.id), remote)
        } else {
            null
        }
        val pin = h.owners.joinToString(", ") { it.name }.let { by -> Card(h.title, by, h.thumbs, io.github.grapedjuice.ytmrs.innertube.Target.Playlist(route.id), round = false, kind = if (show) ItemKind.Podcast else ItemKind.Playlist, detail = by) }
        Collection(
            title = h.title,
            thumbs = h.thumbs,
            by = h.owners,
            meta = listOfNotNull(playlistWord.takeIf { !library }, songs, minutes).joinToString(" · "),
            description = h.description,
            tracks = p.items,
            numbered = false,
            more = emptyList(),
            source = PlaySource(SourceKind.Playlist, h.title, route.id),
            oneArtist = route.artist != null,
            // A mix goes on for as long as it is asked: there is no whole list to put in order.
            sortId = if (io.github.grapedjuice.ytmrs.innertube.isEndlessMix(route.id)) null else route.id,
            radio = if (episodes || library) null else "RDAMPL${route.id}",
            episodes = episodes,
            shareUrl = if (library) null else "https://music.youtube.com/playlist?list=${Podcasts.listId(route.id)}",
            // A mix has no end: not one to download. The library's songs download as songs, with no list kept of them.
            download = if (io.github.grapedjuice.ytmrs.innertube.isEndlessMix(route.id)) null else Downloadable(route.id.takeIf { !library }, pin.takeIf { !library }) { if (p.token == null) p.items else model.allPlaylistTracks(route.id) },
            editing = if (own) {
                Editing(
                    remove = { _, t -> ui.removeFromPlaylist(route.id, h.title, t) },
                    removeAll = { l -> ui.removeFromPlaylist(route.id, h.title, l) },
                    // Moving needs the whole list: where the end is, and the song after the place it goes.
                    move = if (p.token == null) { from, to -> ui.editor.move(route.id, from, to) { ui.toast(ui.string(it)) } } else null,
                )
            } else {
                null
            },
            extra = if (own) {
                listOf(
                    Action(Icons.Pencil, ui.string(R.string.edit_playlist)) { ui.editPlaylist(route.id, h.title, h.description.orEmpty(), h.thumbs) },
                    Action(Icons.Trash, ui.string(R.string.delete_playlist), part = MenuPart.Away) { ui.deletePlaylist(route.id, h.title) },
                )
            } else {
                emptyList()
            },
            empty = if (own) ui.string(R.string.playlist_empty) else null,
            save = saved?.let { sv -> SaveToggle(sv) { ui.savePlaylist(route.id, h.title, h.thumbs, h.owners.firstOrNull()?.name.orEmpty(), !sv) } },
            pin = pin.takeIf { !library },
        )
    }
    // A mix has no end: there is no whole of it to wait for.
    val whole: (suspend () -> Whole<Track>)? = remember(src) { if (io.github.grapedjuice.ytmrs.innertube.isEndlessMix(route.id)) null else suspend { src.loadAll() } }
    val covers by ui.editor.covers.collectAsState()
    CollectionScreen(
        entry, route.title.orEmpty(), covers[route.id.removePrefix("VL")] ?: route.thumbs, c, if (kept != null) Load.Ready(Unit) else load,
        hasMore = paged?.token != null, failedMore = paged?.failed == true, busy = paged?.busy == true,
        // The downloaded copy, when that is what shows, is all there is to play.
        onMore = { src.more() }, onRetry = { src.load() }, whole = whole.takeIf { kept == null },
    )
}

@Composable
fun CollectionScreen(
    entry: Entry,
    knownTitle: String,
    knownThumbs: List<Thumb>,
    given: Collection?,
    load: Load<*>,
    hasMore: Boolean,
    failedMore: Boolean,
    busy: Boolean,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    /** Its rows are led by numbers, not covers: for what stands in for them while they load. */
    numbered: Boolean = false,
    /** Liked songs can show rows before whole-list actions are available. */
    preview: Boolean = false,
    /** Every song of a list that loads in pages as it is scrolled, for Play and Shuffle; null where [given] has them all. */
    whole: (suspend () -> Whole<Track>)? = null,
) {
    val ui = LocalUi.current
    val filters = LocalContentFilter.current
    val filter = remember(given, filters) { given?.let { filters.forPageOf(it.source.by, it.tracks) } ?: filters }
    // What is hidden is left out, except from a list being edited (where every row counts).
    val c = remember(given, filter) { given?.let { if (it.editing == null) it.copy(tracks = filter.tracks(it.tracks)) else it } }
    // Every song hidden by it: the page says so instead of showing nothing.
    val allHidden = if (given != null && given.editing == null && !hasMore) filter.allExplicit(given.tracks) else 0
    val hiddenText = when {
        allHidden > 0 -> pluralString(R.plurals.all_explicit_hidden, allHidden, allHidden)
        given != null && given.editing == null && !hasMore && filter.leavesNothing(given.tracks) -> stringResource(R.string.all_left_out)
        else -> null
    }
    val thumbs = c?.thumbs?.takeIf { it.isNotEmpty() } ?: knownThumbs
    val arrival = rememberArrival(c != null)
    // The card's own cover first (already loaded), so the page's color is known at once.
    val tintFrom = coverUrl(knownThumbs.ifEmpty { thumbs }.ifEmpty { if (c?.tintFromSongs == true) c.tracks.firstOrNull { it.thumbs.isNotEmpty() }?.thumbs.orEmpty() else emptyList() }, 256)
    YtmTheme(rememberCoverTokens(tintFrom, app = Ytm.theme.to)) {
        val list = rememberLazyListState()
        val pull = rememberTopPull(list)
        val state by ui.player.state.collectAsState()
        // The song playing, to mark its row: by its id, or the same song under another id.
        val queue by ui.player.queue.collectAsState()
        val nowItem = queue.current?.item
        val now = remember(nowItem) { nowItem?.toTrack() }
        val playingAt = remember(c?.tracks, now) { playingIndex(c?.tracks.orEmpty(), now) }
        val title = c?.title ?: knownTitle
        val playAnchor = remember { Anchor() }
        val titleAnchor = remember { Anchor() }
        val density = LocalDensity.current
        val barPx = with(density) { (statusTop() + 52.dp).toPx() }
        val clockPx = with(density) { statusTop().toPx() }
        val roomPx = with(density) { COVER_ROOM.toPx() }
        // The cover needs no wash over it: that comes as the title gets to the header.
        val scrolled by remember { derivedStateOf { list.headerScroll() > roomPx - barPx } }
        val collapsed by remember { derivedStateOf { list.scrolledPast(titleAnchor.bottom(), barPx) } }
        val underClock by remember { derivedStateOf { list.underClock(titleAnchor, clockPx) } }
        val fplay by remember { derivedStateOf { list.scrolledPast(playAnchor.top(), barPx) } }
        // The clock's and the battery's icons go with the cover under them.
        val covered = if (c?.art != null) c.artTop else tintFrom?.takeIf { thumbs.isNotEmpty() }?.let { UnderBar.OneCover(it) }
        val behind = rememberBehindBar(rememberCoverTop(covered), blurred = c?.art == null)
        CoverBarIcons(entry.key, list, behind) { scrolled }
        val own = Ytm.light
        val shade = remember(behind, own) { behind?.let { BarShade.of(it, own) } }
        val reorder = remember { Reorder() }
        // The list as it is looked at: sorted, searched, and picked from.
        val find = rememberTextFieldState()
        val picks = remember { SongPicks() }
        val glow = remember { RowGlow() }
        // "Go to the playing song" is up.
        var pointed by remember { mutableStateOf(false) }
        val sorts by ui.library.sorts.sorts.collectAsState()
        val kind = c?.let { ListKind.of(it.source, it.oneArtist) } ?: ListKind.Playlist
        val sort = SongSort.of(ListSorts.of(sorts, c?.sortId), kind)
        val query = find.text.toString()
        val shown = rememberListShown(c?.tracks.orEmpty(), sort, query)
        // Sorting can still be showing the last batch when the final page arrives.
        val partial = preview || (c?.sortId == "LM" && shown.tracks != c.tracks)
        val playable = !partial && c != null && c.tracks.isNotEmpty()
        val rowKeys = remember(shown.tracks) { SongPicks.rowKeys(shown.tracks) }
        // Sorting and finding need the whole list: the rest of it loads without being scrolled to.
        val wholeList = c?.sortId != null && (sort != SongSort.Default || query.isNotBlank() || picks.on)
        LaunchedEffect(wholeList, hasMore, busy, failedMore) { if (wholeList && hasMore && !busy && !failedMore) onMore() }
        val tools = c?.sortId != null && (c.tracks.size >= SongList.MIN_SONGS || sort != SongSort.Default || query.isNotEmpty())
        var toolsPx by remember { mutableIntStateOf(with(density) { 96.dp.roundToPx() }) }
        var finding by remember { mutableStateOf(false) }
        val still = LocalMotion.current.still
        // Typing in the find box brings it up under the header, so what it finds isn't behind the keyboard.
        LaunchedEffect(finding) {
            if (!finding || list.toolsPinned(barPx)) return@LaunchedEffect
            if (still) list.scrollToItem(TOOLS_AT, -barPx.toInt()) else list.animateScrollToItem(TOOLS_AT, -barPx.toInt())
        }
        // Found or sorted anew: from the first of them, for a page scrolled into its songs.
        val looked = sort to query
        val lookedBefore = remember { arrayOf(looked) }
        LaunchedEffect(looked) {
            if (looked == lookedBefore[0]) return@LaunchedEffect
            lookedBefore[0] = looked
            if (list.toolsPinned(barPx)) list.requestScrollToItem(TOOLS_AT, -barPx.toInt())
        }
        // A playlist still loading has only its first songs here: see [WholePlay].
        val wholePlay = remember(whole) {
            whole?.let { every ->
                WholePlay(
                    every,
                    started = { ui.player.started },
                    addRest = { number, rest -> ui.player.addRest(number, rest) },
                    now = { ui.player.source.value to (ui.nav.top.key == entry.key) },
                    failed = { ui.toast(ui.string(R.string.error_whole_playlist)) },
                    holding = { block -> ui.player.holding(block) },
                )
            }
        }
        val pageScope = rememberCoroutineScope()
        val here = ui.nav.top.key == entry.key
        // Left for another page: what was waited for does not start later.
        LaunchedEffect(wholePlay, here) { if (!here) wholePlay?.cancel() }
        val cut = wholePlay != null && c != null && (hasMore || shown.tracks != c.tracks)
        // [all] the list's songs as this page lists them: the hidden left out, except from one being edited.
        val listed = { all: List<Track> ->
            if (given == null || given.editing != null) all else filters.forPageOf(given.source.by, all).tracks(all)
        }
        val asItIs = sort == SongSort.Default && query.isBlank()
        // [start] plays what is loaded at once; the songs after those join the queue as they load.
        val startThenRest: (() -> Unit) -> Unit = { start ->
            if (ui.player.link.now.value.chosen != null) {
                // A computer's queue takes no rest: nothing to load for it.
                wholePlay?.cancel()
                start()
            } else {
                val have = given?.tracks.orEmpty().mapTo(HashSet()) { PlaylistPaging.key(it) }
                // On the app's own scope: the rest still arrives when this screen has gone.
                AppModel.get(ui.context).launch {
                    wholePlay?.startThenRest(this, start) { all -> listed(all).filter { PlaylistPaging.key(it) !in have } }
                }
            }
        }
        val play: (Boolean) -> Unit = play@{ shuffle ->
            val source = c?.source ?: return@play
            // A jam guest adds one song, and needs no more of the list for that.
            if (!cut || ui.player.jam.guest) {
                wholePlay?.cancel()
                val tracks = shown.songs
                if (tracks.isNotEmpty()) ui.player.playAll(if (shuffle) tracks.shuffled() else tracks, source)
            } else if (!shuffle && asItIs) {
                startThenRest { ui.player.playAll(shown.songs, source) }
            } else {
                // Shuffled, sorted or searched: any song of the list could come first.
                wholePlay?.whenAll(pageScope) { all ->
                    val tracks = SongList.shown(listed(all), sort, query).songs
                    if (tracks.isNotEmpty()) ui.player.playAll(if (shuffle) tracks.shuffled() else tracks, source)
                }
            }
        }
        val radio = {
            wholePlay?.cancel()
            val cc = c
            if (cc != null) startRadio(ui, cc.radio, cc.tracks.firstOrNull(), cc.title)
        }
        Box(Modifier.fillMaxSize()) {
            PulledList(list, pull) {
                item(key = "header") {
                    Box(Modifier.fillMaxWidth().onPlaced {
                        playAnchor.item = it
                        titleAnchor.item = it
                    }) {
                        // A cover the app draws itself has none to blur.
                        CoverHead(thumbs, c?.art, tintFrom.takeIf { c?.art == null }, list, pull, shade, Modifier.matchParentSize())
                        Column {
                            Header(title, c, load is Load.Loading, arrival, playAnchor, titleAnchor, playable, onPlay = { play(false) }, onShuffle = { play(true) }, onRadio = radio, shuffling = wholePlay?.waiting == true)
                            if (failedMore && load is Load.Failed) Failed(load.message, onRetry = onMore)
                        }
                    }
                }
                when {
                    c != null -> {
                        val ed = c.editing
                        // The tools themselves are over the list ([PinnedTools]).
                        if (tools) item(key = TOOLS) { Spacer(Modifier.height(with(LocalDensity.current) { toolsPx.toDp() })) }
                        val pick = { i: Int -> if (picks.on) Pick(rowKeys[i] in picks.keys) { picks.toggle(rowKeys[i]) } else null }
                        val playRow: (Int) -> Unit = { i ->
                            // Play exactly the snapshot the user tapped. Later pages must not restart it:
                            // their songs are only added after it.
                            val start = { ui.player.play(shown.songs, shown.order.indexOf(i), c.source) }
                            if (!cut || ui.player.jam.guest) {
                                wholePlay?.cancel()
                                start()
                            } else if (asItIs) {
                                startThenRest(start)
                            } else {
                                val tapped = PlaylistPaging.key(shown.tracks[i])
                                wholePlay?.whenAll(pageScope) { all ->
                                    val tracks = SongList.shown(listed(all), sort, query).songs
                                    val at = tracks.indexOfFirst { PlaylistPaging.key(it) == tapped }
                                    if (at >= 0) ui.player.play(tracks, at, c.source)
                                }
                            }
                        }
                        if (ed != null) {
                            editableRows(shown, ed, state.mediaId, reorder, filter, arrival, pick, glow, playRow) { i -> picks.start(rowKeys[i]) }
                        } else {
                            items(shown.rows.size, key = { "t${shown.rows[it]}" }, contentType = { "song" }) { at ->
                                val i = shown.rows[at]
                                val t = shown.tracks[i]
                                val isNow = i == playingAt
                                Box(Modifier.arrive(arrival, at + 1)) {
                                    Glow(glow, i)
                                    SongRow(
                                        t, isNow,
                                        onClick = { playRow(i) },
                                        lead = if (c.numbered) Lead.Number(t.trackNr ?: (i + 1)) else Lead.Cover,
                                        sub = when {
                                            c.numbered -> linkedText(t.artistLine, t.artists)
                                            c.episodes -> episodeLine(t, c.source.browseId)
                                            else -> null
                                        },
                                        menuTrack = if (isNow && now != null) now else t,
                                        dimmed = filter.dims(t),
                                        pick = pick(i),
                                        onSelect = { picks.start(rowKeys[i]) },
                                    )
                                }
                            }
                        }
                        if (shown.rows.isEmpty() && c.tracks.isNotEmpty() && !hasMore) {
                            item(key = "none") { NothingFound(stringResource(kind.none)) { find.clearText() } }
                        }
                        // Not while more is on its way: a page can start with songs that are hidden.
                        if (c.tracks.isEmpty() && !hasMore && !busy) {
                            item(key = "empty") {
                                Box(Modifier.cascade(arrival, 1)) {
                                    when {
                                        hiddenText != null -> EmptyPage(c.emptyIcon, stringResource(R.string.all_hidden), hiddenText, action = stringResource(R.string.change_settings)) { ui.go(Route.Settings(SettingsPage.Content)) }
                                        c.empty != null -> NoSongs(c.emptyIcon, c.emptyTitle ?: stringResource(R.string.no_songs_yet), c.empty)
                                        else -> NoSongs(c.emptyIcon, stringResource(R.string.no_songs_here), stringResource(R.string.no_songs_here_line))
                                    }
                                }
                            }
                        }
                        if (busy) item(key = "busy") { Loading(rows = 2) }
                        if (failedMore && load !is Load.Failed) item(key = "retry") { Failed(R.string.error_generic, onRetry = onMore) }
                        c.description?.takeIf { it.isNotBlank() }?.let { d -> item(key = "desc") { Description(d) } }
                        for (s in c.more) shelfItems(s, state.mediaId)
                        // A few songs found: room under them, so the find box stays where it is.
                        if (tools && (finding || query.isNotEmpty()) && shown.rows.size < SCREENFUL) item(key = "room") { Spacer(Modifier.fillParentMaxHeight(0.7f)) }
                    }
                    load is Load.Failed -> item(key = "failed") { Failed(load.message, onRetry = onRetry) }
                    else -> skeletonItem { SongsSkeleton(numbered) }
                }
            }
            LoadMoreAtEnd(list, hasMore && !busy && !failedMore, onMore)
            val firstRow = if (tools) TOOLS_AT + 1 else TOOLS_AT
            // What the header and the tools under it cover.
            val under = with(density) { (barPx + if (tools) toolsPx.toFloat() else 0f).toDp() }
            FlyHandle(
                list, top = under + 8.dp, bottom = dockHeight() + 66.dp,
                letter = if (sort.byName && shown.rows.isNotEmpty()) ({ i ->
                    Flight.letter(sort.nameOf(shown.tracks[shown.rows[(i - firstRow).coerceIn(shown.rows.indices)]]))
                }) else null,
            )
            if (tools) ToolsWash(list, barPx) { toolsPx }
            GlassHeader(
                title, scrolled, collapsed, onBack = { ui.nav.pop() },
                onMore = c?.takeUnless { partial }?.let { cc -> { ui.openActions(collectionMenu(ui, cc.copy(tracks = shown.songs), play, radio) { picks.start() }) } },
                underClock = underClock,
                cover = { m ->
                    val art = c?.art
                    if (art != null) art(m) else CoverPx(thumbs, 256, m)
                },
            )
            if (tools && c != null && c.sortId != null) {
                PinnedTools(list, barPx, onHeight = { toolsPx = it }, pull = pull) {
                    ListTools(
                        find, kind.find, kind.orders, sort,
                        // Songs are added to a list of one's own at its end, and Liked songs has the last one first.
                        own = if (c.editing != null) R.string.sort_added else kind.own,
                        onSort = { ui.library.sorts.set(c.sortId, it.name.takeIf { _ -> it != SongSort.Default }) },
                        onFocus = { finding = it },
                    )
                }
            }
            DockFade()
            val playingRow = remember(shown, playingAt) { if (playingAt < 0) -1 else shown.rows.indexOf(playingAt) }
            GoToPlaying(list, firstRow until firstRow + shown.rows.size, playingRow, playingAt, glow, under, show = !picks.on, onShown = { pointed = it })
            FloatingPlay(fplay && playable && !picks.on, stringResource(R.string.play), beside = pointed, onClick = { play(false) })
            // In the order they are shown in.
            val picked = remember(shown, picks.keys) { shown.order.filter { rowKeys[it] in picks.keys }.map { shown.tracks[it] } }
            PickBar(picks, here = ui.nav.top.key == entry.key, picked, remember(shown) { shown.rows.map { rowKeys[it] } }, c?.source, remove = c?.editing?.removeAll, allowAll = !partial)
        }
    }
}

/** Where a page's find box and orders stand in its list: after its header. */
private const val TOOLS_AT = 1

/** As many rows as any screen holds. */
private const val SCREENFUL = 16

/** Starts a mix: the page's own one when it has it, else the first song's radio. */
private fun startRadio(ui: Ui, mix: String?, first: Track?, name: String) {
    if (mix != null) {
        ui.radioFrom(mix, name, first)
    } else if (first != null) {
        ui.player.startRadio(first)
    }
}

/**
 * The page's ⋮ menu: the same as a card's long press (Play, Shuffle, Play next and Add to queue on
 * top, then Go to artist, Start radio, Download, Select songs, Export, Share), with the page's own ([Collection.extra]).
 */
private fun collectionMenu(ui: Ui, c: Collection, play: (Boolean) -> Unit, radio: () -> Unit, select: () -> Unit): ActionMenu {
    val any = c.tracks.isNotEmpty()
    return ActionMenu(
        title = c.title,
        subtitle = c.by.joinToString(", ") { it.name },
        thumbs = c.thumbs,
        round = false,
        art = c.art,
        actions = listOfNotNull(
            Action(Icons.Play, ui.string(R.string.play), any, MenuPart.Top) { play(false) },
            Action(Icons.Shuffle, ui.string(R.string.shuffle), any, MenuPart.Top) { play(true) },
            Action(Icons.ListStart, ui.string(R.string.play_next), any, MenuPart.Top) { ui.queueTracks(c.tracks, c.source, c.title, next = true) },
            Action(Icons.ListPlus, ui.string(R.string.add_to_queue), any, MenuPart.Top) { ui.queueTracks(c.tracks, c.source, c.title, next = false) },
            c.by.firstOrNull { it.id?.startsWith("UC") == true }?.let { a ->
                Action(Icons.User, ui.string(R.string.go_to_artist), part = MenuPart.Go) { routeFor(a)?.let { ui.go(it) } }
            },
            if (!c.episodes && !c.downloadsOnly) Action(Icons.Radio, ui.string(R.string.start_radio), part = MenuPart.Go) { radio() } else null,
            c.download?.let { d -> Action(Icons.Download, ui.string(R.string.download), enabled = any) { ui.downloadAll(d.listId, d.card, d.all) } },
            selectAction(ui, any, select),
            c.pin?.let { ui.pinAction(it) },
            // Every song in the list's own order, however it is looked at now.
            c.download?.takeIf { c.source.kind == SourceKind.Playlist }?.let { d -> ui.exportAction(c.title, any, d.all) },
            c.save?.let { sv -> Action(Icons.Library, ui.string(if (sv.saved) R.string.remove_from_library else R.string.save_to_library)) { sv.toggle() } },
            c.shareUrl?.let { url -> Action(Icons.Share, ui.string(R.string.share)) { ui.shareLink(c.title, url) } },
        ) + c.extra,
    )
}

/** The page's title under its cover ([CoverHead]), whose it is, and what can be done with it. */
@Composable
private fun Header(
    title: String,
    c: Collection?,
    loading: Boolean,
    arrival: Cascade,
    playAnchor: Anchor,
    titleAnchor: Anchor,
    /** There are songs to play (none when Hide explicit hides them all). */
    playable: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onRadio: () -> Unit,
    /** Shuffle is waiting for the rest of the list. */
    shuffling: Boolean,
) {
    val ui = LocalUi.current
    Column(Modifier.fillMaxWidth().padding(top = COVER_ROOM), horizontalAlignment = Alignment.CenterHorizontally) {
        if (title.isEmpty() && loading) {
            // Opened from a link: its name isn't known yet.
            Skeleton { Box(Modifier.fillMaxWidth().height(30.dp), contentAlignment = Alignment.Center) { Bone(Modifier.size(width = 190.dp, height = 22.dp)) } }
        } else {
            Text(
                title, color = Ytm.text, fontSize = 27.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.035).em), lineHeight = 1.1.em,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp).onPlaced { titleAnchor.target = it },
            )
        }
        // The two lines to come, as tall as they will be, so nothing under them moves.
        if (c == null && loading) {
            Skeleton(Modifier.height(62.dp)) {
                Box(Modifier.fillMaxWidth().height(36.dp).padding(top = 6.dp), contentAlignment = Alignment.Center) { Bone(Modifier.size(width = 120.dp, height = 14.dp)) }
                Box(Modifier.fillMaxWidth().height(26.dp).padding(top = 2.dp), contentAlignment = Alignment.Center) { Bone(Modifier.size(width = 170.dp, height = 11.dp)) }
            }
        }
        val by = c?.by.orEmpty()
        if (by.isNotEmpty()) {
            val first = by.firstOrNull { routeFor(it) != null }
            Row(
                Modifier.cascade(arrival, 0).padding(top = 6.dp, start = 16.dp, end = 16.dp).clip(Ytm.corners.panel(16))
                    .then(if (first != null && by.size == 1) Modifier.clickable { routeFor(first)?.let { ui.go(it) } } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val face = c?.byThumbs.orEmpty()
                if (face.isNotEmpty()) {
                    Cover(face, 24.dp, Modifier.size(24.dp), CircleShape)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    linkedText(by.joinToString(", ") { it.name }, by, Ytm.text),
                    color = Ytm.text, style = tight(14.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!c?.meta.isNullOrEmpty()) {
            Text(c.meta, color = Ytm.dim, fontSize = 13.sp, modifier = Modifier.cascade(arrival, 0).padding(top = 2.dp, start = 16.dp, end = 16.dp), textAlign = TextAlign.Center)
        }
        if (c?.download != null) {
            val p = listDownload(c)
            if (p.active > 0) {
                Text(
                    p.text(),
                    color = Ytm.accentText, style = tight(12.5.sp, FontWeight.Bold),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PlayPill(enabled = playable, modifier = Modifier.onPlaced { playAnchor.target = it }, onClick = onPlay)
            Spacer(Modifier.weight(1f))
            c?.save?.let { SaveButton(it) }
            c?.download?.let { DownloadButton(c, it) }
            if (shuffling) {
                HeadButton(stringResource(R.string.shuffle), stringResource(R.string.loading), enabled = false, {}) { BusyRing(Ytm.text, 20.dp) }
            } else {
                IconButton(Icons.Shuffle, stringResource(R.string.shuffle), onShuffle, iconSize = 22.dp, enabled = playable, tonal = true)
            }
            if (c?.episodes != true && c?.downloadsOnly != true) IconButton(Icons.Radio, stringResource(R.string.start_radio), onRadio, iconSize = 22.dp, enabled = c != null, tonal = true)
        }
    }
}

/** A button in the head with an icon of its own; [action] is what a tap does. */
@Composable
private fun HeadButton(label: String, action: String, enabled: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    if (LocalSpec.current.style == LookStyle.Aeri) {
        Box(
            Modifier.size(44.dp).minTouchTarget().clip(CircleShape).clickable(enabled = enabled, onClickLabel = action, onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { icon() }
        return
    }
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget().clickable(press, indication = null, enabled = enabled, onClickLabel = action, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).headBox(press), contentAlignment = Alignment.Center) { icon() }
    }
}

/** Save to library: the library mark, in the accent once the album or playlist is saved (tap to remove it). */
@Composable
private fun SaveButton(save: SaveToggle) {
    val label = stringResource(if (save.saved) R.string.remove_from_library else R.string.save_to_library)
    HeadButton(label, label, enabled = true, save.toggle) {
        Icon(Icons.Library, contentDescription = null, tint = if (save.saved) Ytm.accentText else Ytm.text, modifier = Modifier.size(22.dp))
    }
}

/**
 * How far a list's download is: songs on the phone, songs still to come ([held] of them are Smart
 * downloads' and wait for Wi-Fi), and songs in the list.
 */
internal class ListDownload(val done: Int, private val going: Int, private val held: Int, val total: Int, val ids: List<String>, private val asked: Boolean) {
    val all: Boolean get() = total > 0 && done == total

    /** Songs only Smart downloads asked for don't count where more of the list can be downloaded. */
    val active: Int get() = if (!asked && going == 0 && done + held < total) 0 else going + held

    /** Nothing runs before there is Wi-Fi, whatever Wi-Fi only is set to. */
    val onlyHeld: Boolean get() = active > 0 && going == 0

    companion object {
        fun of(ids: List<String>, states: Map<String, DownloadState>, smart: Set<String>, smartHeld: Boolean, asked: Boolean = false): ListDownload {
            val coming = ids.filter { states[it]?.status.let { s -> s == DownloadStatus.Queued || s == DownloadStatus.Downloading } }
            val held = if (smartHeld) coming.count { it in smart } else 0
            return ListDownload(ids.count { states[it]?.status == DownloadStatus.Done }, coming.size - held, held, ids.size, ids, asked)
        }
    }
}

@Composable
private fun listDownload(c: Collection): ListDownload {
    val ui = LocalUi.current
    val states by ui.offline.states.collectAsState()
    val entries by ui.offline.index.entries.collectAsState()
    val smartHeld by ui.offline.smartHeld.collectAsState()
    val listId = c.download?.listId
    // The rows loaded so far, and every song asked for with this list (also those further down).
    val ids = remember(c.tracks, entries, listId) {
        val asked = if (listId == null) emptyList() else entries.filter { it.listId == listId }.map { it.id }
        (c.tracks.map { it.id } + asked).distinct()
    }
    val smart = remember(entries) { entries.filter { it.auto }.mapTo(HashSet()) { it.id } }
    return ListDownload.of(ids, states, smart, smartHeld, asked = c.download?.asked == true)
}

/** What the songs still to come wait for, or null while they download. */
@Composable
private fun ListDownload.waiting(): Int? {
    val notMet by LocalUi.current.offline.notMet.collectAsState()
    return io.github.grapedjuice.ytmrs.player.Offline.waitingText(notMet)
        ?: io.github.grapedjuice.ytmrs.player.R.string.download_waiting_wifi.takeIf { onlyHeld }
}

/** "Downloading 3 of 12", or what it waits for. */
@Composable
private fun ListDownload.text(): String = waiting()?.let { stringResource(it) } ?: stringResource(R.string.downloading_n_of_m, done + 1, done + active)

/**
 * A list's download button: the arrow; while songs download, a ring filling up (tap to stop
 * them); once all of them are on the phone, the check in the accent (tap to remove them).
 */
@Composable
private fun DownloadButton(c: Collection, d: Downloadable) {
    val ui = LocalUi.current
    val p = listDownload(c)
    // What it is now, and what a tap does.
    val label = when {
        p.active > 0 -> p.text()
        p.all -> stringResource(R.string.all_downloaded)
        else -> stringResource(R.string.download)
    }
    val action = when {
        p.active > 0 -> stringResource(R.string.cancel_download)
        p.all -> stringResource(R.string.remove_downloads)
        else -> label
    }
    val tap: () -> Unit = {
        when {
            p.active > 0 -> ui.cancelDownloads(p.ids)
            p.all -> ui.removeDownloads(p.ids, d.removeBody ?: ui.string(R.string.remove_downloads_body, c.title))
            else -> ui.downloadAll(d.listId, d.card, d.all)
        }
    }
    HeadButton(label, action, enabled = c.tracks.isNotEmpty(), tap) {
        when {
            p.active > 0 -> DownloadMark(DownloadState(if (p.waiting() == null) DownloadStatus.Downloading else DownloadStatus.Queued, p.done.toFloat() / (p.done + p.active)), Modifier.size(24.dp))
            p.all -> Icon(Icons.CircleCheck, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
            else -> Icon(Icons.Download, contentDescription = null, tint = if (c.tracks.isNotEmpty()) Ytm.text else Ytm.text.copy(alpha = 0.38f), modifier = Modifier.size(22.dp))
        }
    }
}

/** The big Play: a 48 pill in the accent with its soft glow. */
@Composable
fun PlayPill(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = Ytm.corners.button(24)
    val theme = Ytm.theme
    val style = LocalSpec.current.style
    val glass = style == LookStyle.Glass
    val press = remember { MutableInteractionSource() }
    // Material's button lies flat. Disabled (nothing to play) it dims, as a disabled icon button does, and loses its shadow.
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .then(if (enabled && style != LookStyle.Material) Modifier.easedShadow(shape, radius = 24.dp, spread = (-14).dp, offset = DpOffset(0.dp, 12.dp), playShadow()) else Modifier)
            .heightIn(min = 48.dp).then(if (glass) Modifier.glassPane(shape, press) { it.accent } else Modifier.clip(shape).tokenBackground(theme) { it.accent })
            .clickable(press, if (glass) null else LocalIndication.current, enabled = enabled, onClick = onClick)
            .padding(start = 18.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Play, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.play), color = Ytm.onAccent, style = tight(15.sp, lookWeight(FontWeight.ExtraBold)))
    }
}

/** The page's description: three lines, and all of it on a tap. */
@Composable
fun Description(text: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp).clip(Ytm.corners.panel(16))
            .background(Ytm.surface).clickable(enabled = overflows || open) { open = !open }.padding(14.dp),
    ) {
        Text(
            text, color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.45.em,
            maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) overflows = it.hasVisualOverflow },
        )
        if (overflows || open) {
            Text(
                stringResource(if (open) R.string.show_less else R.string.more), color = Ytm.text,
                style = tight(13.sp, FontWeight.Bold), modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** The line under an episode on [page], a list of them: its show, unless the page is that show's, when it came out and how long it is. */
@Composable
private fun episodeLine(t: Track, page: String?): AnnotatedString {
    val by = t.artistLine.takeIf { it.isNotEmpty() && (page == null || t.show?.id != page) }
    val line = listOfNotNull(by, t.published, t.duration?.takeIf { it > 0 }?.let { durationWords(it) }).joinToString(" · ")
    return linkedText(line, if (by != null) t.artists else emptyList())
}

/** "1 hr 5 min" or "36 min". */
@Composable
fun durationWords(seconds: Int): String {
    val min = (seconds + 30) / 60
    return if (min >= 60) stringResource(R.string.duration_hr_min, min / 60, min % 60) else stringResource(R.string.duration_min, min)
}

@Composable
fun pluralString(id: Int, count: Int, vararg args: Any): String =
    androidx.compose.ui.res.pluralStringResource(id, count, *args)

/** Which song is being dragged by its grip, and how far. */
@androidx.compose.runtime.Stable
class Reorder {
    var lifted by androidx.compose.runtime.mutableIntStateOf(-1)
    var dy by androidx.compose.runtime.mutableFloatStateOf(0f)

    fun target(rowPx: Float, count: Int): Int = if (lifted >= 0) (lifted + kotlin.math.round(dy / rowPx).toInt()).coerceIn(0, count - 1) else -1
}

/** A list's songs that can be swiped away (with Undo) and moved by their grips. */
private fun androidx.compose.foundation.lazy.LazyListScope.editableRows(
    /** Its songs as they are shown: only the list's own order, whole, can be changed by the grips. */
    shown: ListShown,
    ed: Editing,
    playing: String?,
    r: Reorder,
    filter: ContentFilter,
    arrival: Cascade,
    pick: (Int) -> Pick?,
    glow: RowGlow,
    playRow: (Int) -> Unit,
    select: (Int) -> Unit,
) {
    val keys = stableTrackKeys(shown.tracks)
    items(shown.rows.size, key = { keys[shown.rows[it]] }, contentType = { "song" }) { at ->
        val i = shown.rows[at]
        val t = shown.tracks[i]
        val motion = LocalMotion.current
        val rowPx = with(LocalDensity.current) { 64.dp.toPx() }
        // Followed by its answer: the row is composed again when another place comes under the finger, not as it moves.
        val count = shown.tracks.size
        val target by remember(r, rowPx, count) { derivedStateOf { r.target(rowPx, count) } }
        val shift = when {
            r.lifted < 0 || i == r.lifted -> 0f
            target > r.lifted && i in (r.lifted + 1)..target -> -rowPx
            target < r.lifted && i in target until r.lifted -> rowPx
            else -> 0f
        }
        val shiftAnim by androidx.compose.animation.core.animateFloatAsState(shift, motion.moveTween(220), label = "rowShift")
        val isLifted = i == r.lifted
        Box(
            Modifier.animateItem(fadeInSpec = null, placementSpec = if (r.lifted >= 0) null else motion.moveTween(260), fadeOutSpec = null)
                .arrive(arrival, i + 1)
                .zIndex(if (isLifted) 5f else 0f)
                .graphicsLayer {
                    translationY = if (isLifted) r.dy else shiftAnim
                    val s = if (isLifted) 1.02f else 1f
                    scaleX = s
                    scaleY = s
                },
        ) {
            Glow(glow, i)
            SongRow(
                t, t.id == playing,
                onClick = { playRow(i) },
                onRemove = { ed.remove(i, t) },
                dimmed = filter.dims(t),
                pick = pick(i),
                onSelect = { select(i) },
                grip = ed.move?.takeIf { shown.plain }?.let { move -> Grip(keys[i] to i) {
                    detectDragGestures(
                        onDragStart = { r.lifted = i; r.dy = 0f },
                        onDrag = { ch, d -> ch.consume(); r.dy += d.y },
                        onDragEnd = {
                            val from = r.lifted
                            val to = r.target(rowPx, shown.tracks.size)
                            r.lifted = -1
                            r.dy = 0f
                            if (from >= 0 && to != from) move(from, to)
                        },
                        onDragCancel = { r.lifted = -1; r.dy = 0f },
                    )
                } },
            )
        }
    }
}

/**
 * Which of [tracks] is [current] (the song playing), or -1: the same id, else the same song under
 * another id, as an artist's mix plays a song's video in place of the album's track: the same
 * title and the same first artist, letter case and edge spaces aside.
 */
internal fun playingIndex(tracks: List<Track>, current: Track?): Int {
    if (current == null) return -1
    val exact = tracks.indexOfFirst { it.id == current.id }
    if (exact >= 0) return exact
    fun key(s: String?) = s?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val title = key(current.title) ?: return -1
    val artist = key(current.artists.firstOrNull()?.name) ?: return -1
    return tracks.indexOfFirst { key(it.title) == title && key(it.artists.firstOrNull()?.name) == artist }
}

/** Keys that stay with a song as the list changes: its id, and which copy of it this is. */
private fun stableTrackKeys(tracks: List<Track>): List<String> {
    val seen = HashMap<String, Int>()
    return tracks.map { t ->
        val n = seen.getOrDefault(t.id, 0)
        seen[t.id] = n + 1
        "e-${t.id}-$n"
    }
}
