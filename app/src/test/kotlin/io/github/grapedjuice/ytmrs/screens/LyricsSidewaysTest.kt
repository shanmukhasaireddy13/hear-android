package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toMediaItem
import io.github.grapedjuice.ytmrs.ui.CoverArt
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalCoverArt
import io.github.grapedjuice.ytmrs.ui.LocalHideCovers
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsLandscape
import io.github.grapedjuice.ytmrs.ui.WithCoverArt
import io.github.grapedjuice.ytmrs.ui.Ytm
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The lyrics with the phone on its side, a screen of its own: the blurred cover in its first frame, the
 * phone's bars and a change from light to dark while it is open, and its way out. Everything is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = LANDSCAPE)
class LyricsSidewaysTest : OfflineScreens() {
    private fun frame() = screen.mainClock.advanceTimeByFrame()

    // ------------------------------------------------------------------ the blurred cover

    /** A screen with its own [WithCoverArt], and what that had for it each time it was composed. */
    private class Page(val cover: String, val dim: Boolean = false, val hidden: Boolean = false) {
        val seen = mutableListOf<CoverArt>()
    }

    private var page by mutableStateOf<Page?>(null)

    private fun pages() {
        screen.mainClock.autoAdvance = false
        screen.show(LookStyle.Glass) {
            page?.let { p ->
                key(p) {
                    CompositionLocalProvider(LocalSpec provides LocalSpec.current.copy(dimBright = p.dim), LocalHideCovers provides p.hidden) {
                        WithCoverArt(p.cover) { p.seen += LocalCoverArt.current }
                    }
                }
            }
        }
        frame()
    }

    /** Opens [p] in the place of the last one. */
    private fun open(p: Page): Page {
        screen.runOnUiThread {
            page = p
            Snapshot.sendApplyNotifications()
        }
        until("The page did not open") {
            frame()
            p.seen.isNotEmpty()
        }
        return p
    }

    /** Opens [p] and waits for its cover. */
    private fun made(p: Page): CoverArt {
        open(p)
        until("The cover was not made") {
            frame()
            p.seen.last().player != null
        }
        return p.seen.last()
    }

    @Test
    fun aCoverMadeBeforeIsThereInTheFirstFrame() {
        pages()
        val first = Page("https://covers.invalid/sideways-same")
        val art = made(first)
        assertNull("nothing to show before it was made", first.seen.first().player)
        val again = open(Page("https://covers.invalid/sideways-same"))
        assertSame(art, again.seen.first())
        // Nor is it made anew, which would fade it in over itself.
        settle()
        assertTrue("${again.seen}", again.seen.all { it === art })
    }

    @Test
    fun anotherCoverIsNotShownFirst() {
        pages()
        val cover = "https://covers.invalid/sideways-one"
        for (other in listOf(Page("https://covers.invalid/sideways-other"), Page(cover, dim = true), Page(cover, hidden = true))) {
            made(Page(cover))
            val first = open(other).seen.first()
            assertNull(first.player)
            assertNull(first.pages)
        }
        // With covers hidden there is none later either.
        settle()
        assertTrue(page!!.seen.all { it.player == null && it.pages == null })
    }

    // ------------------------------------------------------------------ the page

    private lateinit var activity: ComponentActivity
    private var light = false
    private var cover = CoverArt()

    private val song = Track("made-up", "Paper Kite Parade", listOf(Link("The Paper Kites Club", "UC1")), duration = 200, thumbs = art("sideways-page"))
    private val state = PlayerState(connected = true, title = song.title, artist = "The Paper Kites Club", durationMs = 200_000, mediaId = song.id)

    /** Shows the page in [style] and [mode], with [song] and its lyrics or with nothing playing. */
    @Suppress("UNCHECKED_CAST")
    private fun sideways(style: LookStyle, mode: LookMode = LookMode.Dark, playing: Boolean = false) {
        app(downloads = false)
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().putString("mode", mode.name).commit()
        val player = PlayerController(context)
        if (playing) {
            val item = QueueItem(0, song.id, song.title, "The Paper Kites Club", null, Origin.Context, explicit = false, item = song.toMediaItem())
            flow<QueueView>(player, "_queue").value = QueueView(current = item)
            val words = listOf("Harbor lights over water", "Paper boats are drifting home", "Every window has a candle", "I will answer from the shore", "Slowly now the tide is turning")
            val lines = words.mapIndexed { i, text -> LyricLine(i * 3_000, i * 3_000 + 2_800, text) }
            val set = LyricsSet(listOf(Lyrics(lines, LyricsSync.Line, LyricsProvider.LrclibSynced)))
            (model.lyrics.forSong(song) as MutableStateFlow<Load<LyricsSet>>).value = Load.Ready(set)
        }
        show(style) {
            activity = LocalActivity.current as ComponentActivity
            light = Ytm.light
            WithCoverArt(if (playing) song.thumbs.first().url else null) {
                cover = LocalCoverArt.current
                LyricsLandscape(model, player, if (playing) state else PlayerState(connected = true)) {}
            }
        }
    }

    /** Something about the phone changes while the page is open: its activity stays, and its views are told. */
    private fun phone(change: Configuration.() -> Unit) = screen.runOnUiThread {
        activity.window.decorView.dispatchConfigurationChanged(Configuration(activity.resources.configuration).apply(change))
        Snapshot.sendApplyNotifications()
    }

    private fun night(on: Boolean) = phone {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (on) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
    }

    /** Whether the status bar's icons are dark, and the navigation bar's. */
    private fun darkIcons() = WindowCompat.getInsetsController(activity.window, activity.window.decorView).run { isAppearanceLightStatusBars to isAppearanceLightNavigationBars }

    @Test
    fun theBarsIconsGoByTheLook() {
        sideways(LookStyle.Glass, LookMode.System)
        assertEquals(true to true, darkIcons())
        night(true)
        settle()
        assertEquals(false to false, darkIcons())
        night(false)
        settle()
        assertEquals(true to true, darkIcons())
    }

    /** The bars as the activity asks for them are set up again at each change of the phone's, with white icons. */
    @Test
    fun theBarsIconsStayRightWhenSomethingElseChanges() {
        sideways(LookStyle.Material, LookMode.Light)
        screen.runOnUiThread { activity.enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT)) }
        assertEquals(false to false, darkIcons())
        phone { screenHeightDp -= 1 }
        settle()
        assertEquals(true to true, darkIcons())
    }

    /** How light the page is in its lower left corner, where nothing stands. */
    private fun ground(): Float = screen.onRoot().captureToImage().toPixelMap().let { it[2, it.height - 3].green }

    @Test
    fun fromLightToDarkTheOldPageFadesAway() {
        sideways(LookStyle.Glass, LookMode.System)
        val before = ground()
        assertTrue("$before", before > 0.8f)
        night(true)
        until("The page did not turn dark") {
            frame()
            !light
        }
        val first = ground()
        assertTrue("still covered by the light page: $first", first > 0.6f)
        settle()
        val after = ground()
        assertTrue("$after", after < 0.3f)
    }

    /** The button's circle is in the middle of what can be touched, and its edge 12 from the side and 10 from the top: so wide is it. */
    private fun upright(style: LookStyle, size: Float) {
        sideways(style)
        val touch = screen.onNodeWithContentDescription(string(R.string.lyrics_upright)).getUnclippedBoundsInRoot()
        assertEquals(size, (touch.left + touch.right - 24.dp).value, 1.5f)
        assertEquals(size, (touch.top + touch.bottom - 20.dp).value, 1.5f)
        assertEquals(48f, (touch.right - touch.left).value, 0.5f)
        assertEquals(48f, (touch.bottom - touch.top).value, 0.5f)
    }

    @Test
    fun theWayOutIsAsLargeAsTheOtherCirclesOfGlass() = upright(LookStyle.Glass, 40f)

    @Test
    fun theWayOutInAeri() = upright(LookStyle.Aeri, 44f)

    // ------------------------------------------------------------------ pictures

    private fun picture(style: LookStyle, mode: LookMode, name: String) {
        sideways(style, mode, playing = true)
        if (style == LookStyle.Glass) {
            until("The cover was not made") {
                frame()
                cover.player != null
            }
        }
        // The pictures of the letters come from another thread, and the cover fades in.
        repeat(4) { settle() }
        picture(name)
    }

    @Test
    fun glassDark() = picture(LookStyle.Glass, LookMode.Dark, "lyrics_sideways_glass_dark")

    @Test
    fun glassLight() = picture(LookStyle.Glass, LookMode.Light, "lyrics_sideways_glass_light")

    @Test
    fun materialDark() = picture(LookStyle.Material, LookMode.Dark, "lyrics_sideways_material_dark")

    @Test
    fun materialLight() = picture(LookStyle.Material, LookMode.Light, "lyrics_sideways_material_light")
}
