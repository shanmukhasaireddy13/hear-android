package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.COVER_ROOM
import io.github.grapedjuice.ytmrs.ui.CoverHead
import io.github.grapedjuice.ytmrs.ui.ListKind
import io.github.grapedjuice.ytmrs.ui.ListTools
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.PinnedTools
import io.github.grapedjuice.ytmrs.ui.PullMath
import io.github.grapedjuice.ytmrs.ui.PulledList
import io.github.grapedjuice.ytmrs.ui.SongSort
import io.github.grapedjuice.ytmrs.ui.TOOLS
import io.github.grapedjuice.ytmrs.ui.TopPull
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.rememberTopPull
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The pull at the top of a page with a big cover, on the real list, cover and tools with a drawn cover and made-up songs,
 * under a finger.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class CoverPullTest {
    @get:Rule
    val screen = createComposeRule()

    @After
    fun reset() {
        uiFont = null
    }

    private lateinit var list: LazyListState
    private lateinit var pull: TopPull
    private var headerComposed = 0
    private var coverComposed = 0
    private var rowsComposed = 0

    /** What a parent of the list was offered going down, past what the list took. */
    private var offered = 0f

    /** How far down the page was as the last move of a finger came through, before it was added. */
    private var caughtAt = -1f

    private var motion by mutableStateOf(Motion())

    /** Stands for the phone's own stretch where a test has to see what it is given: Robolectric's doesn't tell. */
    private class Stretch : OverscrollEffect, OverscrollFactory {
        var given = Offset.Zero

        override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
            val used = performScroll(delta)
            given += delta - used
            return used
        }

        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            performFling(velocity)
        }

        override val isInProgress = false
        override fun createOverscrollEffect(): OverscrollEffect = this
        override fun equals(other: Any?) = this === other
        override fun hashCode() = System.identityHashCode(this)
    }

    private val parent = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) caughtAt = pull.at
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0f) offered += available.y
            return Offset.Zero
        }
    }

    @Composable
    private fun Art(modifier: Modifier) {
        SideEffect { coverComposed++ }
        Canvas(modifier) {
            val d = density
            drawRect(Color(0xFF2040C0))
            for (i in -4..4) drawLine(Color(0xFF80A0FF), Offset(size.width / 2 + i * 20 * d, 150 * d), Offset(size.width / 2 + i * 90 * d, size.height), 2 * d)
            drawCircle(Color.Red, 45 * d, Offset(size.width / 2, 100 * d))
        }
    }

    @Composable
    private fun Page() {
        list = rememberLazyListState()
        pull = rememberTopPull(list)
        val barPx = with(LocalDensity.current) { 52.dp.toPx() }
        var toolsPx by remember { mutableIntStateOf(0) }
        val find = rememberTextFieldState()
        Box(Modifier.fillMaxSize().nestedScroll(parent)) {
            PulledList(list, pull) {
                item(key = "header") {
                    SideEffect { headerComposed++ }
                    Box(Modifier.fillMaxWidth()) {
                        CoverHead(emptyList(), { Art(it) }, null, list, pull, null, Modifier.matchParentSize())
                        Column(Modifier.fillMaxWidth().padding(top = COVER_ROOM), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Late Night Drive", color = Ytm.text, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                            Text("24 songs", color = Ytm.dim, fontSize = 13.sp)
                            Row(Modifier.fillMaxWidth().padding(16.dp)) { Box(Modifier.size(110.dp, 46.dp).background(Ytm.accent)) }
                        }
                    }
                }
                item(key = TOOLS) { Spacer(Modifier.height(with(LocalDensity.current) { toolsPx.toDp() })) }
                items(30) { i ->
                    SideEffect { rowsComposed++ }
                    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).background(if (i == 0) Color.Green else Color(0xFF555555)))
                        Spacer(Modifier.width(12.dp))
                        Text("Song ${i + 1}", color = Ytm.text, fontSize = 15.sp)
                    }
                }
            }
            val kind = ListKind.Playlist
            PinnedTools(list, barPx, onHeight = { toolsPx = it }, pull = pull) {
                ListTools(find, kind.find, kind.orders, SongSort.Default, kind.own, onSort = {}, onFocus = {})
            }
        }
    }

    private fun open(style: LookStyle = LookStyle.Aeri, stretch: Stretch? = null) {
        screen.show(style) {
            CompositionLocalProvider(LocalMotion provides motion, LocalOverscrollFactory provides (stretch ?: LocalOverscrollFactory.current)) { Page() }
        }
        screen.waitForIdle()
    }

    private fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun pixels() = screen.onRoot().captureToImage().toPixelMap()

    private val height get() = list.layoutInfo.viewportSize.height.toFloat()

    private var slop = 0f

    /** Puts a finger down at [at] (a row, when not said) and moves it [by] px down, in steps; it stays down. */
    private fun drag(by: Float, at: Offset? = null) {
        screen.onRoot().performTouchInput {
            slop = viewConfiguration.touchSlop
            down(at ?: Offset(width / 2f, height * 0.75f))
            repeat(10) { moveBy(Offset(0f, by / 10f)) }
        }
        screen.waitForIdle()
    }

    private fun move(by: Float) {
        screen.onRoot().performTouchInput { repeat(10) { moveBy(Offset(0f, by / 10f)) } }
        screen.waitForIdle()
    }

    /** Lets go of a finger that has come to rest. */
    private fun lift() {
        screen.onRoot().performTouchInput {
            advanceEventTime(300)
            moveBy(Offset.Zero)
            up()
        }
    }

    /** Where [color] is on the screen: left, top, right, bottom. */
    private fun PixelMap.box(color: (Color) -> Boolean): IntArray {
        val box = intArrayOf(width, height, -1, -1)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!color(this[x, y])) continue
                box[0] = minOf(box[0], x)
                box[1] = minOf(box[1], y)
                box[2] = maxOf(box[2], x)
                box[3] = maxOf(box[3], y)
            }
        }
        return box
    }

    private val red: (Color) -> Boolean = { it.red > 0.8f && it.green < 0.2f && it.blue < 0.2f }
    private val green: (Color) -> Boolean = { it.green > 0.8f && it.red < 0.2f && it.blue < 0.2f }
    private val cover: (Color) -> Boolean = { it.blue > 0.6f && it.red < 0.3f }

    /** How many of the screen's pixels, every fourth, are not the same. */
    private fun PixelMap.changedFrom(other: PixelMap): Int {
        var changed = 0
        for (y in 0 until height step 4) for (x in 0 until width step 4) if (this[x, y] != other[x, y]) changed++
        return changed
    }

    private fun row() = screen.onNodeWithText("Song 1").fetchSemanticsNode().boundsInRoot

    /** Pulls in [style], looks at what is drawn while held and after letting go. */
    private fun holdAndLetGo(style: LookStyle, look: String) {
        open(style)
        val before = pixels()
        val laid = row()
        val composed = Triple(headerComposed, coverComposed, rowsComposed)
        drag(600f)
        val expected = PullMath.pull(600f - slop, height)
        assertEquals(expected, pull.at, 1f)
        // The list itself hasn't moved.
        assertEquals(0f, list.headerScroll(), 0f)
        assertEquals(0, list.layoutInfo.visibleItemsInfo.first().offset)
        picture("cover_pull_held_$look")
        val after = pixels()
        // The cover still touches the top edge, across the whole width.
        for (x in listOf(2, after.width / 2 - 200, after.width - 3)) assertTrue("cover at $x", cover(after[x, 0]))
        // It grew as one: the circle is still round, bigger by as much as the cover.
        val scale = 1f + pull.at / (360f * screen.density.density)
        val (a, b) = before.box(red) to after.box(red)
        assertEquals((a[2] - a[0]) * scale, (b[2] - b[0]).toFloat(), 3f)
        assertEquals((a[3] - a[1]) * scale, (b[3] - b[1]).toFloat(), 3f)
        assertEquals(a[1] * scale, b[1].toFloat(), 3f)
        assertEquals((a[0] + a[2]) / 2f, (b[0] + b[2]) / 2f, 2f)
        // The rows came down with the finger, only as drawn.
        assertEquals(before.box(green)[1] + pull.at, after.box(green)[1].toFloat(), 2f)
        assertEquals(laid, row())
        // Nothing was composed again for it.
        assertEquals(composed, Triple(headerComposed, coverComposed, rowsComposed))
        // A parent of the list still hears of the drag.
        assertEquals(600f - slop, offered, 1f)
        lift()
        screen.waitForIdle()
        assertEquals(0f, pull.at, 0f)
        assertEquals(0, pixels().changedFrom(before))
    }

    @Test
    fun held() {
        holdAndLetGo(LookStyle.Aeri, "aeri")
        picture("cover_pull_released_aeri")
    }

    @Test
    fun heldMaterial() = holdAndLetGo(LookStyle.Material, "material")

    @Test
    fun heldGlass() = holdAndLetGo(LookStyle.Glass, "glass")

    @Test
    fun atRest() {
        open()
        picture("cover_pull_rest_aeri")
    }

    @Test
    fun backUpUndoesItAndThenScrolls() {
        open()
        drag(600f)
        move(-200f)
        assertEquals(PullMath.pull(400f - slop, height), pull.at, 1f)
        assertEquals(0f, list.headerScroll(), 0f)
        move(-700f)
        assertEquals(0f, pull.at, 0f)
        assertEquals(300f + slop, list.headerScroll(), 2f)
    }

    @Test
    fun itGoesBackWithoutPassingTheTopAndCanBeCaught() {
        open()
        drag(900f)
        screen.mainClock.autoAdvance = false
        lift()
        var last = pull.at
        repeat(6) {
            screen.mainClock.advanceTimeByFrame()
            assertTrue(pull.at in 0f..last)
            last = pull.at
        }
        assertTrue(last > 20f && last < PullMath.pull(900f - slop, height))
        // A finger that lands and holds still stops it where it is.
        screen.onRoot().performTouchInput { down(Offset(width / 2f, height * 0.75f)) }
        repeat(2) { screen.mainClock.advanceTimeByFrame() }
        val before = pull.at
        assertTrue(before > 20f)
        repeat(10) { screen.mainClock.advanceTimeByFrame() }
        assertEquals(before, pull.at, 0f)
        // Then it goes on from there, with less than it takes to start a drag: no jump to the finger, no slop to get over.
        caughtAt = -1f
        val by = 12f
        screen.onRoot().performTouchInput {
            assertTrue(by < viewConfiguration.touchSlop)
            moveBy(Offset(0f, by))
        }
        repeat(2) { screen.mainClock.advanceTimeByFrame() }
        assertEquals(before, caughtAt, 0f)
        val caught = pull.at
        assertEquals(PullMath.pull(PullMath.travel(before, height) + by, height), caught, 1f)
        assertTrue(caught > before)
        lift()
        last = caught
        repeat(120) {
            screen.mainClock.advanceTimeByFrame()
            assertTrue(pull.at in 0f..last)
            last = pull.at
        }
        assertEquals(0f, pull.at, 0f)
    }

    @Test
    fun aPullWithNoFlingToEndItGoesBack() {
        open()
        screen.runOnIdle {
            pull.applyToScroll(Offset(0f, 300f), NestedScrollSource.UserInput) { Offset.Zero }
            assertTrue(pull.at > 0f)
        }
        screen.waitForIdle()
        assertEquals(0f, pull.at, 0f)
    }

    @Test
    fun turningMotionOffWhilePulledPutsItBack() {
        open()
        drag(600f)
        assertTrue(pull.at > 0f)
        screen.runOnIdle { motion = Motion(dm = 0f, reduce = true) }
        screen.waitForIdle()
        assertEquals(0f, pull.at, 0f)
        lift()
    }

    @Test
    fun aFlingThatHitsTheTopStretchesNothing() {
        open()
        screen.runOnIdle { list.requestScrollToItem(6) }
        screen.waitForIdle()
        assertTrue(list.canScrollBackward)
        screen.mainClock.autoAdvance = false
        screen.onRoot().performTouchInput {
            down(Offset(width / 2f, height * 0.3f))
            repeat(4) { moveBy(Offset(0f, 150f), 10) }
            up()
        }
        // The finger alone did not get it there.
        assertTrue(list.canScrollBackward)
        repeat(200) {
            screen.mainClock.advanceTimeByFrame()
            assertEquals(0f, pull.at, 0f)
            assertTrue(!pull.isInProgress)
        }
        assertTrue(!list.canScrollBackward)
    }

    @Test
    fun aDragTakenAwayDoesNotLeaveItDown() {
        open()
        drag(600f)
        screen.onRoot().performTouchInput { cancel() }
        screen.waitForIdle()
        assertEquals(0f, pull.at, 0f)
    }

    @Test
    fun withReduceMotionNothingMoves() {
        motion = Motion(dm = 0f, reduce = true)
        open()
        val before = pixels()
        drag(600f)
        assertEquals(0f, pull.at, 0f)
        val after = pixels()
        for (color in listOf(red, green)) assertEquals(before.box(color).toList(), after.box(color).toList())
        assertEquals(0, after.changedFrom(before))
    }

    @Test
    fun aDragOnTheFindBoxIsTheSame() = onTools(ApplicationProvider.getApplicationContext<Context>().getString(ListKind.Playlist.find), "find")

    @Test
    fun aDragOnAnOrderIsTheSame() = onTools(ApplicationProvider.getApplicationContext<Context>().getString(R.string.sort_title), "order")

    private fun onTools(text: String, from: String) {
        open()
        val before = screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        drag(600f, before.center)
        assertEquals(PullMath.pull(600f - slop, height), pull.at, 1f)
        // The tools came down with the rows.
        val held = screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        assertEquals(pull.at, held.top - before.top, 1f)
        picture("cover_pull_held_from_$from")
        lift()
        screen.waitForIdle()
        assertEquals(0f, pull.at, 0f)
        assertEquals(before.top, screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top, 0.5f)
    }

    @Test
    fun theEndOfTheListIsNotOurs() {
        val stretch = Stretch()
        open(stretch = stretch)
        screen.runOnIdle { list.requestScrollToItem(31) }
        screen.waitForIdle()
        assertTrue(!list.canScrollForward)
        drag(-600f)
        // All the drag is the phone's own stretch's, and none of it is ours.
        assertEquals(-(600f - slop), stretch.given.y, 1f)
        assertEquals(0f, pull.at, 0f)
        assertTrue(abs(offered) < 0.5f)
        lift()
    }
}
