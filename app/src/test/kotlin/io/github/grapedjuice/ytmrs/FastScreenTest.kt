package io.github.grapedjuice.ytmrs

import org.junit.Assert.assertEquals
import org.junit.Test

class FastScreenTest {
    /** A phone with two resolutions, each at 60, 90 and 120. */
    private val phone = listOf(
        ScreenMode(1, 1440, 3168, 60f),
        ScreenMode(2, 1440, 3168, 90f),
        ScreenMode(3, 1440, 3168, 120.00001f),
        ScreenMode(4, 1080, 2376, 60f),
        ScreenMode(5, 1080, 2376, 90f),
        ScreenMode(6, 1080, 2376, 120.00001f),
    )

    @Test
    fun `the fastest at the resolution of now`() {
        assertEquals(3, fastestMode(phone, now = 1, saver = false))
        assertEquals(3, fastestMode(phone, now = 2, saver = false))
        assertEquals(6, fastestMode(phone, now = 4, saver = false))
    }

    @Test
    fun `it goes on asking once the screen is that fast`() {
        assertEquals(3, fastestMode(phone, now = 3, saver = false))
        assertEquals(6, fastestMode(phone, now = 6, saver = false))
    }

    @Test
    fun `a faster mode of another resolution is not taken`() {
        val modes = listOf(ScreenMode(1, 1440, 3200, 60f), ScreenMode(2, 1080, 2400, 60f), ScreenMode(3, 1080, 2400, 120f))
        assertEquals(ANY_MODE, fastestMode(modes, now = 1, saver = false))
        assertEquals(3, fastestMode(modes, now = 2, saver = false))
    }

    @Test
    fun `battery saver leaves it to the phone`() {
        assertEquals(ANY_MODE, fastestMode(phone, now = 1, saver = true))
        assertEquals(ANY_MODE, fastestMode(phone, now = 3, saver = true))
    }

    @Test
    fun `a screen with one speed is asked nothing`() {
        assertEquals(ANY_MODE, fastestMode(listOf(ScreenMode(1, 1080, 1920, 60f)), now = 1, saver = false))
        val near = listOf(ScreenMode(1, 1080, 1920, 60f), ScreenMode(2, 1080, 1920, 59.94f))
        assertEquals(ANY_MODE, fastestMode(near, now = 2, saver = false))
    }

    @Test
    fun `of two as fast the one it is in stays`() {
        val modes = listOf(ScreenMode(1, 1080, 2400, 60f), ScreenMode(2, 1080, 2400, 120f), ScreenMode(3, 1080, 2400, 119.88f))
        assertEquals(3, fastestMode(modes, now = 3, saver = false))
        assertEquals(2, fastestMode(modes, now = 1, saver = false))
    }

    @Test
    fun `an unknown mode or none asks nothing`() {
        assertEquals(ANY_MODE, fastestMode(phone, now = 9, saver = false))
        assertEquals(ANY_MODE, fastestMode(emptyList(), now = 1, saver = false))
    }
}
