package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.Player
import kotlin.math.sqrt

/**
 * Settings › Playback › Fade when pausing: the music is turned down over a fifth of a second
 * before it pauses, and up again over the same time when it plays. Off, it stops and starts
 * right away. It owns the player's volume: the song's normalized gain ([setBase]) times the
 * fade's own factor, so the two never undo each other. The sleep timer's slow fade ([dim]) is a
 * third factor of its own.
 *
 * Everything runs on the main thread (the handler's looper).
 */
class PauseFader(
    private val player: Player,
    private val main: Handler,
    private val enabled: () -> Boolean,
    private val now: () -> Long = SystemClock::uptimeMillis,
    /** Told of each pause somebody asked for, also when nothing plays: something may be about to start again by itself. */
    private val onPause: () -> Unit = {},
) {
    /** The song's normalized volume. */
    var base = 1f
        private set

    /** How far the fades have turned it down, 1 for not at all. */
    val factor: Float get() = pausing * dimmed

    /** This fade's part of [factor], and the sleep timer's. */
    private var pausing = 1f
    private var dimmed = 1f
    private var ramp: Ramp? = null
    private var dim: Dim? = null

    private class Ramp(val from: Float, val to: Float, val startedAt: Long, var onDone: () -> Unit)
    private class Dim(val from: Float, val to: Float, val startedAt: Long, val ms: Long)

    private val step = object : Runnable {
        override fun run() {
            val r = ramp ?: return
            val t = now() - r.startedAt
            pausing = factorAt(r.from, r.to, t, FADE_MS)
            apply()
            if (t >= FADE_MS) {
                ramp = null
                if (BuildConfig.DEBUG) android.util.Log.d("aeri", "fade to ${r.to} done, volume ${player.volume}")
                r.onDone()
            } else {
                main.postDelayed(this, STEP_MS)
            }
        }
    }

    private val dimStep = object : Runnable {
        override fun run() {
            val d = dim ?: return
            val t = now() - d.startedAt
            dimmed = dimAt(d.from, d.to, t, d.ms)
            apply()
            if (t >= d.ms) dim = null else main.postDelayed(this, DIM_STEP_MS)
        }
    }

    /** Turns the music that plays down to nothing over [ms], for the sleep timer to pause it then. Any pause ends it. */
    fun dim(ms: Long) {
        if (player.playWhenReady) dimTo(0f, ms)
    }

    /** Back up from [dim]: the sleep timer was changed. */
    fun undim() {
        if (dimmed != 1f || dim != null) dimTo(1f, UNDIM_MS)
    }

    private fun dimTo(to: Float, ms: Long) {
        main.removeCallbacks(dimStep)
        dim = Dim(dimmed, to, now(), ms)
        dimStep.run()
    }

    /** Paused: the next play is as loud as ever. */
    private fun dropDim() {
        main.removeCallbacks(dimStep)
        dim = null
        dimmed = 1f
    }

    /** The player is going away. */
    fun release() {
        main.removeCallbacks(step)
        main.removeCallbacks(dimStep)
    }

    /** The song's own volume for normalization. */
    fun setBase(gain: Float) {
        base = gain
        apply()
    }

    private fun apply() {
        player.volume = base * factor
    }

    private fun startRamp(to: Float, onDone: () -> Unit) {
        main.removeCallbacks(step)
        ramp = Ramp(pausing, to, now(), onDone)
        step.run()
    }

    /** Pauses with [pause] (the real pause), after turning the music down when it plays and fading is on. */
    fun pause(pause: () -> Unit) {
        if (!enabled() || !player.playWhenReady) {
            cancelRamp()
            onPause()
            pause()
            dropDim()
            apply()
            return
        }
        // Already on its way down: this one comes with it, as it can do more than pause (close the player, take the music elsewhere).
        val down = ramp?.takeIf { it.to == 0f }
        if (down != null) {
            val first = down.onDone
            down.onDone = {
                first()
                pause()
            }
            return
        }
        startRamp(0f) {
            onPause()
            pause()
            // Back to full while paused: the next play starts from silence and turns up.
            pausing = 1f
            dropDim()
            apply()
            if (BuildConfig.DEBUG) android.util.Log.d("aeri", "paused, volume back to ${player.volume}")
        }
    }

    /** Plays with [play] (the real play), turning the music up from silence when fading is on. */
    fun play(play: () -> Unit) {
        val fading = ramp?.to == 0f
        if (!enabled() || (player.playWhenReady && !fading)) {
            cancelRamp()
            play()
            return
        }
        if (!fading) {
            // Starting from a stop: from silence.
            pausing = 0f
            apply()
        }
        play()
        startRamp(1f) {}
    }

    private fun cancelRamp() {
        main.removeCallbacks(step)
        ramp = null
        pausing = 1f
        apply()
    }

    companion object {
        const val FADE_MS = 200L
        private const val STEP_MS = 16L
        private const val DIM_STEP_MS = 50L
        private const val UNDIM_MS = 500L

        /** The fade's factor [elapsedMs] into a ramp of [durationMs] from [from] to [to]: a straight line. */
        fun factorAt(from: Float, to: Float, elapsedMs: Long, durationMs: Long): Float {
            if (durationMs <= 0 || elapsedMs >= durationMs) return to
            if (elapsedMs <= 0) return from
            return from + (to - from) * (elapsedMs.toFloat() / durationMs)
        }

        /** The same for the slow fade: squared, so it goes down evenly to the ear and not all at the end. */
        fun dimAt(from: Float, to: Float, elapsedMs: Long, durationMs: Long): Float {
            val root = factorAt(sqrt(from), sqrt(to), elapsedMs, durationMs)
            return root * root
        }
    }
}
