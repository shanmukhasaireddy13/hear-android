package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toMediaItem
import io.github.grapedjuice.ytmrs.ui.CoverStage
import io.github.grapedjuice.ytmrs.ui.CoverSwipe
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsOptions
import io.github.grapedjuice.ytmrs.ui.LyricsOptionsSheet
import io.github.grapedjuice.ytmrs.ui.LyricsPane
import io.github.grapedjuice.ytmrs.ui.LyricsScreen
import io.github.grapedjuice.ytmrs.ui.SongLyrics
import io.github.grapedjuice.ytmrs.ui.SongLyricsPrefs
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.PText
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * What the three looks have of their own around the lyrics: where the header's buttons and its small cover
 * stand, the button on a page without lyrics, and a heading in the options. Everything is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LyricsLooksTest : OfflineScreens() {
    private val track = Track("made-up", "Paper Kite Parade", listOf(Link(ARTIST, "UC1")), duration = 200, thumbs = art("cover"))
    private val state = PlayerState(
        title = track.title, artist = ARTIST, artworkUri = "https://covers.invalid/cover", durationMs = 200_000, mediaId = track.id,
    )

    private fun line(at: Int, text: String) = LyricLine(at, at + 2_800, text, listOf(LyricWord(at, at + 2_800, text)))

    private val lyrics = Lyrics(
        listOf(line(0, "Harbor lights over water"), line(3_000, "Paper boats are drifting home")), LyricsSync.Word, LyricsProvider.UnisonRich,
    )

    private fun song(lyrics: Lyrics?) = SongLyrics(track, Load.Ready(LyricsSet(listOfNotNull(lyrics))), lyrics, SongLyricsPrefs(), LyricsOptions(), into = null) {}

    private fun pixels() = screen.onRoot().captureToImage().toPixelMap()

    // ------------------------------------------------------------------ the header

    /** The Lyrics screen, open, with the flying cover over it, as Now Playing has them. */
    private fun open(style: LookStyle, rtl: Boolean) {
        app(signedIn = false, downloads = false)
        show(style) { player ->
            val ui = LocalUi.current
            val scope = rememberCoroutineScope()
            val geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
            val swipe = remember { CoverSwipe(player, scope, state.artworkUri) }
            LaunchedEffect(ui) {
                ui.np.snapTo(1f)
                ui.lyr.snapTo(1f)
            }
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(
                    Modifier.fillMaxSize().onSizeChanged {
                        geo.screen = it
                        // In the middle, as Now Playing has it.
                        val side = it.width - 120f
                        geo.bigCover = Rect(Offset(60f, 300f), Size(side, side))
                    },
                ) {
                    LyricsScreen(ui, state, QueueView(), song(lyrics), shown = true)
                    CoverStage(ui, state, QueueView(), geo, swipe, awake = true)
                }
            }
        }
    }

    /** Where the small cover is drawn: it alone has a color in the header, whose middle is at [y]. */
    private fun cover(y: Int): Rect {
        val map = pixels()
        fun colored(x: Int, row: Int) = map[x, row].let { maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) > 0.25f }
        val across = (0 until map.width).filter { colored(it, y) }
        assertTrue("no cover in the header", across.isNotEmpty())
        val middle = (across.first() + across.last()) / 2
        val down = (0 until 2 * y).filter { colored(middle, it) }
        return Rect(across.first().toFloat(), down.first().toFloat(), across.last() + 1f, down.last() + 1f)
    }

    /**
     * The header in [style]: its first and last button, 40 and [last] wide, stand [side] from the edges, and the
     * cover lies in the gap between the first one and the title, 6 from the one and 8 from the other.
     */
    private fun header(style: LookStyle, side: Int, last: Int, rtl: Boolean = false) {
        open(style, rtl)
        val width = screen.onRoot().fetchSemanticsNode().boundsInRoot.width
        // Everything is measured from the side the text starts on.
        fun Rect.fromStart() = if (rtl) Rect(width - right, top, width - left, bottom) else this
        fun button(name: Int) = screen.onNodeWithContentDescription(string(name)).fetchSemanticsNode().boundsInRoot.fromStart()
        val dp = screen.density.density
        // Taps land in 48 around them; they are drawn in the middle of that.
        val close = button(R.string.close_lyrics)
        val options = button(R.string.lyrics_options)
        assertEquals("the first button", side * dp, close.center.x - 20 * dp, 1.5f)
        assertEquals("the last button", side * dp, width - (options.center.x + last / 2f * dp), 1.5f)

        val title = screen.onNodeWithText(track.title).fetchSemanticsNode().boundsInRoot.fromStart()
        val cover = cover(close.center.y.toInt()).fromStart()
        assertEquals("after the button", 6 * dp, cover.left - (close.center.x + 20 * dp), 1.5f)
        assertEquals("before the title", 8 * dp, title.left - cover.right, 1.5f)
        assertEquals("its width", 44 * dp, cover.width, 1.5f)
        assertEquals("its height", 44 * dp, cover.height, 1.5f)
        assertEquals("its middle", close.center.y, cover.center.y, 1.5f)
    }

    /** What stands between the cover and the next button: each on one line and [gap] clear of that button, the artist with room to be read, and the tag if there is [tag]. */
    private fun names(tag: Boolean, gap: Int = 0, rtl: Boolean = false) {
        val dp = screen.density.density
        val next = screen.onNodeWithContentDescription(string(R.string.lyrics_sideways)).fetchSemanticsNode().boundsInRoot.center.x.let { if (rtl) -it else it } - 20 * dp
        val synced = string(R.string.sync_syllable)
        for (words in listOfNotNull(track.title, ARTIST, synced.takeIf { tag })) {
            val node = screen.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
            val laid = ArrayList<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            assertEquals("lines of $words", 1, laid.single().lineCount)
            // The tag goes on for 7 past its words.
            val end = node.fetchSemanticsNode().boundsInRoot.let { if (rtl) -it.left else it.right } + if (words == synced) 7 * dp else 0f
            assertTrue("$words ends at $end, the button begins at $next", next - end >= gap * dp - 1.5f)
        }
        val artist = screen.onNodeWithText(ARTIST).fetchSemanticsNode().boundsInRoot.width / dp
        assertTrue("the artist has $artist", artist >= 36f)
        if (!tag) screen.onNodeWithText(synced).assertIsNotDisplayed()
    }

    @Test
    fun headerAeri() {
        header(LookStyle.Aeri, side = 6, last = 44)
        names(tag = true)
    }

    @Test
    fun headerMaterial() {
        header(LookStyle.Material, side = 6, last = 44)
        names(tag = true)
    }

    @Test
    fun headerGlass() {
        header(LookStyle.Glass, side = 20, last = 40)
        names(tag = true, gap = 8)
        picture("lyrics_header_glass")
    }

    /** A few dp too narrow for the tag, with the circles as far apart as they are. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun headerGlass360() {
        header(LookStyle.Glass, side = 20, last = 40)
        names(tag = false, gap = 8)
        picture("lyrics_header_glass_360")
    }

    /** The other two have the room. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun headerAeri360() {
        header(LookStyle.Aeri, side = 6, last = 44)
        names(tag = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun headerGlass360WithLargeText() {
        RuntimeEnvironment.setFontScale(1.7f)
        header(LookStyle.Glass, side = 20, last = 40)
        names(tag = false, gap = 8)
    }

    @Test
    fun headerAeriFromTheRight() = header(LookStyle.Aeri, side = 6, last = 44, rtl = true)

    @Test
    fun headerGlassFromTheRight() {
        header(LookStyle.Glass, side = 20, last = 40, rtl = true)
        names(tag = true, gap = 8, rtl = true)
        picture("lyrics_header_glass_rtl")
    }

    /** The least room there is for the names. */
    @Test
    @Config(qualifiers = SMALL)
    fun headerGlassSmall() {
        header(LookStyle.Glass, side = 20, last = 40)
        names(tag = false, gap = 8)
        picture("lyrics_header_glass_small")
    }

    // ------------------------------------------------------------------ no lyrics

    private fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.02f && abs(a.green - b.green) < 0.02f && abs(a.blue - b.blue) < 0.02f

    /** The colors a look has for the button: what it is drawn in, on the page, and what stands on it. */
    private class Tones(val back: Color, val ink: Color, val wash: Color, val white: Color)

    /** A page without lyrics in [style]; gives back the look's colors. */
    private fun noLyrics(style: LookStyle): Tones {
        var tones: Tones? = null
        val follow = Follow()
        screen.mainClock.autoAdvance = false
        screen.show(style) {
            tones = Tones(Ytm.chipSelBg.compositeOver(Ytm.bg), Ytm.chipSelFg, PText.copy(alpha = 0.14f).compositeOver(Ytm.bg), PText)
            LyricsPane(
                song(null), LyricsSync.None, LyricsOptions(), clock = { 0L }, playing = false, jumps = 0, sheetOpen = false,
                follow = follow, seekTo = {}, modifier = Modifier.fillMaxSize(), onSearch = {},
            )
        }
        repeat(3) { screen.mainClock.advanceTimeByFrame() }
        return tones!!
    }

    /** The button is [back], with an icon in [ink] and words in [ink], [weight] heavy. */
    private fun button(back: Color?, ink: Color, weight: FontWeight) {
        val words = string(R.string.lyrics_search)
        if (back != null) {
            val at = screen.onNodeWithText(words).fetchSemanticsNode().boundsInRoot
            val dp = screen.density.density
            val map = pixels()
            // Between its end and the icon, which begins 16 in and is 18 wide.
            val drawn = map[(at.left + 8 * dp).toInt(), at.center.y.toInt()]
            assertTrue("drawn in $drawn, not $back", near(drawn, back))
            val icon = (0 until (18 * dp).toInt()).flatMap { x -> (0 until (18 * dp).toInt()).map { y -> map[(at.left + 16 * dp).toInt() + x, (at.center.y - 9 * dp).toInt() + y] } }
            assertTrue("the icon is not $ink", icon.any { near(it, ink) })
        }
        val laid = ArrayList<TextLayoutResult>()
        screen.onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        val text = laid.single().layoutInput.style
        assertEquals(ink.toArgb(), text.color.toArgb())
        assertEquals(weight, text.fontWeight)
    }

    @Test
    fun searchIsTonalInMaterial() {
        val t = noLyrics(LookStyle.Material)
        picture("lyrics_none_material")
        assertTrue("nothing to tell them apart by", !near(t.back, t.wash))
        button(t.back, t.ink, FontWeight.Medium)
    }

    @Test
    fun searchIsAWashInAeri() {
        val t = noLyrics(LookStyle.Aeri)
        button(t.wash, t.white, FontWeight.Bold)
    }

    /** What the glass is drawn in is its own business. */
    @Test
    fun searchIsWhiteOnGlass() {
        val t = noLyrics(LookStyle.Glass)
        button(null, t.white, FontWeight.Bold)
    }

    // ------------------------------------------------------------------ the options

    /** The options of a song with lyrics, and how the heading over their sources is written there. */
    private fun options(style: LookStyle, plain: Boolean) {
        app(signedIn = false, downloads = false)
        model.lyrics.use(track.id, lyrics)
        val item = QueueItem(0, track.id, track.title, ARTIST, state.artworkUri, Origin.Context, explicit = false, item = track.toMediaItem())
        show(style) { player ->
            LaunchedEffect(player) { flow<QueueView>(player, "_queue").value = QueueView(current = item) }
            Box(Modifier.fillMaxWidth().background(Ytm.menu)) { LyricsOptionsSheet(LocalUi.current, state) }
        }
        val words = string(R.string.source)
        assertEquals("plain words", plain, there(words))
        assertEquals("capitals", !plain, there(words.uppercase()))
    }

    @Test
    fun sourceIsPlainInMaterial() {
        options(LookStyle.Material, plain = true)
        picture("lyrics_options_material")
    }

    @Test
    fun sourceIsInCapitalsInAeri() = options(LookStyle.Aeri, plain = false)

    @Test
    fun sourceIsInCapitalsInGlass() = options(LookStyle.Glass, plain = false)

    private companion object {
        const val ARTIST = "The Paper Kites Club"
    }
}
