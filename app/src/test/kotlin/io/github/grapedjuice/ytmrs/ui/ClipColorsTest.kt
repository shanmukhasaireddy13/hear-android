package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.screens.OfflineScreens
import io.github.grapedjuice.ytmrs.screens.PHONE
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

private val blue = CoverColors(Color(0xFF2040A0), Color(0xFF4FA8FF), brightness = 0.5f)
private val gray = CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true, brightness = 1f / 3f)

private fun frame(clip: ShownClip, colors: CoverColors = blue) = ClipFrame(clip, Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888), colors)

/** The colors outlast a test: they are the whole app's. */
private fun forgetClip() {
    ClipColors.frame?.let { ClipColors.drop(it.clip) }
}

/** When a clip's first frame counts as another picture than the still cover, and whose colors are kept. */
@RunWith(RobolectricTestRunner::class)
class ClipColorsTest {
    private val one = ShownClip("https://covers.invalid/one", File("one.mp4"))
    private val two = ShownClip("https://covers.invalid/two", File("two.mp4"))

    @After
    fun reset() = forgetClip()

    /** A picture that goes from one color to another, each part of each point put through [change]. */
    private fun picture(change: (Int) -> Int = { it }): IntArray = IntArray(48 * 48) { i ->
        fun part(v: Int) = change(v).coerceIn(0, 255)
        val (x, y) = i % 48 to i / 48
        (0xFF shl 24) or (part(60 + 3 * x) shl 16) or (part(40 + 2 * y) shl 8) or part(200 - 2 * x)
    }

    @Test
    fun aPictureIsTheSameAsItself() = assertTrue(samePicture(picture(), picture()))

    @Test
    fun aPictureSavedAgainIsStillTheSame() {
        val noise = Random(7)
        assertTrue(samePicture(picture(), picture { it + noise.nextInt(-6, 7) }))
    }

    @Test
    fun anotherPictureIsNot() {
        assertFalse(samePicture(picture(), picture { 255 - it }))
        // The same one, but clearly lighter.
        assertFalse(samePicture(picture(), picture { it + 40 }))
    }

    @Test
    fun aClipsColorsGoWithThatClipAlone() {
        assertNull(ClipColors.frame)
        val first = frame(one)
        ClipColors.show(first)
        ClipColors.drop(two)
        assertSame(first, ClipColors.frame)
        // The next one's are there before the last one is let go.
        val second = frame(two)
        ClipColors.show(second)
        ClipColors.drop(one)
        assertSame(second, ClipColors.frame)
        ClipColors.drop(two)
        assertNull(ClipColors.frame)
    }

    @Test
    fun aFrameIsKnownByItsClip() {
        assertEquals(frame(one), frame(one.copy(), gray))
        assertEquals(frame(one).hashCode(), frame(one.copy(), gray).hashCode())
        assertNotEquals(frame(one), frame(two))
    }
}

/** The app in the colors of a clip's first frame, for as long as the clip is there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class ClipLookTest : OfflineScreens() {
    private val cover = "https://covers.invalid/clip-look"
    private var state by mutableStateOf(PlayerState(artworkUri = cover))
    private val clip = ShownClip(cover, File("clip.mp4"))

    private var accent = Color.Unspecified

    /** What [accent] is on its way to. */
    private var goal = Color.Unspecified
    private lateinit var spec: ThemeSpec

    @After
    fun forget() = forgetClip()

    /** The app with [cover] playing, its accent the cover's own or [fixed]. */
    private fun open(fixed: AccentChoice? = null) {
        app(signedIn = false, downloads = false)
        until("The look was not read") { model.look.look.value != null }
        model.look.setAccent(fixed)
        screen.mainClock.autoAdvance = false
        screen.setContent {
            AppLook(model, state) {
                spec = LocalSpec.current
                accent = Ytm.accent
                goal = Ytm.theme.to.accent
            }
        }
        until("The cover's colors were not worked out") {
            settle()
            coverColors[cover] != null
        }
        settle()
    }

    private fun change(what: () -> Unit) {
        screen.runOnUiThread {
            what()
            Snapshot.sendApplyNotifications()
        }
        settle()
    }

    private fun accentOf(colors: CoverColors?) = Palette.tokens(colors, spec).accent

    @Test
    fun theAccentIsTheClipsWhileItIsThere() {
        open()
        val still = accentOf(coverColors[cover])
        assertNotEquals(still, accentOf(blue))
        assertEquals(still, accent)
        // Another song's changes nothing.
        val other = ShownClip("https://covers.invalid/another", File("another.mp4"))
        change { ClipColors.show(frame(other)) }
        assertEquals(still, accent)
        change { ClipColors.show(frame(clip)) }
        assertEquals(accentOf(blue), accent)
        change { ClipColors.drop(clip) }
        assertEquals(still, accent)
    }

    /** Else the colors would turn twice in a row with every song. */
    @Test
    fun rightAfterASongChangeTheStillCoversColorsComeInFirst() {
        open()
        val before = goal
        val next = "https://covers.invalid/clip-look-next"
        coverColors[next] = gray
        assertNotEquals(before, accentOf(gray))
        screen.runOnUiThread {
            state = PlayerState(artworkUri = next)
            ClipColors.show(frame(ShownClip(next, File("next.mp4"))))
            Snapshot.sendApplyNotifications()
        }
        fun step() {
            screen.mainClock.advanceTimeByFrame()
            screen.waitForIdle()
        }
        until("The song's colors did not change") {
            step()
            goal != before
        }
        // They take 1.1 s to come in.
        repeat(1_000 / 16) {
            assertEquals(accentOf(gray), goal)
            step()
        }
        settle()
        settle()
        assertEquals(accentOf(blue), accent)
    }

    @Test
    fun oneAccentForEverythingStays() {
        open(AccentChoice.Fixed(0xFFB347))
        val before = accent
        assertEquals(accentOf(coverColors[cover]), before)
        change { ClipColors.show(frame(clip)) }
        assertEquals(before, accent)
    }
}
