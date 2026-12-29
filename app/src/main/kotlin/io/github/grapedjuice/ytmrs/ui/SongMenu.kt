package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.episode
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import io.github.grapedjuice.ytmrs.ui.home.pinSongItem
import io.github.grapedjuice.ytmrs.ui.np.PlayerMenuRows
import kotlin.math.roundToInt

/**
 * A row of a song's menu. [row] draws it: the song, and its list index when the menu was opened
 * on a row of Up next (null for a song from anywhere else). [show] says whether this song has it.
 */
internal class SongMenuItem(
    /** Its place in its [part], lowest first. The rows here are ten apart, so one from a feature's own file fits between any two. */
    val order: Int,
    /** The group it is in. [MenuPart.Top] is full: its four draw a [MenuRound], every other row a [MenuItem]. */
    val part: MenuPart = MenuPart.Own,
    /** False for one that Now Playing's menu has among the player's own rows already. */
    val inPlayer: Boolean = true,
    val show: (ui: Ui, track: Track, queued: Int?) -> Boolean = { _, _, _ -> true },
    val row: @Composable (ui: Ui, track: Track, queued: Int?) -> Unit,
)

/** Every row of a song's menu. */
internal val songMenuItems: List<SongMenuItem> = listOf(
    SongMenuItem(10, MenuPart.Top) { ui, track, queued ->
        if (queued != null) {
            MenuRound(Icons.ListStart, stringResource(R.string.play_next)) { ui.closeSheet(); ui.queuedPlayNext(queued, track) }
        } else {
            MenuRound(Icons.ListStart, stringResource(R.string.play_next)) { ui.closeSheet(); ui.playNext(track) }
        }
    },
    SongMenuItem(20, MenuPart.Top) { ui, track, queued ->
        if (queued != null) {
            MenuRound(Icons.ListX, stringResource(R.string.remove_from_queue)) { ui.closeSheet(); ui.queuedRemove(queued, track) }
        } else {
            MenuRound(Icons.ListPlus, stringResource(R.string.add_to_queue)) { ui.closeSheet(); ui.addToQueue(track) }
        }
    },
    SongMenuItem(30, MenuPart.Top) { ui, track, _ ->
        MenuRound(Icons.PlaylistAdd, stringResource(R.string.kind_playlist), description = stringResource(R.string.add_to_playlist)) { ui.closeSheet(); ui.addToPlaylist(track) }
    },
    SongMenuItem(60, MenuPart.Go) { ui, track, _ ->
        val album = track.album?.takeIf { it.id != null }
        MenuItem(Icons.Disc, stringResource(R.string.go_to_album), enabled = album != null) { ui.closeAll(); ui.goToAlbum(track) }
    },
    SongMenuItem(70, MenuPart.Go) { ui, track, _ ->
        val artist = track.artists.firstOrNull { it.id != null }
        MenuItem(if (track.episode) Icons.ListMusic else Icons.User, stringResource(if (track.episode) R.string.go_to_podcast else R.string.go_to_artist), enabled = artist != null) { ui.closeAll(); ui.goToArtist(track) }
    },
    SongMenuItem(80, MenuPart.Go, show = { _, track, _ -> !track.episode }) { ui, track, _ ->
        MenuItem(Icons.Radio, stringResource(R.string.start_radio)) {
            ui.closeSheet()
            ui.player.play(track)
            ui.toast(ui.string(R.string.toast_radio, track.title))
        }
    },
    SongMenuItem(90, MenuPart.Away, show = { _, track, _ -> track.artists.isNotEmpty() && !track.episode }) { ui, track, _ ->
        MenuItem(Icons.Ban, stringResource(R.string.dont_recommend_artist)) { ui.closeSheet(); ui.banArtist(track) }
    },
    hideSongItem,
    hideArtistItem,
    selectSongItem,
    SongMenuItem(100) { ui, track, _ -> DownloadMenuItem(ui, track) },
    pinSongItem,
    SongMenuItem(110, MenuPart.Away, show = { ui, track, _ -> track.uploadEntity != null && ui.library.signedIn }) { ui, track, _ ->
        MenuItem(Icons.Trash, stringResource(R.string.delete_upload)) { ui.closeSheet(); ui.deleteUpload(track) }
    },
    SongMenuItem(120, inPlayer = false) { ui, track, _ -> SpeedMenuItem(ui, track) },
    SongMenuItem(125) { ui, track, _ -> RepeatPartMenuItem(ui, track) },
    SongMenuItem(130) { ui, track, _ ->
        MenuItem(Icons.Info, stringResource(R.string.song_info)) { ui.openSongInfo(track) }
    },
    SongMenuItem(140, MenuPart.Top, show = { _, track, _ -> !track.uploaded }) { ui, track, _ ->
        MenuRound(Icons.Share, stringResource(R.string.share)) { ui.closeSheet(); ui.share(track) }
    },
).sortedBy { it.order }

/** The rows of a song's menu; [player] for the one Now Playing opens. */
internal fun songMenuRows(player: Boolean): List<SongMenuItem> = if (player) songMenuItems.filter { it.inPlayer } else songMenuItems

/**
 * A song's menu: Play next, Add to queue, Add to playlist and Share as round buttons, Like and Dislike, then
 * the rest in groups: Go to album and artist and Start radio; Download (or its progress, or Remove
 * download), its speed and its details; Don't recommend this artist and Hide. An upload has Delete
 * upload, and no Share.
 *
 * Opened on a row of Up next ([queued], its list index), the song is in the queue already:
 * Play next moves that row up instead of adding the song again, and Remove from queue stands
 * where Add to queue would.
 *
 * Now Playing's menu ([player]) starts with the player's own: Sleep timer, Jam, Sound and Comments.
 */
@Composable
internal fun SongMenu(ui: Ui, track: Track, queued: Int? = null, player: Boolean = false) {
    val sub = listOfNotNull(track.artistLine.takeIf { it.isNotEmpty() }, track.album?.name).joinToString(" · ")
    MenuFrame(track.thumbs, round = false, track.title, sub, open = { ui.sheet == Sheet.Menu || ui.over == Sheet.Menu }) {
        if (player) MenuGroup { PlayerMenuRows(ui, track) }
        val parts = songMenuRows(player).filter { it.show(ui, track, queued) }.groupBy { it.part }
        MenuTop {
            for (item in parts[MenuPart.Top].orEmpty()) Box(Modifier.weight(1f)) { item.row(ui, track, queued) }
        }
        LikeRow(ui, track)
        for (part in MenuPart.groups) {
            MenuGroup {
                for (item in parts[part].orEmpty()) item.row(ui, track, queued)
            }
        }
    }
}

/** Like and Dislike, side by side. */
@Composable
private fun LikeRow(ui: Ui, track: Track) {
    val liked by ui.library.liked.collectAsState()
    val disliked by ui.library.disliked.collectAsState()
    val isLiked = track.id in liked
    val isDisliked = track.id in disliked
    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MenuToggle(if (isLiked) Icons.HeartFilled else Icons.Heart, stringResource(if (isLiked) R.string.liked else R.string.like), isLiked, Modifier.weight(1f)) { ui.toggleLike(track) }
        MenuToggle(if (isDisliked) Icons.ThumbsDownFilled else Icons.ThumbsDown, stringResource(R.string.dislike), isDisliked, Modifier.weight(1f)) { ui.toggleDislike(track) }
    }
}

/** Download, its progress while it runs, or Remove download. */
@Composable
private fun DownloadMenuItem(ui: Ui, track: Track) {
    val downloads by ui.offline.states.collectAsState()
    val entries by ui.offline.index.entries.collectAsState()
    // A music video kept as its song is downloaded under the video's id, and the song is what plays.
    val kept = if (track.id in downloads) track else entries.firstOrNull { it.song?.id == track.id }?.track ?: track
    val dl = downloads[kept.id]
    when {
        dl == null -> MenuItem(Icons.Download, stringResource(R.string.download)) { ui.closeSheet(); ui.download(listOf(kept)) }
        dl.status == DownloadStatus.Done -> MenuItem(Icons.CircleCheck, stringResource(R.string.remove_download)) { ui.closeSheet(); ui.removeDownload(kept) }
        else -> {
            val label = when (dl.status) {
                DownloadStatus.Downloading -> stringResource(R.string.downloading_percent, (dl.fraction * 100).roundToInt())
                DownloadStatus.Failed -> stringResource(R.string.download_failed_retry)
                else -> stringResource(R.string.download_queued)
            }
            if (dl.status == DownloadStatus.Failed) {
                MenuItem(Icons.Download, label) { ui.closeSheet(); ui.download(listOf(kept)) }
            } else {
                MenuItem(Icons.Download, label, trailing = { DownloadMark(dl, Modifier.size(22.dp)) }) { ui.closeSheet(); ui.removeDownload(kept) }
            }
        }
    }
}
