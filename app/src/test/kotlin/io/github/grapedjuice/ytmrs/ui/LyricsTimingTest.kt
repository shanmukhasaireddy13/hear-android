package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import org.junit.Assert.assertEquals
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
    }

    @Test
    fun aTappedLineStartsWhereThePlayerLands() {
        for (offset in listOf(0, 400, -400, 1_000)) {
            val to = LyricsTiming.seekFor(3_000, offset)
            assertEquals(3_000L + offset, to)
            assertEquals(3_000L, LyricsTiming.position(to, offset))
            assertEquals(1, LyricsTiming.lineAt(lines, LyricsTiming.position(to, offset)))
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
    fun aLineSaysItsMainWords() {
        assertEquals(listOf("Hel", "lo ", "world"), LyricsTiming.mainWords(wordLine).map { it.text })
        assertEquals("Hello world", LyricsTiming.lineText(wordLine))
        // Without the spaces around it, and its own text when no word is the main voice's.
        assertEquals("a b", LyricsTiming.lineText(LyricLine(0, 1000, "a b", listOf(LyricWord(0, 500, " a "), LyricWord(500, 1000, "b")))))
        assertEquals("(ooh)", LyricsTiming.lineText(LyricLine(0, 1000, "(ooh)", listOf(LyricWord(0, 500, "ooh", background = true)))))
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
