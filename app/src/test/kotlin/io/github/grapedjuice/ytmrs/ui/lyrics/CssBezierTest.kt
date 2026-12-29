package io.github.grapedjuice.ytmrs.ui.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class CssBezierTest {
    private val named = mapOf(
        "ease" to Curves.EASE, "easeIn" to Curves.EASE_IN, "easeOut" to Curves.EASE_OUT, "easeInOut" to Curves.EASE_IN_OUT,
        "shift" to Curves.DECO, "scroll" to Curves.SCROLL,
    )

    @Test
    fun theCurvesAreTheDesktops() = MotionCases.each("bezier") {
        val name = json.getValue("curve").toString().trim('"')
        val points = list("points").floats()
        val curve = named.getValue(name)
        val made = CssBezier(points[0], points[1], points[2], points[3])
        val y = list("y").doubles()
        list("x").doubles().forEachIndexed { i, x ->
            same("$name at $x", y[i], curve.at(x).toDouble())
            same("$name from its points at $x", y[i], made.at(x.toFloat()).toDouble())
        }
    }

    @Test
    fun aMixIsNotKeptWithinItsEnds() {
        assertEquals(2f, mix(2f, 4f, 0f), 0f)
        assertEquals(3f, mix(2f, 4f, 0.5f), 0f)
        assertEquals(5f, mix(2f, 4f, 1.5f), 0f)
    }
}
