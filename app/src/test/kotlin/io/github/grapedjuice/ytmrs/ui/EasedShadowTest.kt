package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

class EasedShadowTest {
    /** How much of a shadow is left [away] from a long straight side of its shape, for a blur of [radius]. */
    private fun left(away: Float, radius: Float): Double {
        val z = away / ShadowBlur.sigma(radius).toDouble()
        val step = 0.001
        return (0 until 6000).sumOf { exp(-(z + it * step).let { x -> x * x } / 2) * step } / sqrt(2 * PI)
    }

    /** Where a shadow's picture ends there is less than half a step of a screen's colors left, however strong it is and whatever it is on. */
    @Test
    fun aShadowIsOverWhereItsPictureEnds() {
        for (radius in listOf(4f, 14f, 20f, 24f, 30f, 40f, 50f)) {
            assertTrue("$radius", left(ShadowBlur.room(radius).toFloat(), radius) * 0.6 * 255 < 0.5)
            // At its radius, where such a picture usually ends, there are several.
            if (radius >= 14f) assertTrue("$radius", left(radius, radius) * 0.6 * 255 > 4)
        }
        assertEquals(0, ShadowBlur.room(0f))
    }
}
