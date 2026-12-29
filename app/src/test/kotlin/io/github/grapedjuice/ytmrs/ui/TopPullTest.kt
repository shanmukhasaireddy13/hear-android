package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** The pull at the top of a page with a big cover: what the page does for the finger, and what the phone's stretch gets to see. */
class TopPullTest {
    private val h = 740f
    private val omega = sqrt(PullMath.STIFFNESS)

    /** Stands for the phone's effect: notes what it is left with. */
    private class Platform : OverscrollEffect {
        var left = Offset.Zero
        var flung: Velocity? = null
        var flingLeft = Velocity.Zero

        override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
            val used = performScroll(delta)
            left += delta - used
            return used
        }

        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            flung = velocity
            flingLeft = velocity - performFling(velocity)
        }

        override val isInProgress = false
    }

    /** A list that is [above] px down from its top and has [below] px still to go. */
    private class Scroller(var above: Float = 0f, var below: Float = 1000f) {
        var asked = 0f
        val scroll: (Offset) -> Offset = { d ->
            asked += d.y
            val used = d.y.coerceIn(-below, above)
            above -= used
            below += used
            Offset(0f, used)
        }
    }

    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock)
    private val platform = Platform()
    private var motion = Motion()
    private val pull = TopPull({ h }, platform, scope, { motion }, 1f)
    private var time = 0L

    @After
    fun stop() = scope.cancel()

    private fun drag(y: Float, list: Scroller, source: NestedScrollSource = NestedScrollSource.UserInput) =
        pull.applyToScroll(Offset(0f, y), source, list.scroll)

    private fun frame() {
        time += 16_000_000L
        clock.sendFrame(time)
    }

    @Test
    fun theRubberBand() {
        assertEquals(0f, PullMath.pull(0f, h), 0f)
        assertEquals(0f, PullMath.pull(-30f, h), 0f)
        assertEquals(95.8f, PullMath.pull(200f, h), 0.1f)
        var last = 0f
        for (x in 0..20_000 step 50) {
            val p = PullMath.pull(x.toFloat(), h)
            assertTrue(p >= last && p < h)
            last = p
        }
        for (x in listOf(1f, 40f, 200f, 900f, 3000f)) assertEquals(x, PullMath.travel(PullMath.pull(x, h), h), x * 0.001f + 0.01f)
        assertEquals(0f, PullMath.travel(0f, h), 0f)
        assertTrue(PullMath.travel(h, h).isFinite())
    }

    @Test
    fun theSpeedItStartsBackWith() {
        // At the top itself the page follows at 0.55 of the finger.
        assertEquals(55f, PullMath.startSpeed(100f, 0.001f, h, omega, 600f), 0.01f)
        // Less the further it is.
        assertTrue(PullMath.startSpeed(100f, 200f, h, omega, 600f) < 55f * 0.6f)
        assertEquals(600f, PullMath.startSpeed(50_000f, 100f, h, omega, 600f), 0f)
        // Never fast enough to pass the top.
        assertEquals(-omega * 10f, PullMath.startSpeed(-50_000f, 10f, h, omega, 600f), 0.001f)
        assertEquals(0f, PullMath.startSpeed(500f, 0f, h, omega, 600f), 0f)
    }

    @Test
    fun whatIsLeftAtTheTopBecomesThePullAndTheStretchSeesNone() {
        val list = Scroller(above = 30f)
        val used = drag(230f, list)
        assertEquals(230f, used.y, 0f)
        assertEquals(PullMath.pull(200f, h), pull.at, 0.01f)
        assertEquals(Offset.Zero, platform.left)
        assertTrue(pull.isInProgress)
        // Travel adds up, not the pull.
        drag(100f, list)
        assertEquals(PullMath.pull(300f, h), pull.at, 0.01f)
    }

    @Test
    fun goingBackUpTakesThePullBackFirst() {
        val list = Scroller()
        drag(200f, list)
        list.asked = 0f
        assertEquals(-80f, drag(-80f, list).y, 0.001f)
        assertEquals(PullMath.pull(120f, h), pull.at, 0.01f)
        assertEquals(0f, list.asked, 0f)
        // The rest of a bigger move scrolls.
        assertEquals(-170f, drag(-170f, list).y, 0.01f)
        assertEquals(0f, pull.at, 0f)
        assertEquals(-50f, list.asked, 0.01f)
        assertEquals(50f, list.above, 0.01f)
    }

    @Test
    fun theEndOfTheListStillStretches() {
        drag(-120f, Scroller(below = 20f))
        assertEquals(0f, pull.at, 0f)
        assertEquals(-100f, platform.left.y, 0f)
    }

    @Test
    fun aFlingsLeftoverIsNotAPull() {
        val used = drag(90f, Scroller(above = 10f), NestedScrollSource.SideEffect)
        assertEquals(10f, used.y, 0f)
        assertEquals(0f, pull.at, 0f)
        assertEquals(80f, platform.left.y, 0f)
    }

    @Test
    fun withReduceMotionNothingIsPulled() {
        motion = Motion(dm = 0f, reduce = true)
        assertEquals(200f, drag(200f, Scroller()).y, 0f)
        assertEquals(0f, pull.at, 0f)
        assertEquals(Offset.Zero, platform.left)
    }

    @Test
    fun letGoItGoesBackWithoutPassingTheTop() {
        drag(400f, Scroller())
        val from = pull.at
        runBlocking { pull.applyToFling(Velocity(0f, -20_000f)) { it } }
        // No fling: the rest sees an end at no speed.
        assertEquals(Velocity.Zero, platform.flung)
        var last = from
        repeat(120) {
            frame()
            assertTrue(pull.at in 0f..last)
            last = pull.at
        }
        assertEquals(0f, pull.at, 0f)
        assertFalse(pull.isInProgress)
    }

    @Test
    fun aDragCatchesItOnTheWayBack() {
        drag(400f, Scroller())
        runBlocking { pull.applyToFling(Velocity.Zero) { it } }
        repeat(6) { frame() }
        val caught = pull.at
        assertTrue(caught > 0f && caught < PullMath.pull(400f, h))
        drag(10f, Scroller())
        assertEquals(PullMath.pull(PullMath.travel(caught, h) + 10f, h), pull.at, 0.01f)
        val held = pull.at
        repeat(20) { frame() }
        assertEquals(held, pull.at, 0f)
    }

    @Test
    fun aFingerThatOnlyRestsOnItStopsIt() {
        drag(400f, Scroller())
        runBlocking { pull.applyToFling(Velocity.Zero) { it } }
        repeat(6) { frame() }
        drag(0f, Scroller())
        val held = pull.at
        assertTrue(held > 0f)
        repeat(20) { frame() }
        assertEquals(held, pull.at, 0f)
    }

    @Test
    fun theTailThatCannotBeSeenDoesNotTakeTheNextTap() {
        drag(400f, Scroller())
        runBlocking { pull.applyToFling(Velocity.Zero) { it } }
        var tail = 0
        repeat(120) {
            frame()
            assertEquals("at ${pull.at}", pull.at > PullMath.SEEN, pull.isInProgress)
            if (pull.at > 0f && pull.at <= PullMath.SEEN) tail++
        }
        assertTrue(tail > 0)
        // And it still gets all the way back.
        assertEquals(0f, pull.at, 0f)
    }

    /** How far past where it was let go a downward flick takes it, at [dm]. */
    private fun overshoot(dm: Float): Float {
        motion = Motion(dm = dm)
        pull.reset()
        drag(40f, Scroller())
        val from = pull.at
        runBlocking { pull.applyToFling(Velocity(0f, 20_000f)) { it } }
        var most = from
        repeat(400) {
            frame()
            most = maxOf(most, pull.at)
        }
        assertEquals(0f, pull.at, 0f)
        return most - from
    }

    @Test
    fun slowedDownAFlickTakesItNoFurther() {
        val normal = overshoot(1f)
        assertTrue("$normal", normal > 3f)
        assertEquals(normal, overshoot(4f), 1f)
    }

    @Test
    fun aFlingThatArrivesAtTheTopStretchesNothing() {
        runBlocking { pull.applyToFling(Velocity(0f, 3000f)) { Velocity(0f, 1000f) } }
        assertEquals(Velocity(0f, 3000f), platform.flung)
        assertEquals(0f, platform.flingLeft.y, 0f)
        // At the end it still does.
        runBlocking { pull.applyToFling(Velocity(0f, -3000f)) { Velocity(0f, -1000f) } }
        assertEquals(-2000f, platform.flingLeft.y, 0f)
    }
}
