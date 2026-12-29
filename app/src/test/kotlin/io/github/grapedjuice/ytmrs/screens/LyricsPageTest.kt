package io.github.grapedjuice.ytmrs.screens

import android.graphics.Typeface
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.UnisonCredit
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsFade
import io.github.grapedjuice.ytmrs.ui.LyricsMotion
import io.github.grapedjuice.ytmrs.ui.LyricsOptions
import io.github.grapedjuice.ytmrs.ui.LyricsPane
import io.github.grapedjuice.ytmrs.ui.Motion
import io.github.grapedjuice.ytmrs.ui.SongLyrics
import io.github.grapedjuice.ytmrs.ui.SongLyricsPrefs
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsFaces
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsStyle
import io.github.grapedjuice.ytmrs.ui.lyrics.rememberLyricsStyle
import io.github.grapedjuice.ytmrs.ui.lyricsClock
import io.github.grapedjuice.ytmrs.ui.np.LyricsOver
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lyrics as the page shows them, over a made-up player and a made-up song: what opening them and playing on costs. */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LyricsPageTest {
    @get:Rule
    val screen = createComposeRule()

    private val follow = Follow()
    private val seeks = ArrayList<Long>()
    private var playing by mutableStateOf(true)

    /** Where the song was when the test's clock was at [since]. */
    private var from = 0L
    private var since = 0L

    /** What was composed, by the names of the functions, while [counting]. */
    private val composed = HashMap<String, Int>()
    private var counting = false

    @Before
    fun start() {
        screen.mainClock.autoAdvance = false
        Composer.setTracer(
            object : CompositionTracer {
                override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                    composed.merge(info.substringBefore(" (").substringAfterLast('.'), 1, Int::plus)
                }

                override fun traceEventEnd() {}

                // Off after the test, as there is no taking it away.
                override fun isTraceInProgress() = counting
            },
        )
    }

    @After
    fun reset() {
        counting = false
        uiFont = null
    }

    /** [LINES] lines, each [every] ms after the one before, with words of their own when [byWord]. */
    private fun song(every: Int, byWord: Boolean, options: LyricsOptions = LyricsOptions(), offsetMs: Int = 0): SongLyrics {
        val lines = List(LINES) { i ->
            val at = i * every
            val words = listOf("Made-up ", "line ", "$i ", "of a song").mapIndexed { k, w -> LyricWord(at + k * every / 4, at + (k + 1) * every / 4, w) }
            LyricLine(at, at + every, "Made-up line $i of a song", if (byWord) words else emptyList())
        }
        val lyrics = Lyrics(lines, if (byWord) LyricsSync.Word else LyricsSync.Line, LyricsProvider.LrclibSynced)
        return SongLyrics(Track("made-up", "Made-up song"), Load.Ready(LyricsSet(listOf(lyrics))), lyrics, SongLyricsPrefs(anyOffsetMs = offsetMs), options, into = null) {}
    }

    @Composable
    private fun Pane(song: SongLyrics) {
        val clock = lyricsClock(PlayerState(isPlaying = playing, mediaId = song.track.id), playing) { from + screen.mainClock.currentTime - since }
        LyricsPane(
            song, song.lyrics!!.sync, song.shown, clock, playing, jumps = 0, sheetOpen = false,
            follow = follow, seekTo = { seeks += it }, modifier = Modifier.fillMaxSize(),
        )
    }

    /** Shows [song] at [ms] of it. */
    private fun open(song: SongLyrics, ms: Long) {
        from = ms
        since = screen.mainClock.currentTime
        screen.show { Pane(song) }
        repeat(3) { screen.mainClock.advanceTimeByFrame() }
    }

    private fun ui(block: () -> Unit) {
        screen.runOnUiThread {
            block()
            // With the test's clock held, nothing else tells the screen of the change.
            Snapshot.sendApplyNotifications()
        }
    }

    private fun lines() = screen.onAllNodes(hasText("Made-up line", substring = true)).fetchSemanticsNodes()

    private fun ofLyrics() = composed.filterKeys { it in PARTS }

    private fun asksForFrames(): Boolean = screen.runOnUiThread { Recomposer.runningRecomposers.value.any { it.hasPendingWork } }

    /** Whether one is asked for in the next few frames: while only words light up it waits a little between them. */
    private fun moves(): Boolean = (1..10).any {
        screen.mainClock.advanceTimeByFrame()
        asksForFrames()
    }

    /** Goes on until no frame is asked for in a while: the pictures of the words come from another thread, in their own time. */
    private fun settle() {
        val until = System.currentTimeMillis() + 10_000
        var still = 0
        while (still < 20 && System.currentTimeMillis() < until) {
            screen.mainClock.advanceTimeByFrame()
            Thread.sleep(25)
            still = if (asksForFrames()) 0 else still + 1
        }
    }

    @Test
    fun everyLineIsLaidOutBeforeTheFadeMoves() {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        val fade = LyricsFade(scope)
        val spec: AnimationSpec<Float> = Motion().spring(300f, 0.92f, 0.001f)
        val song = song(2_000, byWord = true)
        from = 21_000
        screen.show {
            LyricsOver(fade, { Modifier.fillMaxSize().graphicsLayer { alpha = fade.amount.value.coerceIn(0f, 1f) } }) { Pane(song) }
        }
        screen.mainClock.advanceTimeByFrame()
        assertEquals(0, lines().size)

        counting = true
        ui { fade.open(spec) }
        var now = 0L
        fun step() {
            now += 16_000_000
            ui { clock.sendFrame(now) }
            repeat(2) { screen.mainClock.advanceTimeByFrame() }
        }
        step()
        assertEquals("not begun", 0f, fade.amount.value, 0f)
        val there = lines()
        assertEquals(LINES, there.size)
        for (node in there) assertTrue("has a height", node.size.height > 0)
        there.map { it.positionInRoot.y }.zipWithNext { a, b -> assertTrue("one under the other: $a, $b", b > a) }
        assertEquals(LINES, composed["LyricsLine"])

        composed.clear()
        repeat(70) { step() }
        assertEquals(1f, fade.amount.value, 0f)
        assertEquals("composed while it fades", emptyMap<String, Int>(), ofLyrics())
        scope.cancel()
    }

    @Test
    fun aLineChangeComposesNothing() {
        counting = true
        open(song(2_000, byWord = true), 20_500)
        assertEquals(LINES, composed["LyricsLine"])
        screen.mainClock.advanceTimeBy(500)
        val before = lines().map { it.positionInRoot.y }
        composed.clear()
        screen.mainClock.advanceTimeBy(5_000)
        assertEquals(emptyMap<String, Int>(), ofLyrics())
        // It did go on to later lines.
        val after = lines().map { it.positionInRoot.y }
        assertTrue("${before[12]} to ${after[12]}", after[12] < before[12] - 10f)
    }

    @Test
    fun pausedItAsksForNoFrames() {
        open(song(2_000, byWord = true), 20_500)
        assertTrue("playing", moves())
        ui { playing = false }
        settle()
        repeat(20) {
            assertFalse("after $it", asksForFrames())
            screen.mainClock.advanceTimeBy(250)
        }
    }

    @Test
    fun betweenLinesItAsksForNoFrames() {
        // Line 1 is at 20 s and line 2 at 40 s.
        open(song(20_000, byWord = false), 20_500)
        assertTrue("words come up", moves())
        screen.mainClock.advanceTimeBy(6_000)
        settle()
        val before = lines()[2].positionInRoot.y
        val place = { from + screen.mainClock.currentTime - since }
        assertTrue("${place()}", place() < 36_000)
        while (place() < 38_000) {
            assertFalse("at ${place()}", asksForFrames())
            screen.mainClock.advanceTimeBy(250)
        }
        // Nobody wakes it for the next line but itself.
        screen.mainClock.advanceTimeBy(4_000)
        assertTrue("it went on", lines()[2].positionInRoot.y < before - 10f)
    }

    @Test
    fun aTappedLinePlaysFromItsStart() {
        open(song(2_000, byWord = true, offsetMs = 400), 20_500)
        screen.onNode(hasText("Made-up line 11 of", substring = true)).performClick()
        screen.mainClock.advanceTimeByFrame()
        assertEquals(listOf(22_400L), seeks)
        assertFalse(follow.manual)
    }

    @Test
    fun aSavedSpringMovesLikeGlide() {
        val styles = HashMap<LyricsMotion, LyricsStyle>()
        screen.show { for (motion in LyricsMotion.entries) styles[motion] = rememberLyricsStyle(379.dp, remember(motion) { LyricsOptions(motion = motion) }, null) }
        screen.mainClock.advanceTimeByFrame()
        assertTrue(styles.getValue(LyricsMotion.Glide).moves)
        assertEquals(styles[LyricsMotion.Glide], styles[LyricsMotion.Spring])
        assertFalse(styles.getValue(LyricsMotion.Fade).moves)
    }

    /** In [style], whose other texts may be in another type, all of the lyrics are in Inter: the lines ExtraBold, what is around them Regular. */
    private fun isInInter(style: LookStyle) {
        val lyrics = Lyrics(
            listOf(LyricLine(0, 0, "Made-up line of a song")), LyricsSync.None, LyricsProvider.UnisonPlain,
            songwriters = listOf("A. Writer"), credit = UnisonCredit("made-up", "someone", "key"),
        )
        val song = SongLyrics(Track("made-up", "Made-up song"), Load.Ready(LyricsSet(listOf(lyrics))), lyrics, SongLyricsPrefs(), LyricsOptions(), into = null) {}
        var timed: LyricsStyle? = null
        screen.show(style) {
            timed = rememberLyricsStyle(379.dp, song.shown, null)
            Pane(song)
        }
        repeat(3) { screen.mainClock.advanceTimeByFrame() }
        val regular = face(R.font.inter_regular)
        val extraBold = face(R.font.inter_extrabold)
        assertEquals(LyricsFaces(extraBold, face(R.font.inter_semibold), regular), timed!!.faces)
        assertEquals(extraBold, typeOf("Made-up line of a song"))
        for (words in listOf("These lyrics aren't synced", "Written by A. Writer", "Lyrics from Unison", " · ", "submitted by someone")) assertEquals(words, regular, typeOf(words))
    }

    @Test
    fun aeriLyricsAreInInter() = isInInter(LookStyle.Aeri)

    @Test
    fun materialLyricsAreInInter() = isInInter(LookStyle.Material)

    @Test
    fun glassLyricsAreInInter() = isInInter(LookStyle.Glass)

    private fun face(id: Int): Typeface = ResourcesCompat.getFont(ApplicationProvider.getApplicationContext(), id)!!

    /** The typeface [words] are laid out in. */
    private fun typeOf(words: String): Any {
        val laid = ArrayList<TextLayoutResult>()
        screen.onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        val input = laid.single().layoutInput
        return input.fontFamilyResolver.resolve(input.style.fontFamily, input.style.fontWeight ?: FontWeight.Normal).value
    }

    private companion object {
        const val LINES = 40
        val PARTS = setOf("LyricsPane", "LyricsBody", "LyricsColumn", "ColumnLine", "LyricsLine", "LyricsCredits")
    }
}
