package io.github.grapedjuice.ytmrs.ui.stats

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarChartTest {
    private val minute = 60_000L

    @Test
    fun theLineIsARoundAmountUnderTheTallest() {
        assertNull(ChartScale.line(59_000))
        assertEquals(1 * minute, ChartScale.line(minute))
        assertEquals(30 * minute, ChartScale.line(59 * minute))
        assertEquals(60 * minute, ChartScale.line(119 * minute))
        assertEquals(120 * minute, ChartScale.line(170 * minute))
        assertEquals(115_200 * minute, ChartScale.line(10_000_000 * minute))
    }

    @Test
    fun labelsThatWouldTouchAreLeftOut() {
        val centers = floatArrayOf(10f, 30f, 50f, 70f)
        assertArrayEquals(booleanArrayOf(true, true, true, true), ChartScale.room(floatArrayOf(14f, 14f, 14f, 14f), centers, 4f))
        assertArrayEquals(booleanArrayOf(true, false, true, false), ChartScale.room(floatArrayOf(24f, 24f, 24f, 24f), centers, 4f))
        // Nothing to write takes no room.
        assertArrayEquals(booleanArrayOf(false, true, false, true), ChartScale.room(floatArrayOf(0f, 30f, 0f, 20f), centers, 4f))
    }

    @Test
    fun aChangeIsAWholePercent() {
        assertEquals(12, percentChange(1.12))
        assertEquals(50, percentChange(0.5))
        assertEquals(0, percentChange(1.004))
        assertEquals(200, percentChange(3.0))
    }
}
