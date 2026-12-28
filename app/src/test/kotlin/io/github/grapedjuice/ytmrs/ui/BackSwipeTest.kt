package io.github.grapedjuice.ytmrs.ui

import androidx.activity.BackEventCompat.Companion.EDGE_LEFT
import androidx.activity.BackEventCompat.Companion.EDGE_NONE
import androidx.activity.BackEventCompat.Companion.EDGE_RIGHT
import io.github.grapedjuice.ytmrs.ui.BackSwipe.End
import io.github.grapedjuice.ytmrs.ui.BackSwipe.Move
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class BackSwipeTest {
    private val swipe = BackSwipe()
    private var now = 1_000_000_000L

    /** An event [ms] after the last one, on a page 1000 wide, where 1 width a second is a fling. */
    private fun move(x: Float, edge: Int = EDGE_LEFT, ms: Long = 16, page: Float = 0f, busy: Boolean = false, coasts: Boolean = true, progress: Float = 0f): Move {
        now += ms * 1_000_000
        return swipe.move(x, progress, edge, now, width = 1000f, page = page, fling = 1f, busy = busy, coasts = coasts)
    }

    private fun finish(ms: Long = 0): End {
        now += ms * 1_000_000
        return swipe.finish(now)
    }

    @Test
    fun `a button moves nothing and goes back with the plain slide`() {
        for (edge in listOf(EDGE_NONE, EDGE_LEFT, EDGE_RIGHT)) for (progress in listOf(0f, Float.NaN)) {
            swipe.reset()
            repeat(6) { assertEquals(Move.None, move(Float.NaN, edge, progress = progress)) }
            assertEquals(End.Slide, finish())
        }
        assertEquals(Move.None, move(Float.POSITIVE_INFINITY, EDGE_RIGHT))
        assertEquals(End.Slide, finish())
    }

    @Test
    fun `with no place told the page follows the progress, and goes on from there`() {
        for (edge in listOf(EDGE_NONE, EDGE_LEFT, EDGE_RIGHT)) {
            swipe.reset()
            assertEquals(Move.None, move(Float.NaN, edge, progress = 0f))
            assertEquals(Move.Follow(0.02f, true), move(Float.NaN, edge, progress = 0.02f))
            assertEquals(Move.Follow(0.3f, true), move(Float.NaN, edge, progress = 0.3f, ms = 100))
            // Standing still, it waits for the system's word.
            assertEquals(Move.None, move(Float.NaN, edge, progress = 0.3f, ms = 60))
            assertTrue((finish() as End.Release).speed > 0f)
        }
    }

    /** The page's places over [places] (px) and their progress, from a start that says [origin]. */
    private fun run(places: List<Float>, progress: List<Float>, edge: Int, origin: Float = Float.NaN): List<Float> {
        swipe.begin(origin, edge)
        var at = 0f
        return places.zip(progress) { x, p -> (move(x, edge, progress = p) as? Move.Follow)?.let { at = it.x }; at }
    }

    /** The page moved, never by more than [step] at once, to [end], and goes from there. */
    private fun assertFollows(at: List<Float>, end: Float, step: Float = 0.08f) {
        for ((a, b) in at.zipWithNext()) assertTrue("$at", abs(b - a) <= step)
        assertEquals("$at", end, at.last(), 0.05f)
        assertTrue(finish() is End.Release)
    }

    private val grows = (0..8).map { it * 0.05f }

    @Test
    fun `with a place that never changes the page follows the progress, without a jump`() {
        for (edge in listOf(EDGE_NONE, EDGE_LEFT, EDGE_RIGHT)) for (x in listOf(0f, 12f, 1070f, 500f)) for (o in listOf(Float.NaN, 0f, x)) {
            assertFollows(run(List(9) { x }, grows, edge, o), 0.4f)
        }
    }

    @Test
    fun `a first place of 0 or an old one does not throw the page or hold it`() {
        for (o in listOf(Float.NaN, 0f, 990f)) for (bad in listOf(0f, 300f, 700f, 5f)) {
            assertFollows(run(listOf(bad) + (1..8).map { 990f - it * 50 }, grows, EDGE_RIGHT, o), 0.37f)
        }
        for (o in listOf(Float.NaN, 0f, 10f)) for (bad in listOf(300f, 700f, 990f)) {
            assertFollows(run(listOf(bad) + (1..8).map { 10f + it * 50 }, grows, EDGE_LEFT, o), 0.37f)
        }
        // Only the gesture's start is an old one.
        assertFollows(run((0..8).map { 990f - it * 50 }, grows, EDGE_RIGHT, 400f), 0.4f)
        assertFollows(run((0..8).map { 10f + it * 50 }, grows, EDGE_LEFT, 600f), 0.4f)
    }

    @Test
    fun `places that are not in px of the screen leave the page to the progress`() {
        for (o in listOf(true, false)) {
            fun go(edge: Int, x: (Int) -> Float) = assertFollows(run((0..8).map(x), grows, edge, if (o) x(0) else Float.NaN), 0.4f)
            // Within a narrow window at the edge, 0 to 1, and dp.
            go(EDGE_RIGHT) { (60f - it * 10).coerceAtLeast(0f) }
            go(EDGE_LEFT) { (it * 10f).coerceAtMost(60f) }
            go(EDGE_RIGHT) { 0.99f - it * 0.05f }
            go(EDGE_LEFT) { 0.01f + it * 0.05f }
            go(EDGE_RIGHT) { 394f - it * 50 / 3f }
            go(EDGE_LEFT) { 3f + it * 50 / 3f }
        }
    }

    @Test
    fun `a progress that stays small still moves the page`() {
        for (edge in listOf(EDGE_LEFT, EDGE_RIGHT)) for (x in listOf(0f, 12f, 1070f, Float.NaN)) {
            val at = run(List(9) { x }, (0..8).map { it * 0.005f }, edge)
            assertEquals("$at", 0.04f, at.last(), 0.001f)
        }
    }

    @Test
    fun `one event far on moves the page`() {
        for (edge in listOf(EDGE_LEFT, EDGE_RIGHT, EDGE_NONE)) for (x in listOf(0f, 12f, 600f, 1000f, Float.NaN)) for (o in listOf(x, Float.NaN)) {
            swipe.begin(o, edge)
            assertEquals(Move.Follow(0.8f, true), move(x, edge, progress = 0.8f))
            assertTrue(finish() is End.Release)
        }
    }

    @Test
    fun `with nothing that changes the page stays, and goes with the plain slide`() {
        for (edge in listOf(EDGE_LEFT, EDGE_RIGHT, EDGE_NONE)) for (x in listOf(0f, 12f, 1070f)) for (p in listOf(0f, Float.NaN)) {
            assertEquals(List(9) { 0f }, run(List(9) { x }, List(9) { p }, edge, x))
            assertEquals(End.Slide, finish())
        }
    }

    /** As a phone on Android 17 sends a swipe held for a second: three events at its first place and progress 0, then the end. */
    @Test
    fun `a held swipe that is told only at its start changes nothing, and goes with the plain slide`() {
        for ((edge, x, times) in listOf(Triple(EDGE_RIGHT, 1231.9f, listOf(1L, 5L, 8L)), Triple(EDGE_LEFT, 78.2f, listOf(0L, 10L, 6L)))) {
            swipe.begin(x, edge)
            for (ms in times) {
                now += ms * 1_000_000
                val m = swipe.move(x, 0f, edge, now, width = 1272f, page = 0f, fling = 1f, busy = false, coasts = true, reach = 0.97f)
                assertTrue("$m", m == Move.None || m == Move.Follow(0f))
                // Lyrics stay all the way open; Now Playing does not move with a gesture at all.
                assertEquals(1f, lyricsOpenness(0f, m) ?: 1f)
            }
            assertEquals(End.Slide, finish(ms = 1178))
        }
    }

    @Test
    fun `Lyrics go by the progress, or by the finger without one`() {
        assertEquals(0.8f, lyricsOpenness(0.5f, Move.Follow(0.1f))!!, 0.001f)
        assertEquals(0.96f, lyricsOpenness(0f, Move.Follow(0.1f))!!, 0.001f)
        assertEquals(0.96f, lyricsOpenness(Float.NaN, Move.Follow(0.1f))!!, 0.001f)
        assertEquals(null, lyricsOpenness(Float.NaN, Move.None))
    }

    @Test
    fun `the finger leads once its place is told, from where the progress had the page`() {
        move(Float.NaN, progress = 0f)
        assertEquals(Move.Follow(0.1f, true), move(Float.NaN, progress = 0.1f))
        assertEquals(Move.Follow(0.1f), move(200f, progress = 0.15f))
        assertEquals(Move.Follow(0.2f), move(300f, progress = 0.25f))
        // Lifted: the progress catches up by itself and moves nothing.
        assertEquals(Move.None, move(300f, progress = 0.27f))
    }

    @Test
    fun `a place lost for good leaves the page to the progress, from where it is`() {
        assertFollows(run(listOf(10f, 60f, 110f, 160f) + List(5) { Float.NaN }, grows, EDGE_LEFT, 10f), 0.35f)
        assertTrue(run(listOf(990f, 940f, 890f, 840f) + List(5) { 840f }, grows, EDGE_RIGHT, 990f).last() > 0.15f)
    }

    @Test
    fun `the side is where the finger is when the edge is missing, and its other one when that is wrong`() {
        for (edge in listOf(EDGE_NONE, EDGE_LEFT, EDGE_RIGHT)) {
            assertFollows(run((0..8).map { 5f + it * 50 }, grows, edge, 5f), 0.4f)
            assertFollows(run((0..8).map { 995f - it * 50 }, grows, edge, 995f), 0.4f)
            // Slowly, so less is known at a time, and with a progress that says nothing.
            assertFollows(run((0..100).map { 5f + it * 4 }, (0..100).map { it * 0.004f }, edge, 5f), 0.4f)
            assertFollows(run((0..20).map { 995f - it * 20 }, List(21) { 0f }, edge, 995f), 0.4f, step = 0.13f)
        }
    }

    @Test
    fun `a swipe as stock Android sends it has the page under the finger all the way`() {
        for (right in listOf(false, true)) {
            fun x(d: Int) = if (right) 1000f - d else d.toFloat()
            fun places(at: List<Float>) = at.map { (it * 1000).roundToInt() }
            // The start is the touch's first place, the events come from where it became a swipe, and the progress lags.
            val d = listOf(30, 34, 60, 110, 170, 240, 320, 400, 430, 420, 380, 380, 380)
            val p = listOf(0f, 0f, 0.004f, 0.02f, 0.05f, 0.1f, 0.16f, 0.23f, 0.29f, 0.33f, 0.335f, 0.33f, 0.326f)
            val edge = if (right) EDGE_RIGHT else EDGE_LEFT
            assertEquals(d.map { it - 30 }, places(run(d.map(::x), p, edge, x(2))))
            // Thrown: the finger is gone after a few events and the progress catches up.
            val fast = listOf(30, 130, 260, 260, 260, 260, 260)
            val caught = listOf(0f, 0.01f, 0.05f, 0.1f, 0.15f, 0.19f, 0.22f)
            assertEquals(listOf(0, 100, 230, 230, 230, 230, 230), places(run(fast.map(::x), caught, edge, x(2))))
            assertEquals(End.Coasting, finish())
        }
    }

    @Test
    fun `a start and then straight to the end goes back, with one event or none`() {
        assertEquals(End.Slide, finish())
        move(8f)
        assertEquals(End.Slide, finish())
        move(Float.NaN, EDGE_NONE, progress = Float.NaN)
        assertEquals(End.Slide, finish())
        move(8f)
        move(90f)
        assertTrue(finish() is End.Release)
    }

    @Test
    fun `a page caught by a swipe that says nothing goes on from where it is`() {
        assertEquals(Move.Follow(0.3f), move(Float.NaN, EDGE_NONE, page = 0.3f, progress = Float.NaN))
        assertTrue(finish() is End.Release)
    }

    @Test
    fun `a button with no events at all goes back with the plain slide`() = assertEquals(End.Slide, finish())

    @Test
    fun `a place lost in the middle of a swipe is passed over`() {
        move(10f)
        move(110f)
        assertEquals(Move.None, move(Float.NaN))
        assertEquals(Move.Follow(0.2f), move(210f))
    }

    @Test
    fun `the page follows the finger one to one`() {
        assertEquals(Move.Follow(0f), move(10f))
        assertEquals(Move.Follow(0.05f), move(60f))
        assertEquals(Move.Follow(0.4f), move(410f))
        assertEquals(Move.Follow(0f), move(2f))
    }

    @Test
    fun `from the right edge the travel is to the left`() {
        assertEquals(Move.Follow(0f), move(990f, EDGE_RIGHT))
        assertEquals(Move.Follow(0.2f), move(790f, EDGE_RIGHT))
    }

    @Test
    fun `a short slow swipe that went through goes back from where it is`() {
        move(0f)
        move(30f, ms = 100)
        move(60f, ms = 100)
        val end = finish(20) as End.Release
        assertEquals(0.3f, end.speed, 0.01f)
    }

    @Test
    fun `held still, or moving back, it goes at no speed`() {
        move(0f)
        move(200f)
        assertEquals(End.Release(0f), finish(200))
        move(0f)
        move(250f, ms = 50)
        move(400f, ms = 50)
        move(300f, ms = 50)
        move(200f, ms = 50)
        assertEquals(End.Release(0f), finish())
    }

    @Test
    fun `a swipe that never moved goes back with the plain slide`() {
        move(0f)
        move(0f)
        assertEquals(End.Slide, finish())
    }

    @Test
    fun `called off, a page that was moved springs back`() {
        move(0f)
        move(200f)
        move(700f)
        assertTrue(swipe.cancel())
        assertFalse(swipe.following)
        assertFalse(swipe.cancel())
    }

    @Test
    fun `a flung page goes on once the finger has lifted`() {
        move(0f)
        move(50f)
        // The same place right away is only the next event; after 24 ms the finger is gone.
        assertEquals(Move.None, move(50f))
        val coast = move(50f) as Move.Coast
        assertTrue(coast.speed > 1f)
        assertEquals(Move.None, move(50f))
        assertEquals(End.Coasting, finish())
    }

    @Test
    fun `a slow swipe goes on at once only past the mark and not moving back`() {
        move(0f)
        move(300f, ms = 500)
        assertEquals(Move.None, move(300f, ms = 32))
        swipe.reset()
        move(0f)
        move(200f, ms = 250)
        move(400f, ms = 250)
        assertTrue(move(400f, ms = 32) is Move.Coast)
        swipe.reset()
        move(0f)
        move(250f, ms = 250)
        move(500f, ms = 250)
        move(440f, ms = 100)
        assertEquals(Move.None, move(440f, ms = 32))
    }

    @Test
    fun `the finger moving again takes the page back, and reduced motion never lets it go early`() {
        move(0f)
        move(200f)
        move(400f)
        assertTrue(move(400f, ms = 32) is Move.Coast)
        assertEquals(Move.Follow(0.41f), move(410f))
        swipe.reset()
        move(0f, coasts = false)
        move(200f, coasts = false)
        move(400f, coasts = false)
        assertEquals(Move.None, move(400f, ms = 32, coasts = false))
    }

    @Test
    fun `during a page change nothing follows, and back still goes`() {
        assertEquals(Move.None, move(0f, busy = true))
        assertEquals(Move.None, move(200f, busy = true))
        assertEquals(End.Slide, finish())
        // The change ends with the finger still down: followed from there, without a jump.
        move(0f, busy = true)
        move(200f, busy = true)
        assertEquals(Move.Follow(0f), move(210f))
        assertEquals(Move.Follow(0.1f), move(310f))
    }

    @Test
    fun `a page caught while springing back goes on from there`() {
        assertEquals(Move.Follow(0.3f), move(5f, page = 0.3f))
        assertEquals(Move.Follow(0.4f), move(105f, page = 0.3f))
    }

    @Test
    fun `nothing it answers is ever not a number`() {
        val places = listOf(Float.NaN, 0f, 500f, Float.NaN, -50f, 2000f, Float.NEGATIVE_INFINITY, 300f)
        for (edge in listOf(EDGE_LEFT, EDGE_RIGHT, EDGE_NONE)) {
            swipe.reset()
            for (x in places) {
                val m = move(x, edge, ms = 0, progress = x / 1000f)
                if (m is Move.Follow) assertTrue(m.x in 0f..1f)
                if (m is Move.Coast) assertTrue(m.speed.isFinite())
            }
            (finish() as? End.Release)?.let { assertTrue(it.speed.isFinite()) }
        }
    }
}
