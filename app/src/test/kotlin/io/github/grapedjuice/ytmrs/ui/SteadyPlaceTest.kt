package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SteadyPlaceTest {
    private val steady = SteadyPlace()

    private fun at(playerMs: Long, mediaId: String? = "a", jumps: Int = 0) = steady.at(playerMs, mediaId, jumps)

    /**
     * The controller as the screen reads it: it counts on by the clock from the last place it was
     * pushed, and a push, every 3 s, tells a place that was already some ms old.
     */
    private class Controller(private val speed: Float) {
        private val ages = longArrayOf(40, 210, 30, 180, 20, 200)

        fun positionAt(t: Long): Long {
            val push = t / 3000
            val pushed = 10_000 + ((push * 3000 - ages[(push % ages.size).toInt()]) * speed).toLong()
            return pushed + ((t - push * 3000) * speed).toLong()
        }
    }

    private fun playsOn(speed: Float) {
        val controller = Controller(speed)
        var raw = controller.positionAt(0)
        var shown = at(raw)
        var stepsBack = 0
        for (t in 16L..30_000L step 16) {
            val next = controller.positionAt(t)
            if (next < raw) stepsBack++
            raw = next
            val show = at(raw)
            assertTrue("shown went back at $t ms: $shown to $show", show >= shown)
            // Never further from the player than the largest correction.
            assertTrue("shown $show, player $raw at $t ms", show - raw in 0..(190 * speed).toLong())
            shown = show
        }
        assertTrue("the player's own place should step back", stepsBack > 0)
    }

    @Test
    fun oldPlacesPushedByThePlayerAreNotSeen() = playsOn(1f)

    @Test
    fun norAtHalfSpeed() = playsOn(0.5f)

    @Test
    fun norAtDoubleSpeed() = playsOn(2f)

    @Test
    fun soundStartingAfterPlayDoesNotStepBack() {
        // The clock runs from Play, 150 ms ahead of the sound, until the player says where it is.
        var shown = at(5_000)
        for (truth in 4_866L..5_346L step 16) shown = at(truth + 150)
        val before = shown
        assertEquals(before, at(5_362))
        assertEquals(before, at(before - 1))
        // Caught up: the player's own place again.
        assertEquals(before + 4, at(before + 4))
        assertEquals(before + 20, at(before + 20))
    }

    @Test
    fun aSeekFarBackIsTakenBeforeItsNews() {
        at(60_000)
        assertEquals(10_000, at(10_000))
        assertEquals(10_016, at(10_016))
        // Exactly the limit is a seek too.
        assertEquals(9_016, at(9_016))
    }

    @Test
    fun aShortSeekBackIsTakenWithItsNews() {
        at(60_000)
        assertEquals(60_000, at(59_700))
        assertEquals(59_716, at(59_716, jumps = 1))
    }

    @Test
    fun aNewSongStartsWhereThePlayerSays() {
        at(200_000)
        assertEquals(30, at(30))
        assertEquals(30, at(30, mediaId = "b"))
        // From under a second in: only the song's id tells.
        at(800, mediaId = "b")
        assertEquals(0, at(0, mediaId = "c"))
    }

    @Test
    fun aSongOnRepeatStartsOver() {
        at(700)
        assertEquals(5, at(5, jumps = 1))
    }

    @Test
    fun aPauseKeepsThePlaceAndPlayingOnDoesNotStepBack() {
        at(8_000)
        assertEquals(8_000, at(8_000))
        assertEquals(8_000, at(7_880))
        assertEquals(8_000, at(7_960))
        assertEquals(8_012, at(8_012))
    }

    @Test
    fun aSmallCorrectionFromAComputerIsHeldAndALargeOneTaken() {
        at(30_000)
        assertEquals(30_000, at(29_600))
        assertEquals(28_500, at(28_500))
    }

    @Test
    fun theSungLineDoesNotGoBackOverItsStart() {
        val lines = listOf(LyricLine(1000, 3000, "one"), LyricLine(3000, 6000, "two"))
        fun line(playerMs: Long) = LyricsTiming.lineAt(lines, at(playerMs))
        assertEquals(0, line(2_900))
        assertEquals(1, line(3_010))
        assertEquals(1, line(2_850))
        assertEquals(1, line(3_040))
    }
}
