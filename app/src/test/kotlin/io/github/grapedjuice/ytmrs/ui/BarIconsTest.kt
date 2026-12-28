package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The status bar's icons over a cover: the ones that read there, with a shade only where neither do. */
class BarIconsTest {
    private fun ends(left: Float, right: Float) = BarEnds(BarEnd(left, left), BarEnd(right, right))

    private fun even(gray: Float) = ends(gray, gray)

    /** All of that end of the bar is [gray]. */
    private fun assertEven(gray: Float, end: BarEnd) {
        assertEquals(gray, end.darkest, 0.001f)
        assertEquals(gray, end.lightest, 0.001f)
    }

    /** What is behind the icons once the shade they asked for is over it. */
    private fun shaded(gray: Float, dark: Boolean, strength: Float) = if (dark) gray + (1f - gray) * strength else gray * (1f - strength)

    @Test
    fun aWhiteCoverHasDarkIconsAndABlackOneWhite() {
        for (own in listOf(false, true)) {
            assertTrue(BarSums.dark(even(1f), own))
            assertFalse(BarSums.dark(even(0f), own))
            assertEquals(0f, BarSums.shade(even(1f), dark = true), 0f)
            assertEquals(0f, BarSums.shade(even(0f), dark = false), 0f)
        }
    }

    @Test
    fun anEvenCoverNeedsNoShade() {
        for (i in 0..255) for (own in listOf(false, true)) {
            val ends = even(i / 255f)
            val dark = BarSums.dark(ends, own)
            assertTrue("$i", BarSums.worst(dark, ends) >= BarSums.READS)
            assertEquals("$i", 0f, BarSums.shade(ends, dark), 0f)
        }
    }

    @Test
    fun thePagesOwnIconsStayWhereTheyRead() {
        // Both read on this gray.
        val middle = even(CoverBlur.encoded(0.18f))
        assertTrue(BarSums.dark(middle, own = true))
        assertFalse(BarSums.dark(middle, own = false))
    }

    @Test
    fun aMixedTopHasTheBetterIconsAndAsMuchShadeAsTheyNeed() {
        for (left in 0..20) for (right in 0..20) for (own in listOf(false, true)) {
            val ends = ends(left / 20f, right / 20f)
            val dark = BarSums.dark(ends, own)
            val shade = BarSums.shade(ends, dark)
            assertTrue(shade in 0f..BarSums.MOST_SHADE)
            if (BarSums.worst(dark, ends) < BarSums.READS) {
                assertTrue(BarSums.worst(dark, ends) >= BarSums.worst(!dark, ends))
                assertTrue(shade > 0f)
            }
            // Short of the most there is, it is enough.
            if (shade < BarSums.MOST_SHADE) {
                for (gray in listOf(ends.darkest, ends.lightest)) assertTrue("$ends", BarSums.contrast(dark, shaded(gray, dark, shade)) >= BarSums.READS - 0.01f)
            }
        }
    }

    @Test
    fun scrollingDoesNotMakeThemFlicker() {
        // From a white cover to a dark page and back: one change each way.
        for (way in listOf(0..100, 100 downTo 0)) {
            var now = BarSums.dark(even(way.first / 100f), own = false)
            var changes = 0
            for (i in way) {
                val next = BarSums.next(even(i / 100f), now)
                if (next != now) changes++
                now = next
            }
            assertEquals(1, changes)
            assertEquals(way.last == 100, now)
        }
        // Where both are about as good, whichever are there stay.
        val middle = even(CoverBlur.encoded(0.18f))
        assertTrue(BarSums.next(middle, now = true))
        assertFalse(BarSums.next(middle, now = false))
    }

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun aCoverIsMeasuredWhereTheIconsAre() {
        // White above and black below; the clock is over the white.
        val light = CoverLight.of(IntArray(64 * 64) { if (it / 64 < 16) white else black }, 64, 64)!!
        val top = CoverTop(light, light)
        assertEven(1f, top.ends(360f, 360f, 0f, 40f).left)
        assertEven(0f, top.ends(360f, 360f, 180f, 220f).right)
        // A wide screen cuts it off above and below, evenly: what is up there is further down it.
        assertEven(0f, top.ends(1000f, 360f, 0f, 40f).left)
    }

    @Test
    fun theClockAndTheBatteryAreMeasuredApart() {
        val light = CoverLight.of(IntArray(64 * 64) { if (it % 64 < 32) white else black }, 64, 64)!!
        val ends = CoverTop(light, light).ends(360f, 360f, 0f, 40f)
        assertEven(1f, ends.left)
        assertEven(0f, ends.right)
        // Two covers beside each other: a white one and a black one.
        val two = CoverTop(CoverLight.of(Color.White), CoverLight.of(Color.Black), halves = true).ends(360f, 360f, 0f, 40f)
        assertEven(1f, two.left)
        assertEven(0f, two.right)
    }

    /** What is behind the status bar on an artist's page with a face between long dark hair, from the left to the right of the screen, as gray channels of 255. */
    private val hair = intArrayOf(
        189, 157, 112, 73, 51, 40, 38, 34, 33, 60, 116, 152, 176, 184, 187, 189, 190, 190, 190, 190,
        189, 188, 187, 186, 186, 184, 183, 181, 175, 152, 125, 80, 34, 34, 37, 51, 58, 59, 95, 148,
    )

    @Test
    fun theDarkestPlaceBehindTheClockCounts() {
        // The photo is three times as wide as the screen, with a light wall on both sides of what is seen of it.
        val row = IntArray(120) { if (it in 40 until 80) hair[it - 40] else 200 }
        val light = CoverLight.of(IntArray(120 * 40) { row[it % 120].let { g -> 0xFF shl 24 or (g shl 16) or (g shl 8) or g } }, 120, 40)!!
        val ends = CoverTop(light, light).ends(360f, 360f, 0f, 40f)
        assertTrue("$ends", ends.left.darkest < 0.16f && ends.right.darkest < 0.16f)
        for (own in listOf(false, true)) assertFalse(BarSums.dark(ends, own))
        assertTrue(BarSums.contrast(false, shaded(ends.lightest, false, BarSums.shade(ends, dark = false))) >= BarSums.READS - 0.01f)
        // On the hair itself they read by far.
        assertTrue(BarSums.contrast(false, ends.left.darkest) > 12f)
    }

    @Test
    fun whatIsBesideTheIconsDoesNotCount() {
        // Black but for the middle of the screen and its very edges.
        val row = IntArray(100) { if (it in 27 until 73 || it < 3 || it >= 97) white else black }
        val light = CoverLight.of(IntArray(100 * 100) { row[it % 100] }, 100, 100)!!
        val ends = CoverTop(light, light).ends(360f, 360f, 0f, 40f)
        assertEquals(0f, ends.lightest, 0.001f)
    }

    @Test
    fun aVerySmallPictureIsMeasuredTooAndNoneIsNot() {
        assertEquals(1f, CoverLight.of(intArrayOf(white), 1, 1)!!.all, 0.001f)
        assertNull(CoverLight.of(IntArray(0), 0, 0))
    }

    @Test
    fun scrolledAwayThePageIsUnderTheIcons() {
        val top = CoverTop(CoverLight.of(Color.White), CoverLight.of(Color.White))
        fun at(y: Float, still: Boolean = false) = CoverFade.under(top, 360f, 40f, y, still, dim = 0f, beneath = 0.1f).left.lightest
        assertEquals(1f, at(0f), 0.001f)
        assertEquals(1f, at(-40f), 0.001f)
        assertEquals(0.1f, at(300f), 0.001f)
        assertEquals(0.1f, at(300f, still = true), 0.001f)
        var last = 1f
        for (y in 0..300 step 5) {
            val now = at(y.toFloat())
            assertTrue(now <= last + 0.0001f)
            last = now
        }
        // "Dim bright covers" darkens it.
        assertEquals(0.6f, CoverFade.under(top, 360f, 40f, 0f, still = false, dim = 0.4f, beneath = 0.1f).left.lightest, 0.001f)
    }
}
