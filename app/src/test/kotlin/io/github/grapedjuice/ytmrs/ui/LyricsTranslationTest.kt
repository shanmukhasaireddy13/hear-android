package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class LyricsTranslationTest {
    private fun line(text: String, vararg t: Pair<String, String>, instrumental: Boolean = false) =
        LyricLine(0, 1000, text, translations = mapOf(*t), instrumental = instrumental)

    private val lyrics = Lyrics(
        listOf(
            line("one", "pt" to "um"),
            line("two"),
            line("♪"),
            line("", instrumental = true),
            line("three", "en" to "three!"),
        ),
        LyricsSync.Line, LyricsProvider.UnisonSynced,
    )

    @Test
    fun aShippedTranslationMatchesTheLanguageOrItsBase() {
        assertEquals("um", LyricsTranslation.shipped(lyrics.lines[0], "pt"))
        assertEquals("um", LyricsTranslation.shipped(lyrics.lines[0], "pt-PT"))
        assertNull(LyricsTranslation.shipped(lyrics.lines[0], "es"))
        assertEquals("three!", LyricsTranslation.shipped(lyrics.lines[4], "en"))
    }

    @Test
    fun onlySungLinesWithoutAShippedTranslationAreAskedFor() {
        assertEquals(listOf(1, 4), LyricsTranslation.missing(lyrics, "pt"))
        assertEquals(listOf(0, 1), LyricsTranslation.missing(lyrics, "en"))
    }

    @Test
    fun theLanguageToTranslateIntoDependsOnTheLyrics() {
        fun into(lang: String?, target: String = "tr", fallback: String? = "en", vararg leave: String) = LyricsTranslation.into(lang, target, fallback, leave.toSet())
        assertEquals("en", into("tr"))
        assertEquals("en", into("TR-TR"))
        assertEquals("tr", into("tr", fallback = null))
        for (l in listOf("en", "ja", null, "")) assertEquals("tr", into(l))
        // The fallback is the same language: nothing to fall back to.
        assertEquals("en", into("en-GB", target = "en", fallback = "en-US"))
        // Hebrew's older code.
        assertEquals("en", into("iw-IL", target = "he"))
        for (l in listOf("de", "DE-AT", "de_CH", "iw")) assertNull(into(l, leave = arrayOf("de", "he")))
        assertEquals("tr", into("den", leave = arrayOf("de", "he")))
    }

    @Test
    fun aRomanizationTakesTheLinesPlaceAndItsTiming() {
        fun word(a: Int, b: Int, t: String) = LyricWord(a, b, t)
        val lines = listOf(
            // Shipped with its own timing.
            LyricLine(0, 800, "君に", listOf(word(0, 400, "君"), word(400, 800, "に")), romanization = "kimi ni", romanWords = listOf(word(0, 400, "kimi "), word(400, 800, "ni"))),
            // Only the translation service's, which has none.
            LyricLine(1000, 1800, "会いたい", listOf(word(1000, 1400, "会い"), word(1400, 1800, "たい")), romanization = "ai tai"),
            LyricLine(2000, 2800, "hello", listOf(word(2000, 2800, "hello"))),
            LyricLine(3000, 4000, "朝", romanization = "asa"),
            LyricLine(5000, 9000, "", instrumental = true, romanization = "music"),
        )
        val out = LyricsTranslation.romanized(Lyrics(lines, LyricsSync.Word, LyricsProvider.BetterRich)).lines
        assertEquals("kimi ni", out[0].text)
        assertEquals(lines[0].romanWords, out[0].words)
        assertEquals("ai tai", out[1].text)
        assertEquals(listOf(word(1000, 1320, "ai "), word(1320, 1800, "tai")), out[1].words)
        assertEquals(lines[2], out[2])
        assertEquals("asa", out[3].text)
        assertEquals(emptyList<LyricWord>(), out[3].words)
        assertEquals(lines[4], out[4])
        assertEquals(listOf(null, null, null, null), out.take(4).map { it.romanization })
    }

    @Test
    fun aRomanizationThatSaysTheSameLeavesTheLineAlone() {
        val same = LyricLine(0, 1000, "Oh yeah", words = listOf(LyricWord(0, 700, "Oh "), LyricWord(700, 1000, "yeah")), romanization = " oh YEAH ")
        assertEquals(listOf(same), LyricsTranslation.romanized(Lyrics(listOf(same), LyricsSync.Word, LyricsProvider.BetterRich)).lines)
    }

    @Test
    fun onlyLinesInOtherScriptsAreRomanizedByMachine() {
        val l = Lyrics(listOf(line("hello"), line("君に"), LyricLine(0, 1, "愛", romanization = "ai"), line("♪"), line("", instrumental = true)), LyricsSync.Line, LyricsProvider.LrclibSynced)
        assertEquals(listOf(1), LyricsTranslation.unromanized(l))
        val out = LyricsTranslation.apply(l, null, emptyMap(), mapOf(1 to "kimi ni", 2 to "no"))
        assertEquals("kimi ni", out.lines[1].romanization)
        assertEquals("ai", out.lines[2].romanization)
        assertEquals(l.lines[0], out.lines[0])
    }

    @Test
    fun machineTranslationsFillTheGapsAndShippedOnesStay() {
        val out = LyricsTranslation.apply(lyrics, "pt", mapOf(1 to "dois", 4 to null))
        assertEquals("um", out.lines[0].translations["pt"])
        assertEquals("dois", out.lines[1].translations["pt"])
        assertNull(out.lines[4].translations["pt"])
        // The other languages a line shipped are kept.
        assertEquals("three!", out.lines[4].translations["en"])
        assertEquals("dois", translationOf(out.lines[1], "pt"))
    }
}
