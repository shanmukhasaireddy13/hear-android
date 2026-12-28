package io.github.grapedjuice.ytmrs.ui

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

/** A finger that lifts with the page past this much of the width sends it off at once. */
internal const val COMMIT = 0.35f

/** No new place for this long (ns) while moving: the finger has lifted. */
internal const val RELEASED_NS = 24_000_000L

/** No new place for this long (ns) when the gesture ends: the finger was held still. */
internal const val HELD_NS = 150_000_000L

/** The gesture's progress has grown enough to tell whether the finger's place goes along with it. */
private const val TOLD = 0.01f

/** The same, before the side the gesture came from is taken for the wrong one. */
private const val TURNED = 0.03f

/** The finger goes at least this much of the way its progress says; a place that does less is not one in px. */
private const val PLAUSIBLE = 0.5f

/** The first event is this far already: there was no following it up to here. */
private const val LATE_START = 0.15f

/** The progress says all of 1 at this travel (dp) at most, however wide the screen is. */
internal const val FULL_DP = 412f

/**
 * One back, from its first event to its end, as what the page should do. The page follows the
 * finger one to one. Not every phone says where the finger is: the place can be missing (NaN, as
 * for the Back button from Android 16 on), never change, be in other units or start with an old
 * one. So the place is held against the gesture's own progress all along, and when it does not go
 * along with it the page follows the progress, on from where it is. With neither the page stays
 * until Back happens. Once the system says Back happened the page always goes, from where it is:
 * the system has weighed the finger's travel already, and only its "called off" keeps the page.
 * Places and speeds are in widths of the page.
 */
internal class BackSwipe {
    sealed interface Move {
        data object None : Move

        /** The page is at [x]; [eased] there when it goes by the progress, whose events can be far apart. */
        data class Follow(val x: Float, val eased: Boolean = false) : Move

        /** The finger lifted: the page goes on at [speed], without waiting for the system's word. */
        data class Coast(val speed: Float) : Move
    }

    sealed interface End {
        /** Nothing moved the page: the plain slide. */
        data object Slide : End

        /** From where it was let go, at [speed]. */
        data class Release(val speed: Float) : End

        /** On its way off already. */
        data object Coasting : End
    }

    /** What the page goes by: nothing usable yet, the finger's place, or the gesture's progress. */
    enum class By { Nothing, Finger, Progress }

    /** A gesture is on, and the page is its. */
    var following = false
        private set
    var by = By.Nothing
        private set

    /** Where the gesture began, as its first event says (NaN: it does not). */
    private var origin = Float.NaN

    /** A page change ran while this gesture did: it is followed from its middle. */
    private var late = false
    private var fromRight = false

    /** The finger's place the travel counts from, the progress then, and where the page was. */
    private var start = Float.NaN
    private var startProgress = 0f
    private var base = 0f

    /** The same for a page that goes by the progress. */
    private var zero = 0f
    private var zeroAt = 0f
    private var at = 0f
    private var lastX = Float.NaN

    /** The last progress, and the one when the finger last moved. */
    private var lastProgress = Float.NaN
    private var movedProgress = 0f

    /** The finger's place went along with the progress; or it did not, and is left alone from then on. */
    private var trusted = false
    private var refused = false
    private var lastChange = 0L
    private var coasting = false

    /** The finger's last places (time in ns, travel in widths), for its speed when let go. */
    private val samples = ArrayDeque<Pair<Long, Float>>()

    /** Forgets the last one. */
    fun reset() {
        following = false
        by = By.Nothing
        origin = Float.NaN
        late = false
        start = Float.NaN
        at = 0f
        lastX = Float.NaN
        lastProgress = Float.NaN
        trusted = false
        refused = false
        coasting = false
        samples.clear()
    }

    /** A gesture starts, at [touchX] if that says anything. */
    fun begin(touchX: Float, edge: Int) {
        reset()
        origin = place(touchX, edge)
    }

    /** [touchX] when it can be a place. 0 is one only at the left edge: elsewhere it stands for none. */
    private fun place(touchX: Float, edge: Int): Float =
        if (!touchX.isFinite() || (touchX == 0f && edge != BackEventCompat.EDGE_LEFT)) Float.NaN else touchX

    /**
     * An event at [touchX] (px) and at [progress] (0 to 1) of the gesture, at time [now] (ns).
     * [page] is where the page is now: it may still be springing back from a gesture called off.
     * While [busy] (a page change is running) the finger moves nothing; it is followed from where
     * it is once that is over. [fling] is the speed that counts as thrown; with [coasts] off the
     * page waits for the system's word. [reach] is the travel (widths) the whole progress is for.
     */
    fun move(
        touchX: Float, progress: Float, edge: Int, now: Long, width: Float, page: Float, fling: Float,
        busy: Boolean, coasts: Boolean, reach: Float = 1f,
    ): Move {
        if (busy) {
            reset()
            late = true
            return Move.None
        }
        val x = place(touchX, edge)
        val p = if (progress.isFinite()) progress else lastProgress
        val grows = p.isFinite() && (!lastProgress.isFinite() || p > lastProgress)
        val first = !following
        if (first) {
            following = true
            base = page
            at = page
            lastChange = now
            // The progress is 0 where a gesture starts, unless it is joined in its middle.
            zero = if (late && p.isFinite()) p else 0f
            zeroAt = page
            movedProgress = zero
            fromRight = when (edge) {
                BackEventCompat.EDGE_LEFT -> false
                BackEventCompat.EDGE_RIGHT -> true
                // Not told: the side the finger is on.
                else -> x > width / 2
            }
            samples.addLast(now to at)
        }
        if (p.isFinite()) lastProgress = p
        if (first && !late && p > LATE_START) return byProgress(p, now)

        if (x.isFinite() && !refused) {
            if (by != By.Finger) {
                // Its first place: on from where the page is, whatever moved it there.
                by = By.Finger
                anchor(x, p)
                // Too far from where the gesture is said to begin: one of the two is an old place.
                if (abs(x - origin) > 0.3f * width) origin = Float.NaN
                return judge(x, p, grows, true, width, reach, now) ?: Move.Follow(at)
            }
            if (x != lastX) {
                val step = (if (fromRight) lastX - x else x - lastX) / width
                // The first place was an old one, or none: the travel counts from here.
                if (lastX == start && !trusted && stale(step, width)) {
                    anchor(x, p)
                    return Move.Follow(at)
                }
                lastX = x
                if (p.isFinite()) movedProgress = p
                // Still down after all: back under the finger.
                coasting = false
                return judge(x, p, grows, true, width, reach, now) ?: follow(base + travel(x, start, width), now)
            }
            judge(x, p, grows, false, width, reach, now)?.let { return it }
        } else if (p.isFinite() && (by != By.Finger || p - movedProgress >= TURNED)) {
            // No place at all, or lost on the way.
            return byProgress(p, now)
        }
        if (by != By.Finger) {
            // Nothing to go by, but a page springing back is caught where it is.
            return if (first && page > 0f) Move.Follow(at) else Move.None
        }
        // The system goes on sending events for a while (about 80 ms) after the finger lifts, before
        // it says the gesture went through; a finger held still sends none. So the same place sent
        // again means it has lifted: a page flung fast, or let go past COMMIT and not moving back
        // (the system would call that off), goes on at its speed now rather than standing still
        // until the word comes. Called off after all, it springs back from there.
        if (!coasting && coasts && now - lastChange > RELEASED_NS) {
            val v = speed()
            if (v > fling || (at > COMMIT && v > -fling / 4)) {
                coasting = true
                return Move.Coast(v)
            }
        }
        return Move.None
    }

    private fun anchor(x: Float, p: Float) {
        start = x
        lastX = x
        base = at
        startProgress = if (p.isFinite()) p else 0f
        movedProgress = startProgress
    }

    /** How far [x] is from [from], toward the inside of the screen. */
    private fun travel(x: Float, from: Float, width: Float): Float = (if (fromRight) from - x else x - from) / width

    /** The first move of the finger, [step] widths at once, cannot be one from where it was said to be. */
    private fun stale(step: Float, width: Float): Boolean {
        val sure = origin.isFinite() && abs(origin - start) < width / 10
        return step < -0.1f || step > (if (sure) 0.6f else 0.3f)
    }

    /** Whether the finger at [x] is not where a gesture at [p] has it. */
    private fun wrong(x: Float, p: Float, grows: Boolean, moved: Boolean, width: Float, reach: Float): Boolean {
        if (!grows) return false
        val grown = p - startProgress
        // All of the gesture: Android's own progress can lag behind the finger, but never leads it.
        val whole = if (origin.isFinite()) travel(x, origin, width) else Float.NaN
        if (whole >= PLAUSIBLE * p * reach || (grown >= TOLD && travel(x, start, width) >= PLAUSIBLE * grown * reach)) {
            if (p >= TOLD) trusted = true
            return false
        }
        // An old place to start from says nothing either way.
        return if (grown < TOLD) !late && p >= TURNED && whole > -0.1f else !trusted || !moved
    }

    /** What to do instead of following the finger to [x]; null when that is right. */
    private fun judge(x: Float, p: Float, grows: Boolean, moved: Boolean, width: Float, reach: Float, now: Long): Move? {
        val t = travel(x, start, width)
        // Out of the screen with a progress that tells nothing: it came from the other side.
        val grown = if (p.isFinite()) p - startProgress else 0f
        if (!trusted && t < -0.1f && grown == 0f) return turn(x, width, now)
        if (!wrong(x, p, grows, moved, width, reach)) return null
        if (!trusted && t < 0f && -t >= PLAUSIBLE * grown * reach) return if (grown >= TURNED) turn(x, width, now) else Move.None
        refused = true
        return byProgress(p, now)
    }

    /** The finger came from the other side than was said. */
    private fun turn(x: Float, width: Float, now: Long): Move {
        fromRight = !fromRight
        trusted = true
        return follow(base + travel(x, start, width), now)
    }

    /** On by the progress, from where the page is. */
    private fun byProgress(p: Float, now: Long): Move {
        if (by != By.Progress) {
            by = By.Progress
            coasting = false
            // Never back to where the progress is: on from here.
            if (trusted || zeroAt + p - zero < at) {
                zero = p
                zeroAt = at
            }
        }
        val to = (zeroAt + p - zero).coerceIn(0f, 1f)
        return if (to == at && (samples.size > 1 || at == 0f)) Move.None else follow(to, now, eased = true)
    }

    private fun follow(to: Float, now: Long, eased: Boolean = false): Move {
        lastChange = now
        at = to.coerceIn(0f, 1f)
        samples.addLast(now to at)
        while (samples.size > 2 && now - samples.first().first > 100_000_000L) samples.removeFirst()
        return Move.Follow(at, eased)
    }

    /** The system says Back happened: the page goes, however little it was moved. */
    fun finish(now: Long): End {
        val end = when {
            !following || at <= 0f -> End.Slide
            coasting -> End.Coasting
            // Held still before letting go: no speed.
            now - lastChange > HELD_NS -> End.Release(0f)
            else -> End.Release(speed().coerceAtLeast(0f))
        }
        reset()
        return end
    }

    /** The system called it off; true when the page was the gesture's, which then springs back. */
    fun cancel(): Boolean = following.also { reset() }

    /** How fast the finger was moving (widths a second, toward the inside) over its last 100 ms. */
    private fun speed(): Float {
        if (samples.size < 2) return 0f
        val (t0, p0) = samples.first()
        val (t1, p1) = samples.last()
        val dt = (t1 - t0) / 1e9f
        return if (dt <= 0f) 0f else (p1 - p0) / dt
    }
}

/**
 * How open a back gesture leaves the Lyrics screen, 1 to 0.6: by the gesture's [progress], or by
 * the [finger] on phones that do not tell it. Null when the event says nothing.
 */
internal fun lyricsOpenness(progress: Float, finger: BackSwipe.Move): Float? {
    val to = if (progress > 0f) progress else (finger as? BackSwipe.Move.Follow)?.x ?: return null
    return 1f - 0.4f * to.coerceIn(0f, 1f)
}

/** What a [BackHandling] gets: events while a gesture (or a held button) runs, then one of the ends. */
internal interface BackEvents {
    fun started(e: BackEventCompat) {}
    fun moved(e: BackEventCompat) {}
    fun finished()
    fun cancelled() {}
}

/**
 * Takes Back while [enabled]. Unlike Compose's own handler for the gesture it calls [events] at
 * once, not from a coroutine that the next press would cancel: presses that arrive together on a
 * busy main thread each count.
 */
@Composable
internal fun BackHandling(enabled: Boolean, events: BackEvents) {
    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current) { "No back dispatcher" }.onBackPressedDispatcher
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(events)
    val callback = remember {
        object : OnBackPressedCallback(enabled) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) = current.started(backEvent)
            override fun handleOnBackProgressed(backEvent: BackEventCompat) = current.moved(backEvent)
            override fun handleOnBackPressed() = current.finished()
            override fun handleOnBackCancelled() = current.cancelled()
        }
    }
    SideEffect { callback.isEnabled = enabled }
    DisposableEffect(dispatcher, owner) {
        dispatcher.addCallback(owner, callback)
        onDispose { callback.remove() }
    }
}
