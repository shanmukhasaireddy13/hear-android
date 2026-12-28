package io.github.grapedjuice.ytmrs.player

import androidx.annotation.MainThread
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The queue that something else was just played in place of, for a toast with Undo: only one
 * the person had put songs in that were still to come, as those are lost with it. The playback
 * service says when that happens and puts it back ([LastQueuePart]).
 */
class LastQueue {
    private val _replaced = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each time such a queue was replaced. */
    val replaced: SharedFlow<Unit> = _replaced.asSharedFlow()

    private var queue: SavedQueue? = null
    private var played = false

    /** Puts a queue back in the player, playing when it did. */
    internal var restore: ((SavedQueue, Boolean) -> Unit)? = null

    /** [old] goes, for something else to play. [wasPlaying]: it played until now. */
    internal fun replaced(old: SavedQueue?, wasPlaying: Boolean) {
        queue = old?.takeIf(::worthIt)
        played = wasPlaying
        if (queue != null) _replaced.tryEmit(Unit)
    }

    /** The queue from before is back, at the place it was left. */
    @MainThread
    fun putBack() {
        val old = queue ?: return
        queue = null
        restore?.invoke(old, played)
    }

    internal companion object {
        /** Whether songs the person added were still to come in [queue], in the order it plays. */
        fun worthIt(queue: SavedQueue): Boolean {
            val order = queue.order ?: queue.items.indices.toList()
            return order.drop(order.indexOf(queue.index) + 1).any { queue.items.getOrNull(it)?.origin == Origin.User }
        }
    }
}

/**
 * Notes the queue a new one takes the place of. [queueNow] reads the queue as it is, [putBack]
 * puts one back, playing or not.
 */
internal class LastQueuePart(
    private val services: YtmServices,
    private val queueNow: () -> SavedQueue?,
    private val putBack: (SavedQueue, Boolean) -> Unit,
) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    /** Where the queue's songs were played from: whoever plays something else has set the new place already. */
    private var source: PlaySource? = null

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        // With a computer picked by now, it waits here.
        services.lastQueue.restore = { queue, play -> if (!services.jam.active) putBack(queue, play && services.link.now.value.picked == null) }
    }

    override fun detach() {
        services.lastQueue.restore = null
        player.removeListener(this)
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) source = services.queueSettings.source.value
    }

    /** Other songs are about to take the queue's place. In a jam it is everyone's, and has its own rules. */
    fun replacing() {
        services.lastQueue.replaced(if (services.jam.active) null else queueNow()?.copy(source = source), player.playWhenReady)
    }
}
