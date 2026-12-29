package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.screens.PHONE
import io.github.grapedjuice.ytmrs.screens.show
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The lines on the screen: where they are, and what a finger and a screen reader do with them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class LyricsColumnTest {
    @get:Rule
    val screen = createComposeRule()

    private val follow = Follow()
    private var place = 21_000L
    private var jumps by mutableIntStateOf(0)
    private var picked by mutableStateOf<List<Int>?>(null)
    private val tapped = ArrayList<Int>()
    private val held = ArrayList<Int>()

    /** Twenty lines of 160 px, 4 s apart, in a view of 1600: the middle of the one being sung is at 592. */
    private val laid = LaidLyrics(
        LyricsStyle(60f, 2.625f, 900f, RowAlign.Left, 1f, LyricsFaces(Typeface.DEFAULT, Typeface.DEFAULT, Typeface.DEFAULT), language = null),
        List(20) { LaidLine(it, LineTime(4.0 * it, 4.0), RowAlign.Left, 160f, left = 15f, right = 600f, spoken = "line $it.") },
        credits = null, wordTimed = false,
    )

    private fun start() {
        screen.mainClock.autoAdvance = false
        screen.show {
            val size = with(LocalDensity.current) { Modifier.requiredSize(1000f.toDp(), 1600f.toDp()) }
            Box(size) {
                LyricsColumn(
                    laid, LyricsInk(text = -1, lit = -1, glow = 0, lightPage = false), viewH = 1600f, anchor = LyricShare.ANCHOR, margin = 16.dp,
                    position = { place }, offsetMs = 0, playing = false, jumps = jumps, follow = follow, dimFar = false,
                    picked = picked, onLine = { tapped += it }, onHold = { held += it },
                )
            }
        }
    }

    private fun change(ms: Long = 0, block: () -> Unit) {
        screen.runOnUiThread {
            block()
            // With the test's clock held, nothing else tells the screen of the change.
            Snapshot.sendApplyNotifications()
        }
        if (ms > 0) pass(ms)
    }

    private fun pass(ms: Long) = screen.mainClock.advanceTimeBy(ms)

    private fun seek(ms: Long) {
        place = ms
        jumps++
    }

    private fun line(i: Int) = screen.onNodeWithText("line $i.")
    private fun middle(i: Int): Offset = line(i).fetchSemanticsNode().let { it.positionInRoot + Offset(300f, it.size.height * LyricShare.REST_SCALE / 2f) }

    /** Where the pane starts on the screen: it is smaller than it. */
    private val pane by lazy { screen.onNode(scrolls).fetchSemanticsNode().positionInRoot.y }
    private val scrolls = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun y(i: Int) = line(i).fetchSemanticsNode().positionInRoot.y - pane

    @After
    fun reset() {
        uiFont = null
    }

    @Test
    fun allLinesAreInPlaceBeforeTheFirstFrame() {
        start()
        assertEquals(20, screen.onAllNodes(hasText("line", substring = true)).fetchSemanticsNodes().size)
        assertEquals(512f, y(5), 1.5f)
        pass(1000)
        assertEquals(512f, y(5), 1.5f)
        assertFalse(follow.manual)
    }

    @Test
    fun aTapDuringAMoveHitsTheLineThatIsSeenThere() {
        start()
        pass(500)
        change(420) { seek(29_000) }
        // On its way from 160 under the sung line's place to 160 over it.
        val at = middle(6)
        val seen = at.y - pane
        assertTrue("at $seen", seen > 592f - 150f && seen < 592f + 150f)
        screen.onRoot().performTouchInput { click(at) }
        pass(100)
        assertEquals(listOf(6), tapped)
        pass(3000)
        assertEquals(512f, y(7), 1.5f)
    }

    @Test
    fun holdingALinePicksIt() {
        start()
        pass(500)
        val at = middle(6)
        screen.onRoot().performTouchInput { longClick(at) }
        pass(100)
        assertEquals(listOf(6), held)
        assertEquals(emptyList<Int>(), tapped)
    }

    @Test
    fun afterAScrollByHandItWaitsThenGoesBack() {
        start()
        pass(500)
        val from = Offset(500f, pane + 1200f)
        val to = Offset(500f, pane + 700f)
        screen.onRoot().performTouchInput { swipe(from, to, 200) }
        pass(100)
        assertTrue(follow.manual)
        assertTrue("at ${y(5)}", y(5) < 512f - 300f)
        pass(3000)
        assertTrue(follow.manual)
        pass(8000)
        assertFalse(follow.manual)
        assertEquals(512f, y(5), 1.5f)
    }

    @Test
    fun aSeekEndsTheReadingAndACorrectionDoesNot() {
        start()
        pass(500)
        val from = Offset(500f, pane + 1200f)
        val to = Offset(500f, pane + 700f)
        screen.onRoot().performTouchInput { swipe(from, to, 200) }
        // Until the fling is over.
        pass(2500)
        assertTrue(follow.manual)
        change(500) { seek(21_400) }
        assertTrue(follow.manual)
        assertTrue("at ${y(5)}", y(5) < 512f - 300f)
        change(100) { seek(37_000) }
        assertFalse(follow.manual)
        pass(1500)
        assertEquals(512f, y(9), 1.5f)
    }

    @Test
    fun pickingLinesStopsTheFollowing() {
        start()
        pass(500)
        change(500) { picked = listOf(5) }
        line(5).assertIsSelected()
        line(6).assertIsNotSelected()
        change(3000) { seek(37_000) }
        assertEquals(512f, y(5), 1.5f)
        change(3000) { picked = null }
        assertEquals(512f, y(9), 1.5f)
    }

    @Test
    fun aScreenReaderScrollsIt() {
        start()
        pass(500)
        fun value() = screen.onNode(scrolls).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val before = value()
        screen.onNode(scrolls).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
        pass(2000)
        assertTrue(follow.manual)
        assertTrue("by ${value() - before}", abs(value() - before - 300f) < 2f)
    }
}
