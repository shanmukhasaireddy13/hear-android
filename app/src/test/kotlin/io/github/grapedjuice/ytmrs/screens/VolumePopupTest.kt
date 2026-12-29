package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Notice
import io.github.grapedjuice.ytmrs.ui.ToastPopup
import io.github.grapedjuice.ytmrs.ui.Toasts
import io.github.grapedjuice.ytmrs.ui.VolumeKeys
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The toast the volume keys show for a computer: one popup that counts, from the key to the drawn words. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class VolumePopupTest {
    @get:Rule
    val screen = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val toasts = Toasts()
    private val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    private var volume = 40
    private var turns = true
    private val steps = mutableListOf<Boolean>()

    private val keys = VolumeKeys(
        step = { up ->
            steps += up
            if (turns) {
                volume += if (up) 1 else -1
                volume
            } else {
                null
            }
        },
        computer = { "Desk" },
        say = { notices.tryEmit(it) },
    )

    @After
    fun reset() {
        uiFont = null
    }

    private fun popup(style: LookStyle = LookStyle.Aeri) {
        screen.mainClock.autoAdvance = false
        screen.show(style) {
            // As AppEffects and ToastHost do.
            LaunchedEffect(Unit) { toasts.follow(notices, context) }
            ToastPopup(toasts.now, BOTTOM.dp, overSheet = false, dismiss = toasts::dismiss)
        }
        frame()
    }

    private fun frame() = screen.mainClock.advanceTimeByFrame()

    private fun pass(ms: Long) = screen.mainClock.advanceTimeBy(ms)

    private fun press(key: Int = KeyEvent.KEYCODE_VOLUME_UP) {
        screen.runOnUiThread { assertTrue(keys.down(key)) }
        frame()
    }

    private fun say(block: Toasts.() -> Unit) {
        screen.runOnUiThread { toasts.block() }
        frame()
    }

    private fun words(percent: Int) = "Desk: volume $percent%"

    private val liveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun text(matcher: SemanticsMatcher, unmerged: Boolean): String {
        val node = screen.onNode(matcher, useUnmergedTree = unmerged).fetchSemanticsNode()
        return node.config.getOrNull(SemanticsProperties.Text)!!.joinToString { it.text }
    }

    /** What is on screen, past the Undo button. */
    private fun drawn() = text(hasParent(liveRegion) and hasClickAction().not(), unmerged = true)

    /** What screen readers are given to announce. */
    private fun said() = text(liveRegion, unmerged = false)

    private fun gone() = screen.onNode(liveRegion).assertDoesNotExist()

    /** How much the popup shows against the page, measured at its right end, where nothing is written. */
    private fun visibility(): Float {
        val pixels = screen.onRoot().captureToImage().toPixelMap()
        val density = context.resources.displayMetrics.density
        val inside = pixels[pixels.width - (30 * density).toInt(), pixels.height - ((BOTTOM + 25) * density).toInt()]
        val page = pixels[pixels.width / 2, pixels.height / 2]
        return (abs(inside.red - page.red) + abs(inside.green - page.green) + abs(inside.blue - page.blue)) * 255f
    }

    // ------------------------------------------------------------------ one popup

    @Test
    fun severalPressesAreOnePopupWithTheNewestNumber() {
        popup()
        press()
        val first = toasts.now!!.popup
        press()
        press()
        assertEquals(first, toasts.now!!.popup)
        assertEquals(words(43), drawn())
    }

    @Test
    fun thePopupNeverGetsFainterBetweenPresses() {
        popup()
        var last = 0f
        fun look() {
            val now = visibility()
            assertTrue("$now after $last", now >= last - 1f)
            last = now
        }
        // While it still fades in, and again once it is up.
        repeat(5) {
            press()
            repeat(3) {
                look()
                frame()
            }
        }
        pass(1000)
        look()
        val full = last
        assertTrue("Not to be seen: $full", full > 10f)
        repeat(3) {
            press()
            repeat(4) {
                look()
                frame()
            }
        }
        assertEquals(full, last, 1f)
    }

    @Test
    fun aHeldButtonBringsItFullyUpAndKeepsIt() {
        popup()
        repeat(20) {
            press()
            pass(34)
        }
        val held = visibility()
        pass(1000)
        assertEquals(held, visibility(), 1f)
        assertTrue(held > 10f)
        assertEquals(words(60), drawn())
    }

    // ------------------------------------------------------------------ its time

    @Test
    fun itsTimeStartsOverWithEachPress() {
        popup()
        repeat(8) {
            press()
            pass(1000)
        }
        press()
        pass(4000)
        assertEquals(words(49), drawn())
        pass(1000)
        gone()
    }

    @Test
    fun aPressWhileItLeavesBringsItBack() {
        popup()
        press()
        pass(1000)
        val full = visibility()
        val old = toasts.now!!.id
        pass(3420)
        val leaving = visibility()
        assertTrue("$leaving of $full", leaving < full - 1f && leaving > 0f)
        // The fade may take one more frame before the press is in; never back to nothing.
        press()
        var last = visibility()
        assertTrue("$last after $leaving", last > leaving / 2)
        repeat(5) {
            frame()
            val now = visibility()
            assertTrue("$now after $last", now >= last - 1f)
            last = now
        }
        say { dismiss(old) }
        pass(1000)
        assertEquals(words(42), drawn())
        assertEquals(full, visibility(), 1f)
    }

    // ------------------------------------------------------------------ other messages

    @Test
    fun anotherMessageReplacesItAsANewPopup() {
        popup()
        press()
        val volumePopup = toasts.now!!.popup
        say { toast("Saved") }
        assertNotEquals(volumePopup, toasts.now!!.popup)
        assertEquals("Saved", drawn())
        // As ever: the words are the text's own, not handed to the live region.
        assertEquals(null, screen.onNode(liveRegion).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text))
    }

    @Test
    fun aPressLeavesUndoUpAndWorking() {
        var undone = 0
        popup()
        press()
        say { toast("Removed", { undone++ }) }
        pass(500)
        press()
        assertEquals("Removed", drawn())
        screen.onNodeWithText("Undo").performClick()
        frame()
        assertEquals(1, undone)
        gone()
        press()
        assertEquals(words(43), drawn())
    }

    @Test
    fun theSameOrdinaryMessageTwiceIsTwoPopups() {
        popup()
        say { toast("Saved") }
        val first = toasts.now!!.popup
        pass(1000)
        say { toast("Saved") }
        assertNotEquals(first, toasts.now!!.popup)
    }

    // ------------------------------------------------------------------ keys

    @Test
    fun theKeysGoTheirWayAndNothingElseIsTaken() {
        popup()
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertTrue(keys.up(KeyEvent.KEYCODE_VOLUME_UP))
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(listOf(true, false), steps)
        assertEquals(words(40), drawn())
        assertFalse(keys.down(KeyEvent.KEYCODE_BACK))
        assertFalse(keys.up(KeyEvent.KEYCODE_BACK))
        assertEquals(listOf(true, false), steps)
    }

    @Test
    fun withNothingToTurnTheKeyIsThePhones() {
        turns = false
        popup()
        screen.runOnUiThread {
            assertFalse(keys.down(KeyEvent.KEYCODE_VOLUME_UP))
            assertFalse(keys.up(KeyEvent.KEYCODE_VOLUME_UP))
        }
        frame()
        gone()
    }

    // ------------------------------------------------------------------ screen readers

    @Test
    fun aHeldButtonIsReadAtTheStartAndWhenItStops() {
        popup()
        press()
        assertEquals(words(41), said())
        screen.onNode(liveRegion).fetchSemanticsNode().let {
            assertEquals(LiveRegionMode.Polite, it.config[SemanticsProperties.LiveRegion])
        }
        repeat(15) {
            press()
            pass(34)
            assertEquals(words(41), said())
        }
        assertEquals(words(56), drawn())
        pass(400)
        assertEquals(words(41), said())
        pass(200)
        assertEquals(words(56), said())
    }

    // ------------------------------------------------------------------ pictures

    private fun picture(name: String, style: LookStyle = LookStyle.Aeri, show: () -> Unit = { press() }) {
        popup(style)
        show()
        pass(500)
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun pictureAeri() = picture("volume_popup_aeri")

    @Test
    fun pictureMaterial() = picture("volume_popup_material", LookStyle.Material)

    @Test
    fun pictureGlass() = picture("volume_popup_glass", LookStyle.Glass)

    @Test
    fun pictureUndo() = picture("volume_popup_undo") { say { toast("Removed from the queue", {}) } }

    private companion object {
        const val BOTTOM = 80
    }
}
