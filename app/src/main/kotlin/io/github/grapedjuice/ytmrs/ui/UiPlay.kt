package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.geometry.Rect
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AlbumPage
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.innertube.isEndlessMix
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.banKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Plays [track] next. From a row's swipe ([from] its cover), the cover flies into the queue badge, which then hops. */
fun Ui.playNext(track: Track, from: Rect? = null) {
    // A jam guest's song goes to the host, which says so itself.
    if (player.jam.guest) {
        player.playNext(track)
        return
    }
    val inserted = player.playNext(track)
    if (from != null && !motion().still && !nowPlayingOpen) {
        fly = Fly(++flyIds, coverUrl(track.thumbs, 256), from)
    } else {
        queueBump++
    }
    toast(context.getString(R.string.toast_playing_next, track.title), inserted?.let { { player.undoInsert(it) } })
}

/**
 * Play next on a song already in the queue (the row at list [index]): it moves to right after
 * the current song instead of going in a second time, with Undo. A jam guest is told the
 * queue is the host's.
 */
fun Ui.queuedPlayNext(index: Int, track: Track) {
    if (player.jam.guest) {
        player.moveToNext(index)
        return
    }
    val at = player.queuedRow(index, track.id) ?: return
    val moved = player.moveToNext(at) ?: return
    toast(context.getString(R.string.toast_playing_next, track.title), { player.undoMoveToNext(moved) })
}

/** Takes the queued song at list [index] out of the queue, with Undo (a jam guest is told the queue is the host's). */
fun Ui.queuedRemove(index: Int, track: Track) {
    if (player.jam.guest) {
        player.remove(index)
        return
    }
    val at = player.queuedRow(index, track.id) ?: return
    val removed = player.remove(at) ?: return
    toast(context.getString(R.string.toast_removed), { player.restore(removed) })
}

fun Ui.addToQueue(track: Track) {
    if (player.jam.guest) {
        player.addToQueue(track)
        return
    }
    val inserted = player.addToQueue(track)
    queueBump++
    toast(context.getString(R.string.toast_added_to_queue, track.title), inserted?.let { { player.undoInsert(it) } })
}

fun Ui.toggleLike(track: Track) {
    val on = library.toggleLike(track) { toast(context.getString(it)) }
    toast(context.getString(if (on) R.string.toast_liked else R.string.toast_unliked))
}

/** Takes [tracks] out of Liked songs. */
fun Ui.unlikeAll(tracks: List<Track>) {
    val liked = library.liked.value
    val todo = tracks.distinctBy { it.id }.filter { it.id in liked }
    if (todo.isEmpty()) return
    rateAll(todo)
    toast(plural(R.plurals.toast_n_removed, todo.size, todo.size, string(R.string.liked_songs)))
}

/** Turns the like of each of [tracks]; only the first one refused says why. */
private fun Ui.rateAll(tracks: List<Track>) {
    var told = false
    for (t in tracks) {
        library.toggleLike(t) { why ->
            if (!told) toast(string(why))
            told = true
        }
    }
}

fun Ui.toggleDislike(track: Track) {
    val on = library.toggleDislike(track, { toast(context.getString(it)) }, saved = { skipDisliked(track) })
    if (on) toast(context.getString(R.string.toast_disliked), { library.toggleDislike(track, { toast(context.getString(it)) }) })
}

/**
 * Dislike skips to the next song (when that setting is on): once the dislike is kept, and
 * only if that song is the one still playing. A jam guest follows the host's playback.
 */
private fun Ui.skipDisliked(track: Track) {
    if (!YtmServices.get(context).playbackPrefs.skipOnDislike.value) return
    if (track.id !in library.disliked.value || player.jam.guest || player.state.value.mediaId != track.id) return
    player.next()
}

/** "Don't recommend this artist": the song's first artist, kept out of autoplay from now on. */
fun Ui.banArtist(track: Track) {
    val artist = track.artists.firstOrNull() ?: return
    val keys = banKeys(track.copy(artists = listOf(artist)))
    player.ban(keys)
    toast(context.getString(R.string.toast_banned, artist.name), { player.unban(keys) })
}

/**
 * Plays the mix [playlistId] (its songs fetched first), named [name]; when it does not
 * load, [fallback]'s own radio instead, and a toast when there is neither.
 */
fun Ui.radioFrom(playlistId: String, name: String, fallback: Track?) {
    // In a jam, a guest adds songs one at a time.
    if (player.jam.guest) {
        if (fallback != null) player.startRadio(fallback) else player.jam.addOne()
        return
    }
    scope.launch {
        val tracks = tracksOf(playlistId) {}?.takeIf { it.isNotEmpty() }
        when {
            tracks != null -> player.play(tracks, 0, PlaySource(SourceKind.Radio, name))
            fallback != null -> player.startRadio(fallback)
            else -> toast(context.getString(R.string.error_generic))
        }
    }
}

/** Plays a playlist's songs from the start (or shuffled), named [name] in Now Playing. */
fun Ui.playPlaylist(playlistId: String, name: String, shuffle: Boolean = false) {
    if (player.jam.guest) return player.jam.addOne()
    scope.launch { playPlaylistNow(playlistId, name, shuffle) }
}

internal suspend fun Ui.playPlaylistNow(
    playlistId: String,
    name: String,
    shuffle: Boolean,
    source: PlaySource = PlaySource(SourceKind.Playlist, name, playlistId),
    /** Hears why there is nothing to play. */
    failed: (Int) -> Unit = { toast(context.getString(R.string.error_generic)) },
) {
    // Shuffle takes every song; the player's own list of one is only its first ones. A mix has no
    // end, and a jam guest adds one song.
    if (shuffle && !player.jam.guest && !isEndlessMix(playlistId)) return shuffleWhole(playlistId, source, failed)
    var why = R.string.error_generic
    val tracks = tracksOf(playlistId) { why = it }?.takeIf { it.isNotEmpty() }?.let { if (shuffle) it.shuffled() else it }
    if (tracks != null) player.playAll(tracks, source) else failed(why)
}

/** Shuffles all of a playlist, loading it as its page does; nothing, when something else started meanwhile. */
private suspend fun Ui.shuffleWhole(playlistId: String, source: PlaySource, failed: (Int) -> Unit) {
    // Held, so the whole list still starts with the screen off.
    player.holding held@{
        // With no connection, songs that aren't downloaded would be shuffled in: [failed] plays the downloaded ones.
        if (!YtmServices.get(context).online.value) return@held failed(R.string.error_offline)
        val before = player.started to player.source.value
        // Loaded anew, as the page kept for its screen may be out of date. That one is left as it is.
        val src = pages.freshPlaylist(playlistId)
        val load = src.state.first { it !is Load.Loading }
        if (load is Load.Failed) return@held failed(load.message)
        val all = src.loadAll()
        if (before != (player.started to player.source.value)) return@held
        if (!all.complete) toast(string(R.string.error_whole_playlist))
        if (all.items.isEmpty()) return@held failed(R.string.error_generic)
        player.playAll(all.items.shuffled(), source)
    }
}

/** An artist's Play (or Shuffle), as on their page: the artist's own mix, else their top songs. */
fun Ui.playArtist(p: ArtistPage, shuffle: Boolean) {
    scope.launch { playArtistNow(p, shuffle) }
}

internal suspend fun Ui.playArtistNow(p: ArtistPage, shuffle: Boolean, failed: (Int) -> Unit = { toast(context.getString(R.string.error_generic)) }) {
    val id = (if (shuffle) p.shuffle else p.play)?.playlistId ?: p.play?.playlistId
    // "Playing from artist", the name opening their page.
    val source = artistSource(p)
    when {
        id != null -> playPlaylistNow(id, p.name, shuffle, source, failed)
        p.topSongs.isNotEmpty() -> player.playAll(if (shuffle) p.topSongs.shuffled() else p.topSongs, source)
        else -> toast(context.getString(R.string.error_generic))
    }
}

/** An artist's radio, as on their page: their mix, else their first top song's radio. */
fun Ui.artistRadio(p: ArtistPage) {
    val id = p.radio?.playlistId
    if (id != null) radioFrom(id, p.name, p.topSongs.firstOrNull()) else p.topSongs.firstOrNull()?.let { player.startRadio(it) }
}

/**
 * Plays [tracks] (an album's, a playlist's) next, or adds them to the queue, as part of
 * [source]; a toast naming [name], with Undo.
 */
fun Ui.queueTracks(tracks: List<Track>, source: PlaySource?, name: String, next: Boolean) {
    if (tracks.isEmpty() || player.refuseList()) return
    val inserted = if (next) player.playNext(tracks, source) else player.addToQueue(tracks, source)
    queueBump++
    val undo = inserted.takeIf { it.isNotEmpty() }?.let { { player.undoInsertAll(it) } }
    toast(string(if (next) R.string.toast_playing_next else R.string.toast_added_to_queue, name), undo)
}

/** What playing from artist [p]'s page names in Now Playing: the artist, whose name opens their page. */
fun artistSource(p: ArtistPage) = PlaySource(SourceKind.Artist, p.name, p.id)

/** What playing the album [p] names in Now Playing: it, by its [id]. */
internal fun albumSource(p: AlbumPage, id: String) = PlaySource(SourceKind.Album, p.title, id, p.artists)
