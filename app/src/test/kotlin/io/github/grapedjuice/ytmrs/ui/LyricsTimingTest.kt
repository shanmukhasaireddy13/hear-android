package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTimingTest {
    private val lines = listOf(
        LyricLine(1000, 3000, "one"),
        LyricLine(3000, 6000, "two"),
        LyricLine(6000, 9000, "three"),
    )

    @Test
    fun lineAtFindsTheLastStartedLine() {
        assertEquals(-1, LyricsTiming.lineAt(lines, 0))
        assertEquals(-1, LyricsTiming.lineAt(lines, 900))
        // A line counts 50 ms early.
        assertEquals(0, LyricsTiming.lineAt(lines, 950))
        assertEquals(0, LyricsTiming.lineAt(lines, 2949))
        assertEquals(1, LyricsTiming.lineAt(lines, 2950))
        assertEquals(2, LyricsTiming.lineAt(lines, 60_000))
        assertEquals(-1, LyricsTiming.lineAt(emptyList(), 5000))
    }

    @Test
    fun theLineBeingSungIsHeldAtItsPlaceInTheView() {
        val tops = floatArrayOf(0f, 100f, 260f, 5_000f)
        fun at(line: Int, anchor: Float = 0.37f, contentH: Float = 6_000f) = LyricsTiming.scrollTo(line, tops, 1000f, 0.17f, anchor, contentH)
        // Before the first line, and with a line that isn't there, the top.
        assertEquals(0f, at(-1), 0f)
        assertEquals(0f, at(4), 0f)
        // Scrolled by that much, the line begins at 370 of 1000: 170 down, and then its own place.
        for (i in 0..3) assertEquals(370f, 170f + tops[i] - at(i), 0.01f)
        // Higher while a sheet covers the lower part.
        assertEquals(200f, 170f + tops[2] - at(2, anchor = 0.2f), 0.01f)
        // Never past the end.
        assertEquals(3_000f, at(3, contentH = 3_000f), 0f)
    }

    @Test
    fun offsetMovesTheLyricsAgainstThePlayer() {
        fun at(playerMs: Long, offset: Int) = LyricsTiming.lineAt(lines, LyricsTiming.position(playerMs, offset))
        // Line two is at 3 s. Nothing set: it lights there (a moment early, as every line).
        assertEquals(0, at(2_900, 0))
        assertEquals(1, at(3_000, 0))
        // Later (+): at 3.2 s with +0.4 s it has not come yet, at 3.4 s it has.
        assertEquals(2_800, LyricsTiming.position(3_200, 400))
        assertEquals(0, at(3_200, 400))
        assertEquals(1, at(3_400, 400))
        // Earlier (-): at 2.6 s with -0.4 s it is sung already.
        assertEquals(1, at(2_600, -400))
        assertEquals(0, at(2_500, -400))
        // The song's own and the one for all songs add up, and can cancel out.
        assertEquals(0, at(3_400, 400 + 300))
        assertEquals(1, at(3_700, 400 + 300))
        assertEquals(1, at(3_000, 400 - 400))
        // Words go by the same clock: half of a word from 1.0 to 1.4 s is sung at 1.7 s with +0.5 s.
        assertEquals(0.5f, LyricsTiming.wordProgress(LyricWord(1_000, 1_400, "a"), LyricsTiming.position(1_700, 500)), 0.001f)
    }

    @Test
    fun aTappedLineLightsWhereThePlayerLands() {
        for (offset in listOf(0, 400, -400, 1_000)) {
            val to = LyricsTiming.seekFor(3_000, offset)
            assertEquals(3_000L + offset - LyricsTiming.LEAD_MS, to)
            assertEquals(1, LyricsTiming.lineAt(lines, LyricsTiming.position(to, offset)))
            assertEquals(0, LyricsTiming.lineAt(lines, LyricsTiming.position(to - 1, offset)))
        }
        // Never before the song's start.
        assertEquals(0, LyricsTiming.seekFor(1_000, -3_000))
    }

    @Test
    fun nudgeStepsAndClamps() {
        assertEquals(100, LyricsTiming.nudge(0, 1))
        assertEquals(-200, LyricsTiming.nudge(0, -2))
        assertEquals(3000, LyricsTiming.nudge(2950, 1))
        assertEquals(-3000, LyricsTiming.nudge(-3000, -1))
        assertEquals(3100, LyricsTiming.nudge(3000, 1, LyricsTiming.MAX_SONG_OFFSET_MS))
        assertEquals(-30_000, LyricsTiming.nudge(-29_950, -1, LyricsTiming.MAX_SONG_OFFSET_MS))
    }

    @Test
    fun offsetLabel() {
        assertEquals("\u200E0.0 s", LyricsTiming.offsetLabel(0))
        assertEquals("\u200E+0.3 s", LyricsTiming.offsetLabel(300))
        assertEquals("\u200E−1.2 s", LyricsTiming.offsetLabel(-1200))
    }

    private val words = listOf(
        LyricWord(1000, 1400, "Hel"),
        LyricWord(1400, 1800, "lo "),
        LyricWord(1800, 1900, "(ooh) ", background = true),
        LyricWord(2000, 2600, "world"),
    )
    private val wordLine = LyricLine(1000, 2600, "Hello world", words)

    @Test
    fun wordSelectionAndProgress() {
        val main = LyricsTiming.mainWords(wordLine)
        assertEquals(3, main.size)
        assertEquals(-1, LyricsTiming.wordAt(main, 999))
        assertEquals(0, LyricsTiming.wordAt(main, 1000))
        assertEquals(1, LyricsTiming.wordAt(main, 1500))
        assertEquals(2, LyricsTiming.wordAt(main, 5000))
        assertEquals(0.5f, LyricsTiming.wordProgress(main[0], 1200), 0.001f)
        assertEquals(0f, LyricsTiming.wordProgress(main[2], 1500), 0f)
        assertEquals(1f, LyricsTiming.wordProgress(main[2], 9000), 0f)
        assertEquals(1f, LyricsTiming.wordProgress(LyricWord(10, 10, "x"), 10), 0f)
    }

    /** A sung word is all lit as soon as it is sung and the next one not at all, whichever way the text runs. */
    @Test
    fun theLightStaysInTheWordBeingSung() {
        for ((from, to) in listOf(100f to 220f, 220f to 100f, 100f to 106f)) {
            val way = if (to < from) -1f else 1f
            fun edge(share: Float) = LyricsTiming.litEdge(from, to, from + (to - from) * share, 24f).let { (solid, gone) -> (solid - from) * way to (gone - from) * way }
            val whole = (to - from) * way
            assertEquals(0f, edge(0f).first, 0.51f)
            assertEquals(0f, edge(0f).second, 0.51f)
            assertEquals(whole, edge(1f).first, 0.51f)
            assertEquals(whole, edge(1f).second, 0.51f)
            var before = edge(0f)
            for (i in 1..100) {
                val e = edge(i / 100f)
                // It only ever goes on, always has some width, and is around the point sung up to.
                assertTrue("$i", e.first >= before.first - 0.51f && e.second >= before.second - 0.51f)
                assertTrue("$i", e.second - e.first in 0.99f..48.01f)
                assertEquals(whole * i / 100f, (e.first + e.second) / 2, 0.01f)
                before = e
            }
        }
        // A word of no width, or a point outside it.
        assertEquals(49.5f to 50.5f, LyricsTiming.litEdge(50f, 50f, 50f, 24f))
        assertEquals(LyricsTiming.litEdge(100f, 220f, 220f, 24f), LyricsTiming.litEdge(100f, 220f, 900f, 24f))
    }

    /** The glow ends softly a little past what is sung, on the side the text runs to, and is never cut off at a word's end. */
    @Test
    fun theGlowEndsSoftlyAfterWhatIsSung() {
        assertEquals(124f, LyricsTiming.glowEnd(100f, 220f, 100f, 24f), 0f)
        assertEquals(184f, LyricsTiming.glowEnd(100f, 220f, 160f, 24f), 0f)
        assertEquals(244f, LyricsTiming.glowEnd(100f, 220f, 900f, 24f), 0f)
        // From right to left.
        assertEquals(136f, LyricsTiming.glowEnd(220f, 100f, 160f, 24f), 0f)
        assertEquals(76f, LyricsTiming.glowEnd(220f, 100f, 100f, 24f), 0f)
        // Always past the end of the lit letters' own edge.
        for (i in 0..100) for ((from, to) in listOf(100f to 220f, 220f to 100f)) {
            val way = if (to < from) -1f else 1f
            val at = from + (to - from) * i / 100f
            assertTrue("$i", (LyricsTiming.glowEnd(from, to, at, 24f) - LyricsTiming.litEdge(from, to, at, 24f).second) * way >= 0f)
        }
    }

    @Test
    fun theFirstGlowOfARowComesUpWithItsLetters() {
        for ((from, to) in listOf(100f to 220f, 220f to 100f, 100f to 106f)) {
            fun at(share: Float) = LyricsTiming.glowStrength(from, to, from + (to - from) * share, 24f)
            assertEquals(0f, at(0f), 0f)
            // All there by the end of the word, however short it is.
            assertEquals(1f, at(1f), 0f)
            for (i in 1..100) assertTrue("$i", at(i / 100f) >= at((i - 1) / 100f))
        }
        assertEquals(0.5f, LyricsTiming.glowStrength(100f, 220f, 124f, 24f), 0.001f)
        // A word without a width.
        assertEquals(0f, LyricsTiming.glowStrength(100f, 100f, 100f, 24f), 0f)
    }

    @Test
    fun lettersSideBySideAreOneStretch() {
        assertEquals(emptyList<Pair<Float, Float>>(), LyricsTiming.joined(emptyList()))
        assertEquals(listOf(0f to 30f), LyricsTiming.joined(listOf(0f to 10f, 10f to 20f, 20.4f to 30f)))
        // The words of a row that goes both ways, sung from the left and then from the right.
        assertEquals(listOf(0f to 20f, 80f to 100f), LyricsTiming.joined(listOf(0f to 10f, 10f to 20f, 90f to 100f, 80f to 90f)))
    }

    @Test
    fun wordRangesPointIntoTheLineText() {
        val text = LyricsTiming.lineText(wordLine)
        assertEquals("Hello world", text)
        val r = LyricsTiming.wordRanges(wordLine)
        assertEquals(listOf(0 until 3, 3 until 5, 6 until 11), r)
        assertEquals("world", text.substring(r[2].first, r[2].last + 1))
    }

    @Test
    fun leadingSpacesShiftTheRanges() {
        val l = LyricLine(0, 1000, "a b", listOf(LyricWord(0, 500, " a "), LyricWord(500, 1000, "b")))
        assertEquals("a b", LyricsTiming.lineText(l))
        assertEquals(listOf(0 until 1, 2 until 3), LyricsTiming.wordRanges(l))
    }

    @Test
    fun shownSyncFollowsTheSourceAndTheOption() {
        fun lyrics(sync: LyricsSync) = Lyrics(lines, sync, LyricsProvider.LrclibSynced)
        assertEquals(LyricsSync.Word, LyricsTiming.shownSync(lyrics(LyricsSync.Word), wordSync = true))
        assertEquals(LyricsSync.Line, LyricsTiming.shownSync(lyrics(LyricsSync.Word), wordSync = false))
        assertEquals(LyricsSync.Line, LyricsTiming.shownSync(lyrics(LyricsSync.Line), wordSync = true))
        assertEquals(LyricsSync.None, LyricsTiming.shownSync(lyrics(LyricsSync.None), wordSync = true))
    }
}
