package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAmountTest {
    /** The app's own pace, one twice as slow and one twice as fast. */
    private val paces = listOf(19.5f, 9.75f, 39f)
    private val places = (0..20).map { it / 20f }
    private val speeds = listOf(-1000f, -40f, -12f, -5f, -1f, -0.1f, 0f, 0.1f, 1f, 5f, 12f, 40f, 1000f)

    private fun eachGlide(check: (from: Float, v: Float, to: Float, pace: Float) -> Unit) {
        for (pace in paces) for (from in places) for (speed in speeds) for (to in listOf(0f, 1f)) {
            check(from, glideSpeed(from, speed, pace), to, pace)
        }
    }

    @Test
    fun `a glide never leaves 0 to 1, however fast the finger was`() = eachGlide { from, v, to, pace ->
        for (i in 0..400) {
            val at = glideAt(from, v, to, pace, i * 0.004f)
            assertTrue("from $from at $v to $to, pace $pace: $at", at >= -0.0001f && at <= 1.0001f)
        }
    }

    @Test
    fun `a glide starts where it is and ends where it goes`() = eachGlide { from, v, to, pace ->
        assertEquals(from, glideAt(from, v, to, pace, 0f), 0.0001f)
        assertEquals(to, glideAt(from, v, to, pace, 20f / pace), 0.001f)
    }

    @Test
    fun `once a glide goes toward its end it doesn't turn around`() = eachGlide { from, v, to, pace ->
        var nearing = false
        var last = kotlin.math.abs(from - to)
        for (i in 1..400) {
            val left = kotlin.math.abs(glideAt(from, v, to, pace, i * 0.004f) - to)
            if (left < last - 0.0001f) nearing = true
            if (nearing) assertTrue("from $from at $v to $to, pace $pace", left <= last + 0.0001f)
            last = left
        }
    }

    @Test
    fun `a glide goes on as fast as the finger went`() {
        val v = glideSpeed(0.6f, -3f, 19.5f)
        assertEquals(-3f, v, 0f)
        val step = 0.0001f
        assertEquals(-3f, (glideAt(0.6f, v, 0f, 19.5f, step) - 0.6f) / step, 0.05f)
    }

    @Test
    fun `the finger's speed is held to what the way left allows`() {
        assertEquals(12f, glideSpeed(0f, 100f, 19.5f), 0f)
        assertEquals(-12f, glideSpeed(1f, -100f, 19.5f), 0f)
        assertEquals(-1.95f, glideSpeed(0.1f, -12f, 19.5f), 0.0001f)
        assertEquals(1.95f, glideSpeed(0.9f, 12f, 19.5f), 0.0001f)
        assertEquals(0f, glideSpeed(1f, 5f, 19.5f), 0f)
        assertEquals(0f, glideSpeed(0f, -5f, 19.5f), 0f)
        assertEquals(0f, glideSpeed(0.5f, Float.NaN, 19.5f), 0f)
    }
}
