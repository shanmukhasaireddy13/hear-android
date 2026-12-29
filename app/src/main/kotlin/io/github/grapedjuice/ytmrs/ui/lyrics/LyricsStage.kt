package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import io.github.grapedjuice.ytmrs.ui.Follow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** How long before something starts to change frames are asked for again, in seconds. */
private const val EARLY = 0.02

/** The longest and the shortest wait before looking at the song's place again, in seconds. */
private const val LONG_WAIT = 1.0
private const val SHORT_WAIT = 0.008

/** Lines being sung are drawn anew after this long without a frame, in seconds: a whole word can have gone by. */
private const val GAP = 0.25

/** No frame is asked for this long before one is due, in seconds: about half a frame of a 60 Hz screen. */
private const val AHEAD = 0.0075

/** The player tells of a jump at most this long after its place shows it, in seconds. */
private const val TOLD_LATE = 1.0

/** How soon the next frame is due. */
private enum class Pace {
    /** At the screen's own rate: something moves. */
    Full,

    /** Only words light up. */
    Words,

    /** Not before something happens. */
    Rest,
}

/**
 * Where every line is and how it stands, frame by frame. There is one loop ([run]) for all of them, which asks for
 * frames only while something changes and sleeps in between. The page goes by the [reader], who can move it by hand;
 * it follows the song again [resume] seconds after that.
 */
@Stable
internal class LyricsStage(private val reader: Follow, resume: Double = LyricSeconds.RESUME) {
    /** A line, or the credits: its place and its state, and what was last drawn of it. */
    private class Block {
        val offset = mutableFloatStateOf(0f)
        val scale = mutableFloatStateOf(LyricShare.REST_SCALE)
        val tick = mutableIntStateOf(0)
        val light = LineLight()

        /** The texts under it. */
        var roman: String? = null
        var translation: String? = null

        /** In view or nearly. */
        var near = false

        /** It changed by itself in the last frame. */
        var busy = false

        /** It isn't drawn as it stands now. */
        var stale = true

        /** Takes the texts of [line]; a new one still has to come in. */
        fun wear(line: LaidLine) {
            val r = line.roman?.let(::pillText)
            if (r != roman) {
                roman = r
                light.roman = if (r == null) 1f else 0f
            }
            val t = line.translation?.let { it.body.layout.text.toString() }
            if (t != translation) {
                translation = t
                light.translation = if (t == null) 1f else 0f
            }
            stale = true
        }

        /** Brings its texts in while it is seen at [now]; [born] is what texts were first seen when. Whether one is still on its way. */
        fun comeIn(now: Double, born: Born): Boolean {
            if (light.roman < 1f) {
                light.roman = decoIn(now - born.roman.since(roman, now))
                stale = true
            }
            if (light.translation < 1f) {
                light.translation = decoIn(now - born.translation.since(translation, now))
                stale = true
            }
            return light.roman < 1f || light.translation < 1f
        }

        /** Not sung, as if it never was. */
        fun darken() {
            light.selected = false
            light.on = false
            light.exitFor = -1.0
            stale = true
        }
    }

    /**
     * When each text under a line was first seen in this song (wall time). One that comes again, in a chorus or
     * after it was switched off, is there at once.
     */
    private class Born {
        val roman = HashMap<String, Double>()
        val translation = HashMap<String, Double>()

        fun clear() {
            roman.clear()
            translation.clear()
        }
    }

    private val born = Born()
    private val scroller = LyricsScroller(resume)

    // What the screen reads, in layer and draw blocks.
    private var blocks by mutableStateOf(emptyArray<Block>())
    private val topState = mutableFloatStateOf(0f)
    private val mostState = mutableFloatStateOf(0f)
    private val creditsState = mutableFloatStateOf(LyricAlpha.CREDITS_REST)
    private val currentState = mutableIntStateOf(-1)
    private val seenState = mutableStateOf(IntRange.EMPTY)

    /** What is out, and where. */
    private var laid: LaidLyrics? = null
    private var places: LyricsPlaces? = null
    private var viewH = 0f
    private var anchor = LyricShare.ANCHOR

    /** The [places] are newer than the scroller's: the next frame tells it, as it needs the time. */
    private var waiting = false

    /** Whether lines slide to them. */
    private var slides = true

    /** There was a frame since all was put in its place. */
    private var started = false
    private var away = false
    private var held = false

    /** A finger is down on the page, or a fling runs... */
    private var touching = false

    /** ...which no longer counts, as the way back was asked for since. */
    private var dropped = false

    // The last frame: the wall time, the song time, whether it played.
    private var wall = 0.0
    private var song = 0.0
    private var played = false
    private var pace = Pace.Full

    /** Slept since the last frame, until the song time [event] at the latest. */
    private var rested = false
    private var event = Double.POSITIVE_INFINITY

    /** The player told of a jump since the last frame. */
    private var told = false

    /** The wall time of the last frame that found the song elsewhere than it had played on to. */
    private var leaptAt = Double.NEGATIVE_INFINITY

    private var creditsLit = false
    private var creditsFrom = LyricAlpha.CREDITS_REST
    private var creditsSince = Double.NEGATIVE_INFINITY

    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private var woken = false

    /** For a line that isn't out any more. */
    private val dark = LineLight()

    /** The place on the page at the top of the view, in whole px. */
    val top: Float get() = topState.floatValue

    /** The most [top] can be. */
    val most: Float get() = mostState.floatValue

    /** How far line [i] is from its place, in px down. The credits come after the lines. */
    fun offset(i: Int): Float {
        val all = blocks
        return if (i < all.size) all[i].offset.floatValue else 0f
    }

    /** The size of line [i]. */
    fun scale(i: Int): Float {
        val all = blocks
        return if (i < all.size) all[i].scale.floatValue else LyricShare.REST_SCALE
    }

    /** Goes up whenever line [i] must be drawn again: read it where it is drawn. */
    fun tick(i: Int): Int {
        val all = blocks
        return if (i < all.size) all[i].tick.intValue else 0
    }

    /** How bright the writers are. */
    val creditsShare: Float get() = creditsState.floatValue

    /** The latest line being sung, -1 for none. */
    val current: Int get() = currentState.intValue

    /** The lines in view, or about to be, and one more at each end. */
    val seen: IntRange get() = seenState.value

    /** How line [i] stands. No snapshot state: it goes with [tick]. */
    fun light(i: Int): LineLight {
        val all = blocks
        return if (i < all.size) all[i].light else dark
    }

    /**
     * Sets the lines out in a view [viewH] high, the one being sung held at [anchor] of it. The same again does nothing.
     * The first time, and after [leave], all is put in its place at the song time [t], without a move. A new layout of
     * the same song takes the place of the last one as it is seen now, and goes on from there in the next frame.
     */
    fun lay(laid: LaidLyrics, viewH: Float, anchor: Float, t: Double) {
        val old = this.laid
        val same = laid === old && viewH == this.viewH && anchor == this.anchor
        if (same && !away) return
        val from = places
        val to = if (same && from != null) from else places(laid.heights, laid.lines.size, viewH, anchor)
        this.laid = laid
        this.viewH = viewH
        this.anchor = anchor
        places = to
        if (old != null && from != null && started && sameLines(old, laid)) {
            val sameWidth = old.style.width == laid.style.width
            slides = (if (waiting) slides else true) && sameWidth
            waiting = true
            val all = blocks
            for (i in all.indices) {
                val block = all[i]
                if (sameWidth) block.offset.floatValue += from.top(i) - to.top(i)
                if (i < laid.lines.size) block.wear(laid.lines[i])
            }
        } else {
            if (!same) {
                if (old == null || !sameLines(old, laid)) born.clear()
                blocks = Array(laid.heights.size) { i -> Block().also { if (i < laid.lines.size) it.wear(laid.lines[i]) } }
                scroller.relaid(to, laid.times, viewH, laid.style.row, anchor, laid.style.dp, sameSong = false, sameWidth = false, wall)
                waiting = false
            }
            away = false
            started = false
            work(wall, t, playing = false, opening = true)
            // The first frame puts it all in place again: until then the song may have gone on.
            scroller.forget()
        }
        wake()
    }

    /** Whether nothing follows for now, as lines are being picked. */
    fun hold(held: Boolean) {
        if (held == this.held) return
        this.held = held
        wake()
    }

    /** Moves the page by [delta], by hand or by a fling; positive is further down the lyrics. Gives back what was used of it. */
    fun dragBy(delta: Float): Float {
        if (laid == null) return 0f
        // The way back was asked for while the page still coasts: that nothing is used of this ends it.
        if (touching && (dropped || (scroller.reading && !reader.manual))) return 0f
        relay(wall)
        val used = scroller.dragBy(delta)
        if (scroller.reading && !reader.manual) reader.manual = true
        place(wall)
        // A fling moves it after the frame's own work: what it brings into view must not wait for the next one.
        for (block in blocks) {
            if (!block.near || !block.stale) continue
            block.stale = false
            block.tick.intValue++
        }
        wake()
        return used
    }

    /** Whether a finger moves the page, or a fling does. */
    fun touching(on: Boolean) {
        if (on == touching) return
        touching = on
        dropped = false
        if (on) {
            scroller.touched()
            if (!reader.manual) reader.manual = true
        }
        wake()
    }

    /**
     * The player tells of a jump in the song: that ends the reading. Not one too small to be meant, as when a guest in
     * a jam is put back in step with the host.
     */
    fun sought() {
        told = true
        wake()
    }

    /** Something outside changed (playing, a jump, a drag, [Follow.manual]): look again. */
    fun wake() {
        woken = true
        wakes.trySend(Unit)
    }

    /** Out of sight: next time it starts in its place. */
    fun leave() {
        away = true
        started = false
        scroller.forget()
        val all = blocks
        for (block in all) block.darken()
    }

    /** The one loop; never returns. [time] is the song time. */
    suspend fun run(time: () -> Double, playing: () -> Boolean) {
        // The wall time before which a frame is let go by; 0 for none.
        var due = 0.0
        val onFrame: (Long) -> Unit = { nanos ->
            val now = nanos / 1e9
            if (now >= due) {
                due = 0.0
                frame(now, time(), playing())
            }
        }
        while (true) {
            withFrameNanos(onFrame)
            if (due > 0.0) continue
            when (pace) {
                Pace.Full -> {}
                Pace.Words -> {
                    val least = if (laid?.style?.lite == true) LyricSeconds.FRAME_LITE else LyricSeconds.FRAME
                    if (!pause(least - AHEAD)) due = wall + least
                }
                Pace.Rest -> sleep(time, playing)
            }
        }
    }

    /** One frame, at the wall time [now] and the song time [t]. */
    fun frame(now: Double, t: Double, playing: Boolean) {
        woken = false
        wakes.tryReceive()
        work(now, t, playing, opening = false)
    }

    /** Waits until something happens. */
    private suspend fun sleep(time: () -> Double, playing: () -> Boolean) {
        var read = if (scroller.reading) scroller.readUntil - wall else Double.POSITIVE_INFINITY
        event = laid?.let { min(nextLineChange(it.times, song), scroller.nextChange(song)) } ?: Double.POSITIVE_INFINITY
        rested = true
        var last = song
        while (!away) {
            var wait = read
            if (playing() != played) return
            if (played && event != Double.POSITIVE_INFINITY) {
                val t = time()
                // It went back.
                if (t < last - LyricSeconds.JUMP) return
                last = t
                val left = event - EARLY - t
                if (left <= 0.0) return
                // The song can run at twice its speed.
                wait = min(wait, (left / 3).coerceIn(SHORT_WAIT, LONG_WAIT))
            }
            if (wait <= 0.0) return
            if (pause(wait)) return
            if (read != Double.POSITIVE_INFINITY) read -= wait
        }
        while (away) pause(Double.POSITIVE_INFINITY)
    }

    /** Waits [seconds], or less if something happens: then it gives back true. */
    private suspend fun pause(seconds: Double): Boolean {
        if (!woken) {
            if (seconds == Double.POSITIVE_INFINITY) {
                wakes.receive()
            } else {
                withTimeoutOrNull(max(ceil(seconds * 1000).toLong(), 1L)) { wakes.receive() }
            }
        }
        val happened = woken
        woken = false
        return happened
    }

    /** Tells the scroller of the new places. */
    private fun relay(now: Double) {
        val laid = laid ?: return
        val places = places ?: return
        if (!waiting) return
        waiting = false
        scroller.relaid(places, laid.times, viewH, laid.style.row, anchor, laid.style.dp, sameSong = true, sameWidth = slides, now)
    }

    /** All of a frame. [opening]: before the first one, whose wall time isn't known yet. */
    private fun work(now: Double, t: Double, playing: Boolean, opening: Boolean) {
        val laid = laid ?: return
        val style = laid.style
        val first = !started
        val passed = if (first) 0.0 else now - wall
        val gone = if (first) 0.0 else t - song
        // After a sleep the wall clock says nothing of the song's speed. It slept until the next event at most: a jump
        // that crosses none changes nothing.
        val jump = if (!first && rested && played) {
            gone < -LyricSeconds.JUMP || t > event + LyricSeconds.JUMP
        } else {
            jumped(gone, passed, playing, played, first)
        }

        // In a jam, where the corrections are, the song always runs at its own speed.
        if (!first && abs(if (played) gone - passed else gone) > LyricSeconds.JUMP) leaptAt = now
        if (told && !opening) {
            told = false
            if (scroller.reading && now - leaptAt < TOLD_LATE) reader.manual = false
        }

        relay(now)
        if (scroller.reading && !reader.manual) {
            dropped = touching
            scroller.follow()
        } else if (touching && !dropped) {
            scroller.touched()
        }
        scroller.frame(t, now, jump, held, perLine = style.moves, snaps = style.snaps)
        if (!opening && reader.manual != scroller.reading) reader.manual = scroller.reading
        val going = place(now)

        var full = going || (touching && !dropped)
        var words = false
        var latest = -1
        val lines = laid.times
        val all = blocks
        for (i in lines.indices) {
            val line = lines[i]
            val block = all[i]
            val light = block.light
            val on = light.on
            val selected = light.selected
            val leaving = light.leaving
            light.step(line, nextStart(lines, i), t, passed, playing, jump, style.moves)
            if (light.on) latest = i
            // In a pause only what follows a line's end goes on.
            val busy = (playing || light.leaving) && lineBusy(line, light)
            // Or the song was moved a little in a pause, by the person's offset, say.
            val elsewhere = jump || passed > GAP || (!playing && gone != 0.0)
            if (busy || block.busy || on != light.on || selected != light.selected || leaving != light.leaving || (light.selected && elsewhere)) {
                block.stale = true
            }
            block.busy = busy
            block.scale.floatValue = light.scale
            if (!block.near) continue
            if (busy) {
                words = true
                if (light.leaving || (light.on && t - line.start < LyricSeconds.SCALE)) full = true
            }
            if (!opening && block.comeIn(now, born)) full = true
            if (block.stale) {
                block.stale = false
                block.tick.intValue++
            }
        }
        currentState.intValue = latest
        if (laid.credits != null && creditsMove(now, first)) full = true

        wall = now
        song = t
        played = playing
        rested = false
        if (!opening) started = true
        pace = if (full) Pace.Full else if (words) Pace.Words else Pace.Rest
    }

    /** Puts every block where it is at [now]. Whether one that is seen is still on its way. */
    private fun place(now: Double): Boolean {
        val laid = laid ?: return false
        val places = places ?: return false
        val top = scroller.top
        val moving = scroller.moving
        val margin = LyricDp.OUT_OF_VIEW * laid.style.dp
        val all = blocks
        var going = false
        var from = -1
        var to = -1
        for (i in all.indices) {
            val block = all[i]
            val dy = if (moving) scroller.offset(i, now) else 0f
            val rest = places.top(i) - top
            val h = places.heights[i]
            block.near = shows(rest + dy, h, margin) || shows(rest, h, margin)
            // Out of view on its way and in its place: there is nothing to move.
            block.offset.floatValue = if (block.near) dy else 0f
            if (block.near && dy != 0f) going = true
            if (i < laid.lines.size && (shows(rest + dy, h, 0f) || shows(rest, h, 0f))) {
                if (from < 0) from = i
                to = i
            }
        }
        topState.floatValue = round(top)
        mostState.floatValue = scroller.most
        if (from >= 0) {
            from = max(from - 1, 0)
            to = min(to + 1, laid.lines.size - 1)
            val seen = seenState.value
            if (seen.first != from || seen.last != to) seenState.value = from..to
        }
        return going
    }

    /** Whether a block [h] high shows with its top [y] under the view's, or is no further than [margin] from it. */
    private fun shows(y: Float, h: Float, margin: Float): Boolean = y <= viewH + margin && y + h >= -margin

    /** The writers brighten once the last line is over. Whether they still do. */
    private fun creditsMove(now: Double, first: Boolean): Boolean {
        val lit = scroller.creditsFocused
        if (first) {
            creditsLit = lit
            creditsSince = Double.NEGATIVE_INFINITY
        } else if (lit != creditsLit) {
            creditsLit = lit
            creditsFrom = creditsState.floatValue
            creditsSince = now
        }
        val since = now - creditsSince
        creditsState.floatValue = creditsShare(creditsFrom, if (creditsLit) LyricAlpha.CREDITS else LyricAlpha.CREDITS_REST, since)
        return since < LyricSeconds.CREDITS
    }
}

/** Whether both are the same song, line by line: one may have other text under its lines, or another size. */
private fun sameLines(a: LaidLyrics, b: LaidLyrics): Boolean {
    if (a.lines.size != b.lines.size || a.heights.size != b.heights.size || a.wordTimed != b.wordTimed) return false
    for (i in a.times.indices) {
        if (a.times[i].start != b.times[i].start || a.times[i].sungAt.size != b.times[i].sungAt.size) return false
    }
    return true
}

/** When [text] was first seen, which may be [now]. */
private fun HashMap<String, Double>.since(text: String?, now: Double): Double = if (text == null) now else getOrPut(text) { now }

/** What a romanization says. */
private fun pillText(pill: LaidPill): String =
    pill.words?.body?.rows?.groups?.joinToString(" ") { it.text } ?: pill.still?.body?.layout?.text?.toString().orEmpty()
