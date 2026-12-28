package io.github.grapedjuice.ytmrs.ui.material

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SquiggleTest {
    /** The wave is cut where the line starts, however far along it that is. */
    @Test
    fun theStartOfTheLineIsFoundOnTheWave() {
        assertEquals(30f, alongTo(30f, 100f) { it }, 0.01f)
        assertEquals(0f, alongTo(-5f, 100f) { it }, 0.01f)
        assertEquals(100f, alongTo(500f, 100f) { it }, 0.01f)
        // A place on a wave: x goes up all the way, but not evenly.
        val x = { d: Float -> d + 0.5f * sin(d / 10f * 2f * PI.toFloat()) }
        val d = alongTo(20f, 100f, x)
        assertEquals(20f, x(d), 0.01f)
    }

    /** However fast the screen is, the wave moves 30 to 45 times a second. */
    @Test
    fun theWaveMovesOnlyOnSomeFrames() {
        for ((hz, times) in listOf(60 to 30, 90 to 45, 120 to 40)) {
            var last = 0L
            var moved = 0
            for (frame in 1..hz * 10) {
                // Frames don't come quite evenly.
                val now = frame * 1_000_000_000L / hz + if (frame % 2 == 0) 300_000L else -300_000L
                if (!squiggleMoves(now - last)) continue
                last = now
                moved++
            }
            assertTrue("$hz Hz: ${moved / 10f}", moved in times * 10 - 2..times * 10 + 2)
        }
    }
}
