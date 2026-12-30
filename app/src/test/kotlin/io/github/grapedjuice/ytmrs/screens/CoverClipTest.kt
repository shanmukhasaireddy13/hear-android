package io.github.grapedjuice.ytmrs.screens

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.ClipColors
import io.github.grapedjuice.ytmrs.ui.ClipEvents
import io.github.grapedjuice.ytmrs.ui.ClipScreen
import io.github.grapedjuice.ytmrs.ui.CoverStage
import io.github.grapedjuice.ytmrs.ui.CoverSwipe
import io.github.grapedjuice.ytmrs.ui.LocalClipScreen
import io.github.grapedjuice.ytmrs.ui.LocalHideCovers
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ShownClip
import io.github.grapedjuice.ytmrs.ui.coverSwipe
import io.github.grapedjuice.ytmrs.ui.middlePixels
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.PlacedWhile
import io.github.grapedjuice.ytmrs.ui.sharedTouches
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the made-up frames are of: none of it is in a cover. The second clip is yellow where the first is green. */
private val FIRST = Color(0xFF00FF00)
private val SECOND = Color(0xFFFFFF00)
private val SIDES = Color(0xFFFF0000)
private val ENDS = Color(0xFF0000FF)
private val MIDDLE = Color(0xFFFFFFFF)

private val fileOne = File("one.mp4")
private val fileTwo = File("two.mp4")

/** Draws made-up frames, and only once it is told to, as a video has none until then. Keeps what it was given. */
private class MadeUpScreen : ClipScreen {
    /** One clip from when it came until it went. */
    class Shown(val file: File) {
        lateinit var events: ClipEvents

        /** Whether it was to play, each time it was told. */
        val playing = mutableListOf<Boolean>()
        var drawn by mutableStateOf(false)
    }

    val all = mutableListOf<Shown>()
    var now = 0
    var most = 0

    @Composable
    override fun Frames(file: File, playing: Boolean, events: ClipEvents) {
        val shown = remember(file) { Shown(file).also { all += it } }
        SideEffect {
            shown.events = events
            shown.playing += playing
        }
        DisposableEffect(shown) {
            now++
            most = maxOf(most, now)
            onDispose { now-- }
        }
        Canvas(Modifier.fillMaxSize()) {
            if (!shown.drawn) return@Canvas
            val (w, h) = size
            drawRect(if (file == fileTwo) SECOND else FIRST)
            for (x in listOf(0f, w * 0.9f)) drawRect(SIDES, Offset(x, 0f), Size(w * 0.1f, h))
            for (y in listOf(0f, h * 0.9f)) drawRect(ENDS, Offset(0f, y), Size(w, h * 0.1f))
            drawCircle(MIDDLE, minOf(w, h) * 0.05f)
        }
    }
}

private class Owner : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
}

/** The clip over Now Playing's cover, on the real cover stage with made-up frames in the place of a video's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class CoverClipTest : OfflineScreens() {
    private val cover = "https://covers.invalid/clip-cover"
    private val nextCover = "https://covers.invalid/clip-next"
    private val one = ShownClip(cover, fileOne)
    private val two = ShownClip(cover, fileTwo)

    private var state by mutableStateOf(PlayerState(isPlaying = true, playWhenReady = true, artworkUri = cover, durationMs = 200_000, mediaId = "made-up"))
    private var clip by mutableStateOf<ShownClip?>(null)
    private var awake by mutableStateOf(true)
    private var hidden by mutableStateOf(false)
    private var lyrics by mutableStateOf(false)
    private var bars by mutableStateOf(true)
    private var staged by mutableStateOf(true)
    private var motion by mutableStateOf(Motion())

    private val video = MadeUpScreen()

    /** What draws the clip: [video], but for the test that needs a view. */
    private var frames: ClipScreen = video
    private lateinit var swipe: CoverSwipe
    private val owner = Owner()

    /** Where the cover is with Now Playing open. */
    private var place = Rect.Zero

    /** The screen with the still cover alone. */
    private lateinit var still: PixelMap

    /** The colors outlast a test: they are the whole app's. */
    @After
    fun forgetClip() {
        ClipColors.frame?.let { ClipColors.drop(it.clip) }
    }

    // ------------------------------------------------------------------ the stage

    /** Now Playing's cover, open, with no clip yet: over what takes its swipe, as in the player's sheet. */
    private fun stage(style: LookStyle = LookStyle.Aeri) {
        app(signedIn = false, downloads = false)
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        show(style) { player ->
            val ui = LocalUi.current
            val scope = rememberCoroutineScope()
            val geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
            val swipe = remember { CoverSwipe(player, scope, state.artworkUri).also { this@CoverClipTest.swipe = it } }
            LaunchedEffect(ui, lyrics) {
                ui.np.snapTo(1f)
                ui.lyr.snapTo(if (lyrics) 1f else 0f)
            }
            LaunchedEffect(ui, bars) { ui.lyricsBars.snapTo(if (bars) 1f else 0f) }
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner, LocalClipScreen provides frames, LocalHideCovers provides hidden, LocalMotion provides motion,
            ) {
                Box(
                    Modifier.fillMaxSize().onSizeChanged {
                        geo.screen = it
                        val side = it.width - 120f
                        place = Rect(Offset(60f, 300f), Size(side, side))
                        geo.bigCover = place
                    },
                ) {
                    val at = geo.bigCover
                    Box(
                        Modifier.offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }
                            .size(with(LocalDensity.current) { at.width.toDp() })
                            .coverSwipe(ui, QueueView(), geo, swipe),
                    )
                    PlacedWhile({ true }, Modifier.sharedTouches(Unit) {}) {
                        if (staged) CoverStage(ui, state, QueueView(), geo, swipe, awake = awake, clip = clip)
                    }
                }
            }
        }
        until("The cover did not load") {
            settle()
            still = pixels()
            still.at(0.3f, 0.3f).let { maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) > 0.25f }
        }
    }

    private fun change(what: () -> Unit) = screen.runOnUiThread {
        what()
        Snapshot.sendApplyNotifications()
    }

    /** Lets [ms] go by, a frame at a time. */
    private fun pass(ms: Int) = repeat(ms / 16) {
        screen.mainClock.advanceTimeByFrame()
        screen.waitForIdle()
    }

    private val shown get() = video.all.last()

    /** The first frame is there, with a copy of it or without. */
    private fun firstFrame(picture: Bitmap? = null) = change {
        shown.drawn = true
        shown.events.first(picture)
    }

    /** The stage with [clip] all the way in. */
    private fun playing(style: LookStyle = LookStyle.Aeri) {
        stage(style)
        change { clip = one }
        pass(64)
        firstFrame()
        settle()
    }

    // ------------------------------------------------------------------ what is drawn

    private fun pixels() = screen.onRoot().captureToImage().toPixelMap()

    /** What is so far across and down the cover's place, 0 to 1. */
    private fun PixelMap.at(x: Float, y: Float): Color = this[(place.left + x * place.width).toInt(), (place.top + y * place.height).toInt()]

    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.04f && abs(a.green - b.green) < 0.04f && abs(a.blue - b.blue) < 0.04f

    private fun PixelMap.shows(what: String, color: Color, x: Float, y: Float) =
        assertTrue("$what: ${at(x, y)} and not $color", near(at(x, y), color))

    /** The still cover, exactly as without a clip. */
    private fun assertStill() {
        val map = pixels()
        assertEquals("pixels that are not the still cover's", 0, map.buffer.indices.count { map.buffer[it] != still.buffer[it] })
    }

    /** A square clip all over the cover, whose corners are as they were. */
    private fun assertClip(color: Color = FIRST) {
        val map = pixels()
        map.shows("above the middle", color, 0.3f, 0.3f)
        map.shows("under the middle", color, 0.7f, 0.7f)
        map.shows("the middle", MIDDLE, 0.5f, 0.5f)
        map.shows("the left edge", SIDES, 0.01f, 0.5f)
        map.shows("the right edge", SIDES, 0.99f, 0.5f)
        map.shows("the top edge", ENDS, 0.5f, 0.01f)
        map.shows("the bottom edge", ENDS, 0.5f, 0.99f)
        for (x in listOf(0.002f, 0.998f)) for (y in listOf(0.002f, 0.998f)) assertEquals("the corner at $x, $y", still.at(x, y), map.at(x, y))
    }

    /** On the way between the still cover and [color]. */
    private fun assertMix(color: Color = FIRST) {
        val was = still.at(0.3f, 0.3f)
        val now = pixels().at(0.3f, 0.3f)
        assertFalse("still the cover alone: $now", near(now, was))
        assertFalse("the clip alone: $now", near(now, color))
        for (part in listOf<(Color) -> Float>({ it.red }, { it.green }, { it.blue })) {
            val ends = listOf(part(was), part(color))
            assertTrue("$now is not between $was and $color", part(now) in ends.min() - 0.02f..ends.max() + 0.02f)
        }
    }

    // ------------------------------------------------------------------ coming in

    @Test
    fun withoutAClipThereIsNoScreenForOne() {
        stage()
        settle()
        assertTrue(video.all.isEmpty())
        assertStill()
    }

    @Test
    fun beforeItsFirstFrameTheCoverIsAsItWas() {
        stage()
        change { clip = one }
        settle()
        assertEquals(1, video.now)
        assertEquals(fileOne, shown.file)
        assertStill()
        picture("cover-clip-before")
    }

    @Test
    fun itFadesInOnceItsFirstFrameIsThere() {
        stage()
        change { clip = one }
        settle()
        firstFrame()
        pass(160)
        assertMix()
        picture("cover-clip-fading")
        // The rest of its 320 ms, and the frames it took to begin.
        pass(160 + 96)
        assertClip()
        picture("cover-clip-shown")
    }

    @Test
    fun itPlaysOnlyFromItsFirstFrameOn() {
        stage()
        change { clip = one }
        settle()
        assertTrue("${shown.playing}", shown.playing.none { it })
        firstFrame()
        pass(64)
        assertTrue(shown.playing.last())
    }

    private fun shownIn(style: LookStyle) {
        playing(style)
        assertClip()
        picture("cover-clip-${style.id}")
    }

    @Test
    fun shownInAeri() = shownIn(LookStyle.Aeri)

    @Test
    fun shownInMaterial() = shownIn(LookStyle.Material)

    @Test
    fun shownInGlass() = shownIn(LookStyle.Glass)

    /** What is cut off is as much on one side as on the other, and nothing is stretched. */
    @Test
    fun oneThatIsNotSquareIsCutToTheCover() {
        playing()
        fun middle(map: PixelMap) {
            val white = { x: Int, y: Int -> near(map[x, y], MIDDLE) }
            val (cx, cy) = place.center.x.toInt() to place.center.y.toInt()
            val across = (place.left.toInt()..place.right.toInt()).filter { white(it, cy) }
            val down = (place.top.toInt()..place.bottom.toInt()).filter { white(cx, it) }
            assertEquals("across", place.center.x, (across.first() + across.last()) / 2f, 2f)
            assertEquals("down", place.center.y, (down.first() + down.last()) / 2f, 2f)
            assertEquals("still round", across.size.toFloat(), down.size.toFloat(), 3f)
        }
        // Upright: its top and bottom are gone, its sides are there.
        change { shown.events.sized(3f / 4f) }
        settle()
        val tall = pixels()
        for (y in listOf(0.01f, 0.99f)) tall.shows("the edge at $y", FIRST, 0.5f, y)
        for (x in listOf(0.01f, 0.99f)) tall.shows("the edge at $x", SIDES, x, 0.5f)
        middle(tall)
        picture("cover-clip-tall")
        // On its side: the other way around.
        change { shown.events.sized(4f / 3f) }
        settle()
        val wide = pixels()
        for (y in listOf(0.01f, 0.99f)) wide.shows("the edge at $y", ENDS, 0.5f, y)
        for (x in listOf(0.01f, 0.99f)) wide.shows("the edge at $x", FIRST, x, 0.5f)
        middle(wide)
    }

    // ------------------------------------------------------------------ not at all

    @Test
    fun anotherCoversClipIsNotShown() {
        stage()
        change { clip = ShownClip(nextCover, fileOne) }
        settle()
        assertTrue(video.all.isEmpty())
        assertStill()
    }

    @Test
    fun aSongWithoutACoverHasNoClip() {
        stage()
        change {
            state = state.copy(artworkUri = null)
            clip = ShownClip(null, fileOne)
        }
        settle()
        assertTrue(video.all.isEmpty())
    }

    @Test
    fun withCoversHiddenThereIsNoClip() {
        stage()
        change {
            hidden = true
            clip = one
        }
        settle()
        assertTrue(video.all.isEmpty())
    }

    // ------------------------------------------------------------------ while it is there

    @Test
    fun pausedItHoldsItsFrameOnTheSmallerCover() {
        playing()
        assertTrue(shown.playing.last())
        change { state = state.copy(isPlaying = false, playWhenReady = false) }
        settle()
        assertFalse(shown.playing.last())
        assertEquals(1, video.now)
        val map = pixels()
        map.shows("the frame", FIRST, 0.3f, 0.3f)
        val y = place.center.y.toInt()
        val across = (0 until map.width).filter { near(map[it, y], SIDES) }
        assertEquals("its width", place.width * 0.88f, across.last() + 1f - across.first(), 3f)
        picture("cover-clip-paused")
        change { state = state.copy(isPlaying = true, playWhenReady = true) }
        settle()
        assertTrue(shown.playing.last())
        assertClip()
        assertEquals("it was begun again", 1, video.all.size)
    }

    @Test
    fun onTheLyricsScreenItIsInTheSmallCover() {
        playing()
        change { lyrics = true }
        settle()
        assertTrue(shown.playing.last())
        val map = pixels()
        fun ofTheClip(c: Color) = listOf(FIRST, SIDES, ENDS, MIDDLE).any { near(c, it) }
        val dp = screen.density.density
        val spots = (0 until map.height / 4).flatMap { y -> (0 until map.width).filter { ofTheClip(map[it, y]) }.map { it to y } }
        assertTrue("no clip", spots.isNotEmpty())
        assertEquals("its width", 44 * dp, spots.maxOf { it.first } + 1f - spots.minOf { it.first }, 2f)
        assertEquals("its height", 44 * dp, spots.maxOf { it.second } + 1f - spots.minOf { it.second }, 2f)
        assertTrue("not in the header", spots.maxOf { it.second } < 100 * dp)
        assertEquals(1, video.all.size)
        picture("cover-clip-lyrics")
    }

    @Test
    fun itHoldsStillWhileTheLyricsScreenHidesIt() {
        playing()
        change { lyrics = true }
        settle()
        assertTrue(shown.playing.last())
        change { bars = false }
        settle()
        assertFalse(shown.playing.last())
        assertEquals(1, video.now)
        change { bars = true }
        settle()
        assertTrue(shown.playing.last())
        assertEquals("it was begun again", 1, video.all.size)
    }

    // ------------------------------------------------------------------ its colors

    private fun plain(color: Color): Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply { eraseColor(color.toArgb()) }

    /** The stage with [clip] there and the app in its colors. */
    private fun coloring() {
        stage()
        change { clip = one }
        pass(64)
        firstFrame(plain(ENDS))
        until("The clip's colors did not come") {
            pass(16)
            ClipColors.frame != null
        }
        settle()
    }

    @Test
    fun aFirstFrameUnlikeTheCoverGivesTheColors() {
        coloring()
        val frame = ClipColors.frame!!
        assertEquals(one, frame.clip)
        assertEquals(Palette.fromPixels(middlePixels(plain(ENDS))), frame.colors)
    }

    @Test
    fun aFirstFrameLikeTheCoverLeavesTheColors() {
        stage()
        change { clip = one }
        pass(64)
        // Hardly another color, as after it was packed again.
        firstFrame(plain(still.at(0.3f, 0.3f).let { it.copy(red = it.red + 0.01f) }))
        repeat(3) { settle() }
        assertClip()
        assertNull(ClipColors.frame)
    }

    /** They stay for about half a second, so that what comes right after doesn't change them twice. */
    private fun assertColorsGoLater() {
        pass(400)
        assertEquals(one, ClipColors.frame?.clip)
        pass(100 + 160)
        assertNull(ClipColors.frame)
    }

    @Test
    fun theColorsGoAfterTheClip() {
        coloring()
        change { clip = null }
        assertColorsGoLater()
    }

    @Test
    fun theColorsGoAfterThePlayerIsClosed() {
        coloring()
        change { awake = false }
        assertColorsGoLater()
    }

    @Test
    fun theColorsStayWithTheAppInTheBackground() {
        coloring()
        change { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        settle()
        assertEquals(0, video.now)
        assertEquals(one, ClipColors.frame?.clip)
        change { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        settle()
        assertEquals(1, video.now)
        assertEquals(one, ClipColors.frame?.clip)
    }

    @Test
    fun theColorsOfABrokenClipGoAtOnce() {
        coloring()
        change { shown.events.failed() }
        pass(64)
        assertNull(ClipColors.frame)
    }

    @Test
    fun theColorsGoAtOnceWithTheWholeStage() {
        coloring()
        change { staged = false }
        pass(48)
        assertNull(ClipColors.frame)
    }

    /** A video's is a real view, which takes the touches on it unless they are shared. */
    @Test
    fun theSwipeUnderItStillGetsItsTouches() {
        val views = mutableListOf<View>()
        frames = object : ClipScreen {
            @Composable
            override fun Frames(file: File, playing: Boolean, events: ClipEvents) {
                AndroidView({ context -> View(context).also { views += it } }, Modifier.fillMaxSize())
            }
        }
        stage()
        change { clip = one }
        settle()
        assertEquals("the view over the cover", place.width, views.single().width.toFloat(), 2f)
        screen.onRoot().performTouchInput {
            down(place.center)
            repeat(10) { moveBy(Offset(20f, 0f)) }
        }
        pass(160)
        assertTrue("the cover is at ${swipe.x.value}", swipe.x.value > 20f)
        screen.onRoot().performTouchInput { up() }
        settle()
    }

    // ------------------------------------------------------------------ one that is broken

    /** The clip is not begun again, whatever else changes. */
    private fun assertGivenUp() {
        assertEquals(0, video.now)
        assertStill()
        change {
            state = state.copy(title = "Paper Kite Parade")
            clip = ShownClip(cover, fileOne)
        }
        settle()
        assertEquals("tried again", 1, video.all.size)
        assertStill()
    }

    @Test
    fun oneThatFailsBeforeItsFirstFrameIsGoneAtOnce() {
        stage()
        change { clip = one }
        settle()
        change { shown.events.failed() }
        pass(64)
        assertEquals(0, video.now)
        settle()
        assertGivenUp()
    }

    @Test
    fun oneThatFailsLaterFadesOut() {
        playing()
        change { shown.events.failed() }
        pass(160)
        assertMix()
        settle()
        assertGivenUp()
    }

    /** The same clip once it has been taken away: found again, it plays. */
    private fun assertFoundAgain() {
        settle()
        assertEquals(0, video.now)
        change { clip = ShownClip(cover, fileOne) }
        pass(64)
        assertEquals("not tried again", 2, video.all.size)
        firstFrame()
        settle()
        assertTrue(shown.playing.last())
        assertClip()
    }

    /** As after its file was cleared away and downloaded again. */
    @Test
    fun oneThatFailedPlaysOnceItIsFoundAgain() {
        stage()
        change { clip = one }
        settle()
        change { shown.events.failed() }
        settle()
        change { clip = null }
        assertFoundAgain()
    }

    @Test
    fun oneThatFailsWhileItFadesOutPlaysOnceItIsFoundAgain() {
        playing()
        change { clip = null }
        pass(96)
        change { shown.events.failed() }
        assertFoundAgain()
    }

    // ------------------------------------------------------------------ its end, and another one

    @Test
    fun whenItIsTakenAwayItFadesOut() {
        playing()
        change { clip = null }
        pass(160)
        assertEquals(1, video.now)
        assertFalse(shown.playing.last())
        assertMix()
        picture("cover-clip-leaving")
        settle()
        assertEquals(0, video.now)
        assertStill()
    }

    @Test
    fun anotherOneWaitsUntilTheFirstIsGone() {
        playing()
        change { clip = two }
        pass(160)
        assertEquals(listOf(fileOne), video.all.map { it.file })
        assertMix()
        settle()
        assertEquals(listOf(fileOne, fileTwo), video.all.map { it.file })
        assertEquals(1, video.now)
        assertStill()
        firstFrame()
        settle()
        assertClip(SECOND)
        assertEquals("at once", 1, video.most)
    }

    @Test
    fun theNextSongsClipComesOverTheNextCover() {
        // A plain fade between the covers.
        motion = Motion(reduce = true)
        playing()
        change {
            state = state.copy(artworkUri = nextCover, mediaId = "made-up-too")
            clip = ShownClip(nextCover, fileTwo)
        }
        settle()
        val before = pixels().at(0.3f, 0.3f)
        assertFalse("the first cover", near(before, still.at(0.3f, 0.3f)))
        assertFalse("the first clip", near(before, FIRST))
        assertEquals(listOf(fileOne, fileTwo), video.all.map { it.file })
        firstFrame()
        settle()
        assertClip(SECOND)
        assertEquals(1, video.now)
        assertEquals("at once", 1, video.most)
    }

    // ------------------------------------------------------------------ nobody sees it

    @Test
    fun closedItIsGoneAtOnce() {
        playing()
        change { awake = false }
        pass(48)
        assertEquals(0, video.now)
        assertStill()
    }

    @Test
    fun withTheAppInTheBackgroundItIsGoneUntilItIsBack() {
        playing()
        change { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        pass(64)
        assertEquals(0, video.now)
        assertStill()
        change { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        pass(64)
        assertEquals(1, video.now)
        assertEquals(2, video.all.size)
        assertTrue("${shown.playing}", shown.playing.none { it })
        assertStill()
        firstFrame()
        settle()
        assertClip()
        assertEquals("at once", 1, video.most)
    }
}
