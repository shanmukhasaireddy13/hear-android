package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Want
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** What [staleStreams] looks at in a queue item: its [id], and the stream the player holds for it, if that is YouTube's. */
internal class Prepared(val id: String, val found: Looked?)

/** With less than this left of the current song, the next one is left as it is: the player may be reading it already. */
internal const val NEXT_KEPT_MS = 30_000L

/**
 * How long an item prepared again is left alone, twice as long each further time up to
 * [REPLACE_GAP_MAX_MS], so a bad network can't have it go round and round. Short at first: the
 * next song is asked for under a minute before this one ends.
 */
internal const val REPLACE_GAP_MS = 10_000L

internal const val REPLACE_GAP_MAX_MS = 2 * 60_000L

/** After this many times in a row no look is made for it alone, so a paused phone isn't kept busy. */
internal const val REPLACE_LOOKS = 5

/** When an item was prepared again last, and how many times in a row by now. */
internal class Replaced(val at: Long, val times: Int) {
    /** Not prepared again before this. */
    val heldUntil: Long get() = at + (REPLACE_GAP_MS shl (times - 1).coerceIn(0, 4)).coerceAtMost(REPLACE_GAP_MAX_MS)

    /** The count back at its start: what is left is the shortest gap, however often things change. */
    fun startedOver(): Replaced = Replaced(at, 0)
}

/**
 * The [places] to prepare again now, and in how long ([againIn]) to look again for those only held
 * back until then ([REPLACE_LOOKS] aside).
 */
internal class Stale(val places: List<Int>, val againIn: Long?)

/** [replaced], each with its count back at the start. */
private fun startOver(replaced: MutableMap<String, Replaced>) {
    for (entry in replaced.entries) entry.setValue(entry.value.startedOver())
}

/**
 * The places of the [items] to prepare again, the [next] one first: what was found for them no
 * longer fits [want] and [who]. Never the [current] one, nor the next with little time [leftMs].
 * One [replaced] a moment before [now] is held back.
 */
internal fun staleStreams(
    items: List<Prepared>,
    want: Want,
    who: Who?,
    current: Int,
    next: Int,
    leftMs: Long,
    replaced: Map<String, Replaced>,
    now: Long,
): Stale {
    val stale = items.indices.filter { i ->
        val found = items[i].found
        found != null && !found.fits(want, who) && i != current && !(i == next && leftMs < NEXT_KEPT_MS)
    }
    val (held, free) = stale.partition { i -> replaced[items[i].id].let { it != null && now < it.heldUntil } }
    val again = held.map { replaced.getValue(items[it].id) }.filter { it.times < REPLACE_LOOKS }
    return Stale(free.sortedBy { it != next }, again.minOfOrNull { it.heldUntil - now })
}

/**
 * The player holds on to the stream of every item it has prepared: the next one, those played
 * before. One that was standard for a passing reason, or was found before the quality changed,
 * would play like that when its turn comes, so such an item is put in its own place again, and
 * the player prepares it anew. Only in this phone's own queue while this phone plays it.
 */
@OptIn(UnstableApi::class)
internal class StaleStreams(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private var attached = false
    /** Whether the network was metered when last there was one; null when there has been none. */
    private var metered: Boolean? = null

    /** The songs prepared again, until they fit. */
    private val replaced = HashMap<String, Replaced>()
    /** The quality and account they were prepared again for: after a change of either they start over. */
    private var replacedFor: Pair<Want, Who?>? = null
    private val look = Runnable { replace() }

    /** For when the gap that holds an item back is over. */
    private val lookAgain = Runnable { replace() }

    /** For the next song's stream, which is found a moment after the song before it starts. */
    private val lookLater = Runnable { replace() }

    /** For a network that is back. */
    private val afresh = Runnable {
        if (!attached) return@Runnable
        startOver(replaced)
        soon()
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        attached = true
        metered = if (services.hasNetwork()) services.isMetered() else null
        player.addListener(this)
        val prefs = services.playbackPrefs
        scope.launch {
            // The quality in force follows the Premium answer too.
            combine(prefs.quality, prefs.mobileQuality, prefs.musicPremium) { _, _, _ -> }.drop(1).collect { soon() }
        }
        // Offline nothing is looked at, and a network that is back may be as metered as before.
        // What didn't work before it went may well now.
        // The scope is not the main thread's, and only that one touches [replaced].
        scope.launch {
            services.online.collect { if (it) main.post(afresh) }
        }
    }

    override fun detach() {
        attached = false
        player.removeListener(this)
        main.removeCallbacks(look)
        main.removeCallbacks(lookLater)
        main.removeCallbacks(lookAgain)
        main.removeCallbacks(afresh)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Its next turn starts over.
        mediaItem?.let { replaced.remove(it.mediaId) }
        // Not from inside the player's own telling.
        soon()
        main.removeCallbacks(lookLater)
        main.postDelayed(lookLater, LATER_MS)
    }

    /**
     * A queue item was prepared: perhaps the next one, long after the look that follows the
     * song before it, so its stream is looked at too.
     */
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason != Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) return
        main.removeCallbacks(lookLater)
        main.postDelayed(lookLater, PREPARED_MS)
    }

    /** The network may have become metered, or stopped being it. On the main thread. */
    fun networkChanged() {
        // With none, what it was stands: offline counts as metered, and that would hide a change.
        if (!services.hasNetwork()) return
        val now = services.isMetered()
        if (now == metered) return
        metered = now
        soon()
    }

    private fun soon() {
        main.removeCallbacks(look)
        main.post(look)
    }

    private fun replace() {
        if (!attached || services.jam.active || player.elsewhere != null || services.link.now.value.picked != null) return
        // Offline there is nothing better to be had.
        if (!services.online.value) return
        val items = (0 until player.mediaItemCount).map { i ->
            player.getMediaItemAt(i).let { Prepared(it.mediaId, it.localConfiguration?.tag as? Looked) }
        }
        if (items.all { it.found == null }) return
        val now = SystemClock.elapsedRealtime()
        val want = services.resolver.wantNow()
        val who = services.api.account?.who
        if (replacedFor != want to who) {
            startOver(replaced)
            replacedFor = want to who
        }
        // A song that has left the queue is forgotten; one that fits by now starts over, unless
        // another copy of it in the queue doesn't.
        replaced.keys.retainAll(items.mapTo(HashSet()) { it.id })
        val unfit = items.filter { it.found?.fits(want, who) == false }.mapTo(HashSet()) { it.id }
        for (item in items) {
            if (item.id !in unfit && item.found?.fits(want, who) == true) replaced[item.id]?.let { replaced[item.id] = it.startedOver() }
        }
        val left = player.duration.takeIf { it != C.TIME_UNSET }?.minus(player.currentPosition) ?: Long.MAX_VALUE
        // Near the fade, a change of any item would make Crossfader drop the second player it has
        // ready. The next song change looks again.
        if (left < NEXT_KEPT_MS && services.playingPrefs.between.value == Between.Crossfade) return
        val stale = staleStreams(items, want, who, player.currentMediaItemIndex, player.nextMediaItemIndex, left, replaced, now)
        // One at a time: each keeps its place, in the shuffle order too.
        for (i in stale.places) {
            val item = player.getMediaItemAt(i)
            player.replaceMediaItem(i, item.buildUpon().setTag(Replacing(items[i].found!!)).build())
        }
        for (id in stale.places.mapTo(HashSet()) { items[it].id }) replaced[id] = Replaced(now, (replaced[id]?.times ?: 0) + 1)
        stale.againIn?.let {
            main.removeCallbacks(lookAgain)
            main.postDelayed(lookAgain, it)
        }
    }

    private companion object {
        const val LATER_MS = 10_000L
        const val PREPARED_MS = 5_000L
    }
}
