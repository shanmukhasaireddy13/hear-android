package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The join the playing song is headed for, with the settings as they are. None on a speaker or TV, which plays one song after another. */
@OptIn(UnstableApi::class)
internal fun YtmServices.joinAhead(player: SwapPlayer): SongJoin? {
    if (player.elsewhere != null) return null
    val item = player.currentMediaItem ?: return null
    val index = player.currentMediaItemIndex
    val nextIndex = nextShown(player)
    val next = if (nextIndex < 0) null else player.getMediaItemAt(nextIndex)
    // Talk is not faded, nor a song that starts where it was left.
    if (item.episode || next != null && (next.episode || resume.at(next.mediaId) != null)) return null
    fun side(at: Int, of: MediaItem, durationMs: Long): FadeSide = FadeSide(at, albumOf(of.toTrack()), durationMs, of.origin == Origin.Auto)
    return SongJoin(
        secs = playingPrefs.fadeSecs.value,
        current = side(index, item, player.duration.takeIf { it != C.TIME_UNSET } ?: 0),
        next = next?.let { side(nextIndex, it, it.mediaMetadata.durationMs ?: 0) },
        speed = player.playbackParameters.speed,
        shuffled = player.shuffleModeEnabled,
        repeatOne = player.repeatMode == Player.REPEAT_MODE_ONE,
        stopsAtEnd = player.pauseAtEndOfMediaItems,
        autoplay = queueSettings.autoplay.value,
        jam = jam.active,
        looping = abRepeat.stretch() != null,
    )
}

/** The place in the queue of what plays after the current song, past the hidden ones, or -1. */
@OptIn(UnstableApi::class)
internal fun YtmServices.nextShown(player: SwapPlayer): Int {
    val timeline = player.currentTimeline
    if (timeline.isEmpty) return -1
    val repeat = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    val room = jam.state.value.code
    return SkipRules.past(player.currentMediaItemIndex, player.mediaItemCount, { i ->
        timeline.getNextWindowIndex(i, repeat, player.shuffleModeEnabled).let { if (it == C.INDEX_UNSET) -1 else it }
    }) { hidden.skips(player.getMediaItemAt(it), room) }
}

/** What tells an album from another: its id, or its name when that is all there is. */
private fun albumOf(track: Track): String? = track.album?.let { it.id ?: it.name }

/**
 * Settings › Playback › Between songs › Fade: the end of a song is turned down and the start of
 * the one after it up, with the one player there is. How loud the song is follows from where it
 * is, so pausing and seeking need nothing special; a song started by hand starts at full volume.
 */
@OptIn(UnstableApi::class)
internal class SongFade(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    /** How long the playing song fades in for: it followed another one that faded out. */
    private var fadeIn = 0L

    /** How long it fades out for at its end, as last worked out. */
    private var fadeOut = 0L

    /** The volume is this part's to turn, until another setting is picked. */
    private var mine = false
    private val tick = Runnable { update() }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        val prefs = services.playingPrefs
        scope.launch {
            combine(prefs.between, prefs.fadeSecs, prefs.fadeStyle, services.queueSettings.autoplay, services.jam.state) { _, _, _, _, _ -> }
                .combine(services.abRepeat.state) { _, _ -> }
                .combine(services.sleepTimer.state) { _, _ -> }
                .collect { main.post { update() } }
        }
    }

    override fun detach() {
        main.removeCallbacks(tick)
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        fadeIn = if (mine && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) fadeOut else 0
        fadeOut = 0
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        // Moved by hand, wherever to: what plays there is wanted at once.
        if (reason == Player.DISCONTINUITY_REASON_SEEK) fadeIn = 0
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            update()
        }
    }

    /** Sets the volume for where the song is, and comes back when it next changes: often during a fade, once until the next one. */
    private fun update() {
        main.removeCallbacks(tick)
        val prefs = services.playingPrefs
        if (prefs.between.value != Between.Fade) {
            if (mine) player.gain = 1f
            mine = false
            fadeIn = 0
            fadeOut = 0
            return
        }
        mine = true
        val join = services.joinAhead(player)
        fadeOut = if (join == null) 0 else Fades.length(join)
        if (join != null && join.jam) fadeIn = 0
        val at = player.currentPosition
        val duration = join?.current?.durationMs ?: 0
        player.gain = Fades.alone(prefs.fadeStyle.value, at, duration, fadeIn, fadeOut)
        if (!player.isPlaying) return
        val untilOut = if (fadeOut > 0) duration - fadeOut - at else Long.MAX_VALUE
        when {
            at < fadeIn || untilOut <= 0 -> main.postDelayed(tick, STEP_MS)
            untilOut != Long.MAX_VALUE -> main.postDelayed(tick, (untilOut / player.playbackParameters.speed).toLong().coerceAtLeast(STEP_MS))
        }
    }

    private companion object {
        const val STEP_MS = 40L
    }
}
