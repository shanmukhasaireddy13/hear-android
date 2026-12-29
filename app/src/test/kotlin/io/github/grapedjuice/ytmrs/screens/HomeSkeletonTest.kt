package io.github.grapedjuice.ytmrs.screens

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.home.HomeSkeleton
import io.github.grapedjuice.ytmrs.ui.home.PartKind
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Something drawn on the page's own color: where it begins and how tall it is, in pixels. */
internal data class Drawn(val top: Int, val height: Int)

/** The screen as it is drawn now. */
internal fun ComposeContentTestRule.drawn(): Bitmap = onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)

/** What a line straight down the page, 72 from its left edge, goes through: of every heading, cover and card. */
internal fun Bitmap.down(density: Float): List<Drawn> {
    val x = (72 * density).toInt()
    val page = getPixel(1, height - 1)
    val out = ArrayList<Drawn>()
    var from = -1
    for (y in 0..height) {
        val on = y < height && getPixel(x, y) != page
        if (on && from < 0) from = y
        if (!on && from >= 0) {
            out += Drawn(from, y - from)
            from = -1
        }
    }
    return out
}

/** Home's gray shapes: which there are, in which order, and where each one is. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class HomeSkeletonTest {
    @get:Rule
    val screen = createComposeRule()

    @After
    fun reset() {
        uiFont = null
    }

    private fun show(style: LookStyle, parts: List<PartKind>, chips: Boolean = false) {
        // It pulses for as long as it shows.
        screen.mainClock.autoAdvance = false
        screen.show(style) { Page { item { HomeSkeleton(chips, parts) } } }
        screen.mainClock.advanceTimeByFrame()
    }

    /** Draws [parts] in the look [style], and looks for [expected]: the top and height, in dp, of each shape that is whole on the screen. */
    private fun check(name: String, style: LookStyle, parts: List<PartKind>, vararg expected: Pair<Float, Float>, chips: Boolean = false) {
        show(style, parts, chips)
        val density = screen.density.density
        val found = screen.drawn().let { b -> b.down(density).filter { it.top + it.height < b.height } }
        assertEquals("$found", expected.size, found.size)
        for ((want, got) in expected.zip(found)) {
            assertEquals("top of $want in $found", want.first * density, got.top.toFloat(), 2f)
            assertEquals("height of $want in $found", want.second * density, got.height.toFloat(), 1.5f)
        }
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_${style.id}.png")
    }

    /** A tile of the speed dial: a third of the screen's 411. */
    private val tile = (411.4f - 48f) / 3

    private fun tiles(top: Float) = Array(3) { top + it * (tile + 8f) to tile }
    private val dial = 3 * tile + 16f

    private fun usual(style: LookStyle) = check(
        "home_loading", style, listOf(PartKind.Hero, PartKind.Dial),
        18f to 20f, 54f to 284f, 378f to 20f, *tiles(414f),
    )

    @Test
    fun usualAeri() = usual(LookStyle.Aeri)

    @Test
    fun usualMaterial() = usual(LookStyle.Material)

    @Test
    fun usualGlass() = usual(LookStyle.Glass)

    private fun dialFirst(style: LookStyle) = check(
        "home_loading_dial_first", style, listOf(PartKind.Dial, PartKind.Hero),
        18f to 20f, *tiles(54f), 54f + dial + 30f to 20f, 54f + dial + 66f to 284f,
    )

    @Test
    fun dialFirstAeri() = dialFirst(LookStyle.Aeri)

    @Test
    fun dialFirstMaterial() = dialFirst(LookStyle.Material)

    @Test
    fun dialFirstGlass() = dialFirst(LookStyle.Glass)

    /** A row of covers with their two lines, its cover beginning at [top]. */
    private fun covers(top: Float) = arrayOf(top to 144f, top + 157f to 12f, top + 176f to 10f)

    private fun dialHidden(style: LookStyle) = check(
        "home_loading_dial_hidden", style, listOf(PartKind.Hero, PartKind.Shelf),
        18f to 20f, 54f to 284f, 378f to 20f, *covers(414f),
    )

    @Test
    fun dialHiddenAeri() = dialHidden(LookStyle.Aeri)

    @Test
    fun dialHiddenMaterial() = dialHidden(LookStyle.Material)

    @Test
    fun dialHiddenGlass() = dialHidden(LookStyle.Glass)

    /** [lines]: how much taller the two lines under a real cover are than their gray, by the look's type. */
    private fun shelfFirst(style: LookStyle, lines: Float = 1.5f) = check(
        "home_loading_shelf_first", style, listOf(PartKind.Shelf, PartKind.Hero, PartKind.Dial),
        18f to 20f, *covers(54f), 270f + lines to 20f, 306f + lines to 284f, 630f + lines to 20f, tiles(666f + lines)[0],
    )

    @Test
    fun shelfFirstAeri() = shelfFirst(LookStyle.Aeri)

    @Test
    fun shelfFirstMaterial() = shelfFirst(LookStyle.Material, lines = 8.9f)

    @Test
    fun shelfFirstGlass() = shelfFirst(LookStyle.Glass)

    @Test
    fun onlyTheChipsUntilTheOrderIsRead() = check("home_loading_unread", LookStyle.Aeri, emptyList(), 2f to 36f, chips = true)
}
