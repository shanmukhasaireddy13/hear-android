package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random

/** The blurred cover: soft, in the cover's colors, and never in the way of the text over it. */
class CoverBlurTest {
    private val side = CoverBlur.SIDE

    private fun cover(at: (x: Int, y: Int) -> Int) = IntArray(side * side) { at(it % side, it / side) or (0xFF shl 24) }

    private fun flat(rgb: Int) = cover { _, _ -> rgb }

    private val halves = cover { x, _ -> if (x < side / 2) 0xE02020 else 0x2040E0 }
    private val noise = Random(7).let { r -> cover { _, _ -> r.nextInt(0x1000000) } }

    private fun light(argb: Int): Double {
        fun part(shift: Int): Double = ((argb shr shift and 0xFF) / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
    }

    private fun near(want: Int, got: Int, by: Int = 2) {
        for (shift in listOf(16, 8, 0)) {
            assertTrue("wanted ${Integer.toHexString(want)}, got ${Integer.toHexString(got)}", abs((want shr shift and 0xFF) - (got shr shift and 0xFF)) <= by)
        }
    }

    @Test
    fun oneColorStaysThatColor() {
        // Bright enough not to be tinted.
        val soft = CoverBlur.soften(flat(0xA0C0E0), Color.Red)
        for (i in 0 until side * side step 97) {
            assertEquals(0xA0 / 255f, soft[i * 3], 0.01f)
            assertEquals(0xC0 / 255f, soft[i * 3 + 1], 0.01f)
            assertEquals(0xE0 / 255f, soft[i * 3 + 2], 0.01f)
        }
    }

    @Test
    fun aGrayCoverGetsNoTint() {
        val soft = CoverBlur.soften(cover { x, y -> if ((x / 8 + y / 8) % 2 == 0) 0x101010 else 0x606060 }, Color.Red)
        for (i in 0 until side * side) {
            assertEquals(soft[i * 3], soft[i * 3 + 1], 0.001f)
            assertEquals(soft[i * 3], soft[i * 3 + 2], 0.001f)
        }
    }

    @Test
    fun theBlurLeavesNoEdge() {
        val soft = CoverBlur.soften(halves, Color(0xFFE02020))
        val row = side / 2 * side
        for (x in 1 until side) assertTrue(abs(soft[(row + x) * 3] - soft[(row + x - 1) * 3]) < 0.08f)
        // And is itself on either side.
        assertTrue(soft[row * 3] > soft[row * 3 + 2])
        assertTrue(soft[(row + side - 1) * 3] < soft[(row + side - 1) * 3 + 2])
    }

    @Test
    fun nothingIsTooBrightOrTooDarkForItsText() {
        for (px in listOf(flat(0xFFFFFF), flat(0x000000), flat(0xFFFF00), flat(0x0000FF), halves, noise)) {
            val soft = CoverBlur.soften(px, Color.Yellow)
            for (look in listOf(CoverLook(level = 2f), CoverLook(level = 1f, saturation = 4f), CoverLook(level = 0f))) {
                val dark = CoverBlur.grade(soft, look, 0f, CoverBlur.PAGE_MOST, light = false)
                assertTrue(dark.all { light(it) <= CoverBlur.PAGE_MOST + 0.002 })
                val pale = CoverBlur.grade(soft, look, 0f, CoverBlur.LIGHT_LEAST, light = true)
                assertTrue(pale.all { light(it) >= CoverBlur.LIGHT_LEAST - 0.01 })
            }
        }
    }

    @Test
    fun aBrightCoverIsTakenDown() {
        assertEquals(0.6f, CoverBlur.levelFor(0.6f, 0.3f), 0.0001f)
        // Never more than 0.3 of white shows, and a brighter cover never shows less than a darker one.
        val shown = (0..20).map { it / 20f * CoverBlur.levelFor(0.6f, it / 20f) }
        assertTrue(shown.all { it <= 0.3f })
        for (i in 1..20) assertTrue(shown[i] >= shown[i - 1])
    }

    @Test
    fun aCoverThatIsNotWarpedIsItself() {
        assertArrayEquals(noise, CoverBlur.warp(noise, CoverLook(warp = 0f, zoom = 1f), edges = 0f))
        // One color is that color however it is pushed around, a little darker in the corners.
        val warped = CoverBlur.warp(flat(0x204060), CoverLook(warp = 4f), edges = 0.3f)
        near(0x204060, warped[side * side / 2 + side / 2])
        near(0x1B3652, warped[0])
    }

    @Test
    fun theNoiseIsSmoothAndInRange() {
        assertEquals(0f, CoverBlur.noise(0f, 0f), 0.0001f)
        fun at(i: Int) = (-3f + i * 0.01f).let { CoverBlur.noise(it, 1.1f + it * 0.3f) }
        for (i in 1..4000) {
            assertTrue(abs(at(i)) <= 1.01f)
            assertTrue("a step at $i", abs(at(i) - at(i - 1)) < 0.12f)
        }
    }
}
