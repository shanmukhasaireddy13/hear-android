package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Segment
import io.github.grapedjuice.ytmrs.innertube.SponsorBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** A part of the song [id] was skipped just now. */
class SkippedPart internal constructor(val id: String, internal val segment: Segment)

/**
 * Parts of music videos that aren't music, skipped as they come (Settings › Playback › Skip
 * non-music parts): what was skipped, for a toast, and the way back. The skipping itself is the
 * playback service's ([SkipPart]).
 */
class PartSkips(http: OkHttpClient) {
    internal val client = SponsorBlock(http)
    internal val said = MutableSharedFlow<SkippedPart>(extraBufferCapacity = 4)

    /** Each part as it is skipped. */
    val skipped: SharedFlow<SkippedPart> = said.asSharedFlow()

    internal var part: SkipPart? = null

    /** Goes back to where [skipped] began and leaves it in for the rest of this play. */
    @MainThread
    fun undo(skipped: SkippedPart) {
        part?.undo(skipped)
    }
}

/** When a part of a song is skipped, with the desktop app's rules. Times are in seconds. */
internal object PartRules {
    /** Parts found this close to their end are left to finish. */
    private const val NEARLY_OVER = 0.3

    /** A part that ends this close to the song's end finishes the song. */
    private const val TO_THE_END = 1.0

    /** How much of the song is left to play when a part finishes it: enough for the song to end by itself. */
    private const val LAST_BIT = 0.05

    sealed interface Step {
        /** Go to [to] now. */
        data class Skip(val segment: Segment, val to: Double) : Step

        /** Look again in [ms], when the next part begins. */
        data class Wait(val ms: Long) : Step
        data object Nothing : Step
    }

    /**
     * What to do at [at] in a song [duration] long (the stream's own length: a part marked on
     * another cut of the video is left alone). [left] are the parts to leave in. A stretch on
     * repeat ([loop], its start and end) was picked to be heard, so the part it starts in stays
     * too, and a skip past its end goes back to its start.
     */
    fun next(segments: List<Segment>, at: Double, duration: Double, speed: Float, left: Set<Segment> = emptySet(), loop: Pair<Double, Double>? = null): Step {
        val fit = segments.filter { s -> s.fits(duration) && s !in left && (loop == null || loop.first < s.start || loop.first >= s.end) }
        fit.firstOrNull { at >= it.start && at < it.end - NEARLY_OVER }?.let { s ->
            val to = when {
                loop != null && at < loop.second && s.end >= loop.second -> loop.first
                s.end >= duration - TO_THE_END -> (duration - LAST_BIT).coerceAtLeast(at)
                else -> s.end
            }
            return Step.Skip(s, to)
        }
        val soon = fit.firstOrNull { it.start > at } ?: return Step.Nothing
        // The position moves at the song's speed, the clock in real time.
        return Step.Wait(((soon.start - at) / speed.coerceAtLeast(0.1f) * 1000).toLong() + 50)
    }

    /**
     * The parts to trust. With other places for audio to come from than YouTube, what plays may
     * be the song's own recording rather than the video: only a part that says how long its
     * video is can be told from one that doesn't belong.
     */
    fun trusted(segments: List<Segment>, onlyYouTube: Boolean): List<Segment> = if (onlyYouTube) segments else segments.filter { it.videoDuration > 0 }
}

/**
 * Skips the parts of the playing music video that SponsorBlock marks as no music, while that is
 * switched on. Album songs have none and are never asked about. A jam's guest follows the host,
 * who does the skipping.
 */
@OptIn(UnstableApi::class)
internal class SkipPart(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private lateinit var scope: CoroutineScope
    private var asking: Job? = null

    /** The parts of the songs played lately, by id. */
    private val known = object : LinkedHashMap<String, List<Segment>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Segment>>?) = size > 16
    }

    /** Parts the person wanted back, left in for the rest of this play. */
    private val left = HashSet<Segment>()

    /** When the last skip was: the position takes a moment to follow. */
    private var skippedAt = 0L
    private val again = Runnable { look() }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        this.scope = scope
        player.addListener(this)
        services.partSkips.part = this
        scope.launch { services.playingPrefs.skipParts.collect { main.post { ask() } } }
    }

    override fun detach() {
        main.removeCallbacks(again)
        services.partSkips.part = null
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        left.clear()
        ask()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            look()
        }
    }

    private val on: Boolean get() = services.playingPrefs.skipParts.value

    /** Asks for the playing video's parts, unless they are known. */
    private fun ask() {
        asking?.cancel()
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        if (!on || !item.toTrack().video) return
        if (id in known) return look()
        asking = scope.launch {
            val found = try {
                services.partSkips.client.segments(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "nothing known to skip in $id: ${e.javaClass.simpleName}")
                return@launch
            }
            main.post {
                known[id] = found
                look()
            }
        }
    }

    /** Skips the part playing now, or comes back when the next one begins. */
    private fun look() {
        main.removeCallbacks(again)
        if (!on || !player.isPlaying || services.jam.guest) return
        val item = player.currentMediaItem ?: return
        val segments = known[item.mediaId]?.takeIf { it.isNotEmpty() && item.toTrack().video } ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        val settling = skippedAt + SETTLE_MS - SystemClock.elapsedRealtime()
        if (settling > 0) {
            main.postDelayed(again, settling)
            return
        }
        when (
            val step = PartRules.next(
                // A video playing from its song's download is that recording, as an audio provider's file might be.
                PartRules.trusted(segments, services.audio.none && services.offline.playable(item.mediaId)?.song == null), player.currentPosition / 1000.0, duration / 1000.0,
                player.playbackParameters.speed, left, services.abRepeat.stretch(),
            )
        ) {
            is PartRules.Step.Skip -> {
                skippedAt = SystemClock.elapsedRealtime()
                Log.i(TAG, "skipping ${step.segment.start}-${step.segment.end} s, not music")
                player.seekTo((step.to * 1000).toLong())
                services.partSkips.said.tryEmit(SkippedPart(item.mediaId, step.segment))
                main.postDelayed(again, SETTLE_MS)
            }
            is PartRules.Step.Wait -> main.postDelayed(again, step.ms)
            PartRules.Step.Nothing -> {}
        }
    }

    /** Back to where the part began, in the song before when skipping it ended that one. */
    fun undo(skipped: SkippedPart) {
        if (services.jam.guest) return
        val at = listOf(player.currentMediaItemIndex, player.previousMediaItemIndex)
            .firstOrNull { it in 0 until player.mediaItemCount && player.getMediaItemAt(it).mediaId == skipped.id } ?: return
        // Said first for the song playing, and again after: going back to another one starts a new play.
        left += skipped.segment
        player.seekTo(at, (skipped.segment.start * 1000).toLong())
        left += skipped.segment
    }

    private companion object {
        const val TAG = "aeri"
        const val SETTLE_MS = 1_500L
    }
}
