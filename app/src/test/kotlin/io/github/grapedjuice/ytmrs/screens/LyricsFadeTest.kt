package io.github.grapedjuice.ytmrs.screens

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.grapedjuice.ytmrs.ui.ColorEase
import io.github.grapedjuice.ytmrs.ui.LyricsFade
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.np.LyricsOver
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * What opening the Lyrics screen costs while it fades in, and that the fade is as it was. The fade runs on a frame
 * clock of the test's own, so that a frame can be made to come late, as one does after a long composition.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LyricsFadeTest {
    @get:Rule
    val screen = createComposeRule()

    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock)
    private val fade = LyricsFade(scope)
    private val spring: AnimationSpec<Float> = Motion().spring(300f, 0.92f, 0.001f)
    private val reduced: AnimationSpec<Float> = Motion(dm = 0f, reduce = true).fadeTween(250, ColorEase)

    /** The order as it was before: there only once the fade has begun. Kept here to measure against. */
    private var oldOrder by mutableStateOf(false)
    private var compositions = 0
    private var measures = 0
    private var composedAt: Float? = null
    private var now = 0L

    /** One frame: the fade after it, whether the lyrics are there, and what they cost. */
    private class Frame(val value: Float, val there: Boolean, val compositions: Int, val measures: Int, val moved: Boolean)

    @Before
    fun start() {
        screen.mainClock.autoAdvance = false
        screen.show {
            val layer: @Composable () -> Modifier = {
                Modifier.fillMaxSize().graphicsLayer { alpha = fade.amount.value.coerceIn(0f, 1f) }
            }
            if (oldOrder) OldLyricsOver(layer) { Lines() } else LyricsOver(fade, layer) { Lines() }
        }
        screen.mainClock.advanceTimeByFrame()
    }

    @After
    fun reset() {
        scope.cancel()
        uiFont = null
    }

    @Composable
    private fun OldLyricsOver(layer: @Composable () -> Modifier, content: @Composable () -> Unit) {
        val there by remember { derivedStateOf { fade.amount.value > 0.01f } }
        if (there) Box(layer()) { content() }
    }

    @Composable
    private fun Lines() {
        Column(Modifier.testTag("lyrics")) {
            repeat(LINES) { i ->
                SideEffect {
                    compositions++
                    if (composedAt == null) composedAt = fade.amount.value
                }
                BasicText(
                    "A made-up line of a song, number $i, long enough to take some measuring",
                    Modifier.layout { m, c ->
                        measures++
                        val p = m.measure(c)
                        layout(p.width, p.height) { p.place(0, 0) }
                    },
                )
            }
        }
    }

    private fun ui(block: () -> Unit) {
        screen.runOnUiThread {
            block()
            Snapshot.sendApplyNotifications()
        }
    }

    private fun there() = screen.onAllNodes(hasTestTag("lyrics")).fetchSemanticsNodes().isNotEmpty()

    private fun step(ms: Long = FRAME_MS): Frame {
        val c = compositions
        val m = measures
        val before = fade.amount.value
        now += ms * 1_000_000
        ui { clock.sendFrame(now) }
        // Two of the screen's frames to one of the fade's, so that what one asks for is done before the next.
        repeat(2) { screen.mainClock.advanceTimeByFrame() }
        val there = there()
        return Frame(fade.amount.value, there, compositions - c, measures - m, fade.amount.value != before)
    }

    /** [n] frames; the one after the lyrics are composed comes [slow] ms after it. */
    private fun frames(n: Int = FRAMES, slow: Long = FRAME_MS): List<Frame> {
        var next = FRAME_MS
        return List(n) { step(next).also { next = if (it.compositions > 0) slow else FRAME_MS } }
    }

    private fun open(spec: AnimationSpec<Float> = spring) = ui { fade.open(spec) }

    private fun close(spec: AnimationSpec<Float> = spring) = ui { fade.close(spec) }

    private fun snapTo(to: Float) = ui { scope.launch { fade.amount.snapTo(to) } }

    /** As it was opened before: the fade starts at once. */
    private fun openOld(spec: AnimationSpec<Float> = spring) = ui { scope.launch { fade.amount.animateTo(1f, spec) } }

    /** Shut, gone and counted from nothing again. */
    private fun again(old: Boolean) {
        ui {
            oldOrder = old
            scope.launch { fade.shut() }
        }
        frames(5)
        assertFalse("gone", there())
        composedAt = null
    }

    private fun largestStep(f: List<Frame>) = f.map { it.value }.zipWithNext { a, b -> abs(b - a) }.max()

    private fun moving(f: List<Frame>) = f.filter { it.moved }

    /** The fade's places from the first frame in which it has moved. */
    private fun path(f: List<Frame>) = f.map { it.value }.dropWhile { it == 0f }

    private fun summary(f: List<Frame>) = "composedAt=$composedAt compositions=${f.sumOf { it.compositions }} " +
        "measures=${f.sumOf { it.measures }} movingFrameCompositions=${moving(f).sumOf { it.compositions }} " +
        "movingFrameMeasures=${moving(f).sumOf { it.measures }} largestStep=${largestStep(f)}"

    private fun opening(what: String, slow: Long, spec: AnimationSpec<Float> = spring) {
        again(old = true)
        openOld(spec)
        val before = frames(slow = slow)
        val beforeText = summary(before)
        val beforeAt = composedAt!!
        again(old = false)
        open(spec)
        val after = frames(slow = slow)
        println("$what: before $beforeText | after ${summary(after)}")

        assertTrue("before: composed while it fades, at $beforeAt", beforeAt > 0.01f)
        assertTrue("before: composed in a moving frame", moving(before).sumOf { it.compositions } > 0)

        assertEquals("composed while unseen", 0f, composedAt!!, 0f)
        val first = after.indexOfFirst { it.moved }
        assertTrue("it moved", first > 0)
        assertEquals(LINES, after.take(first).sumOf { it.compositions })
        assertTrue("all measured before it moves", after.take(first).sumOf { it.measures } >= LINES)
        assertEquals(0, after.drop(first).sumOf { it.compositions })
        assertEquals(0, after.drop(first).sumOf { it.measures })
        assertEquals(1f, fade.amount.value, 0f)
    }

    @Test
    fun allLinesAreThereBeforeTheFadeMoves() = opening("opening lyrics", slow = FRAME_MS)

    @Test
    fun aLongFirstFrameNoLongerMakesTheFadeLeap() {
        again(old = false)
        openOld()
        val plain = largestStep(frames())
        again(old = true)
        openOld()
        val before = largestStep(frames(slow = SLOW_MS))
        again(old = false)
        open()
        val after = largestStep(frames(slow = SLOW_MS))
        println("opening lyrics with a ${SLOW_MS} ms frame: before largestStep=$before | after largestStep=$after | plain spring $plain")
        assertTrue("before it leaps: $before", before > 0.5f)
        assertEquals(plain, after, 0.000001f)
    }

    private fun sameCurve(what: String, spec: AnimationSpec<Float>) {
        // A bare animateTo, with every frame on time.
        again(old = false)
        openOld(spec)
        val bare = path(frames())
        again(old = false)
        open(spec)
        val ours = path(frames(slow = SLOW_MS))
        println("$what: bare frames=${bare.size} first=${bare.take(4)} | ours first=${ours.take(4)}")
        val n = minOf(bare.size, ours.size)
        assertTrue("it moved", n > 10)
        bare.take(n).zip(ours.take(n)).forEach { (b, o) -> assertEquals(b, o, 0.000001f) }
        assertEquals(1f, ours.last(), 0f)
    }

    @Test
    fun theSpringIsAsItWas() = sameCurve("spring", spring)

    @Test
    fun withReduceMotionTheFadeIsAsItWas() = sameCurve("reduce motion", reduced)

    @Test
    fun withReduceMotionAllLinesAreThereBeforeTheFadeMoves() = opening("opening lyrics, reduce motion", SLOW_MS, reduced)

    @Test
    fun itIsOpenAndClosedFromTheMomentItIsTold() {
        assertFalse(fade.isOpen)
        open()
        assertTrue(fade.isOpen)
        assertEquals(0f, fade.amount.value, 0f)
        close()
        assertFalse(fade.isOpen)
    }

    @Test
    fun closedBeforeItMovedItStaysClosed() {
        open()
        close()
        val f = frames()
        println("close during the wait: top=${f.maxOf { it.value }} compositions=${f.sumOf { it.compositions }} there=${f.last().there}")
        assertEquals(0f, f.maxOf { it.value }, 0f)
        assertFalse(f.last().there)
        assertFalse(fade.isOpen)
    }

    @Test
    fun closedOneFrameInItStaysClosed() {
        open()
        step()
        close()
        val f = frames()
        println("close after the first frame: top=${f.maxOf { it.value }} there=${f.last().there}")
        assertEquals(0f, f.last().value, 0f)
        assertFalse(f.last().there)
        assertFalse(fade.isOpen)
    }

    @Test
    fun closedAndOpenedAgainAtOnceItOpens() {
        open()
        close()
        open()
        assertTrue(fade.isOpen)
        val f = frames()
        println("close then open: end=${f.last().value} compositions=${f.sumOf { it.compositions }}")
        assertEquals(1f, f.last().value, 0f)
        assertTrue(fade.isOpen)
    }

    @Test
    fun openedTwiceItOpensOnce() {
        open()
        open()
        val f = listOf(step()) + run {
            open()
            frames()
        }
        println("open twice: end=${f.last().value} compositions=${f.sumOf { it.compositions }}")
        assertEquals(LINES, f.sumOf { it.compositions })
        assertEquals(1f, f.last().value, 0f)
        assertTrue(fade.isOpen)
    }

    @Test
    fun openedWhileClosingItGoesBackUpFromWhereItIs() {
        open()
        frames()
        close()
        frames(6)
        val at = fade.amount.value
        assertTrue("half way: $at", at > 0.05f && at < 0.95f)
        open()
        assertTrue(fade.isOpen)
        val f = frames()
        println("open while closing: from=$at low=${f.minOf { it.value }} end=${f.last().value} compositions=${f.sumOf { it.compositions }}")
        assertTrue("never back to the start", f.minOf { it.value } > 0.01f)
        assertEquals(0, f.sumOf { it.compositions })
        assertEquals(1f, f.last().value, 0f)
        assertTrue(fade.isOpen)
    }

    /** Closes it from open until it is all but gone: what is left of the closing is too little to be seen. */
    private fun closeToTheTail(): Float {
        again(old = false)
        open()
        frames()
        close()
        var n = 0
        do step() while (fade.amount.value > 0.01f && ++n < FRAMES)
        val at = fade.amount.value
        assertTrue("in the tail: $at", at > 0f && at <= 0.01f)
        return at
    }

    @Test
    fun openedInTheTailOfAClosingItStillOpens() {
        // Left alone, the closing moves it on in the very next frame, which is the one an opening waits.
        val at = closeToTheTail()
        val next = step().value
        assertTrue("still closing: $at then $next", next != at)

        val from = closeToTheTail()
        open()
        val f = frames()
        println("open in the tail of a close: from=$from next=$next end=${f.last().value} compositions=${f.sumOf { it.compositions }}")
        assertEquals(1f, fade.amount.value, 0f)
        assertTrue(fade.isOpen)
    }

    @Test
    fun putSomewhereWhileItWaitsItStaysThere() {
        for (to in listOf(0.96f, 0.2f)) {
            again(old = false)
            open()
            snapTo(to)
            val f = frames()
            println("snapTo($to) during the wait: end=${f.last().value} isOpen=${fade.isOpen}")
            assertEquals(to, f.last().value, 0f)
            assertEquals(to > 0.5f, fade.isOpen)
        }
    }

    @Test
    fun putSomewhereWhileItMovesItStaysThere() {
        for (to in listOf(0.8f, 0f)) {
            again(old = false)
            open()
            frames(6)
            assertTrue("moving", fade.amount.value > 0f && fade.amount.value < 1f)
            snapTo(to)
            val f = frames()
            println("snapTo($to) during the motion: end=${f.last().value} isOpen=${fade.isOpen}")
            assertEquals(to, f.last().value, 0f)
            assertEquals(to > 0.5f, fade.isOpen)
        }
    }

    @Test
    fun shutWhileItWaitsItStaysShut() {
        open()
        ui { scope.launch { fade.shut() } }
        val f = frames()
        println("shut during the wait: top=${f.maxOf { it.value }} there=${f.last().there}")
        assertEquals(0f, f.maxOf { it.value }, 0f)
        assertFalse(f.last().there)
        assertFalse(fade.isOpen)
    }

    @Test
    fun setOpenFromOutsideCountsAsOpen() {
        snapTo(1f)
        val f = step()
        assertTrue(fade.isOpen)
        assertTrue(f.there)
    }

    @Test
    fun aCancelledScopeLeavesNothingBehind() {
        open()
        ui { scope.cancel() }
        assertFalse(fade.isOpen)
        open()
        assertFalse(fade.isOpen)
        close()
        assertFalse(fade.isOpen)
    }

    @Test
    fun closingKeepsTheLyricsUntilTheyHaveFaded() {
        for ((what, spec) in listOf("spring" to spring, "reduce motion" to reduced)) {
            again(old = false)
            open(spec)
            frames()
            close(spec)
            assertFalse(fade.isOpen)
            assertTrue("still there", there())
            val f = frames()
            val faded = f.filter { it.value > 0.01f }
            println(
                "closing, $what: framesThere=${f.count { it.there }} framesAbove=${faded.size} " +
                    "compositions=${f.sumOf { it.compositions }} measures=${f.sumOf { it.measures }}",
            )
            assertTrue("it moved", moving(f).size > 10)
            f.forEach { assertEquals("at ${it.value}", it.value > 0.01f, it.there) }
            assertEquals(0, f.sumOf { it.compositions })
            assertEquals(0, f.sumOf { it.measures })
            assertEquals(0f, f.last().value, 0f)
        }
    }

    private companion object {
        const val LINES = 60
        const val FRAME_MS = 16L
        const val SLOW_MS = 250L

        /** Frames enough for the spring. */
        const val FRAMES = 70
    }
}
