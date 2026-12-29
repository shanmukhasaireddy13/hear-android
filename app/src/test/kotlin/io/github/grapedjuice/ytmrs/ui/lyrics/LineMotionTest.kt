package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineMotionTest {
    private val none = Double.POSITIVE_INFINITY

    @Test
    fun theNumbersAreTheDesktops() = MotionCases.constants(
        "wordLead" to LyricSeconds.WORD_LEAD, "lineLead" to LyricSeconds.LINE_LEAD, "timeJump" to LyricSeconds.JUMP,
        "scaleSecs" to LyricSeconds.SCALE, "restScale" to LyricShare.REST_SCALE, "shiftSecs" to LyricSeconds.DECO_IN,
    )

    @Test
    fun theSongJumpsWhenItDoesOnTheDesktop() = MotionCases.each("jumped") {
        equal("jumped", flag("jumped"), jumped(double("songBy"), double("wallBy"), flag("playing"), flag("playedBefore"), flag("first")))
    }

    @Test
    fun linesAreLitWhenTheyAreOnTheDesktop() = MotionCases.each("litLines") {
        val lines = list("lines").map { l -> l.jsonArray.doubles().let { LineTime(it[0], it[1]) } }
        val lights = lines.indices.map { i ->
            LineLight().apply { step(lines[i], nextStart(lines, i), double("t"), 0.0, flag("playing"), jumped = true, moves = true) }
        }
        equal("selected", list("selected").ints(), lights.indices.filter { lights[it].selected })
        equal("lit", list("lit").ints(), lights.indices.filter { lights[it].on })
    }

    /** All the lines here that end were being sung: one that was only made ready doesn't fade, see [aLineOnlyMadeReadyHasNothingToFade]. */
    @Test
    fun aLineEndsAsOnTheDesktop() = MotionCases.each("lineState") {
        val light = LineLight()
        light.selected = flag("wasSelected")
        light.on = light.selected
        if (has("wasExitingFor")) {
            light.exitFor = double("wasExitingFor")
            light.exitAt = 6.06
        }
        light.step(LineTime(2.0, 4.0), 6.0, double("t"), 0.0, flag("playing"), flag("jumped"), moves = true)
        equal("selected", flag("selected"), light.selected)
        equal("leaving", has("exitingFor"), light.leaving)
        if (has("exitingFor")) {
            same("exitingFor", double("exitingFor"), light.exitFor)
            same("exitT", double("exitT"), light.exitAt)
        }
    }

    @Test
    fun aLineGrowsAndShrinksAsOnTheDesktop() = MotionCases.each("lineScale") {
        val scale = lineScale(if (has("sinceStart")) double("sinceStart") else -1.0, if (has("sinceExit")) double("sinceExit") else -1.0)
        same("scale", float("scale"), scale)
    }

    @Test
    fun textUnderALineComesInAsOnTheDesktop() = MotionCases.each("textEntrance") {
        val e = decoIn(double("since"))
        same("alpha", float("alpha"), e)
        same("above", float("aboveEm"), LyricEm.DECO_RISE * (1f - e))
    }

    /** The desktop fades it all the same, so that a line never sung jumps to its full size as the song goes back. */
    @Test
    fun aLineOnlyMadeReadyHasNothingToFade() {
        val light = LineLight()
        val line = LineTime(10.0, 2.0)
        light.step(line, none, 7.99, 0.0, playing = true, jumped = false, moves = true)
        assertFalse(light.selected)
        light.step(line, none, 8.0, 0.01, playing = true, jumped = false, moves = true)
        assertTrue(light.selected && !light.on && light.live)
        light.step(line, none, 2.0, 0.016, playing = true, jumped = true, moves = true)
        assertFalse(light.selected || light.leaving)
        assertEquals(0.95f, light.scale, 0f)
    }

    @Test
    fun aLineFadesByTheWallClockAlsoInAPause() {
        val light = LineLight()
        val line = LineTime(2.0, 2.0)
        light.step(line, 4.0, 3.0, 0.0, playing = true, jumped = false, moves = true)
        assertEquals(1f, light.scale, 0f)
        light.step(line, 4.0, 4.06, 0.016, playing = true, jumped = false, moves = true)
        assertEquals(0.0, light.exitFor, 0.0)
        assertEquals(4.06, light.exitAt, 0.0)
        repeat(4) { light.step(line, 4.0, 4.06, 0.12, playing = false, jumped = false, moves = true) }
        assertEquals(0.48, light.exitFor, 1e-9)
        light.step(line, 4.0, 4.06, 0.12, playing = false, jumped = false, moves = true)
        assertFalse(light.leaving)
    }

    @Test
    fun withoutMovementALineKeepsItsSize() {
        val light = LineLight()
        for (t in listOf(1.0, 2.0, 2.05, 3.0, 9.0)) {
            light.step(LineTime(2.0, 2.0), none, t, 0.016, playing = true, jumped = false, moves = false)
            assertEquals(1f, light.scale, 0f)
            assertFalse(light.moves)
        }
    }

    @Test
    fun theSongTimeIsAheadByTheLead() {
        assertEquals(10.15, songTime(10_000, 0, wordTimed = true), 1e-9)
        assertEquals(10.115, songTime(10_000, 0, wordTimed = false), 1e-9)
        assertEquals(9.85, songTime(10_000, 300, wordTimed = true), 1e-9)
        assertEquals(10.65, songTime(10_000, -500, wordTimed = true), 1e-9)
    }

    @Test
    fun theCreditsBrightenEvenly() {
        // The 0.35 s given there, at the desktop's own pace.
        assertEquals(0.35 * 0.65, LyricSeconds.CREDITS, 1e-9)
        assertEquals(0.2f, creditsShare(0.2f, 0.8f, 0.0), 1e-6f)
        assertEquals(0.5f, creditsShare(0.2f, 0.8f, LyricSeconds.CREDITS / 2), 1e-6f)
        assertEquals(0.8f, creditsShare(0.2f, 0.8f, 5.0), 1e-6f)
    }

    @Test
    fun aLineIsBusyOnlyWhileItChanges() {
        val line = LineTime(10.0, 20.0, words = listOf(WordTime(10.0, 0.0), WordTime(20.0, 0.5)))
        val light = LineLight()
        fun busy(t: Double, of: LineTime = line): Boolean {
            light.step(of, none, t, 0.016, playing = true, jumped = false, moves = true)
            return lineBusy(of, light)
        }
        assertFalse(busy(9.0))
        assertTrue(busy(10.1))
        assertTrue(busy(12.0))
        assertFalse(busy(12.3))
        assertTrue(busy(19.5))
        assertFalse(busy(24.0))
        // The last line never ends. The note of a break is full when the break is over.
        assertFalse(busy(99.0))
        val pause = LineTime(10.0, 20.0, instrumental = true)
        assertTrue(busy(29.0, pause))
        assertFalse(busy(31.0, pause))
    }

    @Test
    fun theNextChangeIsTheNextStartEndOrWord() {
        val lines = listOf(
            LineTime(2.0, 4.0, words = listOf(WordTime(2.0, 0.5), WordTime(4.0, 0.5))),
            LineTime(5.0, 4.0, words = listOf(WordTime(5.0, 0.5))),
            LineTime(12.0, 3.0),
        )
        assertEquals(2.0, nextLineChange(lines, 0.0), 1e-9)
        assertEquals(3.5, nextLineChange(lines, 2.0), 1e-9)
        assertEquals(5.0, nextLineChange(lines, 3.5), 1e-9)
        // The first one is sung on over the second.
        assertEquals(6.05, nextLineChange(lines, 5.0), 1e-9)
        assertEquals(12.0, nextLineChange(lines, 6.05), 1e-9)
        assertEquals(none, nextLineChange(lines, 12.0), 0.0)
        assertEquals(none, nextLineChange(emptyList(), 0.0), 0.0)
        // A word timed to start before its line.
        val early = listOf(LineTime(10.0, 2.0, words = listOf(WordTime(9.0, 0.5))))
        assertEquals(9.0, nextLineChange(early, 0.0), 1e-9)
        assertEquals(10.0, nextLineChange(early, 9.0), 1e-9)
    }
}
