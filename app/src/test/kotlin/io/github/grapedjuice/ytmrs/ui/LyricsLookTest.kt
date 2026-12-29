package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsLookTest {
    @Test
    fun `every line but the sung one is as bright unless far ones are dimmed`() {
        for (i in 0..20) assertEquals(LyricsLook.UNSUNG, LyricsLook.rest(i, 4, far = false, reading = false), 0f)
        // The next line stays as it is, and each further one is dimmer, to a floor that can still be seen.
        assertEquals(LyricsLook.UNSUNG, LyricsLook.rest(5, 4, far = true, reading = false), 0f)
        assertEquals(LyricsLook.UNSUNG, LyricsLook.rest(3, 4, far = true, reading = false), 0f)
        val down = (5..12).map { LyricsLook.rest(it, 4, far = true, reading = false) }
        assertEquals(down.sortedDescending(), down)
        assertEquals(down[4], down.last(), 0f)
        assertTrue(down.last() > 0.15f)
        assertEquals(LyricsLook.rest(1, 4, far = true, reading = false), LyricsLook.rest(7, 4, far = true, reading = false), 0f)
    }

    @Test
    fun `before the first line and while reading, lines can be read`() {
        assertEquals(LyricsLook.UNSUNG, LyricsLook.rest(0, -1, far = true, reading = false), 0f)
        for (i in 0..20) assertEquals(LyricsLook.READING, LyricsLook.rest(i, 4, far = true, reading = true), 0f)
    }

    @Test
    fun `the usual look is the one the app came with`() {
        val o = LyricsOptions()
        assertEquals(LyricsAlign.Left, o.align)
        assertEquals(800, LyricsLook.WEIGHTS[o.weight])
        assertEquals(1f, LyricsLook.SPACINGS[o.spacing], 0f)
        assertEquals(LyricsMotion.Glide, o.motion)
        assertTrue(!o.dimFar)
        assertEquals(0.30f, LyricsLook.UNSUNG, 0f)
    }

    @Test
    fun `a movement saved before reads as one that is offered`() {
        // Saved by place, so the places stay.
        assertEquals(listOf(LyricsMotion.Glide, LyricsMotion.Spring, LyricsMotion.Fade), LyricsMotion.entries.toList())
        assertEquals(listOf(LyricsMotion.Glide, LyricsMotion.Fade), LyricsLook.MOTIONS)
        assertEquals(LyricsMotion.Glide, LyricsLook.offered(LyricsMotion.Spring))
        for (motion in LyricsLook.MOTIONS) assertEquals(motion, LyricsLook.offered(motion))
    }
}
