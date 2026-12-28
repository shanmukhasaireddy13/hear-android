package io.github.grapedjuice.ytmrs.player.sources

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.player.PlaybackPart
import io.github.grapedjuice.ytmrs.player.SwapPlayer
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.nextShown
import io.github.grapedjuice.ytmrs.player.toTrack
import kotlinx.coroutines.CoroutineScope

/**
 * Looks the next song up at the user's sources while this one plays, so its file is known when its
 * turn comes: a source that takes longer than a play waits is then as good as a fast one.
 */
@OptIn(UnstableApi::class)
internal class SourcesAhead(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val soon = Runnable { lookAhead() }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
    }

    override fun detach() {
        player.removeListener(this)
        main.removeCallbacks(soon)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED)) return
        main.removeCallbacks(soon)
        if (services.sources.asked) main.postDelayed(soon, SETTLED_MS)
    }

    private fun lookAhead() {
        if (!player.isPlaying || services.jam.active || player.repeatMode == Player.REPEAT_MODE_ONE) return
        // Past the hidden songs, as playback goes.
        val next = services.nextShown(player)
        if (next < 0) return
        val track = player.getMediaItemAt(next).toTrack()
        if (services.offline.playable(track.id) == null) services.sources.prefetch(track)
    }

    private companion object {
        /** Someone skipping through songs doesn't have each one looked up. */
        const val SETTLED_MS = 3_000L
    }
}
