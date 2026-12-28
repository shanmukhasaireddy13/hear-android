package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How small a page's title and the tabs' names get where there is little room. */
class FitLineTest {
    /** Every size from the largest down, asked one after another. */
    private fun oneByOne(full: Float, least: Float, cut: (Float) -> Boolean): Float =
        generateSequence(full - 1f) { it - 1f }.takeWhile { it > least }.firstOrNull { !cut(it) } ?: least

    @Test
    fun `a title gets the largest size that fits, after a few tries`() {
        // Text is not exactly as much narrower as it is smaller: [off] is by how much.
        for (full in listOf(14.5f, 20f, 29f, 38f)) for (width in 210..900 step 15) for (off in listOf(0.98f, 1f, 1.02f)) {
            val cut = { size: Float -> width * off * size / full > 200f }
            var tries = 0
            val size = fittingSize(full, 14f, 1f, width.toFloat(), 200f) { tries++; cut(it) }
            assertEquals("$full $width $off", oneByOne(full, 14f, cut), size, 0.001f)
            assertTrue("$full $width $off: $tries", tries <= 3)
        }
    }

    @Test
    fun `a title is cut before it gets too small`() {
        assertEquals(14f, fittingSize(20f, 14f, 1f, 2000f, 200f) { true }, 0f)
        assertEquals(14f, fittingSize(14.5f, 14f, 1f, 210f, 200f) { it > 14f }, 0f)
        // Set smaller than that by the phone, it stays as it is.
        assertEquals(12f, fittingSize(12f, 14f, 1f, 400f, 200f) { true }, 0f)
    }

    @Test
    fun `the tabs' names keep their size where the nav has room for them`() {
        assertEquals(13.5.dp, navLabelSize(48.dp, 13.5.dp, 336.dp))
        assertEquals(20.dp, navLabelSize(79.dp, 20.dp, 336.dp))
    }

    @Test
    fun `smaller names stay clear of the nav's edge, and are never too small to read`() {
        for (room in listOf(312.dp, 336.dp, 354.dp, 388.dp)) for (name in 98..125) {
            val size = navLabelSize(name.dp, 27.dp, room)
            assertTrue("$room $name", size < 27.dp && size >= LEAST_TEXT)
            // The selected name ends 15 past its third's middle and half its own width: 7 short of that third's end.
            val third = (room - 8.dp) / 3
            val left = third / 2 - 15.dp - name.dp * (size / 27.dp) / 2
            assertTrue("$room $name: $left", left >= 6.99.dp)
        }
        assertEquals(LEAST_TEXT, navLabelSize(300.dp, 27.dp, 312.dp))
        // Set smaller than that by the phone, they stay as they are.
        assertEquals(11.dp, navLabelSize(200.dp, 11.dp, 312.dp))
    }
}
