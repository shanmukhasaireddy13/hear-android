package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/*
 * Where the page is. It goes to its new place at once, and every line eases there from where it was, each at its
 * own pace: that is the give between the lines. The page goes by a time half a second ahead of the song time.
 */

/** How long a line's part in a move of [delta] takes, [rel] lines below the one the page moves to. */
internal fun scrollSecs(rel: Int, delta: Float): Double {
    val i = abs(rel).toDouble()
    // The side the page comes from is quicker.
    val above = (rel < 0 && delta >= 0f) || (rel > 0 && delta < 0f)
    return if (above) (750.0 + min(i, 6.0) * 20.0) / 1000.0 else (750.0 + ln(i + 2.0) * 80.0 + (i + 1.0) * 20.0) / 1000.0
}

/** How far a line still is from its new place, [since] seconds into a move of [delta], [rel] lines below the one moved to. */
internal fun moveOffset(rel: Int, delta: Float, since: Double): Float =
    delta * (1f - Curves.SCROLL.at(since / scrollSecs(rel, delta)))

/** How far a line still is from its place, [since] seconds after a new layout moved it by [delta]. */
internal fun shiftOffset(delta: Float, since: Double): Float = delta * (1f - Curves.DECO.at(since / LyricSeconds.SHIFT))

/** Where all blocks are: the lines, and the credits last when there are any. In px. */
internal class LyricsPlaces(
    /** The room above the first line, so that it starts where a line is sung. */
    val padTop: Float,
    /** From the first line's top. */
    val tops: FloatArray,
    val heights: FloatArray,
    /** All of it, the room above and below included. */
    val contentH: Float,
) {
    /** From the page's top. */
    fun top(i: Int): Float = padTop + tops[i]
}

/**
 * Sets blocks of these [heights] out under each other, the first [lines] of them lines, in a view [viewH] high.
 * The last line can come up to [anchor] of the view. The room above the first doesn't go by it, so that opening
 * the options moves nothing there.
 */
internal fun places(heights: FloatArray, lines: Int, viewH: Float, anchor: Float = LyricShare.ANCHOR): LyricsPlaces {
    val tops = FloatArray(heights.size)
    var y = 0f
    for (i in heights.indices) {
        tops[i] = y
        y += heights[i]
    }
    val padTop = max(viewH * LyricShare.ANCHOR - (if (heights.isEmpty()) 0f else heights[0]) / 2f, 0f)
    val under = viewH * (1f - anchor)
    val last = if (lines > 0) heights[lines - 1] else 0f
    val want = if (lines > 0) tops[lines - 1] + last / 2f + under else viewH
    val trailing = (if (heights.size > lines) heights[heights.size - 1] else 0f) + last / 2f
    val padBottom = max(max(want - y, viewH - y), max(under - trailing, 0f))
    return LyricsPlaces(padTop, tops, heights, padTop + y + padBottom)
}

/** Whether the page goes by line [i] at [scrollTime]: from a little before it starts until the next one does, or longer if it is sung on. */
private fun counts(lines: List<LineTime>, i: Int, scrollTime: Double): Boolean {
    val line = lines[i]
    return scrollTime >= line.start - LyricSeconds.SCROLL_EARLY && (scrollTime < nextStart(lines, i) || scrollTime < line.end)
}

/** The lines the page goes by at [scrollTime], into [out], which is cleared first. */
internal fun scrollLines(lines: List<LineTime>, scrollTime: Double, out: MutableList<Int>) {
    out.clear()
    for (i in lines.indices) if (counts(lines, i, scrollTime)) out.add(i)
}

/** Whether the line at [k] of the [active] ones still holds the page: not when it is as good as over, unless it is the last of them. */
private fun holds(lines: List<LineTime>, active: List<Int>, k: Int, scrollTime: Double): Boolean =
    k == active.size - 1 || scrollTime < lines[active[k]].end - LyricSeconds.ENDING

/**
 * Where the page goes for the [active] lines (from [scrollLines], or just the first one): their middle at [anchor]
 * of the view, as far as the page reaches. [row] is the height of a row, for a line taller than the view.
 */
internal fun scrollTarget(
    places: LyricsPlaces, lines: List<LineTime>, active: List<Int>, scrollTime: Double, viewH: Float, row: Float, anchor: Float,
    creditsFocused: Boolean,
): Float {
    val heights = places.heights
    var first = -1
    var last = -1
    var count = 0
    var middles = 0f
    // Which of them must be seen whole: the last one being sung, else the last that has started, else the first.
    var sung = -1
    var started = -1
    for (k in active.indices) {
        if (!holds(lines, active, k, scrollTime)) continue
        val i = active[k]
        if (first < 0) first = i
        last = i
        count++
        middles += places.top(i) + heights[i] / 2f
        if (lines[i].start <= scrollTime) {
            started = i
            if (scrollTime < lines[i].end) sung = i
        }
    }
    if (count == 0) return 0f
    val main = if (sung >= 0) sung else if (started >= 0) started else first
    val offset = viewH * anchor
    var top = middles / count - offset
    top = max(top, places.top(last) + heights[last] - viewH)
    top = min(min(top, places.top(last)), places.top(first))
    top = max(top, places.top(main) + heights[main] - viewH)
    top = min(top, places.top(main))
    if (heights[main] > viewH) {
        // The row being sung, and the one after it.
        val y = sungRowY(lines[main], heights[main], row, scrollTime)
        if (y >= 0f) top = max(top, places.top(main) + y + row * 2f - viewH)
    }
    if (creditsFocused && heights.size > lines.size) {
        val credits = heights.size - 1
        val end = lastSung(lines)
        if (end >= 0) top = min(places.top(credits) + heights[credits] / 2f - offset, places.top(end))
    }
    return top.coerceIn(0f, max(places.contentH - viewH, 0f))
}

/** The last line that is no break, or -1. */
private fun lastSung(lines: List<LineTime>): Int {
    for (i in lines.indices.reversed()) if (!lines[i].instrumental) return i
    return -1
}

/**
 * How far down its block, [height] high, the singing is at [time]: at the lowest word that has started, or without
 * word times as far as the line's time has gone, to its last [row] at most. -1 before it starts.
 */
internal fun sungRowY(line: LineTime, height: Float, row: Float, time: Double): Float {
    if (time < line.start) return -1f
    if (line.sungAt.isEmpty()) {
        val gone = ((time - line.start) / max(line.dur, 0.001)).coerceIn(0.0, 1.0).toFloat()
        return min(height * gone, max(height - row, 0f))
    }
    var y = 0f
    for (k in line.sungAt.indices) if (line.sungAt[k] <= time) y = max(y, line.sungY[k])
    return y
}

/** How high the faded band at each end of a view [viewH] high is, for text of [em]. */
internal fun edgeZone(em: Float, viewH: Float): Float = max(min(em * LyricEm.EDGE, viewH * LyricShare.EDGE_MOST), 1f)

/** How much shows [y] down a view [viewH] high that fades over [zone] at both ends. */
internal fun edgeAlpha(y: Float, viewH: Float, zone: Float): Float = edge(y, zone) * edge(viewH - y, zone)

private fun edge(d: Float, zone: Float): Float {
    if (zone <= 0f) return 1f
    val x = (d / zone).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/**
 * Makes the page follow the song, and lets it be moved by hand. After that it waits [resume] seconds of wall time
 * before it follows again.
 */
internal class LyricsScroller(private val resume: Double = LyricSeconds.RESUME) {
    /** What is at the top of the view, in px of the page. It jumps as a move starts: [offset] is the way there. */
    var top = 0f
        private set

    /** The most [top] can be. */
    var most = 0f
        private set

    /** The page was moved by hand and doesn't follow for now. */
    var reading = false
        private set

    /** The wall time it follows again at. Set by the frame after a movement. */
    var readUntil = 0.0
        private set

    /** The singing is over: the credits' turn. */
    var creditsFocused = false
        private set

    /** Some line is on its way to its place, as of the last frame. */
    var moving = false
        private set

    private var laid: LyricsPlaces? = null
    private var lines: List<LineTime> = emptyList()
    private var viewH = 0f
    private var row = 1f
    private var anchor = LyricShare.ANCHOR
    private var dp = 1f

    /** The index of the last line that is no break. */
    private var end = -1

    /** The page is in its place; else the next frame puts it there. */
    private var placed = false
    private var held = false

    /** A finger or a fling moved something since the last frame. */
    private var waitAnew = false

    /** Asked to follow again since the last frame. */
    private var back = false

    /** The wall time of the last frame. */
    private var now = 0.0
    private var perLine = true
    private var snaps = false

    /** The lines the page goes by now, and those of the last time it went anywhere. */
    private var active = IntArray(0)
    private var activeCount = 0
    private var last = IntArray(1)
    private var lastCount = 0
    private val goal = ArrayList<Int>()

    /** The row being sung of a line taller than the view, -1 for none. */
    private var pageLine = -1
    private var pageRow = 0

    // Moves under way, oldest first.
    private val moveStart = DoubleArray(MOVES)
    private val moveDelta = FloatArray(MOVES)
    private val moveLine = IntArray(MOVES)
    private var moves = 0

    // Each block's shifts under way, oldest first, SHIFTS places a block.
    private var shiftStart = DoubleArray(0)
    private var shiftDelta = FloatArray(0)
    private var shifts = IntArray(0)
    private var shifting = false

    /**
     * New places, in a view [viewH] high, held at [anchor] of it, with rows [row] high. In the [sameSong] the lines
     * slide there, if the width is the same too, and the next frame looks for its line anew; else all is forgotten.
     */
    fun relaid(
        places: LyricsPlaces, lines: List<LineTime>, viewH: Float, row: Float, anchor: Float, dp: Float, sameSong: Boolean, sameWidth: Boolean,
        now: Double,
    ) {
        val old = laid
        val blocks = places.heights.size
        if (sameSong && old != null && old.heights.size == blocks && this.lines.size == lines.size) {
            lastCount = 0
            if (sameWidth && !snaps) {
                for (i in 0 until blocks) {
                    val delta = old.top(i) - places.top(i)
                    if (abs(delta) > LyricDp.LEAST_SHIFT * dp) shift(i, delta, now)
                }
            }
        } else {
            forget()
            top = 0f
            creditsFocused = false
            held = false
            pageLine = -1
            pageRow = 0
            activeCount = 0
            active = IntArray(lines.size)
            last = IntArray(max(lines.size, 1))
            shiftStart = DoubleArray(blocks * SHIFTS)
            shiftDelta = FloatArray(blocks * SHIFTS)
            shifts = IntArray(blocks)
        }
        laid = places
        this.lines = lines
        this.viewH = viewH
        this.row = max(row, 1f)
        this.anchor = anchor
        this.dp = dp
        end = lastSung(lines)
        most = max(places.contentH - viewH, 0f)
    }

    /**
     * One frame, at the song time [t] and the wall time [now]. [held]: nothing follows for now, as lines are being
     * picked. [perLine]: each line at its own pace, else all as one. [snaps]: no way there at all.
     */
    fun frame(t: Double, now: Double, jumped: Boolean, held: Boolean, perLine: Boolean, snaps: Boolean) {
        this.now = now
        this.perLine = perLine
        this.snaps = snaps
        var wanted = jumped || back || (this.held && !held)
        back = false
        this.held = held
        if (waitAnew) {
            waitAnew = false
            readUntil = now + resume
        } else if (reading && now >= readUntil) {
            reading = false
            wanted = true
        }
        val laid = laid ?: return
        if (lines.isEmpty()) return

        val scrollTime = t + LyricSeconds.SCROLL_LEAD
        activeCount = 0
        for (i in lines.indices) {
            if (!counts(lines, i, scrollTime)) continue
            active[activeCount++] = i
            if (scrollTime >= lines[i].start && !wentBy(i)) wanted = true
        }
        val focused = laid.heights.size > lines.size && end >= 0 && scrollTime >= lines[end].end
        if (focused != creditsFocused) {
            creditsFocused = focused
            wanted = true
        }
        // A line taller than the view goes on row by row.
        val tall = if (activeCount > 0) active[activeCount - 1] else -1
        val y = if (tall >= 0 && laid.heights[tall] > viewH) sungRowY(lines[tall], laid.heights[tall], row, scrollTime) else -1f
        val line = if (y >= 0f) tall else -1
        val rowNow = if (y >= 0f) (y / row).toInt() else 0
        if (line != pageLine || rowNow != pageRow) {
            pageLine = line
            pageRow = rowNow
            if (line >= 0) wanted = true
        }
        // Opened while lines are being picked, it still has to be somewhere.
        if (!placed || (wanted && !reading && !held)) go(laid, scrollTime)
        settle()
    }

    /** Whether the page went by line [i] the last time it went anywhere. */
    private fun wentBy(i: Int): Boolean {
        for (k in 0 until lastCount) if (last[k] == i) return true
        return false
    }

    private fun go(laid: LyricsPlaces, scrollTime: Double) {
        goal.clear()
        for (k in 0 until activeCount) goal.add(active[k])
        if (goal.isEmpty()) goal.add(0)
        val to = scrollTarget(laid, lines, goal, scrollTime, viewH, row, anchor, creditsFocused)
        if (!placed) {
            top = to
            placed = true
        } else if (abs(to - top) > LyricDp.LEAST_MOVE * dp) {
            if (!snaps) move(to - top, goal[goal.size - 1])
            top = to
        }
        lastCount = goal.size
        for (k in 0 until lastCount) last[k] = goal[k]
    }

    private fun move(delta: Float, line: Int) {
        if (moves == MOVES) {
            for (k in 1 until MOVES) keepMove(k, k - 1)
            moves--
        }
        moveStart[moves] = now
        moveDelta[moves] = delta
        moveLine[moves] = line
        moves++
    }

    private fun keepMove(from: Int, to: Int) {
        moveStart[to] = moveStart[from]
        moveDelta[to] = moveDelta[from]
        moveLine[to] = moveLine[from]
    }

    private fun shift(i: Int, delta: Float, now: Double) {
        val from = i * SHIFTS
        if (shifts[i] == SHIFTS) {
            for (k in from + 1 until from + SHIFTS) {
                shiftStart[k - 1] = shiftStart[k]
                shiftDelta[k - 1] = shiftDelta[k]
            }
            shifts[i]--
        }
        val at = from + shifts[i]
        shiftStart[at] = now
        shiftDelta[at] = delta
        shifts[i]++
        shifting = true
    }

    /** Forgets the moves and shifts that are over. */
    private fun settle() {
        if (snaps) still()
        var kept = 0
        for (k in 0 until moves) if (now - moveStart[k] < LyricSeconds.MOVE_KEPT) keepMove(k, kept++)
        moves = kept
        if (shifting) {
            shifting = false
            for (i in shifts.indices) {
                val from = i * SHIFTS
                var left = 0
                for (k in from until from + shifts[i]) {
                    if (now - shiftStart[k] >= LyricSeconds.SHIFT) continue
                    shiftStart[from + left] = shiftStart[k]
                    shiftDelta[from + left] = shiftDelta[k]
                    left++
                }
                shifts[i] = left
                if (left > 0) shifting = true
            }
        }
        moving = moves > 0 || shifting
    }

    /** Everything is in its place at once. */
    private fun still() {
        moves = 0
        shifts.fill(0)
        shifting = false
        moving = false
    }

    /**
     * Moves the page by [delta], by hand or by a fling; positive is further down the lyrics. Gives back what was
     * used of it. Lines still on their way stay where the one being sung is seen.
     */
    fun dragBy(delta: Float): Float {
        if (delta == 0f || laid == null) return 0f
        touched()
        if (moves > 0 || shifting) {
            top -= offset(if (activeCount > 0) active[activeCount - 1] else 0, now)
            still()
        }
        // A new layout can have left it past the end: that isn't the finger's doing.
        val from = top.coerceIn(0f, most)
        top = (from + delta).coerceIn(0f, most)
        return top - from
    }

    /** A finger is down or a fling runs: the wait starts anew. */
    fun touched() {
        reading = true
        waitAnew = true
        back = false
    }

    /** Follows the song again from the next frame. */
    fun follow() {
        if (!reading) return
        reading = false
        waitAnew = false
        back = true
    }

    /** The next frame puts the page in its place, without a move. */
    fun forget() {
        placed = false
        reading = false
        waitAnew = false
        back = false
        lastCount = 0
        still()
    }

    /** How far block [i] is from its place at the wall time [now], in px down. */
    fun offset(i: Int, now: Double): Float {
        var dy = 0f
        for (k in 0 until moves) dy += moveOffset(if (perLine) i - moveLine[k] else 0, moveDelta[k], now - moveStart[k])
        if (shifting && i in shifts.indices) {
            val from = i * SHIFTS
            for (k in from until from + shifts[i]) dy += shiftOffset(shiftDelta[k], now - shiftStart[k])
        }
        return dy
    }

    /** The next song time after [t] at which [frame] could move the page. Infinity for none. */
    fun nextChange(t: Double): Double {
        val laid = laid ?: return Double.POSITIVE_INFINITY
        val at = t + LyricSeconds.SCROLL_LEAD
        var next = Double.POSITIVE_INFINITY
        for (i in lines.indices) {
            val line = lines[i]
            val early = line.start - LyricSeconds.SCROLL_EARLY
            if (early > at) {
                next = min(next, early)
            } else if (line.start > at) {
                next = min(next, line.start)
            } else if (laid.heights[i] > viewH && counts(lines, i, at)) {
                next = min(next, nextRow(line, laid.heights[i], at))
            }
        }
        if (laid.heights.size > lines.size && end >= 0 && lines[end].end > at) next = min(next, lines[end].end)
        return next - LyricSeconds.SCROLL_LEAD
    }

    /** When the singing comes to the next row of [line], after [at] and by the same time. */
    private fun nextRow(line: LineTime, height: Float, at: Double): Double {
        val now = (sungRowY(line, height, row, at) / row).toInt()
        if (line.sungAt.isEmpty()) {
            if (now >= ((height - row) / row).toInt()) return Double.POSITIVE_INFINITY
            // By a rounding it can be all but there.
            return max(line.start + line.dur * ((now + 1) * row / height), at + 0.001)
        }
        var next = Double.POSITIVE_INFINITY
        for (k in line.sungAt.indices) {
            if (line.sungAt[k] > at && (line.sungY[k] / row).toInt() > now) next = min(next, line.sungAt[k])
        }
        return next
    }

    private companion object {
        /** More than ever run at once: a move is kept for two seconds. */
        const val MOVES = 16

        /** Of one block. */
        const val SHIFTS = 4
    }
}
