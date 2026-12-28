package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes down what plays. A song goes into the history once it really plays (a queue put back
 * at launch does not count until it is played), is reported to YouTube, and the scrobbler
 * hears where it is while it plays. [onPlay] is told each song's id as it starts.
 */
@OptIn(UnstableApi::class)
internal class PlayLog(private val services: YtmServices, private val main: Handler, private val onPlay: (String) -> Unit) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    /** Tells YouTube about each play (signed in), and how much of it was heard. */
    private lateinit var reporter: PlayReporter

    /** The song last put in the history, so a pause and play does not add it again. */
    private var recorded: String? = null

    /** Counts the plays, a new number for every song that starts: what scrobbling tells them apart by. */
    private var plays = 0L
    private val scrobbleTick = object : Runnable {
        override fun run() {
            if (!player.isPlaying) return
            scrobble(player)
            main.postDelayed(this, SCROBBLE_TICK_MS)
        }
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        reporter = PlayReporter(services.api, services.scripts, scope) {
            withContext(Dispatchers.Main) {
                PlayPoint(
                    player.currentMediaItem?.mediaId, player.currentPosition.coerceAtLeast(0) / 1000.0,
                    over = player.playbackState == Player.STATE_ENDED || player.mediaItemCount == 0,
                    playing = player.isPlaying,
                )
            }
        }
        player.addListener(this)
    }

    override fun detach() {
        main.removeCallbacks(scrobbleTick)
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem == null) return
        recorded = null
        if (player.isPlaying) record()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        // A play being reported is not looked at while paused: say when that may have changed.
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED)) {
            reporter.playbackChanged()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        // Where another device's play is judged against: the last moment something played here.
        services.playbackPrefs.noteListened(System.currentTimeMillis() / 1000)
        if (isPlaying) record()
        main.removeCallbacks(scrobbleTick)
        if (isPlaying) main.post(scrobbleTick)
    }

    private fun record() {
        val item = player.currentMediaItem ?: return
        if (item.mediaId == recorded) return
        recorded = item.mediaId
        onPlay(item.mediaId)
        plays++
        if (services.listening.keep.value) services.history.record(item.toTrack())
        // A new play for the account's history (not a song picked up part way; a jam guest
        // joining the host's song is one wherever it comes in).
        reporter.started(item.mediaId, player.currentPosition.coerceAtLeast(0) / 1000.0, services.jam.playBegan(item.mediaId))
    }

    /** Tells the scrobbler where the song is. */
    private fun scrobble(p: Player) {
        val item = p.currentMediaItem ?: return
        val track = item.toTrack()
        val length = p.duration.takeIf { it > 0 } ?: ((track.duration ?: 0) * 1000L)
        services.scrobbler.tick(plays, track, p.currentPosition.coerceAtLeast(0), length, p.playbackParameters.speed)
    }

    private companion object {
        /** How often the scrobbler hears where the song is while it plays. */
        const val SCROBBLE_TICK_MS = 1_000L
    }
}
