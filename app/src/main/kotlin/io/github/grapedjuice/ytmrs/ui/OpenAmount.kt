package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

/**
 * How far something is open, 0 to 1, moved by a finger ([follow]) and by a glide to one of its ends
 * ([settle]), one at a time: whoever comes last takes it from where it is and stops the other.
 *
 * A finger's place is written as it comes in, so none waits for a coroutine or comes out of order.
 * A glide slows down into its end and stops there. It starts as fast as the finger went, but never
 * so fast that it would get past an end and come back (see [glideSpeed]).
 */
@Stable
class OpenAmount internal constructor(private val scope: CoroutineScope) {
    private var amount by mutableFloatStateOf(0f)
    private var goal by mutableFloatStateOf(0f)
    private var glide by mutableStateOf<Job?>(null)

    val value: Float get() = amount

    /** The end it is at or on its way to. A finger doesn't change it before it lets go. */
    val targetValue: Float get() = goal

    /** On its way by itself, with no finger on it. */
    val isRunning: Boolean get() = glide != null

    /** Puts it at the end [to], at once. */
    fun snapTo(to: Float) {
        grab()
        goal = to.coerceIn(0f, 1f)
        amount = goal
    }

    /** Holds it where it is. */
    internal fun grab() {
        glide?.cancel()
        glide = null
    }

    /** A finger has it at [to]. */
    internal fun follow(to: Float) {
        grab()
        amount = to.coerceIn(0f, 1f)
    }

    /** Lets it glide to the end [to], from [speed] (a second) on, as quick as [pace] says (see [glideAt]); [landed] once it is there. */
    internal fun settle(to: Float, speed: Float, pace: Float, landed: suspend () -> Unit = {}) {
        grab()
        goal = to
        val from = amount
        val v = glideSpeed(from, speed, pace)
        // Counted from the finger's last touch, not from the first frame after it: nothing stands still in between.
        var last = System.nanoTime()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val slower = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            var t = 0f
            var there = slower <= 0f
            while (!there) {
                withFrameNanos { now ->
                    // A frame that took long doesn't make it jump.
                    t += ((now - last) / 1e9f).coerceIn(0f, LONGEST_STEP) / slower
                    last = now
                    val at = glideAt(from, v, to, pace, t)
                    there = abs(at - to) < LANDED
                    if (!there) amount = at.coerceIn(0f, 1f)
                }
            }
            amount = to
            glide = null
            landed()
        }
        glide = job
        job.start()
    }
}

/** The stiffness of the spring that opens and closes Now Playing. */
internal const val NP_STIFFNESS = 380f

/** Closer to its end than this (about a pixel of a screen) a glide is over. */
private const val LANDED = 0.0005f

/** One frame moves a glide on by this many seconds at most. */
private const val LONGEST_STEP = 0.032f

/** The fastest a finger may send it off, in ways from end to end a second. */
private const val FASTEST = 12f

/**
 * Where a glide [from] one place [to] another is after [t] seconds: a spring that is damped just
 * enough never to swing ("critically"). [pace] is the square root of its stiffness.
 */
internal fun glideAt(from: Float, speed: Float, to: Float, pace: Float, t: Float): Float {
    val off = from - to
    return to + (off + (speed + pace * off) * t) * exp(-pace * t)
}

/**
 * [speed] as a glide [from] a place in 0 to 1 may have it, to whichever end it goes. Such a spring
 * crosses its end only when it starts toward it faster than [pace] times the way that is left. Held
 * under that for both ends it stays between them: there is nothing to bounce back from.
 */
internal fun glideSpeed(from: Float, speed: Float, pace: Float): Float {
    if (!speed.isFinite()) return 0f
    return speed.coerceIn(-FASTEST, FASTEST).coerceIn(-pace * from, pace * (1f - from))
}
