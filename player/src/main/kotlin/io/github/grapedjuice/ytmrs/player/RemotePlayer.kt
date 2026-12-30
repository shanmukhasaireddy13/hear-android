package io.github.grapedjuice.ytmrs.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkQueueView
import io.github.grapedjuice.ytmrs.link.LinkRepeat
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.link.LinkView
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.LinkQueues
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The computer whose player is shown, in the place of the phone's own. */
data class ShownComputer(
    val id: String,
    val name: String,
    /** False while the connection to it is gone, and being made again. */
    val connected: Boolean,
    /** The song playing there is liked there. */
    val liked: Boolean,
)

/**
 * The computer picked in "Play on", in the place of the phone's own player: what it plays in the
 * words the app's screens know a player by, and what is done there as commands to it. Main thread.
 */
internal class RemotePlayer(private val services: YtmServices, private val scope: CoroutineScope) {
    private val link get() = services.link
    private val chosen: ComputerState? get() = link.now.value.chosen
    private val view: LinkView? get() = chosen?.remote?.playing
    private val playing: LinkState? get() = view?.state

    /** A computer is picked: it is the one to show, and to ask. */
    val on: Boolean get() = chosen != null

    // ------------------------------------------------------------------ what is shown

    fun state(): PlayerState = stateOf(chosen)

    /** The queue [rows] are of. */
    private var rowsOf: LinkQueueView? = null
    private var rows: List<QueueItem> = emptyList()

    /** The songs of the computer's queue, as far as they came across, in the order they play. */
    private fun rows(): List<QueueItem> {
        val q = chosen?.remote?.queue ?: return emptyList()
        if (q !== rowsOf) {
            rowsOf = q
            rows = q.items.map { (i, t) -> queueItem(i, t.toMediaItem(origin = Origin.User)) }
        }
        return rows
    }

    private var made = QueueView()
    private var madeOf: Triple<LinkQueueView?, Int, String>? = null

    /** The Up next view: every song after the current one can be moved and taken out, so all of them stand with the person's own. */
    fun queue(): QueueView {
        val s = playing ?: return QueueView()
        val t = s.track ?: return QueueView()
        val of = Triple(chosen?.remote?.queue, s.index, t.id)
        if (of == madeOf) return made
        val all = rows()
        madeOf = of
        val before = all.filter { it.index < s.index }
        made = QueueView(
            current = queueItem(s.index, t.toMediaItem()),
            previous = before.lastOrNull(),
            user = all.filter { it.index > s.index },
            played = before.takeLast(QueueView.MAX_PLAYED),
        )
        return made
    }

    fun positionMs(): Long = view?.positionAt(SystemClock.elapsedRealtime()) ?: 0

    // ------------------------------------------------------------------ what is done

    fun togglePlayPause() {
        val s = playing ?: return
        link.ask(if (s.playing || s.loading) LinkCmd.Pause else LinkCmd.Play)
    }

    fun next() = link.ask(LinkCmd.Next)

    /** The song before, whatever the position. */
    fun previousSong() {
        val before = queue().previous
        if (before != null) skipTo(before.index) else link.ask(LinkCmd.Prev)
    }

    /** Skips [n] songs, back when negative: back starts with the song's own beginning when it is a while in. */
    fun jumpBy(n: Int) {
        val s = playing ?: return
        when {
            n == 0 -> {}
            n == 1 -> link.ask(LinkCmd.Next)
            n == -1 -> link.ask(LinkCmd.Prev)
            n > 0 -> rows().filter { it.index > s.index }.let { it.getOrNull(n - 1) ?: it.lastOrNull() }?.let { skipTo(it.index) } ?: link.ask(LinkCmd.Next)
            else -> {
                val back = if (positionMs() > RESTART_MS) -n - 1 else -n
                val before = rows().filter { it.index < s.index }
                (before.getOrNull(before.size - back) ?: before.firstOrNull())?.let { skipTo(it.index) } ?: link.ask(LinkCmd.Prev)
            }
        }
    }

    /** Plays the song at place [index] of its queue. */
    fun skipTo(index: Int) {
        rowAt(index)?.let { link.ask(LinkCmd.Jump(index, it.id)) }
    }

    fun seekTo(positionMs: Long) = link.ask(LinkCmd.Seek(positionMs.coerceAtLeast(0)))

    fun toggleLike() {
        val s = playing ?: return
        if (s.track != null) link.ask(LinkCmd.Like(!s.liked))
    }

    fun toggleShuffle() = link.ask(LinkCmd.Shuffle)

    /** Off, then all, then one, then off. */
    fun cycleRepeat() {
        val s = playing ?: return
        link.ask(
            LinkCmd.Repeat(
                when (s.repeat) {
                    LinkRepeat.Off -> LinkRepeat.All
                    LinkRepeat.All -> LinkRepeat.One
                    LinkRepeat.One -> LinkRepeat.Off
                },
            ),
        )
    }

    /** Plays [tracks] from [index] ([startMs] into it) in the place of its queue, shuffled when it shuffles. */
    fun play(tracks: List<Track>, index: Int, source: PlaySource?, startMs: Long) {
        // A list still loading for the phone's own queue is not for it any more.
        QueueStarts.next()
        val (list, start) = QueuePlan.withoutExplicit(tracks, index, services.playbackPrefs.hideExplicit.value)
        if (list.isEmpty()) return
        asking?.cancel()
        val mixed = playing?.shuffle == true
        link.give(
            LinkQueue(
                items = if (mixed) listOf(list[start]) + list.filterIndexed { i, _ -> i != start }.shuffled() else list,
                index = if (mixed) 0 else start,
                // Another song starting in the chosen one's place starts at its beginning.
                pos = if (list[start].id == tracks.getOrNull(index)?.id) startMs.coerceAtLeast(0) else 0,
                playing = true,
                repeat = playing?.repeat ?: LinkRepeat.Off,
                order = if (mixed) list.map { it.id } else null,
                title = source?.name,
            ),
        )
    }

    /** A song's radio being asked for. */
    private var asking: Job? = null

    /** Plays [track] and its radio after it. The radio is fetched here first, as the queue goes over in one piece. */
    fun play(track: Track, startMs: Long) {
        val id = chosen?.computer?.id ?: return
        QueueStarts.next()
        asking?.cancel()
        asking = scope.launch {
            val radio = withTimeoutOrNull(RADIO_WAIT_MS) {
                try {
                    withContext(Dispatchers.IO) { services.api.radio(track.id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "no radio for the computer: ${e.javaClass.simpleName}")
                    null
                }
            }
            if (chosen?.computer?.id != id) return@launch
            val banned = services.queueSettings.banned.value
            val clean = services.playbackPrefs.hideExplicit.value
            val hidden = services.hidden.state.value
            val after = radio.orEmpty().filter { it.id != track.id && !it.isBannedBy(banned) && !hidden.hides(it) && !services.lists.leavesOut(it) && !(clean && it.explicit) }
            link.give(LinkQueue(listOf(track) + after, 0, startMs.coerceAtLeast(0), playing = true, title = track.title))
        }
    }

    /** Puts [tracks] right after the current song, or at the end of the queue; or plays them when it has none. */
    fun add(tracks: List<Track>, source: PlaySource?, next: Boolean) {
        val s = playing ?: return
        if (s.track == null) return play(tracks, 0, source, 0)
        // Each goes in right after the current song, so the last one goes first.
        for (t in if (next) tracks.asReversed() else tracks) link.ask(LinkCmd.Add(t, next))
    }

    /** Moves the song [from] places after the current one to [to] places after it (from 0). */
    fun moveUpcoming(from: Int, to: Int) {
        val upcoming = queue().user
        val row = upcoming.getOrNull(from) ?: return
        val end = upcoming.getOrNull(to) ?: return
        if (from != to) link.ask(LinkCmd.Move(row.index, end.index, row.id))
    }

    /** Moves the song at place [index] to play next; the way back for Undo. */
    fun moveToNext(index: Int): Moved? {
        val row = rowAt(index) ?: return null
        val current = playing?.index ?: return null
        if (index == current) return null
        val to = if (index > current) current + 1 else current
        if (to != index) link.ask(LinkCmd.Move(index, to, row.id))
        return Moved(index, to, index - 1, row.item)
    }

    fun undoMoveToNext(moved: Moved) {
        if (moved.from != moved.to) link.ask(LinkCmd.Move(moved.to, moved.from, moved.item.mediaId))
    }

    /** Takes the song at place [index] out; [restore] puts it back. */
    fun remove(index: Int): Removed? {
        val row = rowAt(index) ?: return null
        if (index == playing?.index) return null
        link.ask(LinkCmd.Remove(index, row.id))
        return Removed(index, row.item)
    }

    /** It goes in after the current song, and from there to where it was. */
    fun restore(removed: Removed) {
        val s = playing ?: return
        link.ask(LinkCmd.Add(removed.item.toTrack(), next = true))
        if (removed.index != s.index + 1) link.ask(LinkCmd.Move(s.index + 1, removed.index, removed.item.mediaId))
    }

    /** Where the queued song [mediaId], seen at place [index], is now. */
    fun queuedRow(index: Int, mediaId: String): Int? =
        rowAt(index)?.takeIf { it.id == mediaId }?.index ?: rows().singleOrNull { it.id == mediaId && it.index != playing?.index }?.index

    private fun rowAt(index: Int): QueueItem? = rows().firstOrNull { it.index == index }

    companion object {
        /** What the screens and the media card show of [c]. */
        fun stateOf(c: ComputerState?): PlayerState {
            if (c == null) return PlayerState()
            val shown = ShownComputer(c.computer.id, c.computer.name, c.on, c.remote.playing?.state?.liked ?: false)
            val s = c.remote.playing?.state ?: return PlayerState(connected = true, computer = shown)
            val t = s.track
            val around = s.repeat == LinkRepeat.All && s.count > 0
            return PlayerState(
                connected = true,
                isPlaying = c.on && s.playing && !s.loading,
                playWhenReady = s.playing || s.loading,
                title = t?.title,
                artist = t?.artistLine,
                artworkUri = t?.let { coverUrl(it.thumbs, 1200) },
                durationMs = s.dur.takeIf { it > 0 } ?: t?.duration?.let { it * 1000L } ?: 0,
                mediaId = t?.id,
                buffering = s.loading,
                hasNext = t != null && (around || s.index + 1 < s.count),
                hasPrevious = t != null && (around || s.index > 0),
                queueSize = s.count,
                shuffle = s.shuffle,
                repeatMode = LinkQueues.repeatMode(s.repeat),
                jumps = c.remote.jumps,
                computer = shown,
            )
        }

        private const val TAG = "aeri"
        private const val RESTART_MS = 3_000L

        /** How long a song waits for its radio before it plays on its own. */
        private const val RADIO_WAIT_MS = 5_000L
    }
}
