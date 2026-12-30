package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AlbumPage
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toTrack

/**
 * Adds [track] to [choice] and says so. On the account, a playlist that has the song already
 * asks first (Add anyway); cancelling leaves it out.
 */
fun Ui.addToChoice(choice: PlaylistChoice, track: Track) {
    library.addTo(
        choice, track,
        duplicate = {
            ask(ConfirmAsk(string(R.string.already_in_playlist_title), string(R.string.already_in_playlist_body, track.title, choice.name), string(R.string.add_anyway)) {
                library.addAnyway(choice, track) { toast(it); pages.forgetPlaylist(choice.id) }
            })
        },
    ) {
        toast(it)
        if (!choice.local) pages.forgetPlaylist(choice.id)
    }
}

/** Adds [tracks] to every one of [choices], leaving out what a playlist has already, and says so. One song into one playlist asks about that instead ([addToChoice]). */
fun Ui.addToChoices(choices: List<PlaylistChoice>, tracks: List<Track>) {
    if (choices.size == 1 && tracks.size == 1) return addToChoice(choices[0], tracks[0])
    library.addAll(choices, tracks) { words ->
        toast(words)
        for (c in choices) if (!c.local) pages.forgetPlaylist(c.id)
    }
}

/** Asks, then deletes [track] from the account's uploads; [done] runs once it is gone. */
fun Ui.deleteUpload(track: Track, done: () -> Unit = {}) {
    if (track.uploadEntity == null) return
    ask(ConfirmAsk(string(R.string.delete_upload_title), string(R.string.delete_upload_body, track.title), string(R.string.delete_upload)) {
        library.deleteUploads(listOf(track)) { gone ->
            if (gone > 0) {
                toast(string(R.string.toast_upload_deleted))
                done()
            } else {
                toast(string(R.string.upload_delete_failed, track.title))
            }
        }
    })
}

/** The same for several songs, asked about once. */
fun Ui.deleteUploads(tracks: List<Track>) {
    val songs = tracks.filter { it.uploadEntity != null }
    val n = songs.size
    if (n == 0) return
    ask(ConfirmAsk(string(R.string.delete_uploads_title), plural(R.plurals.delete_n_uploads_body, n, n), string(R.string.delete_uploads)) {
        library.deleteUploads(songs) { gone ->
            toast(if (gone == n) string(R.string.toast_upload_deleted) else plural(R.plurals.uploads_not_deleted, n, n - gone, n))
        }
    })
}

/** Takes [track] out of the account's playlist [playlistId] ([name]): gone from the page at once, and put back if YouTube Music refuses. */
fun Ui.removeFromPlaylist(playlistId: String, name: String, track: Track) {
    editor.remove(playlistId, track) { toast(string(it)) }
    toast(string(R.string.toast_removed_from_playlist, name))
}

/** The same for several songs, in as few requests as that takes. */
fun Ui.removeFromPlaylist(playlistId: String, name: String, tracks: List<Track>) {
    if (tracks.isEmpty()) return
    editor.removeAll(playlistId, tracks) { toast(string(it)) }
    toast(plural(R.plurals.toast_n_removed, tracks.size, tracks.size, name))
}

/** The Edit playlist sheet for one of the account's playlists. */
fun Ui.editPlaylist(playlistId: String, title: String, description: String, thumbs: List<Thumb>) {
    askEdit(
        EditAsk(title, description, thumbs) { newTitle, newDescription, privacy, cover ->
            editor.edit(playlistId, newTitle, newDescription, privacy, cover) { toast(string(it)) }
            toast(string(R.string.toast_playlist_updated))
        },
    )
}

/** Asks, then deletes the account's playlist [playlistId] ([name]); its page closes. */
fun Ui.deletePlaylist(playlistId: String, name: String) {
    ask(
        ConfirmAsk(string(R.string.delete_playlist_title), string(R.string.delete_playlist_body, name), string(R.string.delete_playlist)) {
            if ((nav.top.route as? Route.Playlist)?.id == playlistId) nav.pop()
            editor.delete(playlistId) { ok -> toast(string(if (ok) R.string.toast_playlist_deleted else R.string.delete_playlist_failed, name)) }
        },
    )
}

/** Saves the album [p] to the library, or takes it out. */
fun Ui.saveAlbum(id: String, p: AlbumPage, save: Boolean) {
    val list = p.playlistId
    if (list == null) {
        toast(string(R.string.error_generic))
        return
    }
    editor.save(Target.Album(id), list, editor.albumCard(id, p.title, p.thumbs, p.artists.joinToString(", ") { it.name }), save) { toast(string(it)) }
    toast(string(if (save) R.string.toast_library_saved else R.string.toast_library_removed))
}

/** Saves someone else's playlist to the library, or takes it out. */
fun Ui.savePlaylist(id: String, title: String, thumbs: List<Thumb>, owner: String, save: Boolean) {
    editor.save(Target.Playlist(id), id, editor.playlistCard(id, title, thumbs, owner), save) { toast(string(it)) }
    toast(string(if (save) R.string.toast_library_saved else R.string.toast_library_removed))
}

/** A new playlist, named in a sheet, holding [track] when given. */
fun Ui.newPlaylist(track: Track?) = newPlaylist(listOfNotNull(track))

/** The same holding all of [tracks]; [title] is the sheet's. */
fun Ui.newPlaylist(tracks: List<Track>, title: String = string(R.string.new_playlist)) {
    askName(
        NameAsk(title, "", context.getString(R.string.create)) { name ->
            library.createWith(name, tracks) { toast(it) }
        },
    )
}

/**
 * The queue as a new playlist: the song playing, the ones added and what is left of the list,
 * with autoplay's songs while it is on. A song in it twice goes in once.
 */
fun Ui.saveQueue(queue: QueueView) {
    val autoplay = player.autoplay.value
    val rest = queue.rest.filter { autoplay || it.origin != Origin.Auto }
    val tracks = (listOfNotNull(queue.current) + queue.user + rest).map { it.item.toTrack() }.distinctBy { it.id }
    if (tracks.isNotEmpty()) newPlaylist(tracks, string(R.string.save_queue_title))
}
