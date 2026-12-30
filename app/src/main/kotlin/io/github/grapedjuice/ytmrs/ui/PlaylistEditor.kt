package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Privacy
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.PlaylistPage
import io.github.grapedjuice.ytmrs.innertube.PlaylistPaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Changes to the signed-in account's playlists and library: a song taken out of a playlist,
 * moved in it, its name and description, its deletion, and saving an album or a playlist.
 * Each shows on the page at once and is put back (with [onError] hearing why) when
 * YouTube Music refuses it.
 */
class PlaylistEditor(
    private val api: InnerTube,
    private val scope: CoroutineScope,
    private val pages: PageData,
    private val library: LibraryModel,
) {
    private suspend fun <T> io(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO, block)

    private fun id(playlistId: String) = playlistId.removePrefix("VL")

    /** A playlist page being edited: its edits still waiting, and their turns (one request at a time, in order). */
    private class Open(val src: PagedSource<PlaylistPage, Track>) {
        val edits = PlaylistEdits<Track> { PlaylistPaging.key(it) }
        val turn = Mutex()
    }

    private val open = HashMap<String, Open>()

    /**
     * The turns of the changes to a playlist's details, by playlist: a picture is on its way for a
     * while, and what is changed in the list doesn't wait for it. They outlast the page.
     */
    private val details = HashMap<String, Mutex>()

    private val _covers = MutableStateFlow<Map<String, List<Thumb>>>(emptyMap())

    /** The covers changed here, by playlist: a page opened from a card still knows the one from before. */
    val covers: StateFlow<Map<String, List<Thumb>>> = _covers.asStateFlow()

    /** [id]'s edits, for the page shown now (a page loaded again starts afresh). */
    private fun opened(id: String): Open {
        val src = pages.playlist(id)
        return open[id]?.takeIf { it.src === src } ?: Open(src).also { open[id] = it }
    }

    /** Shows [edit] at once and sends it in its turn; refused, it alone is undone and [onError] hears why. */
    private fun change(p: Open, edit: ListEdit, count: Long, onError: (Int) -> Unit, send: suspend () -> Unit) {
        fun show(by: Long, items: (List<Track>) -> List<Track>) =
            p.src.update { it.copy(items = items(it.items), head = it.head.copy(count = it.head.count?.plus(by)?.coerceAtLeast(0))) }
        show(count) { p.edits.begin(it, edit) }
        scope.launch {
            try {
                p.turn.withLock { io { send() } }
                p.edits.done(edit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(-count) { p.edits.refused(it, edit) }
                onError(AppModel.messageFor(e))
            }
        }
    }

    /** Takes [track] out of the playlist [playlistId]'s page; [onError] hears a refusal, which puts it back. */
    fun remove(playlistId: String, track: Track, onError: (Int) -> Unit) {
        val p = opened(id(playlistId))
        val items = (p.src.state.value as? Load.Ready)?.value?.items ?: return
        val key = PlaylistPaging.key(track)
        if (items.none { PlaylistPaging.key(it) == key }) return
        change(p, ListEdit.Remove(key), -1, onError) { api.removeFromPlaylist(id(playlistId), listOf(track.id to track.setVideoId.orEmpty())) }
    }

    /** Takes all of [tracks] out in one request; refused, all of them are put back. */
    fun removeAll(playlistId: String, tracks: List<Track>, onError: (Int) -> Unit) {
        val p = opened(id(playlistId))
        val there = (p.src.state.value as? Load.Ready)?.value?.items?.mapTo(HashSet()) { PlaylistPaging.key(it) } ?: return
        val gone = tracks.filter { PlaylistPaging.key(it) in there }.distinctBy { PlaylistPaging.key(it) }
        if (gone.isEmpty()) return
        change(p, ListEdit.RemoveAll(gone.mapTo(HashSet()) { PlaylistPaging.key(it) }), -gone.size.toLong(), onError) {
            api.removeFromPlaylist(id(playlistId), gone.map { it.id to it.setVideoId.orEmpty() })
        }
    }

    /** Moves the song at [from] to [to] (both places in the list as it is); a refusal puts it back. */
    fun move(playlistId: String, from: Int, to: Int, onError: (Int) -> Unit) {
        val p = opened(id(playlistId))
        val items = (p.src.state.value as? Load.Ready)?.value?.items ?: return
        val moved = items.getOrNull(from) ?: return
        val set = moved.setVideoId ?: return
        if (from == to || to !in items.indices) return
        val after = items.toMutableList().apply { add(to, removeAt(from)) }
        // Just before the entry that now follows it, or at the end.
        val next = after.getOrNull(to + 1)
        val edit = ListEdit.Move(PlaylistPaging.key(moved), next?.let { PlaylistPaging.key(it) }, after.getOrNull(to - 1)?.let { PlaylistPaging.key(it) })
        change(p, edit, 0, onError) { api.moveInPlaylist(id(playlistId), set, next?.setVideoId) }
    }

    /**
     * Renames the playlist and sets its description (and who can see it, when [privacy] is given),
     * then changes its picture, when [cover] is given. A picture that fails leaves the rest as saved.
     * It is sent once what was saved before it is done, picture and all.
     */
    fun edit(playlistId: String, title: String, description: String, privacy: Privacy?, cover: CoverChange?, onError: (Int) -> Unit) {
        val src = pages.playlist(id(playlistId))
        val before = (src.state.value as? Load.Ready)?.value
        src.update { p -> p.copy(head = p.head.copy(title = title, description = description.ifBlank { null })) }
        val turn = details.getOrPut(id(playlistId)) { Mutex() }
        scope.launch {
            try {
                turn.withLock {
                    io { api.editPlaylist(id(playlistId), title, description, privacy) }
                    if (cover != null) changeCover(id(playlistId), cover, onError)
                }
                library.reloadPlaylists()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (before != null) src.update { p -> p.copy(head = p.head.copy(title = before.head.title, description = before.head.description)) }
                onError(AppModel.messageFor(e))
            }
        }
    }

    /** Sends the new picture, and shows the page with what YouTube Music makes of it. */
    private suspend fun changeCover(id: String, cover: CoverChange, onError: (Int) -> Unit) {
        val before = (pages.playlist(id).state.value as? Load.Ready)?.value?.head?.thumbs
        try {
            io { api.setPlaylistCover(id, (cover as? CoverChange.Set)?.jpeg) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Whatever the reason, the rest is saved, and only this says so.
            onError(R.string.edit_playlist_picture_failed)
            return
        }
        try {
            val thumbs = changedFrom(before) { io { api.playlistStart(id) }.thumbs }
            pages.playlist(id).update { p -> p.copy(head = p.head.copy(thumbs = thumbs)) }
            _covers.update { it + (id to thumbs) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It is changed all the same: the page asks again when it is opened next.
            pages.forgetPlaylist(id)
        }
    }

    /**
     * Deletes the playlist: gone from the library at once. [done] hears whether YouTube Music
     * did it; when it did not, the library is asked again, so the playlist is back in it.
     */
    fun delete(playlistId: String, done: (Boolean) -> Unit) {
        val pid = id(playlistId)
        library.editRemote { lib ->
            val l = lib.playlists as? Load.Ready ?: return@editRemote lib
            lib.copy(playlists = Load.Ready(l.value.filter { (it.target as? Target.Playlist)?.id?.removePrefix("VL") != pid }))
        }
        scope.launch {
            val ok = try {
                io { api.deletePlaylist(pid) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ok) library.reloadPlaylists()
            pages.forgetPlaylist(pid)
            done(ok)
        }
    }

    /** Whether the signed-in library has [target] (an album or a playlist) saved; null when that is not known. */
    fun saved(target: Target, remote: RemoteLibrary): Boolean? {
        if (!library.signedIn) return null
        val cards = when (target) {
            is Target.Album -> remote.albums
            is Target.Playlist -> if (Podcasts.isShow(target.id)) remote.podcasts else remote.playlists
            else -> return null
        } as? Load.Ready ?: return null
        return cards.value.any { sameTarget(it.target, target) }
    }

    private fun sameTarget(a: Target, b: Target): Boolean = when {
        a is Target.Playlist && b is Target.Playlist -> a.id.removePrefix("VL") == b.id.removePrefix("VL")
        else -> a == b
    }

    /**
     * Saves an album or a playlist to the library, or takes it out: [listId] is what YouTube Music
     * saves it by (an album's own playlist). It shows in the library lists at once, as [card].
     */
    fun save(target: Target, listId: String, card: Card, save: Boolean, onError: (Int) -> Unit) {
        val show = target is Target.Playlist && Podcasts.isShow(target.id)
        fun reload() = when {
            target is Target.Album -> library.reloadAlbums()
            show -> library.loadPodcasts(again = true)
            else -> library.reloadPlaylists()
        }
        library.editRemote { lib ->
            fun change(load: Load<List<Card>>): Load<List<Card>> {
                val l = load as? Load.Ready ?: return load
                val without = l.value.filter { !sameTarget(it.target, target) }
                return Load.Ready(if (save) listOf(card) + without else without)
            }
            when {
                target is Target.Album -> lib.copy(albums = change(lib.albums))
                show -> lib.copy(podcasts = change(lib.podcasts))
                else -> lib.copy(playlists = change(lib.playlists))
            }
        }
        scope.launch {
            try {
                io { api.saveToLibrary(listId, save) }
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reload()
                onError(AppModel.messageFor(e))
            }
        }
    }

    /** What the library lists an album as, until the account's own list is read again. */
    @Suppress("DEPRECATION")
    fun albumCard(id: String, title: String, thumbs: List<io.github.grapedjuice.ytmrs.innertube.Thumb>, artists: String): Card =
        Card(title, artists, thumbs, Target.Album(id), round = false, kind = ItemKind.Album, detail = artists)

    /** What the library lists a playlist as, until the account's own list is read again. */
    @Suppress("DEPRECATION")
    fun playlistCard(id: String, title: String, thumbs: List<io.github.grapedjuice.ytmrs.innertube.Thumb>, owner: String): Card =
        Card(title, owner, thumbs, Target.Playlist(id), round = false, kind = if (Podcasts.isShow(id)) ItemKind.Podcast else ItemKind.Playlist, detail = owner)

    companion object {
        /** The waits before a changed cover is asked for again, while the one from before still comes. */
        private val COVER_WAITS_MS = listOf(1_000L, 2_000L, 4_000L)

        /** What [read] gives once it is no longer [before], or at last all the same: YouTube Music may answer with the old cover for a moment. */
        internal suspend fun <T> changedFrom(before: T?, waitsMs: List<Long> = COVER_WAITS_MS, read: suspend () -> T): T {
            for (wait in waitsMs) {
                val now = read()
                if (now != before) return now
                delay(wait)
            }
            return read()
        }

        /** The playlists that cannot be edited by hand: Liked Music, mixes, Episodes for later. */
        fun editable(id: String): Boolean = id != "LM" && id != "SE" && !id.startsWith("RD")
    }
}
