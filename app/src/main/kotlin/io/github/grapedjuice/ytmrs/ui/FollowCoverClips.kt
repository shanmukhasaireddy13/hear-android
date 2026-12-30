package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import io.github.grapedjuice.ytmrs.ClipRules
import io.github.grapedjuice.ytmrs.ClipSong
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.toTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Whether covers move with these settings: never hidden ones, nor with Reduce motion, animations off or the battery saver on. Not before [look] is read. */
internal fun clipRules(look: Look?, motion: Motion): ClipRules = ClipRules(
    allowed = look != null && look.animatedCovers && !look.hideCovers && !motion.still && !motion.saver,
    wifiOnly = look?.clipsOnWifi ?: true,
)

/**
 * The song that plays with the address of its cover, from the queue's [track] and the player's [cover]:
 * a song's id and that address. They change one after the other. In between they are of two songs, which
 * is passed over: it would take the clip away between two songs of one album.
 */
internal fun clipSong(track: Flow<Track?>, cover: Flow<Pair<String?, String?>>): Flow<ClipSong?> =
    combine(track, cover) { t, c -> t to c }
        .filter { (t, c) -> t?.id == c.first }
        .map { (t, c) -> t?.let { ClipSong(it, c.second) } }

/** Finds the clip of the song that plays while Now Playing is open, the phone's or a paired computer's, for [Ui.coverClip]. */
@Composable
internal fun FollowCoverClips(model: AppModel, player: PlayerController, ui: Ui) {
    LaunchedEffect(model, player, ui) {
        val clips = model.coverClips
        launch { clips.shown.collect { ui.coverClip = it } }
        val playing = player.queue.map { it.current?.item?.toTrack() }.distinctUntilChanged()
        val cover = player.state.map { it.mediaId to it.artworkUri }.distinctUntilChanged()
        clips.follow(
            song = clipSong(playing, cover),
            rules = combine(model.look.look, model.motionPrefs.motion) { look, motion -> clipRules(look, motion) },
            open = combine(snapshotFlow { ui.nowPlayingOpen }, model.inFront) { open, inFront -> open && inFront },
            side = snapshotFlow { ui.coverSide },
            network = model.services.networkReturns,
        )
    }
}
