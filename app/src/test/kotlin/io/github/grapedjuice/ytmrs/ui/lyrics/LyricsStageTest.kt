package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.grapedjuice.ytmrs.ui.Follow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * The page's stage: against the desktop's own code, frame by frame on a clock moved by hand, and what its loop asks for.
 */
@RunWith(RobolectricTestRunner::class)
class LyricsStageTest {
    @get:Rule
    val screen = createComposeRule()

    private val reader = Follow()

    // ---- against the desktop

    /** The stage goes by whole px, the desktop by parts of them: with this many px to a dp that makes no difference. */
    private val fine = 256f

    private fun time(line: JsonObject): LineTime {
        val words = line["words"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        return LineTime(
            line.number("start"), line.number("dur"), instrumental = line["instrumental"]?.jsonPrimitive?.boolean == true,
            sungAt = DoubleArray(words.size) { words[it].number("start") }, sungY = FloatArray(words.size) { words[it].number("y").toFloat() * fine },
        )
    }

    /** Lines of these [heights] in dp, the credits last if there is one more. */
    private fun laidFine(times: List<LineTime>, heights: List<Float>, row: Float, wordTimed: Boolean = true, width: Float = 400f) =
        laid(times, heights.map { it * fine }, wordTimed, em = row * fine / LyricEm.ROW, dp = fine, width = width * fine)

    @Test
    fun aViewJustOpenedIsWhereTheDesktopPutsIt() {
        val songs = HashMap<String, List<JsonObject>>()
        MotionCases.each("scrollTarget") {
            val name = json.getValue("name").jsonPrimitive.content
            if (has("lines")) songs[name] = list("lines").map { it.jsonObject }
            val song = songs.getValue(name)
            val heights = song.map { it.number("height").toFloat() } + if (has("credits")) listOf(float("credits")) else emptyList()
            val stage = LyricsStage(Follow())
            val t = double("scrollTime") - LyricSeconds.SCROLL_LEAD
            stage.lay(laidFine(song.map { time(it) }, heights, float("rowHeight")), float("viewHeight") * fine, LyricShare.ANCHOR, t)
            same("scrollTop before the first frame", float("scrollTop"), stage.top / fine, 0.01)
            stage.frame(100.0, t, playing = true)
            same("scrollTop", float("scrollTop"), stage.top / fine, 0.01)
        }
    }

    @Test
    fun aWholeSongLooksAsOnTheDesktop() = MotionCases.each("timelines") {
        val name = json.getValue("name").jsonPrimitive.content
        val song = list("lines").map { it.jsonObject }
        val times = song.map { time(it) }
        val credits = if (has("credits")) listOf(float("credits")) else emptyList()
        val row = float("rowHeight")
        val wordTimed = flag("wordTimed")
        val viewH = float("viewHeight")
        val reader = Follow()
        val stage = LyricsStage(reader, resume = 25.0)
        var width = 400f
        var laid = laidFine(times, song.map { it.number("height").toFloat() } + credits, row, wordTimed, width)
        var lastTop = 0f
        list("frames").forEachIndexed { n, element ->
            val frame = element.jsonObject
            fun flagged(key: String) = frame[key]?.jsonPrimitive?.boolean == true
            val now = frame.number("now")
            val t = frame.number("t")
            val top = frame.number("scrollTop").toFloat()
            frame["width"]?.let { width = it.jsonPrimitive.double.toFloat() }
            frame["heights"]?.jsonArray?.let { laid = laidFine(times, it.floats().toList(), row, wordTimed, width) }
            stage.lay(laid, viewH * fine, LyricShare.ANCHOR, t)
            if ("drag" in frame) {
                stage.dragBy(-frame.number("drag").toFloat() * fine)
            } else if (flagged("reading") && top != lastTop) {
                // The desktop's page coasts by itself; here the system's fling moves it.
                stage.dragBy((top - lastTop) * fine)
            }
            if (flagged("follow")) reader.back()
            stage.frame(now, t, flagged("playing"))

            equal("frame $n: reading", flagged("reading"), reader.manual)
            same("frame $n: scrollTop", top, stage.top / fine)
            equal("frame $n: lit", frame.getValue("lit").jsonArray.ints(), times.indices.filter { stage.light(it).on })
            // There the desktop also shrinks a line that was only made ready.
            val readyOnly = if (name == "seeks" && n in 28..33) 6 else -1
            equal("frame $n: leaving", frame.getValue("exiting").jsonArray.ints() - readyOnly, times.indices.filter { stage.light(it).leaving })
            val places = places(laid.heights, times.size, viewH * fine)
            val y = frame.getValue("y").jsonArray.floats()
            val scale = frame.getValue("scale").jsonArray.floats()
            for (i in y.indices) {
                val ours = (places.top(i) - stage.top + stage.offset(i)) / fine
                val h = places.heights[i] / fine
                if (y[i] > viewH || y[i] + h < 0f) {
                    // Not moved while it isn't seen, but never seen where it isn't.
                    equal("frame $n: block $i is out of view", true, ours >= viewH || ours + h <= 0f)
                } else {
                    same("frame $n: y of block $i", y[i], ours)
                }
                if (i < times.size && i != readyOnly) same("frame $n: scale of line $i", scale[i], stage.scale(i), 0.0005)
            }
            lastTop = top
        }
    }

    // ---- by hand: ten lines of 70, 4 s apart, in a view of 600. Line i is sung from 2 + 4 i on, with the page at 70 i.

    private val ten = List(10) { LineTime(2.0 + 4 * it, 4.0) }

    private fun laid(
        times: List<LineTime> = ten, heights: List<Float> = times.map { 70f }, wordTimed: Boolean = true, em: Float = 30f, dp: Float = 1f, width: Float = 400f,
        moves: Boolean = true, snaps: Boolean = false, translation: String? = null,
    ): LaidLyrics {
        val faces = LyricsFaces(Typeface.DEFAULT, Typeface.DEFAULT, Typeface.DEFAULT)
        val style = LyricsStyle(em, dp, width, RowAlign.Left, 1f, faces, language = null, moves = moves, snaps = snaps)
        val lines = times.mapIndexed { i, time -> LaidLine(i, time, RowAlign.Left, heights[i], translation = translation?.let { still(it) }) }
        val credits = heights.getOrNull(times.size)?.let { LaidCredits(RowAlign.Left, it, writers = null, links = emptyList()) }
        return LaidLyrics(style, lines, credits, wordTimed)
    }

    private fun still(text: String): LaidStill {
        val paint = TextPaint()
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 200).build()
        return LaidStill(StillText(layout, LyricFont(paint, 20f, 16f, 20f), 200f, 20f), 0f, 0f)
    }

    private fun LyricsStage.open(laid: LaidLyrics = laid(), t: Double = 7.0) = lay(laid, 600f, LyricShare.ANCHOR, t)

    private fun LyricsStage.y(i: Int, laid: LaidLyrics) = places(laid.heights, laid.lines.size, 600f).top(i) - top + offset(i)

    private fun LyricsStage.assertStill(laid: LaidLyrics) = laid.lines.indices.forEach { assertEquals("line $it", 0f, offset(it), 0f) }

    @Test
    fun reduceMotionJumps() {
        val stage = LyricsStage(reader)
        val laid = laid(moves = false, snaps = true)
        stage.open(laid)
        stage.frame(100.0, 7.0, playing = true)
        assertEquals(70f, stage.top, 0f)
        for (k in 1..200) {
            stage.frame(100.0 + k * 0.016, 7.0 + k * 0.016, playing = true)
            stage.assertStill(laid)
            for (i in ten.indices) assertEquals(1f, stage.scale(i), 0f)
        }
        // Line 2 starts at 10: the page is there half a second before.
        assertEquals(140f, stage.top, 0f)
    }

    @Test
    fun whileLinesArePickedNothingFollows() {
        val stage = LyricsStage(reader)
        val laid = laid()
        stage.open(laid)
        stage.frame(100.0, 7.0, playing = true)
        stage.hold(true)
        for (k in 1..80) stage.frame(100.0 + k * 0.1, 7.0 + k * 0.1, playing = true)
        assertEquals(70f, stage.top, 0f)
        stage.assertStill(laid)
        stage.hold(false)
        stage.frame(108.016, 15.016, playing = true)
        assertEquals(210f, stage.top, 0f)
        assertEquals(140f, stage.offset(3), 0.01f)
    }

    @Test
    fun afterItWasAwayItOpensInPlace() {
        val stage = LyricsStage(reader)
        val laid = laid()
        stage.open(laid)
        stage.frame(100.0, 7.0, playing = true)
        stage.leave()
        stage.open(laid, t = 31.0)
        assertEquals(490f, stage.top, 0f)
        assertEquals(7, stage.current)
        stage.frame(200.0, 31.1, playing = true)
        assertEquals(490f, stage.top, 0f)
        stage.assertStill(laid)
    }

    @Test
    fun theWayBackEndsACoastingPage() {
        val stage = LyricsStage(reader)
        stage.open()
        stage.frame(100.0, 7.0, playing = true)
        stage.touching(true)
        assertEquals(50f, stage.dragBy(50f), 0f)
        assertEquals(120f, stage.top, 0f)
        assertTrue(reader.manual)
        stage.frame(100.016, 7.016, playing = true)
        reader.back()
        assertEquals(0f, stage.dragBy(50f), 0f)
        stage.frame(100.032, 7.032, playing = true)
        assertEquals("on its way back", 70f, stage.top, 0f)
        assertEquals(0f, stage.dragBy(50f), 0f)
        stage.touching(false)
        stage.frame(100.048, 7.048, playing = true)
        assertFalse(reader.manual)
        assertEquals(70f, stage.top, 0f)
    }

    /** Reads on 200 px further down from 7.0 on, to the wall time 100.016 and the song time 7.016. */
    private fun reading(): LyricsStage {
        val stage = LyricsStage(reader)
        stage.open()
        stage.frame(100.0, 7.0, playing = true)
        stage.dragBy(200f)
        stage.frame(100.016, 7.016, playing = true)
        assertTrue(reader.manual)
        assertEquals(270f, stage.top, 0f)
        return stage
    }

    @Test
    fun aSeekEndsTheReading() {
        val stage = reading()
        // The place shows it a frame before the player tells.
        stage.frame(100.032, 31.0, playing = true)
        assertTrue(reader.manual)
        assertEquals(270f, stage.top, 0f)
        stage.sought()
        stage.frame(100.048, 31.016, playing = true)
        assertFalse(reader.manual)
        assertEquals(490f, stage.top, 0f)
        assertEquals("in one move", 220f, stage.offset(7), 0.01f)
    }

    @Test
    fun aSeekInAPauseEndsTheReading() {
        val stage = reading()
        stage.frame(100.032, 7.016, playing = false)
        stage.sought()
        stage.frame(102.0, 15.0, playing = false)
        assertFalse(reader.manual)
        assertEquals(210f, stage.top, 0f)
    }

    @Test
    fun aPauseOrACorrectionDoesNotEndTheReading() {
        val stage = reading()
        stage.frame(100.032, 7.016, playing = false)
        stage.frame(102.0, 7.016, playing = false)
        stage.frame(102.016, 7.016, playing = true)
        // A guest in a jam, put back in step with the host.
        stage.sought()
        stage.frame(102.032, 7.432, playing = true)
        assertTrue(reader.manual)
        assertEquals(270f, stage.top, 0f)
        // Nor does a jump nobody tells of.
        stage.frame(102.048, 15.0, playing = true)
        assertTrue(reader.manual)
        assertEquals(270f, stage.top, 0f)
    }

    @Test
    fun aSmallMoveInAPauseIsDrawn() {
        val stage = LyricsStage(reader)
        stage.open()
        stage.frame(100.0, 7.0, playing = false)
        stage.frame(100.016, 7.0, playing = false)
        val before = stage.tick(1)
        stage.frame(100.032, 7.0, playing = false)
        assertEquals(before, stage.tick(1))
        stage.frame(100.048, 7.1, playing = false)
        assertEquals(before + 1, stage.tick(1))
    }

    @Test
    fun aNewLayoutGoesOnFromWhereTheLinesAre() {
        val stage = LyricsStage(reader)
        val before = laid()
        stage.open(before)
        stage.frame(100.0, 7.0, playing = false)
        val was = List(6) { stage.y(it, before) }
        val after = laid(heights = ten.map { 100f }, translation = "a translation")
        stage.lay(after, 600f, LyricShare.ANCHOR, 7.0)
        for (i in was.indices) assertEquals("line $i before the next frame", was[i], stage.y(i, after), 0.01f)
        assertEquals(0f, stage.light(1).translation, 0f)
        // Long after the last frame: in a pause there were none.
        stage.frame(130.0, 7.0, playing = false)
        for (i in was.indices) assertEquals("line $i as it begins", was[i], stage.y(i, after), 0.01f)
        assertEquals(0f, stage.light(1).translation, 0f)
        stage.frame(130.1, 7.0, playing = false)
        assertEquals(decoIn(130.1 - 130.0), stage.light(1).translation, 0.001f)
        stage.frame(132.0, 7.0, playing = false)
        stage.assertStill(after)
        // Its middle is where the line's is held.
        assertEquals(600f * LyricShare.ANCHOR, stage.y(1, after) + 50f, 0.5f)
        assertEquals(1f, stage.light(1).translation, 0f)
        // The same text in another layout doesn't come in again.
        stage.lay(laid(heights = ten.map { 90f }, translation = "a translation"), 600f, LyricShare.ANCHOR, 7.0)
        assertEquals(1f, stage.light(1).translation, 0f)
    }

    @Test
    fun aTextSeenBeforeIsThereAtOnce() {
        val stage = LyricsStage(reader)
        val with = laid(translation = "a translation")
        stage.open(with)
        stage.frame(100.0, 7.0, playing = false)
        assertEquals(0f, stage.light(1).translation, 0f)
        stage.frame(101.0, 7.0, playing = false)
        assertEquals(1f, stage.light(1).translation, 0f)
        // Switched off and on again.
        stage.lay(laid(), 600f, LyricShare.ANCHOR, 7.0)
        stage.frame(102.0, 7.0, playing = false)
        stage.lay(laid(translation = "a translation"), 600f, LyricShare.ANCHOR, 7.0)
        stage.frame(103.0, 7.0, playing = false)
        assertEquals(1f, stage.light(1).translation, 0f)
        // Another one still comes in.
        stage.lay(laid(translation = "another one"), 600f, LyricShare.ANCHOR, 7.0)
        stage.frame(104.0, 7.0, playing = false)
        assertEquals(0f, stage.light(1).translation, 0f)
    }

    @Test
    fun aLineIsDrawnAgainOnlyWhenItChanges() {
        val stage = LyricsStage(reader)
        stage.open()
        stage.frame(100.0, 7.0, playing = true)
        stage.frame(100.016, 7.016, playing = true)
        val ticks = List(4) { stage.tick(it) }
        for (k in 2..60) stage.frame(100.0 + k * 0.016, 7.0 + k * 0.016, playing = true)
        // Nothing starts or ends until 10, and there are no words.
        assertEquals(ticks, List(4) { stage.tick(it) })
        for (k in 61..200) stage.frame(100.0 + k * 0.016, 7.0 + k * 0.016, playing = true)
        assertEquals(ticks[0], stage.tick(0))
        assertTrue(stage.tick(1) > ticks[1])
        assertTrue(stage.tick(2) > ticks[2])
    }

    // ---- the loop, on frames given by hand; the waits go by the test's clock

    private val clock = BroadcastFrameClock()
    private var place = 0.0
    private var from = 0L
    private var speed = 0.0

    private fun ms() = screen.mainClock.currentTime
    private fun song() = place + (ms() - from) / 1000.0 * speed

    /** The song is at [t] now, and goes on at [speed]: 0 in a pause. */
    private fun setSong(t: Double, speed: Double) {
        place = t
        from = ms()
        this.speed = speed
    }

    private fun start(stage: LyricsStage) {
        screen.mainClock.autoAdvance = false
        screen.setContent { LaunchedEffect(Unit) { withContext(clock) { stage.run({ song() }) { speed > 0.0 } } } }
    }

    /** Lets [millis] go by with a frame every 8, as at 120 Hz. How many were asked for. */
    private fun pass(millis: Long): Int {
        var asked = 0
        repeat((millis / 8).toInt()) {
            screen.mainClock.advanceTimeBy(8, ignoreFrameDuration = true)
            if (clock.hasAwaiters) {
                asked++
                screen.runOnUiThread { clock.sendFrame(ms() * 1_000_000) }
            }
        }
        return asked
    }

    @Test
    fun pausedItAsksForNoFrames() {
        val stage = LyricsStage(reader)
        val laid = laid()
        setSong(7.0, speed = 0.0)
        stage.open(laid)
        start(stage)
        pass(3000)
        assertEquals(0, pass(20_000))
        // A jump in a pause moves the page, and then it rests again.
        setSong(15.0, speed = 0.0)
        stage.wake()
        assertTrue(pass(200) > 10)
        assertEquals(210f, stage.top, 0f)
        assertTrue(abs(stage.offset(3)) > 1f)
        pass(3000)
        stage.assertStill(laid)
        assertEquals(0, pass(20_000))
    }

    @Test
    fun aPauseStillEndsTheReading() {
        val stage = LyricsStage(reader)
        setSong(7.0, speed = 0.0)
        stage.open()
        start(stage)
        pass(1000)
        stage.dragBy(200f)
        pass(1000)
        assertTrue(reader.manual)
        assertEquals(0, pass(3000))
        assertEquals(270f, stage.top, 0f)
        pass(1200)
        assertFalse(reader.manual)
        assertEquals(70f, stage.top, 0f)
    }

    /** Three lines without word times, 10 s apart from 1 on, their words 50 ms apart. */
    private val lineTimed = List(3) { i -> LineTime(1.0 + 10 * i, 10.0, words = List(3) { WordTime(1.0 + 10 * i + it * LyricSeconds.STAGGER, 0.0) }) }

    @Test
    fun aLineTimedSongAsksForNoneBetweenItsLines() {
        val stage = LyricsStage(reader)
        val laid = laid(lineTimed, wordTimed = false)
        setSong(1.5, speed = 1.0)
        stage.open(laid)
        start(stage)
        assertTrue(pass(3504) > 0)
        assertEquals(0, pass(4000))
        // Half a second before the next line the page sets off, in time.
        pass(1480)
        assertEquals(0f, stage.top, 0f)
        pass(80)
        assertEquals(70f, stage.top, 0f)
        assertTrue(stage.offset(1) > 60f)
        pass(560)
        assertEquals(1, stage.current)
    }

    @Test
    fun aFasterSongIsNoJump() {
        val stage = LyricsStage(reader)
        val laid = laid(lineTimed, wordTimed = false)
        setSong(1.5, speed = 2.0)
        stage.open(laid)
        start(stage)
        while (song() < 10.4) {
            pass(8)
            assertEquals("at ${song()}", 0f, stage.top, 0f)
        }
        pass(120)
        assertEquals(70f, stage.top, 0f)
    }

    @Test
    fun whileOnlyWordsLightItIsDrawnSixtyTimesASecond() {
        val stage = LyricsStage(reader)
        val words = List(40) { WordTime(it * 0.5, 0.5) }
        val laid = laid(listOf(LineTime(0.0, 20.0, words = words)))
        setSong(5.0, speed = 1.0)
        stage.open(laid)
        start(stage)
        pass(1000)
        val before = stage.tick(0)
        pass(1000)
        val drawn = stage.tick(0) - before
        assertTrue("$drawn times", drawn in 50..63)
    }
}
