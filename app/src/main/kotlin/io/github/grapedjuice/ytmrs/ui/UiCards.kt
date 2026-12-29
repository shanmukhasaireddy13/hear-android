package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AlbumPage
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.home.pinAction
import io.github.grapedjuice.ytmrs.ui.transfer.exportAction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Runs [block] with [target]'s Play showing that it loads; another tap on it meanwhile does nothing. */
private fun Ui.busy(target: Target, block: suspend () -> Unit) {
    if (cardBusy == target) return
    cardBusy = target
    scope.launch {
        try {
            block()
        } finally {
            if (cardBusy == target) cardBusy = null
        }
    }
}

internal suspend fun Ui.album(id: String): AlbumPage? = (pages.album(id).state.first { it !is Load.Loading } as? Load.Ready)?.value

/** [block] with the album, or [failed] (a toast) with why it did not load. */
private suspend fun Ui.withAlbum(id: String, failed: (Int) -> Unit = { toast(string(R.string.error_generic)) }, block: suspend (AlbumPage) -> Unit) {
    when (val load = pages.album(id).state.first { it !is Load.Loading }) {
        is Load.Ready -> block(load.value)
        is Load.Failed -> failed(load.message)
        Load.Loading -> {}
    }
}

private suspend fun Ui.withArtist(id: String, failed: (Int) -> Unit = { toast(string(R.string.error_generic)) }, block: suspend (ArtistPage) -> Unit) {
    when (val load = pages.artist(id).state.first { it !is Load.Loading }) {
        is Load.Ready -> block(load.value)
        is Load.Failed -> failed(load.message)
        Load.Loading -> {}
    }
}

/**
 * With no network: what is on the phone of the album, playlist or artist [card] opens, and what
 * playing it is named after. Null with a network, and when nothing of it was downloaded.
 */
internal fun Ui.downloadedOf(card: Card): Pair<DownloadedPage, PlaySource>? = if (offline.online.value) null else downloadsOf(card)

private fun Ui.downloadsOf(card: Card): Pair<DownloadedPage, PlaySource>? {
    val kept = OnDownloads(offline.index.entries.value, offline.lists.entries.value)
    return when (val t = card.target) {
        is Target.Album -> kept.page(t.id)?.let { it to PlaySource(SourceKind.Album, card.title, t.id, it.by) }
        is Target.Playlist -> kept.page(t.id)?.let { it to PlaySource(SourceKind.Playlist, card.title, t.id) }
        is Target.Artist -> kept.artist(t.id)?.let { it to PlaySource(SourceKind.Artist, card.title, t.id) }
        is Target.Song -> null
    }
}

/**
 * What [card] was to play did not load, for the reason [why]: [use] gets its downloads when it was
 * for want of a network (one with no internet counts as there), else the toast says so.
 */
private fun Ui.orDownloads(card: Card, why: Int, use: (DownloadedPage, PlaySource) -> Unit) {
    val down = if (why == R.string.error_offline) downloadsOf(card) else null
    if (down != null) use(down.first, down.second) else toast(string(R.string.error_generic))
}

/**
 * What a card's own Play does, the same as its page's Play: a song plays with its radio; a
 * playlist, album or artist loads its songs (the button shows a spinner meanwhile) and plays
 * them from the first.
 */
fun Ui.playCard(card: Card) = playCard(card, shuffle = false)

private fun Ui.playCard(card: Card, shuffle: Boolean) {
    val play = { page: DownloadedPage, source: PlaySource -> player.playAll(if (shuffle) page.tracks.shuffled() else page.tracks, source) }
    downloadedOf(card)?.let { (page, source) ->
        play(page, source)
        return
    }
    val failed = { why: Int -> orDownloads(card, why) { page, source -> play(page, source) } }
    when (val t = card.target) {
        is Target.Song -> player.play(t.track)
        is Target.Playlist -> busy(t) { playPlaylistNow(t.id, card.title, shuffle, failed = failed) }
        is Target.Album -> busy(t) {
            withAlbum(t.id, failed) { p -> if (p.tracks.isNotEmpty()) player.playAll(if (shuffle) p.tracks.shuffled() else p.tracks, albumSource(p, t.id)) }
        }
        is Target.Artist -> busy(t) { withArtist(t.id, failed) { p -> playArtistNow(p, shuffle, failed) } }
    }
}

/** A card's radio: a playlist's or album's mix (else its first song's radio), an artist's radio. */
private fun Ui.cardRadio(card: Card) {
    when (val t = card.target) {
        is Target.Song -> player.startRadio(t.track)
        is Target.Playlist -> radioFrom("RDAMPL${t.id}", card.title, null)
        is Target.Album -> scope.launch {
            withAlbum(t.id) { p ->
                val mix = p.mix?.playlistId
                if (mix != null) radioFrom(mix, p.title, p.tracks.firstOrNull()) else p.tracks.firstOrNull()?.let { player.startRadio(it) }
            }
        }
        is Target.Artist -> scope.launch { withArtist(t.id) { artistRadio(it) } }
    }
}

/** A playlist's or album's songs, then Play next or Add to queue with them, and a toast with Undo. */
private fun Ui.queueCard(card: Card, next: Boolean) {
    downloadedOf(card)?.let { (page, source) ->
        queueTracks(page.tracks, source, card.title, next)
        return
    }
    scope.launch {
        var why = R.string.error_generic
        val (tracks, source) = when (val t = card.target) {
            is Target.Playlist -> tracksOf(t.id) { why = it } to PlaySource(SourceKind.Playlist, card.title, t.id)
            is Target.Album -> {
                val load = pages.album(t.id).state.first { it !is Load.Loading }
                if (load is Load.Failed) why = load.message
                val p = (load as? Load.Ready)?.value
                p?.tracks to p?.let { albumSource(it, t.id) }
            }
            else -> return@launch
        }
        if (tracks.isNullOrEmpty()) {
            orDownloads(card, why) { page, from -> queueTracks(page.tracks, from, card.title, next) }
            return@launch
        }
        queueTracks(tracks, source, card.title, next)
    }
}

/**
 * The menu a long press on a card opens: a song's own menu, or for an album, playlist or
 * artist the actions its page has. An album or playlist has Play, Shuffle, Play next and Add to
 * queue on top, an artist Play, Shuffle, Start radio and Share; the page itself, Download and the rest follow.
 */
fun Ui.openCardMenu(card: Card) {
    val t = card.target
    if (t is Target.Song) {
        openMenu(t.track)
        return
    }
    val collection = t is Target.Album || t is Target.Playlist
    val show = t is Target.Playlist && Podcasts.isShow(t.id)
    val mix = t is Target.Playlist && io.github.grapedjuice.ytmrs.innertube.isEndlessMix(t.id)
    val uploaded = when (t) {
        is Target.Album -> io.github.grapedjuice.ytmrs.innertube.Uploads.isAlbum(t.id)
        is Target.Artist -> io.github.grapedjuice.ytmrs.innertube.Uploads.isArtist(t.id)
        else -> false
    }
    val shareUrl = when (t) {
        is Target.Album -> "https://music.youtube.com/browse/${t.id}"
        is Target.Playlist -> "https://music.youtube.com/playlist?list=${Podcasts.listId(t.id)}"
        is Target.Artist -> "https://music.youtube.com/channel/${t.id}"
        is Target.Song -> null
    }.takeIf { !uploaded }
    // Radio, Download and Export need the network.
    val online = offline.online.value
    val pageLabel = when (t) {
        is Target.Album -> R.string.go_to_album
        is Target.Artist -> R.string.go_to_artist
        else -> if (show) R.string.go_to_podcast else R.string.go_to_playlist
    }
    openActions(
        ActionMenu(
            card.title, card.detail, card.thumbs, card.round,
            listOfNotNull(
                Action(Icons.Play, string(R.string.play), part = MenuPart.Top) { playCard(card, shuffle = false) },
                Action(Icons.Shuffle, string(R.string.shuffle), part = MenuPart.Top) { playCard(card, shuffle = true) },
                if (collection) Action(Icons.ListStart, string(R.string.play_next), part = MenuPart.Top) { queueCard(card, next = true) } else null,
                if (collection) Action(Icons.ListPlus, string(R.string.add_to_queue), part = MenuPart.Top) { queueCard(card, next = false) } else null,
                routeFor(card)?.let { r -> Action(when (t) { is Target.Artist -> Icons.User; is Target.Album -> Icons.Disc; else -> Icons.ListMusic }, string(pageLabel), part = MenuPart.Go) { go(r) } },
                if (!online || t is Target.Playlist && Podcasts.listsEpisodes(t.id)) null else Action(Icons.Radio, string(R.string.start_radio), part = if (collection) MenuPart.Go else MenuPart.Top) { cardRadio(card) },
                if (online && collection && !mix) Action(Icons.Download, string(R.string.download)) { downloadCard(card) } else null,
                pinAction(card),
                albumSaveAction(card),
                if (online && t is Target.Playlist && !mix) exportAction(card.title) { allTracksOf(t.id) } else null,
                shareUrl?.let { url -> Action(Icons.Share, string(R.string.share), part = if (collection) MenuPart.Own else MenuPart.Top) { shareLink(card.title, url) } },
            ),
        ),
    )
}

/** Save to library (or Remove) for an album card, when the account's saved albums are known; signed out there is none. */
private fun Ui.albumSaveAction(card: Card): Action? {
    val t = card.target as? Target.Album ?: return null
    if (io.github.grapedjuice.ytmrs.innertube.Uploads.isAlbum(t.id)) return null
    val saved = editor.saved(t, library.remote.value) ?: return null
    return Action(Icons.Library, string(if (saved) R.string.remove_from_library else R.string.save_to_library)) {
        scope.launch { withAlbum(t.id) { p -> saveAlbum(t.id, p, !saved) } }
    }
}

/** Downloads a playlist's or album's every song, as its page's Download does. */
private fun Ui.downloadCard(card: Card) {
    when (val t = card.target) {
        is Target.Playlist -> downloadAll(t.id, card) { allTracksOf(t.id) }
        is Target.Album -> downloadAll(t.id, card) { album(t.id)?.tracks }
        else -> {}
    }
}
