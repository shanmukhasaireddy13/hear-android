package io.github.grapedjuice.ytmrs.player.link

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import io.github.grapedjuice.ytmrs.player.PlaybackPart
import io.github.grapedjuice.ytmrs.player.SavedQueue
import io.github.grapedjuice.ytmrs.player.SwapPlayer
import io.github.grapedjuice.ytmrs.player.toTrack
import kotlinx.coroutines.CoroutineScope

/**
 * Lends the phone's player to [link], which moves the music to a computer and back. [queueNow]
 * reads the queue as it is, [putBack] puts one in its place, playing or not, [mayStart] and
 * [hides] are for music that is sent here ([LinkHost.free], [LinkHost.hideExplicit]), and [stop]
 * pauses as the pause button does and ends a cast.
 */
@OptIn(UnstableApi::class)
internal class LinkPart(
    private val link: LinkSession,
    private val queueNow: () -> SavedQueue?,
    private val putBack: (SavedQueue, Boolean) -> Unit,
    private val mayStart: () -> Boolean,
    private val hides: () -> Boolean,
    private val stop: () -> Unit,
) : PlaybackPart, LinkHost {
    private lateinit var player: SwapPlayer

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        link.host = this
    }

    override fun detach() {
        link.host = null
    }

    override val playing: Boolean get() = !Util.shouldShowPlayButton(player)
    override val ready: Boolean get() = player.playbackState == Player.STATE_READY
    override val sounding: Boolean get() = player.isPlaying
    override val failed: Boolean get() = player.playerError != null
    override val songId: String? get() = player.currentMediaItem?.toTrack()?.id
    override val positionMs: Long get() = player.currentPosition

    override val free: Boolean get() = mayStart()
    override val hideExplicit: Boolean get() = hides()

    override fun queue(): SavedQueue? = queueNow()
    override fun load(queue: SavedQueue, play: Boolean) = putBack(queue, play)

    override fun has(at: Long): Boolean {
        // What is before its place, the player has let go of.
        if (at < player.currentPosition) return false
        val end = player.bufferedPosition
        if (player.duration in 1..end || end >= at + (ENOUGH_MS * player.playbackParameters.speed).toLong()) return true
        // Paused, the player sees only once a second how much there is by now. Any message has it look at once, for the next time.
        if (player.elsewhere == null) player.active.createMessage { _, _ -> }.send()
        return false
    }

    override fun seek(at: Long) = player.seekTo(at)
    override fun start(at: Long?) {
        if (at != null) player.seekTo(at)
        player.playWhenReady = true
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    override fun pause() = stop()

    private companion object {
        /** What the player wants loaded before it starts, unless it is told otherwise (DefaultLoadControl). */
        const val ENOUGH_MS = 1_000L
    }
}
