package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqMotionTest {
    @Test
    fun `a bar goes from a quarter of its room to all of it and back`() {
        assertEquals(0.25f, eqBar(0L, 900), 0.001f)
        assertEquals(1f, eqBar(900L, 900), 0.001f)
        assertEquals(0.25f, eqBar(1800L, 900), 0.001f)
        assertEquals(1f, eqBar(2700L, 900), 0.001f)
    }

    @Test
    fun `it comes down the way it went up`() {
        for (t in 0L..700L step 50L) assertEquals(eqBar(700L - t, 700), eqBar(700L + t, 700), 0.001f)
    }

    @Test
    fun `it never leaves its room`() {
        for (t in 0L..10_000L step 7L) assertTrue(eqBar(t, 1100) in 0.249f..1.001f)
    }

    @Test
    fun `with no time to move in it stands at the top`() {
        assertEquals(1f, eqBar(123L, 0), 0f)
    }
}
