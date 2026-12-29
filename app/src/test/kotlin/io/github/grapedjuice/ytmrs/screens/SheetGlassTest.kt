package io.github.grapedjuice.ytmrs.screens

import android.graphics.Bitmap
import android.graphics.RenderNode
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import io.github.grapedjuice.ytmrs.ui.BottomSheet
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.glass.GlassOver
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
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/** What a sheet's glass costs while the sheet moves, and that the move and the picture at rest are as they were. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// A phone's size in few pixels: the glass is really drawn, on the processor, and every pixel of it costs.
@Config(qualifiers = "w360dp-h640dp-mdpi")
class SheetGlassTest {
    @get:Rule
    val screen = createComposeRule()

    @After
    fun reset() {
        uiFont = null
    }

    /** What is under the sheets, as the library keeps it: drawn by where it is asked for, and counted. */
    private class Counting : Backdrop {
        var draws = 0
        override val isCoordinatesDependent = true
        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?) {
            draws++
            drawRect(Color(0xFFE04040))
            drawRect(Color(0xFF40E040), Offset(0f, size.height / 3f), size / 3f)
        }
    }

    private val backdrop = Counting()
    private val open = mutableStateOf(false)
    private var still by mutableStateOf(false)
    private var recompositions = 0
    private var measures = 0
    private lateinit var view: View

    private fun sheet(style: LookStyle, tall: Boolean = true) {
        screen.mainClock.autoAdvance = false
        screen.show(style) {
            view = LocalView.current
            CompositionLocalProvider(LocalMotion provides if (still) Motion(dm = 0f, reduce = true) else Motion()) {
                GlassOver(backdrop) {
                    BottomSheet(open.value, onDismiss = { open.value = false }, tall = tall) { drag ->
                        SideEffect { recompositions++ }
                        Box(drag.fillMaxWidth().height(60.dp).testTag("header"))
                        Box(
                            Modifier.fillMaxWidth().height(120.dp).testTag("body").layout { m, c ->
                                measures++
                                val p = m.measure(c)
                                layout(p.width, p.height) { p.place(0, 0) }
                            },
                        )
                    }
                }
            }
        }
        screen.mainClock.advanceTimeByFrame()
    }

    private fun there() = screen.onAllNodesWithTag("body").fetchSemanticsNodes().isNotEmpty()

    private fun at(): Float? = if (there()) screen.onNodeWithTag("body").fetchSemanticsNode().positionInRoot.y else null

    private fun picture(): Bitmap = screen.onRoot().captureToImage().asAndroidBitmap()

    /**
     * Draws the screen as a frame would, into a display list: only what has changed is drawn anew.
     * A picture as [picture] takes it waits seconds with the clock stopped, and the light on the
     * glass can't be drawn in software.
     */
    private fun draw() = screen.runOnUiThread {
        val node = RenderNode("frame")
        node.setPosition(0, 0, view.width, view.height)
        view.draw(node.beginRecording())
        node.endRecording()
    }

    private fun save(name: String, b: Bitmap) {
        val file = File("build/outputs/roborazzi/$name.png")
        file.parentFile!!.mkdirs()
        FileOutputStream(file).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** One frame: where the sheet is after it, and what it cost. */
    private class Frame(val at: Float?, val moved: Boolean, val draws: Int, val recompositions: Int, val measures: Int)

    private var last: Float? = null

    private fun frame(): Frame {
        val d = backdrop.draws
        val r = recompositions
        val m = measures
        screen.mainClock.advanceTimeByFrame()
        draw()
        val y = at()
        val moved = y != null && last != null && abs(y - last!!) > 0.01f
        last = y
        return Frame(y, moved, backdrop.draws - d, recompositions - r, measures - m)
    }

    private fun frames(n: Int) = List(n) { frame() }

    private fun set(value: Boolean) {
        screen.runOnUiThread { open.value = value }
    }

    private fun report(what: String, f: List<Frame>): List<Frame> {
        val m = f.filter { it.moved }
        println("$what: frames=${m.size} backdropDraws=${m.sumOf { it.draws }} recompositions=${m.sumOf { it.recompositions }} measures=${m.sumOf { it.measures }}")
        return m
    }

    private fun opening(what: String): List<Frame> {
        set(true)
        val f = frames(FRAMES)
        println("$what positions=${f.filter { it.moved }.map { it.at }}")
        return f
    }

    private fun closing(what: String): List<Frame> {
        set(false)
        val f = frames(FRAMES)
        println("$what positions=${f.filter { it.moved }.map { it.at }}")
        return f
    }

    @Test
    fun aTallSheetOfGlassSamplesNothingWhileItOpensAndAgainAtRest() {
        sheet(LookStyle.Glass)
        val f = opening("opening glass tall")
        val moving = report("opening glass tall", f)
        assertTrue("the sheet moved", moving.size > 10)
        assertEquals(0, moving.sumOf { it.draws })
        val rest = f.drop(f.indexOfLast { it.moved } + 1)
        assertTrue("the glass is live at rest", rest.sumOf { it.draws } > 0)
    }

    @Test
    fun aTallSheetOfGlassSamplesNothingWhileItCloses() {
        sheet(LookStyle.Glass)
        opening("before closing")
        val moving = report("closing glass tall", closing("closing glass tall"))
        assertTrue("the sheet moved", moving.size > 10)
        assertEquals(0, moving.sumOf { it.draws })
        assertTrue("the content is gone", !there())
    }

    @Test
    fun aTallSheetOfGlassSamplesNothingUnderAFinger() {
        sheet(LookStyle.Glass)
        opening("before dragging")
        val header = screen.onNodeWithTag("header")
        val rest = at()!!
        header.performTouchInput { down(center) }
        val f = mutableListOf<Frame>()
        repeat(8) {
            header.performTouchInput { moveBy(Offset(0f, -15f)) }
            f += frame()
        }
        val moving = report("dragging glass tall", f)
        assertTrue("the sheet moved", moving.size >= 6)
        // Still nearer the stop it left than the top, so that it goes back there.
        assertTrue("away from the stop", rest - at()!! in 60f..130f)
        assertEquals(0, moving.sumOf { it.draws })
        val held = frames(30)
        println("held glass tall: backdropDraws=${held.sumOf { it.draws }}")
        assertEquals("held still", 0, held.sumOf { it.draws })
        // Rested long enough to have no speed left.
        header.performTouchInput {
            advanceEventTime(500)
            up()
        }
        val after = frames(FRAMES)
        val back = report("released glass tall", after)
        assertEquals(0, back.sumOf { it.draws })
        assertEquals("back at the stop", rest, at()!!, 1f)
        assertTrue("live again", after.drop(after.indexOfLast { it.moved } + 1).sumOf { it.draws } > 0)
    }

    @Test
    fun theMoveIsAsItWas() {
        sheet(LookStyle.Glass)
        val up = opening("motion up").filter { it.moved }.map { it.at!! }
        val down = closing("motion down").filter { it.moved }.map { it.at!! }
        assertPositions(OPENING, up)
        assertPositions(CLOSING, down)
    }

    private fun assertPositions(expected: List<Float>, actual: List<Float>) {
        assertEquals("$actual", expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 0.5f) }
    }

    private fun contentLeftAlone(style: LookStyle) {
        sheet(style)
        val up = report("opening ${style.id} tall", opening(style.id))
        val down = report("closing ${style.id} tall", closing(style.id))
        for (m in listOf(up, down)) {
            assertTrue("the sheet moved", m.size > 10)
            assertEquals(0, m.sumOf { it.recompositions })
            assertEquals(0, m.sumOf { it.measures })
        }
    }

    @Test
    fun theContentIsLeftAloneAeri() = contentLeftAlone(LookStyle.Aeri)

    @Test
    fun theContentIsLeftAloneMaterial() = contentLeftAlone(LookStyle.Material)

    @Test
    fun theContentIsLeftAloneGlass() = contentLeftAlone(LookStyle.Glass)

    @Test
    fun aShortSheetOfGlassSamplesAsBefore() {
        sheet(LookStyle.Glass, tall = false)
        val moving = report("opening glass short", opening("short"))
        assertTrue("the sheet moved", moving.size > 10)
        assertTrue(moving.sumOf { it.draws } > moving.size / 2)
    }

    @Test
    fun withReduceMotionTheGlassSamplesAsBefore() {
        still = true
        sheet(LookStyle.Glass)
        set(true)
        val f = frames(3)
        println("reduce motion glass tall: backdropDraws=${f.sumOf { it.draws }}")
        assertTrue(f.sumOf { it.draws } > 0)
    }

    @Test
    fun thePictureAtRestIsThatOfPlainGlass() {
        sheet(LookStyle.Glass)
        set(true)
        frames(8)
        save("sheet_glass_tall_moving", picture())
        frames(FRAMES)
        val rest = picture()
        save("sheet_glass_tall_rest", rest)
        // With Reduce motion the glass is always the plain one, and the sheet is where it was.
        screen.runOnUiThread { still = true }
        frames(5)
        val plain = picture()
        assertTrue("same as plain glass", rest.sameAs(plain))
        // The stripes under it must show through, or the comparison says nothing.
        val y = rest.height * 3 / 4
        val colors = (0 until rest.width step 8).map { rest.getPixel(it, y) }.toSet()
        assertTrue("the glass is drawn: $colors", colors.size > 1)
    }

    private companion object {
        /** Frames enough for the spring and the fade after it. */
        const val FRAMES = 70

        /** Where a tall sheet of glass was in each frame of its way, before its glass was solid on it. */
        val OPENING = listOf(
            739.1489f, 700.65027f, 653.3913f, 605.122f, 560.16235f, 520.6105f, 487.18127f, 459.7759f, 437.8583f,
            420.69617f, 407.50836f, 397.5497f, 390.15417f, 384.75235f, 380.87332f, 378.13757f, 376.2461f, 374.96774f,
            374.12708f, 373.59305f, 373.26953f, 373.08698f, 372.9962f, 372.96283f, 373.2f,
        )
        val CLOSING = listOf(
            390.0511f, 428.5497f, 475.8087f, 524.078f, 569.03766f, 608.58954f, 642.01874f, 669.42413f, 691.3417f,
            708.50385f, 721.69165f, 731.65027f, 739.04584f, 744.44763f, 748.3267f, 751.06244f, 752.9539f, 754.2323f,
            755.07294f, 755.60693f, 755.9305f, 756.11304f, 756.2038f, 756.2372f, 756.0f,
        )
    }
}
