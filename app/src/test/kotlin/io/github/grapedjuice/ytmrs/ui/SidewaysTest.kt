package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tabs' pill and a slider's knob, in languages read from the left and from the right. */
class SidewaysTest {
    private val wide = 312f
    private val pad = 4f
    private val third = (wide - 2 * pad) / 3f

    @Test
    fun thePillIsUnderItsTab() {
        for (tab in 0..2) {
            val fromStart = pad + third * tab + third / 2f
            assertEquals(fromStart, TabSlide.middle(tab.toFloat(), wide, pad, rtl = false), 0.001f)
            assertEquals(wide - fromStart, TabSlide.middle(tab.toFloat(), wide, pad, rtl = true), 0.001f)
        }
    }

    @Test
    fun thePillFollowsTheFinger() {
        for (rtl in listOf(false, true)) for (dx in listOf(-third, -20f, 35f, third)) {
            val before = TabSlide.middle(1f, wide, pad, rtl)
            val after = TabSlide.middle(TabSlide.dragged(1f, dx, third, rtl), wide, pad, rtl)
            assertEquals(dx, after - before, 0.01f)
        }
    }

    @Test
    fun aSwipeToTheRightGoesToTheTabThere() {
        assertEquals(2, TabSlide.landing(TabSlide.dragged(1f, third * 0.8f, third, rtl = false), Sideways.along(300f, rtl = false) / third))
        assertEquals(0, TabSlide.landing(TabSlide.dragged(1f, third * 0.8f, third, rtl = true), Sideways.along(300f, rtl = true) / third))
        // A flick goes on by itself.
        assertEquals(1, TabSlide.landing(0.3f, 4f))
        assertEquals(0, TabSlide.landing(0.3f, 0f))
    }

    @Test
    fun pastTheEndsItGivesLittle() {
        for (rtl in listOf(false, true)) {
            val out = if (rtl) -third else third
            assertEquals(2.3f, TabSlide.dragged(2f, out, third, rtl), 0.001f)
            assertEquals(-0.3f, TabSlide.dragged(0f, -out, third, rtl), 0.001f)
        }
        assertEquals(2, TabSlide.landing(2.3f, 10f))
        assertEquals(0, TabSlide.landing(-0.3f, -10f))
    }

    @Test
    fun aSlidersKnobIsWhereTheFingerPutIt() {
        for (rtl in listOf(false, true)) {
            for (x in listOf(12f, 60f, 150f, 288f)) assertEquals(x, Sideways.x(Sideways.at(x, 300f, 12f, rtl), 300f, 12f, rtl), 0.001f)
            assertTrue(Sideways.at(-50f, 300f, 12f, rtl) in 0f..1f)
            assertTrue(Sideways.at(900f, 300f, 12f, rtl) in 0f..1f)
        }
        assertEquals(0f, Sideways.at(0f, 300f, 12f, rtl = false), 0f)
        assertEquals(1f, Sideways.at(0f, 300f, 12f, rtl = true), 0f)
    }
}
