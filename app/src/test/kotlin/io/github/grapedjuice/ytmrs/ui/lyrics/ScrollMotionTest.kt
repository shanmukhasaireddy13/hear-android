package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.nextDown
import kotlin.math.nextUp

/** The clock of the desktop, the themes' own curves and their fading by distance (`clock`, `curveSecs`, `transition`, `ladder`) have no part in the phone's lyrics. */
class ScrollMotionTest {
    /** `readingSecs` is left out: the phone follows again after 5 s, not 25. `glowAlpha` is in the look's own colors. */
    @Test
    fun theNumbersAreTheDesktops() = MotionCases.constants(
        "scrollLead" to LyricSeconds.SCROLL_LEAD, "earlyScroll" to LyricSeconds.SCROLL_EARLY, "endingThreshold" to LyricSeconds.ENDING,
        "anchor" to LyricShare.ANCHOR, "shiftSecs" to LyricSeconds.SHIFT, "linePaddingEm" to LyricEm.PAD, "rowHeightEm" to LyricEm.ROW,
    )

    @Test
    fun aLineTakesAsLongAsOnTheDesktop() = MotionCases.each("scrollSecs") {
        same("secs", double("secs"), scrollSecs(int("rel"), float("delta")))
    }

    @Test
    fun linesAreOnTheirWayAsOnTheDesktop() = MotionCases.each("lineOffsets") {
        val moves = list("moves").map { it.jsonObject }
        val now = double("now")
        list("offsets").doubles().forEachIndexed { i, expected ->
            var dy = 0f
            for (m in moves) dy += moveOffset(i - m.number("active").toInt(), m.number("delta").toFloat(), now - m.number("start"))
            same("line $i", expected, dy.toDouble())
        }
    }

    @Test
    fun linesSlideToANewLayoutAsOnTheDesktop() = MotionCases.each("shiftOffset") {
        same("offset", float("offset"), shiftOffset(float("delta"), double("since")))
    }

    @Test
    fun theViewFadesAtItsEndsAsOnTheDesktop() = MotionCases.each("edgeFade") {
        val zone = edgeZone(float("textSize"), float("viewHeight"))
        same("zone", float("zone"), zone)
        val alpha = list("alpha").floats()
        list("y").floats().forEachIndexed { i, y -> same("alpha at $y", alpha[i], edgeAlpha(y, float("viewHeight"), zone)) }
    }

    private fun line(l: JsonObject): LineTime {
        val words = l["words"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        return LineTime(
            l.number("start"), l.number("dur"), l["instrumental"]?.jsonPrimitive?.boolean == true, words.map { WordTime(it.number("start"), 0.4) },
            DoubleArray(words.size) { words[it].number("start") }, FloatArray(words.size) { words[it].number("y").toFloat() },
        )
    }

    /** The heights of these blocks, the credits last if this case has them. */
    private fun MotionCase.heights(lines: List<Float>): FloatArray =
        (if (has("credits")) lines + float("credits") else lines).toFloatArray()

    /** The song time the page goes by [scrollTime] at, to the last digit. */
    private fun timeFor(scrollTime: Double): Double {
        var t = scrollTime - LyricSeconds.SCROLL_LEAD
        repeat(8) {
            val got = t + LyricSeconds.SCROLL_LEAD
            if (got == scrollTime) return t
            t = if (got < scrollTime) t.nextUp() else t.nextDown()
        }
        return t
    }

    @Test
    fun thePageGoesWhereItDoesOnTheDesktop() {
        val songs = HashMap<String, List<JsonObject>>()
        MotionCases.each("scrollTarget") {
            val name = json.getValue("name").jsonPrimitive.content
            if (has("lines")) songs[name] = list("lines").map { it.jsonObject }
            val song = songs.getValue(name)
            val lines = song.map { line(it) }
            val viewH = float("viewHeight")
            val row = float("rowHeight")
            val scrollTime = double("scrollTime")
            val places = places(heights(song.map { it.number("height").toFloat() }), lines.size, viewH)
            same("padTop", float("padTop"), places.padTop)
            same("contentHeight", float("contentHeight"), places.contentH)

            val active = ArrayList<Int>()
            scrollLines(lines, scrollTime, active)
            equal("scrollLines", list("scrollLines").ints(), active)

            // Just opened: the first frame puts it in its place.
            val scroller = LyricsScroller()
            scroller.relaid(places, lines, viewH, row, LyricShare.ANCHOR, 1f, sameSong = false, sameWidth = false, now = 100.0)
            scroller.frame(timeFor(scrollTime), 100.0, jumped = true, held = false, perLine = true, snaps = false)
            same("scrollTop, opened", float("scrollTop"), scroller.top)
            equal("moving, opened", false, scroller.moving)

            val target = scrollTarget(places, lines, active.ifEmpty { listOf(0) }, scrollTime, viewH, row, LyricShare.ANCHOR, scroller.creditsFocused)
            same("scrollTop", float("scrollTop"), target)
        }
    }

    /**
     * Whole songs, frame by frame, through the same calls the page makes. Two things are the phone's own:
     * a line that was only made ready doesn't fade when the song jumps back from it (`seeks`, frames 28 to 33, line 6),
     * and a fling is the system's, so the page is moved by hand as far as it coasts on the desktop. The wait after
     * that is set to the desktop's 25 s.
     */
    @Test
    fun aWholeSongMovesAsOnTheDesktop() = MotionCases.each("timelines") {
        val name = json.getValue("name").jsonPrimitive.content
        val song = list("lines").map { it.jsonObject }
        val lines = song.map { line(it) }
        val lights = lines.map { LineLight() }
        val viewH = float("viewHeight")
        val row = float("rowHeight")
        val wordTimed = flag("wordTimed")
        val scroller = LyricsScroller(resume = 25.0)
        var places = places(heights(song.map { it.number("height").toFloat() }), lines.size, viewH)
        scroller.relaid(places, lines, viewH, row, LyricShare.ANCHOR, 1f, sameSong = false, sameWidth = false, now = 100.0)

        val active = ArrayList<Int>()
        var lastT = 0.0
        var lastNow = 0.0
        var lastTop = 0f
        var playedBefore = false
        list("frames").forEachIndexed { n, element ->
            val frame = element.jsonObject
            fun ints(key: String) = frame.getValue(key).jsonArray.ints()
            fun flagged(key: String) = frame[key]?.jsonPrimitive?.boolean == true
            val now = frame.number("now")
            val playing = flagged("playing")
            val t = songTime(Math.round(frame.number("song") * 1000), 0, wordTimed)
            same("frame $n: t", frame.number("t"), t, 1e-6)
            val top = frame.number("scrollTop").toFloat()

            frame["heights"]?.jsonArray?.let {
                places = places(heights(it.floats().toList()), lines.size, viewH)
                scroller.relaid(places, lines, viewH, row, LyricShare.ANCHOR, 1f, sameSong = true, sameWidth = "width" !in frame, now = now)
            }
            if ("drag" in frame) {
                scroller.dragBy(-frame.number("drag").toFloat())
            } else if (flagged("reading") && top != lastTop) {
                scroller.dragBy(top - scroller.top)
            }
            if (flagged("follow")) scroller.follow()

            val hasJumped = jumped(t - lastT, now - lastNow, playing, playedBefore, first = n == 0)
            equal("frame $n: jumped", flagged("jumped"), hasJumped)
            for (i in lines.indices) {
                lights[i].step(lines[i], nextStart(lines, i), t, if (n == 0) 0.0 else now - lastNow, playing, hasJumped, moves = true)
            }
            scroller.frame(t, now, hasJumped, held = false, perLine = true, snaps = false)
            scrollLines(lines, t + LyricSeconds.SCROLL_LEAD, active)

            equal("frame $n: scrollLines", ints("scrollLines"), active)
            equal("frame $n: reading", flagged("reading"), scroller.reading)
            same("frame $n: scrollTop", top, scroller.top)
            equal("frame $n: lit", ints("lit"), lines.indices.filter { lights[it].on })
            val readyOnly = if (name == "seeks" && n in 28..33) 6 else -1
            equal("frame $n: leaving", ints("exiting") - readyOnly, lines.indices.filter { lights[it].leaving })
            val y = frame.getValue("y").jsonArray.floats()
            val scale = frame.getValue("scale").jsonArray.floats()
            for (i in y.indices) {
                same("frame $n: y of block $i", y[i], places.top(i) - scroller.top + scroller.offset(i, now))
                if (i != readyOnly) same("frame $n: scale of block $i", scale[i], if (i < lights.size) lights[i].scale else LyricShare.REST_SCALE, 0.0005)
            }
            lastT = t
            lastNow = now
            lastTop = top
            playedBefore = playing
        }
    }

    // Ten lines of 70, 4 s apart, in a view of 600: line i is sung from 2 + 4 i on, with the page at 70 i.

    private val ten = List(10) { LineTime(2.0 + 4 * it, 4.0) }

    private fun opened(t: Double = 7.0, held: Boolean = false): LyricsScroller {
        val scroller = LyricsScroller()
        scroller.relaid(places(FloatArray(10) { 70f }, 10, 600f), ten, 600f, 35f, LyricShare.ANCHOR, 1f, sameSong = false, sameWidth = false, now = 100.0)
        scroller.at(t, 100.0, jumped = true, held = held)
        return scroller
    }

    private fun LyricsScroller.at(t: Double, now: Double, jumped: Boolean = false, held: Boolean = false, perLine: Boolean = true, snaps: Boolean = false) =
        frame(t, now, jumped, held, perLine, snaps)

    @Test
    fun afterAMoveByHandItFollowsAgainInTime() {
        val scroller = opened()
        assertEquals(70f, scroller.top, 0f)
        assertEquals(40f, scroller.dragBy(40f), 0f)
        assertTrue(scroller.reading)
        scroller.at(7.1, 100.1)
        assertEquals(105.1, scroller.readUntil, 1e-9)
        // Another line is sung, and it stays.
        scroller.at(12.0, 105.0)
        assertEquals(110f, scroller.top, 0f)
        // A finger still on it: the wait starts anew.
        scroller.touched()
        scroller.at(12.05, 105.05)
        scroller.at(12.2, 105.2)
        assertTrue(scroller.reading)
        scroller.at(16.0, 110.1)
        assertFalse(scroller.reading)
        assertEquals(210f, scroller.top, 0f)
        assertEquals(100f, scroller.offset(4, 110.1), 1e-3f)
        assertTrue(scroller.moving)
    }

    @Test
    fun itFollowsAgainWhenAskedTo() {
        val scroller = opened()
        scroller.dragBy(300f)
        scroller.follow()
        assertFalse(scroller.reading)
        scroller.at(7.1, 100.1)
        assertEquals(70f, scroller.top, 0f)
        assertEquals(-300f, scroller.offset(1, 100.1), 1e-3f)
    }

    @Test
    fun itStopsAtTheEnds() {
        val scroller = opened(t = 0.0)
        assertEquals(0f, scroller.dragBy(-50f), 0f)
        assertEquals(630f, scroller.most, 0f)
        assertEquals(630f, scroller.dragBy(5000f), 0f)
        assertEquals(630f, scroller.top, 0f)
    }

    @Test
    fun aHandInTheMiddleOfAMoveTakesThePageAsItIsSeen() {
        val scroller = opened()
        scroller.at(9.5, 102.5)
        assertEquals(140f, scroller.top, 0f)
        scroller.at(9.9, 102.9)
        val seen = scroller.top - scroller.offset(2, 102.9)
        assertTrue(seen in 80f..130f)
        assertEquals(10f, scroller.dragBy(10f), 1e-3f)
        assertEquals(seen + 10f, scroller.top, 1e-3f)
        assertEquals(0f, scroller.offset(2, 102.9), 0f)
    }

    @Test
    fun itHoldsStillWhileLinesArePicked() {
        val scroller = opened(held = true)
        assertEquals(70f, scroller.top, 0f)
        scroller.at(9.5, 102.5, held = true)
        scroller.at(12.0, 105.0, held = true)
        assertEquals(70f, scroller.top, 0f)
        scroller.at(12.1, 105.1)
        assertEquals(140f, scroller.top, 0f)
    }

    @Test
    fun allAsOneOrNoWayThereAtAll() {
        val rigid = opened()
        rigid.at(9.5, 102.5, perLine = false)
        rigid.at(9.9, 102.9, perLine = false)
        for (i in 0 until 10) assertEquals(rigid.offset(2, 102.9), rigid.offset(i, 102.9), 0f)
        assertTrue(rigid.offset(2, 102.9) > 1f)

        val still = opened()
        still.at(9.5, 102.5, snaps = true)
        assertEquals(140f, still.top, 0f)
        assertEquals(0f, still.offset(2, 102.5), 0f)
        assertFalse(still.moving)
    }

    @Test
    fun movesAreForgottenOnceTheyAreOver() {
        val scroller = opened()
        scroller.at(9.5, 102.5)
        assertTrue(scroller.moving)
        scroller.at(11.45, 104.45)
        assertTrue(scroller.moving)
        scroller.at(11.5, 104.5)
        assertFalse(scroller.moving)
    }

    /** The ten lines with the first one [first] high, laid out anew as a translation would. */
    private fun LyricsScroller.firstLine(first: Float, dp: Float = 1f, sameWidth: Boolean = false) = relaid(
        places(FloatArray(10) { if (it == 0) first else 70f }, 10, 600f), ten, 600f, 35f, LyricShare.ANCHOR, dp, sameSong = true, sameWidth, now = 101.0,
    )

    @Test
    fun thePageDoesNotMoveForTwoDpOrLess() {
        // Half of what the first line grows by is how far the second one's place on the page moves down.
        val scroller = opened()
        scroller.firstLine(74f)
        scroller.at(8.0, 101.0)
        assertEquals(70f, scroller.top, 0f)
        assertFalse(scroller.moving)
        scroller.firstLine(75f)
        scroller.at(8.0, 101.0)
        assertEquals(72.5f, scroller.top, 0f)
        assertTrue(scroller.moving)

        val dense = opened()
        dense.firstLine(77f, dp = 2f)
        dense.at(8.0, 101.0)
        assertEquals(70f, dense.top, 0f)
    }

    @Test
    fun linesDoNotSlideForHalfADpOrLess() {
        val scroller = opened()
        scroller.firstLine(71f, sameWidth = true)
        scroller.at(8.0, 101.0)
        assertFalse(scroller.moving)
        scroller.firstLine(72.5f, sameWidth = true)
        scroller.at(8.0, 101.0)
        assertTrue(scroller.moving)
        assertEquals(0.75f, scroller.offset(0, 101.0), 0f)
        assertEquals(-0.75f, scroller.offset(1, 101.0), 0f)
    }

    @Test
    fun aLayoutThatGotShorterIsNotTakenForAMovementByHand() {
        val scroller = opened()
        scroller.dragBy(5000f)
        scroller.relaid(
            places(FloatArray(10) { 50f }, 10, 600f), ten, 600f, 35f, LyricShare.ANCHOR, 1f, sameSong = true, sameWidth = false, now = 101.0,
        )
        assertEquals(450f, scroller.most, 0f)
        assertEquals(-10f, scroller.dragBy(-10f), 0f)
        assertEquals(440f, scroller.top, 0f)
    }

    @Test
    fun manyMovesAtOnceLoseTheOldest() {
        val scroller = opened()
        for (k in 1..40) scroller.at(if (k % 2 == 0) 7.0 else 31.0, 100.0 + k * 0.01, jumped = true)
        assertEquals(70f, scroller.top, 0f)
        assertTrue(scroller.offset(1, 100.4).isFinite())
        scroller.at(7.1, 103.0)
        assertEquals(0f, scroller.offset(1, 103.0), 0f)
    }

    @Test
    fun anotherSongOrAReturnStartsInItsPlace() {
        val scroller = opened()
        scroller.dragBy(100f)
        scroller.forget()
        scroller.at(20.0, 200.0)
        assertFalse(scroller.reading || scroller.moving)
        assertEquals(280f, scroller.top, 0f)
    }

    @Test
    fun itTellsWhenItCouldMoveNext() {
        val scroller = opened()
        // Line 2 starts at 10: the page may go by it from 1.04 before, and goes there 0.5 before.
        assertEquals(8.96, scroller.nextChange(7.0), 1e-9)
        assertEquals(9.5, scroller.nextChange(8.97), 1e-9)
        assertEquals(12.96, scroller.nextChange(9.5), 1e-9)
        assertEquals(Double.POSITIVE_INFINITY, scroller.nextChange(60.0), 0.0)

        // A line of 660 in a view of 400 with rows of 40, 16.5 s long: a row a second. Then credits.
        val lines = listOf(LineTime(3.0, 16.5))
        val tall = LyricsScroller()
        tall.relaid(places(floatArrayOf(660f, 60f), 1, 400f), lines, 400f, 40f, LyricShare.ANCHOR, 1f, sameSong = false, sameWidth = false, now = 100.0)
        assertEquals(3.5, tall.nextChange(2.6), 1e-3)
        assertEquals(4.5, tall.nextChange(3.7), 1e-3)
        // On its last row already; then its end.
        assertEquals(19.0, tall.nextChange(18.7), 1e-9)
        assertEquals(Double.POSITIVE_INFINITY, tall.nextChange(19.0), 0.0)
    }

    @Test
    fun theRowBeingSung() {
        val timed = LineTime(3.0, 15.0, sungAt = doubleArrayOf(3.0, 4.0, 5.0), sungY = floatArrayOf(30f, 70f, 70f))
        assertEquals(-1f, sungRowY(timed, 660f, 40f, 2.9), 0f)
        assertEquals(30f, sungRowY(timed, 660f, 40f, 3.5), 0f)
        assertEquals(70f, sungRowY(timed, 660f, 40f, 9.0), 0f)
        val plain = LineTime(3.0, 10.0)
        assertEquals(330f, sungRowY(plain, 660f, 40f, 8.0), 0f)
        assertEquals(620f, sungRowY(plain, 660f, 40f, 99.0), 0f)
    }

    /** With the options open under it the page is held higher: the last line can go as far up, and the first stays where it was. */
    @Test
    fun underTheOptionsTheLastLineComesUpFurther() {
        val open = places(FloatArray(10) { 70f }, 10, 600f, LyricShare.ANCHOR_SHEET)
        assertEquals(187f, open.padTop, 0f)
        val top = scrollTarget(open, ten, listOf(9), 39.0, 600f, 35f, LyricShare.ANCHOR_SHEET, creditsFocused = false)
        assertEquals(120f, open.top(9) + 35f - top, 1e-3f)
        assertEquals(open.contentH - 600f, top, 1e-3f)
    }
}
