package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsShareTest {
    private val lines = listOf("One", "Two", "", "Three", "Four", "Five", "Six", " ")

    @Test
    fun `the text has one empty line between verses and none around`() {
        assertEquals("a\nb\n\nc", LyricsShare.text(listOf("", " ", "a ", "b", "", "", "  ", "c", "", "")))
        assertEquals("", LyricsShare.text(listOf("", " ")))
    }

    @Test
    fun `up to five lines are picked and put back`() {
        var picked = emptyList<Int>()
        for (i in listOf(4, 0, 1, 3, 5)) picked = (LyricsShare.toggle(picked, i, lines) as LyricsShare.Pick.Picked).lines
        assertEquals(listOf(4, 0, 1, 3, 5), picked)
        assertEquals(LyricsShare.Pick.Full, LyricsShare.toggle(picked, 6, lines))
        assertEquals(LyricsShare.Pick.Picked(listOf(4, 1, 3, 5)), LyricsShare.toggle(picked, 0, lines))
        assertEquals(listOf("One", "Two", "Three", "Four", "Five"), LyricsShare.pickedLines(lines, picked))
    }

    @Test
    fun `an empty line is not picked`() {
        assertEquals(LyricsShare.Pick.Empty, LyricsShare.toggle(emptyList(), 2, lines))
        assertEquals(LyricsShare.Pick.Empty, LyricsShare.toggle(emptyList(), 99, lines))
        assertEquals(listOf("Two"), LyricsShare.pickedLines(lines, listOf(2, 1, 1, 42)))
    }

    @Test
    fun `a file is named after the song`() {
        assertEquals("What's Up.png", LyricsShare.fileName("What's  Up?", "png"))
        assertEquals("AC DC Back.png", LyricsShare.fileName("AC/DC: Back?", "png"))
        assertEquals("夜に駆ける.png", LyricsShare.fileName("夜に駆ける", "png"))
        assertEquals("lyrics.png", LyricsShare.fileName("../..", "png"))
        assertEquals("lyrics.png", LyricsShare.fileName("???", "png"))
    }

    @Test
    fun `the text of a line is what the screen shows`() {
        val timed = LyricLine(0, 1000, "Hey (ooh)", words = listOf(LyricWord(0, 400, "Hey "), LyricWord(400, 900, "you"), LyricWord(900, 950, "ooh", background = true)))
        assertEquals("Hey you", shownText(timed))
        assertEquals("", shownText(LyricLine(0, 1000, "♪", instrumental = true)))
        assertEquals("la", shownText(LyricLine(0, 1000, "la")))
    }
}
