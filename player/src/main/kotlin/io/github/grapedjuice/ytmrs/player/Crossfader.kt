package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** What to do about the coming crossfade, for the moment it is asked. Times are in milliseconds. */
internal object CrossfadePlan {
    /** The next song is made ready this long before it is to come in. */
    const val READY_AHEAD_MS = 10_000L

    /** With less than this left of the song a fade is no use: it is left to end by itself. */
    const val TOO_LATE_MS = 1_000L

    sealed interface Step {
        /** No crossfade here: nothing is kept ready. */
        data object None : Step

        /** Nothing yet: look again in [ms]. */
        data class Wait(val ms: Long) : Step

        /** The next song has to be ready by the time it comes in: look again in [ms]. */
        data class Prepare(val ms: Long) : Step

        /** Now, over [length] of the song's own time. */
        data class Start(val length: Long) : Step
    }

    /** A fade of [length] at the end of a song [duration] long, heard at [at], playing at [speed]. The lengths are the song's own time, the waits real time. */
    fun step(length: Long, at: Long, duration: Long, speed: Float): Step {
        val left = duration - at
        if (length <= 0 || left <= TOO_LATE_MS) return Step.None
        val until = ((left - length) / speed.coerceAtLeast(0.1f)).toLong()
        return when {
            until <= 0 -> Step.Start(minOf(length, left - END_MARGIN_MS))
            until <= READY_AHEAD_MS -> Step.Prepare(until)
            else -> Step.Wait(until - READY_AHEAD_MS)
        }
    }

    /** The song going out is silent this much before its very end, which could come a little early. */
    const val END_MARGIN_MS = 100L
}

/**
 * Settings › Playback › Between songs › Crossfade: the next song comes up while the last one
 * goes down. A second player gets the queue and loads the next song shortly before it is due;
 * when it is, the two trade places ([SwapPlayer.swap]): from then on the new song is the one
 * playing for everyone (the notification, history, the jam), and the old one is only a tail
 * that this part turns down and stops.
 *
 * When anything gets in the way (the next song isn't ready in time, the queue changes, a jam
 * starts) there is no fade and the song that plays goes on into the next one by itself.
 * Seeking or picking another song during a fade ends it quickly. When the music goes to a speaker
 * or TV the phone falls silent: a fade ends there and then, and the second player goes.
 */
@OptIn(UnstableApi::class)
internal class Crossfader(
    private val services: YtmServices,
    private val main: Handler,
    private val fader: PauseFader,
    private val make: () -> ExoPlayer,
) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer

    /** The second player, when it has nothing to do. */
    private var spare: ExoPlayer? = null

    /** The second player with the next song loading. */
    private var incoming: Incoming? = null

    /** A crossfade going on. */
    private var fade: Fade? = null

    /** Counts the queue's changes: what was made ready for an older one is of no use. */
    private var queueVersion = 0

    /** The join (queue version and place) whose next song would not load: it goes without a fade. */
    private var gaveUpOn: Pair<Int, Int>? = null

    /** A swap of our own is about to be told as a jump and a song change: neither is someone skipping. */
    private var ownJump = false
    private var ownChange = false

    private val look = Runnable { plan() }
    private val turn = Runnable { step() }
    private val again = Runnable { follow() }

    private class Incoming(val player: ExoPlayer, val version: Int, val index: Int)

    private class Fade(
        val tail: ExoPlayer,
        /** The tail's own volume, as it was normalized. */
        val base: Float,
        /** Where in the tail's song the fade began, and how much of the song it takes; the start moves on while the new song loads. */
        var from: Long,
        var length: Long,
        /** Skipped to, the new song may still be loading: the tail plays on until it is there, or this time comes. */
        var waitUntil: Long,
    ) {
        /** How loud the two are now, before anything else that turns them down. */
        var out = 1f
        var into = 0f

        /** Ended early: when, and how loud each was then. */
        var cutAt = 0L
        var cutOut = 0f
        var cutInto = 0f
    }

    private val tailListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) return
            // Stopped by anything but its end or this part, it would leave the new song as quiet as it was
            // then: a moment later it goes on if the player does.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) finish() else main.post(again)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finish()
        }

        override fun onPlayerError(error: PlaybackException) = finish()
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        player.onSkip = ::skip
        val prefs = services.playingPrefs
        scope.launch {
            combine(prefs.between, prefs.fadeSecs, prefs.fadeStyle, services.queueSettings.autoplay, services.jam.state) { _, _, _, _, _ -> }
                .combine(services.abRepeat.state) { _, _ -> }
                .combine(services.hidden.state) { _, _ -> }
                .combine(services.casting.state) { _, _ -> }
                .combine(services.sleepTimer.state) { _, _ -> }
                .collect { main.post { settingsChanged() } }
        }
    }

    override fun detach() {
        player.onSkip = null
        player.removeListener(this)
        finish()
        drop()
        main.removeCallbacks(look)
        spare?.release()
        spare = null
    }

    private val on: Boolean get() = services.playingPrefs.between.value == Between.Crossfade && !services.jam.active && !services.casting.active

    private fun settingsChanged() {
        if (!on) {
            cut()
            drop()
            // Switched off, there is no use for a second player.
            if (services.playingPrefs.between.value != Between.Crossfade && fade == null) letGo()
        }
        plan()
    }

    private fun letGo() {
        spare?.release()
        spare = null
    }

    // ------------------------------------------------------------------ what the player tells

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) queueVersion++
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        queueVersion++
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (ownJump) {
            ownJump = false
            return
        }
        if (reason == Player.DISCONTINUITY_REASON_SEEK) cut()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (ownChange) {
            ownChange = false
            return
        }
        cut()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (this.player.elsewhere != null) {
            // Nothing here may be heard any more, not even the end of the old song.
            finish()
            drop()
            letGo()
            return
        }
        if (fade != null && events.containsAny(
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
            )
        ) {
            follow()
        }
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            )
        ) {
            // Not from inside the player's own telling: a swap there would tell of itself in the middle of it.
            main.removeCallbacks(look)
            main.post(look)
        }
    }

    // ------------------------------------------------------------------ before the fade

    /** Looks at what is ahead: readies the next song in time, starts the fade when it is due, and comes back when there is more to do. */
    private fun plan() {
        main.removeCallbacks(look)
        if (fade != null) return
        val join = if (on) services.joinAhead(player) else null
        if (join == null) return drop()
        // Paused, what is ready stays so, but nothing is due.
        if (!player.isPlaying) return
        val length = if (gaveUpOn == Pair(queueVersion, join.current.index)) 0L else Fades.length(join)
        when (val step = CrossfadePlan.step(length, player.currentPosition, join.current.durationMs, join.speed)) {
            CrossfadePlan.Step.None -> drop()
            is CrossfadePlan.Step.Wait -> {
                drop()
                main.postDelayed(look, step.ms)
            }
            is CrossfadePlan.Step.Prepare -> {
                ready(join.next!!.index)
                main.postDelayed(look, step.ms.coerceAtLeast(STEP_MS))
            }
            is CrossfadePlan.Step.Start -> {
                val next = ready(join.next!!.index)
                when {
                    next.playerError != null -> {
                        // The song that plays goes on into it by itself, and deals with whatever is wrong.
                        Log.w(TAG, "no crossfade: the next song would not load")
                        gaveUpOn = queueVersion to join.current.index
                        drop()
                    }
                    next.playbackState == Player.STATE_READY -> begin(next, step.length, skipped = false)
                    else -> main.postDelayed(look, AGAIN_MS)
                }
            }
        }
    }

    /** The second player with the queue as it is, loading the song at [index]. */
    private fun ready(index: Int): ExoPlayer {
        incoming?.takeIf { it.version == queueVersion && it.index == index }?.let { return it.player }
        drop()
        val next = spare ?: make()
        spare = null
        next.volume = 0f
        next.playWhenReady = false
        next.setAudioSessionId(player.audioSessionId)
        next.repeatMode = player.repeatMode
        next.shuffleModeEnabled = player.shuffleModeEnabled
        next.playbackParameters = player.playbackParameters
        next.skipSilenceEnabled = player.skipSilenceEnabled
        next.setMediaItems((0 until player.mediaItemCount).map(player::getMediaItemAt), index, 0)
        next.setShuffleOrder(player.shuffleOrder)
        next.prepare()
        incoming = Incoming(next, queueVersion, index)
        return next
    }

    /** What was made ready is not needed after all. */
    private fun drop() {
        val p = incoming?.player ?: return
        incoming = null
        rest(p)
    }

    private fun rest(p: ExoPlayer) {
        p.stop()
        p.clearMediaItems()
        p.volume = 0f
        spare?.release()
        spare = p
    }

    // ------------------------------------------------------------------ the fade

    /** Skipping ahead, with "Crossfade when skipping" on: true when the next song comes in with a fade. */
    private fun skip(): Boolean {
        if (!on || !services.playingPrefs.fadeSkips.value || fade != null || !player.isPlaying) return false
        val index = services.nextShown(player)
        if (index < 0 || index == player.currentMediaItemIndex) return false
        val left = player.duration.takeIf { it != C.TIME_UNSET }?.minus(player.currentPosition) ?: return false
        val length = minOf(Fades.lengthMs(services.playingPrefs.fadeSecs.value, player.playbackParameters.speed), left - CrossfadePlan.TOO_LATE_MS)
        if (length < CrossfadePlan.TOO_LATE_MS) return false
        begin(ready(index), length, skipped = true)
        return true
    }

    private fun begin(next: ExoPlayer, length: Long, skipped: Boolean) {
        main.removeCallbacks(look)
        incoming = null
        val base = fader.base
        ownJump = true
        ownChange = true
        val tail = player.swap(next, skipped, gain = 0f)
        fade = Fade(tail, base, tail.currentPosition, length, if (skipped) SystemClock.elapsedRealtime() + LOAD_MS else 0)
        tail.addListener(tailListener)
        if (BuildConfig.DEBUG) Log.d(TAG, "crossfading over $length ms${if (skipped) ", skipped" else ""}")
        follow()
        step()
    }

    /** The tail plays when the player does, at the speed it had: the new song can have one of its own. */
    private fun follow() {
        val f = fade ?: return
        if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) return finish()
        val plays = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        // Cut short and paused, there is nothing left to turn down.
        if (!plays && f.cutAt != 0L) return finish()
        if (f.tail.playWhenReady != plays) f.tail.playWhenReady = plays
        main.removeCallbacks(turn)
        if (plays) main.post(turn)
    }

    /** Sets how loud the two are for how far the fade is, again and again until it is done. */
    private fun step() {
        main.removeCallbacks(turn)
        val f = fade ?: return
        val now = SystemClock.elapsedRealtime()
        if (f.cutAt != 0L) {
            val t = ((now - f.cutAt).toFloat() / CUT_MS).coerceIn(0f, 1f)
            f.out = f.cutOut * (1f - t)
            f.into = f.cutInto + (1f - f.cutInto) * t
            if (t >= 1f) return finish()
        } else {
            val at = f.tail.currentPosition
            if (f.waitUntil != 0L) {
                // The new song is there, or takes too long: from here on the old one goes.
                if (player.isPlaying || now >= f.waitUntil) f.waitUntil = 0
                f.from = at
                f.length = minOf(f.length, f.tail.duration - at - CrossfadePlan.END_MARGIN_MS).coerceAtLeast(1)
            }
            val x = ((at - f.from).toFloat() / f.length).coerceIn(0f, 1f)
            val style = services.playingPrefs.fadeStyle.value
            f.out = Fades.curve(style, 1f - x)
            f.into = Fades.curve(style, x)
            if (x >= 1f) return finish()
        }
        f.tail.volume = (f.base * fader.factor * f.out).coerceIn(0f, 1f)
        player.gain = f.into
        if (f.tail.playWhenReady) main.postDelayed(turn, STEP_MS)
    }

    /** Ends a fade early, over a moment so it doesn't click: the person went somewhere else. */
    private fun cut() {
        val f = fade ?: return
        if (f.cutAt != 0L) return
        f.cutAt = SystemClock.elapsedRealtime()
        f.cutOut = f.out
        f.cutInto = f.into
        if (!f.tail.playWhenReady) finish() else step()
    }

    /** The old song is gone: the player that had it waits for the next fade. */
    private fun finish() {
        val f = fade ?: return
        fade = null
        main.removeCallbacks(turn)
        f.tail.removeListener(tailListener)
        player.gain = 1f
        rest(f.tail)
        if (services.playingPrefs.between.value != Between.Crossfade) letGo()
        main.removeCallbacks(look)
        main.post(look)
    }

    private companion object {
        const val TAG = "aeri"

        /** Between two turns of the volume. */
        const val STEP_MS = 25L

        /** Until the next look at a song that is due but not ready. */
        const val AGAIN_MS = 100L

        /** How long a song skipped from plays on while the new one loads. */
        const val LOAD_MS = 4_000L

        /** How long a fade ended early takes to go. */
        const val CUT_MS = 150L
    }
}
