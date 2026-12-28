package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionTest {
    private val width = 1080f
    private val height = 2400f

    /** The mini player where it rests, and dropped as the tabs hide. */
    private val bar = Rect(36f, 1950f, 1044f, 2130f)
    private val dropped = bar.translate(0f, 192f)
    private val mini = Rect(60f, 1974f, 192f, 2106f)
    private val big = Rect(72f, 400f, 1008f, 1336f)
    private val thumb = Rect(156f, 96f, 288f, 228f)
    private val steps = (0..200).map { it / 200f }

    private fun frame(open: Float, bar: Rect = this.bar, barCorner: Float = 72f, screenCorner: Float = 110f, lifted: Float = 110f) =
        playerFrame(open, width, height, bar, barCorner, screenCorner, lifted)

    @Test
    fun `closed it is the bar, open the whole screen`() {
        for (b in listOf(bar, dropped)) {
            val closed = frame(0f, b)
            assertEquals(b, Rect(closed.left, closed.top, closed.right, closed.bottom))
            assertEquals(72f, closed.corner, 0f)
        }
        val open = frame(1f)
        assertEquals(Rect(0f, 0f, width, height), Rect(open.left, open.top, open.right, open.bottom))
        assertEquals(110f, open.corner, 0f)
    }

    @Test
    fun `halfway every edge is halfway`() {
        val f = frame(0.5f)
        assertEquals(18f, f.left, 0.01f)
        assertEquals(975f, f.top, 0.01f)
        assertEquals(1062f, f.right, 0.01f)
        assertEquals(2265f, f.bottom, 0.01f)
    }

    @Test
    fun `closing, the top only comes down, the bottom only up and the sides only in`() {
        steps.map { frame(it) }.zipWithNext { less, more ->
            assertTrue(more.top <= less.top)
            assertTrue(more.bottom >= less.bottom)
            assertTrue(more.left <= less.left)
            assertTrue(more.right >= less.right)
        }
    }

    @Test
    fun `it stays on the screen and never gets smaller than the bar`() {
        for (p in listOf(-1f, 2f) + steps) {
            val f = frame(p)
            assertTrue(f.left >= 0f && f.top >= 0f && f.right <= width && f.bottom <= height)
            assertTrue(f.width >= bar.width - 0.01f && f.height >= bar.height - 0.01f)
        }
    }

    @Test
    fun `the corners are round all the way`() {
        // Also on a phone that doesn't say how round its own are.
        for (p in steps.filter { it <= 0.98f }) assertTrue("at $p", frame(p, screenCorner = 0f, lifted = 96f).corner >= 47f)
        assertEquals(96f, frame(LIFTED, screenCorner = 0f, lifted = 96f).corner, 0.01f)
        assertEquals(0f, frame(1f, screenCorner = 0f, lifted = 96f).corner, 0f)
    }

    @Test
    fun `the corners are never rounder than the shape can be`() {
        for (p in steps) {
            val f = frame(p, barCorner = 500f, lifted = 900f)
            assertTrue(f.corner <= f.height / 2f + 0.01f && f.corner <= f.width / 2f + 0.01f)
        }
        // A look with square corners has them square here too.
        assertEquals(0f, frame(0.4f, barCorner = 0f, lifted = 0f).corner, 0f)
    }

    @Test
    fun `the words of the bar and the parts of Now Playing are never up together`() {
        for (p in steps) assertTrue(wordsAlpha(p) == 0f || partsAlpha(p) == 0f)
        assertEquals(1f, wordsAlpha(0f), 0f)
        assertEquals(0f, wordsAlpha(WORDS_GONE), 0f)
        assertEquals(1f, partsAlpha(1f), 0f)
        assertEquals(0f, partsAlpha(0.35f), 0f)
        assertEquals(0f, backdropAlpha(0f), 0f)
        assertEquals(1f, backdropAlpha(1f), 0f)
        assertEquals(1f, edgeAlpha(0f), 0f)
        assertEquals(0f, edgeAlpha(1f), 0f)
    }

    @Test
    fun `a slow finger finds no empty shape on the way`() {
        // The parts are there again within a few hundredths of where the words end.
        for (p in steps) assertTrue("at $p", wordsAlpha(p) > 0f || partsAlpha(p) > 0f || p in 0.33f..0.35f)
    }

    @Test
    fun `the parts of Now Playing always have more of its backdrop behind them`() {
        for (p in steps) assertTrue("at $p", backdropAlpha(p) >= partsAlpha(p))
        assertTrue(backdropAlpha(0.36f) > 2 * partsAlpha(0.36f))
    }

    @Test
    fun `the cover goes between its places and stays inside the shape`() {
        assertEquals(mini, coverRect(0f, 0f, mini, big, thumb))
        assertEquals(mini, coverRect(0f, 1f, mini, big, thumb))
        assertEquals(big, coverRect(1f, 0f, mini, big, thumb))
        assertEquals(thumb, coverRect(1f, 1f, mini, big, thumb))
        for (p in steps) for (l in listOf(0f, 0.3f, 1f)) {
            val c = coverRect(p, l, mini, big, thumb)
            val f = frame(p)
            assertTrue("at $p, $l", c.left >= f.left && c.top >= f.top && c.right <= f.right && c.bottom <= f.bottom)
        }
    }

    @Test
    fun `the words of the bar never lie under the cover`() {
        val room = 26f
        fun mirrored(r: Rect) = Rect(width - r.right, r.top, width - r.left, r.bottom)
        for (p in steps) {
            // They begin a little to the right of the small cover, or to the left of it where the text runs from the right.
            val cover = coverRect(p, 0f, mini, big, thumb)
            assertEquals("at $p", cover.right + room, mini.right + room + wordsAside(cover, mini, rtl = false), 0.01f)
            val other = coverRect(p, 0f, mirrored(mini), mirrored(big), thumb)
            assertEquals("at $p", other.left - room, mirrored(mini).left - room + wordsAside(other, mirrored(mini), rtl = true), 0.01f)
        }
        // On the bar they are where they always were.
        assertEquals(0f, wordsAside(mini, mini, rtl = false), 0f)
        assertEquals(0f, wordsAside(mini, mini, rtl = true), 0f)
    }

    @Test
    fun `the progress line stays on the bottom edge and is soon gone`() {
        var open = 0f
        val geo = PlayerGeometry({ open }, { 0f }, { 0f })
        geo.screen = IntSize(1080, 2400)
        geo.bar = bar
        assertEquals(0f, geo.lineDrop, 0f)
        for (p in steps) {
            open = p
            assertEquals("at $p", geo.frame().bottom, geo.top + bar.height + geo.lineDrop, 0.01f)
        }
        assertEquals(1f, lineAlpha(0f), 0f)
        assertEquals(0f, lineAlpha(0.08f), 0.0001f)
        assertEquals(0f, lineAlpha(1f), 0f)
    }

    @Test
    fun `a flick goes where it points`() {
        assertTrue(opensFrom(at = 0.05f, start = 0f, wasOpen = false, up = 460f))
        assertFalse(opensFrom(at = 0.95f, start = 1f, wasOpen = true, up = -460f))
        // Down and then quickly up again.
        assertTrue(opensFrom(at = 0.3f, start = 1f, wasOpen = true, up = 900f))
        assertFalse(opensFrom(at = 0.7f, start = 0f, wasOpen = false, up = -900f))
    }

    @Test
    fun `let go slowly it changes only after enough of the way`() {
        assertTrue(opensFrom(at = 0.8f, start = 1f, wasOpen = true, up = -100f))
        assertFalse(opensFrom(at = 0.7f, start = 1f, wasOpen = true, up = -100f))
        assertFalse(opensFrom(at = 0.25f, start = 0f, wasOpen = false, up = 100f))
        assertTrue(opensFrom(at = 0.35f, start = 0f, wasOpen = false, up = 100f))
    }

    @Test
    fun `caught on its way it goes on unless it is taken the other way`() {
        // Touched and let go.
        assertTrue(opensFrom(at = 0.5f, start = 0.5f, wasOpen = true, up = 0f))
        assertFalse(opensFrom(at = 0.5f, start = 0.5f, wasOpen = false, up = 0f))
        // Nudged the way it went.
        assertTrue(opensFrom(at = 0.55f, start = 0.5f, wasOpen = true, up = 50f))
        assertFalse(opensFrom(at = 0.45f, start = 0.5f, wasOpen = false, up = -50f))
        // Taken to the other end.
        assertFalse(opensFrom(at = 0.1f, start = 0.3f, wasOpen = true, up = -50f))
        assertTrue(opensFrom(at = 0.9f, start = 0.7f, wasOpen = false, up = 50f))
    }
}
