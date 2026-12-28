package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A part of the song [id] to play over and over, in seconds: from [start] to [end]. It repeats once it has an end. */
data class AbLoop(val id: String, val start: Double = 0.0, val end: Double? = null)

/** How a part to repeat is picked, with the desktop app's rules. Times are in seconds. */
internal object AbRules {
    /** The shortest part that repeats. */
    const val MIN_LEN = 2.0

    /** The part starts at [at]. An end that would come before it, or too soon after, goes. */
    fun startAt(l: AbLoop, at: Double): AbLoop {
        val start = at.coerceAtLeast(0.0)
        return l.copy(start = start, end = l.end?.takeIf { it >= start + MIN_LEN })
    }

    /**
     * The part ends at [at]. A start that would come after it, or too close before, goes back
     * to the song's beginning; an end too close to that is none at all. One picked so near the
     * song's end that it has to come forward to [latest], too close to the start, changes nothing.
     */
    fun endAt(l: AbLoop, at: Double, latest: Double = Double.MAX_VALUE): AbLoop {
        val end = minOf(at, latest)
        if (end < at && at >= l.start + MIN_LEN && end < l.start + MIN_LEN) return l
        return l.copy(start = if (end < l.start + MIN_LEN) 0.0 else l.start, end = end.takeIf { it >= MIN_LEN })
    }

    /** The latest a part can end: clear of the end of the song itself, which would play the next one. */
    fun latest(duration: Double, speed: Float): Double = duration - 0.5 * speed

    /** The part as it repeats, start and end, or null while it doesn't. */
    fun stretch(l: AbLoop, latest: Double = Double.MAX_VALUE): Pair<Double, Double>? {
        val end = minOf(l.end ?: return null, latest)
        return (l.start to end).takeIf { end >= l.start + MIN_LEN }
    }
}

/**
 * Repeat a part: a stretch of the playing song, played over and over until it is stopped or
 * another song plays. The screens set it here; the playback service does the repeating
 * ([RepeatPart]). Main thread.
 */
class AbRepeat {
    internal val loop = MutableStateFlow<AbLoop?>(null)

    /** The part picked in the song that plays, or null. */
    val state: StateFlow<AbLoop?> = loop.asStateFlow()

    internal var part: RepeatPart? = null

    /** The part that repeats now, start and end, or null. */
    internal fun stretch(): Pair<Double, Double>? = part?.stretch()

    /** The part starts where the song is now. */
    @MainThread
    fun startHere() {
        part?.startHere()
    }

    /** The part ends where the song is now, and plays again from its start. */
    @MainThread
    fun endHere() {
        part?.endHere()
    }

    /** Plays on past the end. */
    @MainThread
    fun stop() {
        loop.value = null
    }
}

/** Goes back to the start of the part that is on repeat each time its end comes. */
@OptIn(UnstableApi::class)
internal class RepeatPart(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val repeat = services.abRepeat

    /** When it last went back: the position takes a moment to follow. */
    private var wentAt = 0L
    private val again = Runnable { look() }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        repeat.part = this
        scope.launch { repeat.loop.collect { main.post { look() } } }
        // A jam's guest plays what the host does.
        scope.launch { services.jam.state.collect { if (it.guest) repeat.loop.value = null } }
    }

    override fun detach() {
        main.removeCallbacks(again)
        repeat.part = null
        repeat.loop.value = null
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (repeat.loop.value?.id != mediaItem?.mediaId) repeat.loop.value = null
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            look()
        }
    }

    private val here: Double get() = player.currentPosition / 1000.0

    private val latest: Double
        get() = player.duration.takeIf { it != C.TIME_UNSET }?.let { AbRules.latest(it / 1000.0, player.playbackParameters.speed) } ?: Double.MAX_VALUE

    /** The part picked in the song that plays, a new one when there is none. */
    private fun current(): AbLoop? {
        if (services.jam.guest) return null
        val id = player.currentMediaItem?.mediaId ?: return null
        return repeat.loop.value?.takeIf { it.id == id } ?: AbLoop(id)
    }

    /** The part that repeats now, start and end, or null. */
    fun stretch(): Pair<Double, Double>? = repeat.loop.value?.takeIf { it.id == player.currentMediaItem?.mediaId }?.let { AbRules.stretch(it, latest) }

    fun startHere() {
        repeat.loop.value = AbRules.startAt(current() ?: return, here)
    }

    fun endHere() {
        repeat.loop.value = AbRules.endAt(current() ?: return, here, latest)
    }

    private fun look() {
        main.removeCallbacks(again)
        if (!player.isPlaying) return
        val (start, end) = stretch() ?: return
        val settling = wentAt + SETTLE_MS - SystemClock.elapsedRealtime()
        if (settling > 0) {
            main.postDelayed(again, settling)
            return
        }
        val at = here
        if (at >= end) {
            wentAt = SystemClock.elapsedRealtime()
            player.seekTo((start * 1000).toLong())
            main.postDelayed(again, SETTLE_MS)
        } else {
            // The position moves at the song's speed, the clock in real time.
            main.postDelayed(again, ((end - at) / player.playbackParameters.speed.coerceAtLeast(0.1f) * 1000).toLong() + 2)
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}
