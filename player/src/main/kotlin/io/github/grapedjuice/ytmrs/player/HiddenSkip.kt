package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope

/** Stepping through the queue past what is hidden. */
object SkipRules {
    /**
     * The first index after [from] (or before it: whichever way [step] goes) that [skips] lets
     * play, or -1 when there is none. [step] gives the next index in play order, -1 at the end.
     */
    fun past(from: Int, size: Int, step: (Int) -> Int, skips: (Int) -> Boolean): Int {
        var i = step(from)
        var seen = 0
        while (i >= 0 && seen < size) {
            if (!skips(i)) return i
            i = step(i)
            seen++
        }
        return -1
    }
}

/**
 * Passes over the hidden songs the player comes to by itself (the song before ended) or with
 * Next and Previous. One picked by hand plays, and so do a jam guest's own songs: the host's
 * hiding is not theirs. A guest follows the host.
 */
@OptIn(UnstableApi::class)
internal class HiddenSkip(private val services: YtmServices) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    /** Where the player was before it came to the song it is at, and how far in. */
    private var from = -1
    private var fromMs = 0L

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
    }

    override fun detach() = player.removeListener(this)

    // Comes before onMediaItemTransition.
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex) return
        from = oldPosition.mediaItemIndex
        fromMs = oldPosition.positionMs
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem == null || services.jam.guest) return
        val picked = services.hidden.picked
        services.hidden.picked = null
        val auto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        if (!auto && reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) return
        if ((picked != null && mediaItem.goesBy(picked)) || !skips(player.currentMediaItemIndex)) return
        val timeline = player.currentTimeline
        val at = player.currentMediaItemIndex
        val repeat = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        fun after(i: Int) = timeline.getNextWindowIndex(i, repeat, player.shuffleModeEnabled).let { if (it == C.INDEX_UNSET) -1 else it }
        fun before(i: Int) = timeline.getPreviousWindowIndex(i, repeat, player.shuffleModeEnabled).let { if (it == C.INDEX_UNSET) -1 else it }
        val back = !auto && from in 0 until player.mediaItemCount && from != at && before(from) == at && after(from) != at
        val to = SkipRules.past(at, player.mediaItemCount, if (back) ::before else ::after, ::skips)
        when {
            to >= 0 -> player.seekTo(to, 0)
            // Only hidden songs left: the player stays on the one it came from, stopped when that had ended.
            from in 0 until player.mediaItemCount && from != at -> {
                if (auto) player.pause()
                player.seekTo(from, if (auto) 0 else fromMs)
            }
            else -> player.pause()
        }
    }

    private fun skips(index: Int): Boolean = services.hidden.skips(player.getMediaItemAt(index), services.jam.state.value.code)
}

/** [HiddenStore.skips] for a queue item; what someone else added in the jam [room] always plays. */
internal fun HiddenStore.skips(item: MediaItem, room: String?): Boolean =
    !state.value.isEmpty && item.jamEntry(room)?.by == null && skips(item.toTrack(), item.origin)
