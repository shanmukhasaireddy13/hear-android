package io.github.grapedjuice.ytmrs.screens

import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsAlign
import io.github.grapedjuice.ytmrs.ui.LyricsOptions
import io.github.grapedjuice.ytmrs.ui.LyricsPane
import io.github.grapedjuice.ytmrs.ui.SongLyrics
import io.github.grapedjuice.ytmrs.ui.SongLyricsPrefs
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricDp
import io.github.grapedjuice.ytmrs.ui.lyricsClock
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole Lyrics page with a made-up song: in the three looks, upright and sideways, and as it goes from line to line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LyricsScreenPicturesTest {
    @get:Rule
    val screen = createComposeRule()

    private val follow = Follow()
    private var playing by mutableStateOf(false)

    /** Where the song was when the test's clock was at [since]; it stays there until it plays. */
    private var from = 0L
    private var since = 0L

    @After
    fun reset() {
        uiFont = null
    }

    private fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    // ------------------------------------------------------------------ the song

    /** A line's words, one after the other over its time. */
    private fun words(at: Int, long: Int, text: String, background: Boolean = false): List<LyricWord> {
        val all = text.split(' ')
        val each = long / all.size
        return all.mapIndexed { k, w -> LyricWord(at + k * each, at + (k + 1) * each, if (k < all.lastIndex) "$w " else w, background) }
    }

    private fun line(at: Int, long: Int, text: String, agent: String? = null, roman: String? = null, behind: String? = null) = LyricLine(
        startMs = at, endMs = at + long, text = text,
        words = words(at, long, text) + (behind?.let { words(at + long / 3, long / 2, it, background = true) } ?: emptyList()),
        agent = agent, romanization = roman,
    )

    private val lines = listOf(
        line(0, 2_800, "Harbor lights over water"),
        line(3_000, 2_800, "Paper boats are drifting home"),
        LyricLine(startMs = 6_000, endMs = 14_000, text = "", instrumental = true),
        line(14_000, 2_800, "港の灯りが 揺れている", roman = "minato no akari ga yureteiru"),
        line(17_000, 2_800, "Every window has a candle", behind = "(a candle)"),
        line(20_000, 2_800, "I will answer from the shore", agent = "v2"),
        line(23_000, 2_800, "夜が明けるまで 歌おう", roman = "yoru ga akeru made utaou, asa ga kuru made"),
        line(26_000, 2_800, "Slowly now the tide is turning"),
        line(29_000, 2_800, "Leave a lantern on the pier", agent = "v2"),
        line(32_000, 2_800, "We'll be singing in the morning"),
    )

    private fun song(sync: LyricsSync = LyricsSync.Word, options: LyricsOptions = LyricsOptions(romanization = true)): SongLyrics {
        val lyrics = Lyrics(lines, sync, if (sync == LyricsSync.None) LyricsProvider.LrclibPlain else LyricsProvider.LrclibSynced, songwriters = listOf("A. Writer", "B. Writer"))
        return SongLyrics(Track("made-up", "Made-up song"), Load.Ready(LyricsSet(listOf(lyrics))), lyrics, SongLyricsPrefs(), options, into = null) {}
    }

    // ------------------------------------------------------------------ the page

    @Composable
    private fun Pane(song: SongLyrics, modifier: Modifier = Modifier.fillMaxSize(), margin: Dp = LyricDp.MARGIN.dp) {
        val clock = lyricsClock(PlayerState(isPlaying = playing, mediaId = song.track.id), playing) { from + if (playing) screen.mainClock.currentTime - since else 0 }
        LyricsPane(
            song, song.lyrics!!.sync, song.shown, clock, playing, jumps = 0, sheetOpen = false,
            follow = follow, seekTo = {}, modifier = modifier, margin = margin,
        )
    }

    /** Shows the page paused at [ms] of the song, with the pictures of its letters made. */
    private fun open(ms: Long, style: LookStyle = LookStyle.Aeri, content: @Composable () -> Unit) {
        screen.mainClock.autoAdvance = false
        from = ms
        screen.show(style, content = content)
        settle()
    }

    /** The pictures of the letters come from another thread, in their own time. */
    private fun settle() = repeat(40) {
        Thread.sleep(15)
        shadowOf(Looper.getMainLooper()).idle()
        screen.mainClock.advanceTimeByFrame()
    }

    private fun play() {
        since = screen.mainClock.currentTime
        screen.runOnUiThread {
            playing = true
            Snapshot.sendApplyNotifications()
        }
        screen.mainClock.advanceTimeByFrame()
    }

    private fun y(i: Int) = screen.onNode(hasText(lines[i].text.substringBefore(' '), substring = true)).fetchSemanticsNode().positionInRoot.y

    private fun look(name: String, style: LookStyle) {
        open(18_100, style) { Pane(song()) }
        picture(name)
    }

    @Test
    fun lyricsAeri() = look("lyrics_screen_aeri", LookStyle.Aeri)

    @Test
    fun lyricsMaterial() = look("lyrics_screen_material", LookStyle.Material)

    @Test
    fun lyricsGlass() = look("lyrics_screen_glass", LookStyle.Glass)

    @Test
    fun aBreakOnThePage() {
        open(10_000) { Pane(song()) }
        picture("lyrics_screen_break")
    }

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun sideways() {
        open(18_100) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Where the cover and the buttons are.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Box(Modifier.size(180.dp).background(Ytm.surface)) }
                Pane(song(), Modifier.weight(1f).fillMaxHeight(), margin = 0.dp)
            }
        }
        picture("lyrics_screen_sideways")
    }

    /** The page moves half a second ahead of the words, and those are 150 ms ahead themselves: .65 s before the line. */
    @Test
    fun fromLineToLine() {
        open(15_500) { Pane(song()) }
        play()
        val rest = (3..8).associateWith { y(it) }
        // Up to the frame in which it starts.
        while (from + screen.mainClock.currentTime - since < 16_350) screen.mainClock.advanceTimeByFrame()
        val start = screen.mainClock.currentTime
        picture("lyrics_change_000")
        val went = HashMap<Int, Map<Int, Float>>()
        for (at in intArrayOf(200, 400, 800)) {
            screen.mainClock.advanceTimeBy(start + at - screen.mainClock.currentTime)
            went[at] = (3..8).associateWith { rest.getValue(it) - y(it) }
            picture("lyrics_change_$at")
        }
        // The lines follow one another: each starts later than the one over it.
        val ways = (4..8).map { went.getValue(400).getValue(it) }
        for ((a, b) in ways.zipWithNext()) assertTrue("$ways", a > b + 1f)
        // And end up as far apart as they were. Not the one being sung, whose top is higher as it has grown.
        screen.mainClock.advanceTimeBy(700)
        val end = (5..8).map { rest.getValue(it) - y(it) }
        for (way in end) assertEquals("$end", end[0], way, 3f)
        assertTrue("$end", end[0] > 50f)
    }

    /** The brightest px in the top [rows] rows. */
    private fun top(rows: Int): Float = screen.onRoot().captureToImage().toPixelMap().let { map ->
        var most = 0f
        for (y in 0 until rows) for (x in 0 until map.width) most = maxOf(most, map[x, y].red)
        most
    }

    @Test
    @Config(qualifiers = SMALL)
    fun plain() {
        open(0) { Pane(song(LyricsSync.None)) }
        picture("lyrics_screen_plain")
        assertTrue("the note at the top is there to read: ${top(40)}", top(40) > 0.5f)
        // Read on: now the text fades out at the top as well, whatever is there.
        for (step in 0 until 4) {
            screen.onRoot().performTouchInput { swipe(Offset(width / 2f, height * 0.7f), Offset(width / 2f, height * 0.7f - 150f), 300) }
            repeat(60) { screen.mainClock.advanceTimeByFrame() }
            assertTrue("after $step: ${top(8)}", top(8) < 0.1f)
        }
        picture("lyrics_screen_plain_scrolled")
    }

    @Test
    fun plainInTheMiddleAndWide() {
        open(0) { Pane(song(LyricsSync.None, LyricsOptions(romanization = true, align = LyricsAlign.Center, spacing = 2))) }
        picture("lyrics_screen_plain_center")
        val line = screen.onNode(hasText("Harbor", substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val root = screen.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(root.center.x, line.center.x, 2f)
    }
}
