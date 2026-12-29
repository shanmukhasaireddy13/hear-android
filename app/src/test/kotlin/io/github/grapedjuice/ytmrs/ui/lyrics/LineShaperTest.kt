package io.github.grapedjuice.ytmrs.ui.lyrics

import android.content.Context
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.screens.PHONE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Lines laid out with real fonts: what moves as a letter, and where everything goes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LineShaperTest {
    private val inter: Typeface = ApplicationProvider.getApplicationContext<Context>().resources.getFont(R.font.inter_extrabold)
    private val small: Typeface = ApplicationProvider.getApplicationContext<Context>().resources.getFont(R.font.inter_semibold)

    /** The desktop's own size, and a pane twelve of them wide. */
    private val style = LyricsStyle(48f, 1f, 576f, RowAlign.Left, 1f, LyricsFaces(inter, small, small), null)

    private fun measure(size: Float = 100f, face: Typeface = Typeface.DEFAULT) = PaintMeasure(lyricFont(face, size, null))

    private fun units(text: String, measure: PaintMeasure = measure()) = measure.units(text, 0, text.length)!!.toList()

    private fun List<LyricUnit>.of(text: String) = map { text.substring(it.from, it.until) }

    private fun part(start: Int, dur: Int, text: String, background: Boolean = false) = LyricWord(start, start + dur, text, background)

    private fun lyrics(vararg lines: LyricLine) = Lyrics(lines.toList(), LyricsSync.Word, LyricsProvider.BetterRich)

    private fun shape(
        lyrics: Lyrics,
        style: LyricsStyle = this.style,
        sync: LyricsSync = LyricsSync.Word,
        credits: CreditTexts? = null,
        before: LaidLyrics? = null,
        translation: (LyricLine) -> String? = { it.translations["en"] },
    ) = LineShaper(style).shape(lyrics, sync, true, translation, credits, before)

    private fun shape(line: LyricLine, style: LyricsStyle = this.style) = shape(lyrics(line), style).lines.single()

    // ---------------------------------------------------------------- letters

    @Test
    fun aLigatureIsOneLetter() {
        // The phone's font draws these three as one.
        val units = units("office")
        assertEquals(listOf("o", "ffi", "c", "e"), units.of("office"))
        assertEquals(units[1].x + units[1].w, units[2].x, 0.01f)
    }

    @Test
    fun kerningIsKept() {
        val measure = measure()
        val (a, v) = units("AV", measure)
        assertEquals(a.w, v.x, 0.01f)
        assertTrue("A and V move closer", a.w < measure.widths(listOf("A"))[0] - 1f)
        assertEquals(measure.widths(listOf("AV"))[0], a.w + v.w, 0.01f)
        // Between two pieces of a word too.
        val pieces = measure.widths(listOf("A", "V"))
        assertEquals(a.w + v.w, pieces.sum(), 0.01f)
    }

    @Test
    fun emojiStayWholeAndKeepTheirColors() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDEF\uD83C\uDDF5"
        val text = "a$family$flag\u2764\uFE0Fb"
        val units = units(text)
        assertEquals(listOf("a", family, flag, "\u2764\uFE0F", "b"), units.of(text))
        assertEquals(listOf(false, true, true, true, false), units.map { it.colored })
        assertTrue(units.all { it.w > 0f })
    }

    @Test
    fun lettersHaveTheirAccentsAndJapaneseItsOwn() {
        assertEquals(listOf("e\u0301", "t"), units("e\u0301t").of("e\u0301t"))
        assertEquals(listOf("君", "を", "見"), units("君を見").of("君を見"))
        assertTrue(units("君を見").none { it.colored })
        assertTrue(units("1♪").none { it.colored })
    }

    @Test
    fun arabicAndHindiMoveAsWords() {
        val line = shape(LyricLine(0, 1000, "سلام", words = listOf(part(0, 500, "سل"), part(500, 500, "ام"))))
        val words = line.main!!.body.rows.words
        assertEquals(2, words.size)
        assertTrue(words.all { it.rtl && !it.letters && it.units.size == 1 })
        assertEquals("سلام", line.main!!.body.rows.groups.single().text)
        // The first piece is on the right, and the line too.
        assertEquals(words[1].x + words[1].w, words[0].x, 0.01f)
        assertEquals(RowAlign.Right, line.align)
        assertEquals(style.rowWidth, words[0].x + words[0].w, 0.01f)
        assertFalse(shape(LyricLine(0, 1000, "नमस्ते")).main!!.body.rows.words.single().letters)
    }

    // ---------------------------------------------------------------- the block

    @Test
    fun theSizeIsATwelfthOfThePane() {
        val widths = listOf(200f to 22f, 328f to 27f, 360f to 30f, 380f to 32f, 700f to 48f)
        for ((width, size) in widths) assertEquals(size, LyricSize.text(width, 1f, 1f), 0f)
        // Rounded once, with the person's own size in it.
        assertEquals(34f, LyricSize.text(328f, 1.25f, 1f), 0f)
        assertEquals(LyricSize.text(328f, 1f, 1.3f), LyricSize.text(328f, 1f, 2f), 0f)
    }

    @Test
    fun aLineIsAsHighAsOnTheDesktop() {
        val line = shape(LyricLine(1000, 2000, "one", words = listOf(part(1000, 1000, "one"))))
        assertEquals(128f, line.height, 0f)
        val word = line.main!!.body.rows.words.single()
        assertEquals(12f, line.main!!.x, 0.001f)
        assertEquals(32f, line.main!!.y, 0.001f)
        // Inter's own height, in the middle of its row.
        assertEquals(1.21f * 48, word.h, 0.05f)
        assertEquals(1.333f * 48, style.row, 0.001f)
        assertEquals((style.row - word.h) / 2, word.y, 0.001f)
        assertArrayEquals(doubleArrayOf(1.0), line.time.sungAt, 0.0)
        assertEquals(32f + word.y, line.time.sungY.single(), 0.001f)
        assertEquals(1.0, line.time.dur, 0.0)
        assertEquals(12f, line.left, 0.001f)
        assertEquals(12f + word.w, line.right, 0.001f)
    }

    @Test
    fun rowsWrapAtTheWidthOfThePane() {
        val line = shape(LyricLine(0, 1000, "one two three four five six seven eight nine ten eleven"))
        val rows = line.main!!.body.rows
        assertTrue(rows.rows > 1)
        assertEquals(style.row * rows.rows, rows.height, 0.001f)
        assertEquals(Math.round(64f + style.row * rows.rows).toFloat(), line.height, 0f)
        assertTrue(rows.words.all { it.x + it.w <= style.rowWidth })
        // At least a quarter of the size between words: Inter's own space is narrower.
        assertEquals(12f, rows.words[1].x - rows.words[0].w, 0.01f)
        assertEquals(0, line.time.sungAt.size)
        assertTrue(rows.words.all { it.whole })
    }

    @Test
    fun aRomanizationSitsInItsPill() {
        val line = shape(LyricLine(0, 1000, "君に", romanization = "kimi ni"))
        val pill = line.roman!!
        val text = pill.still!!
        // 12 by 4 of room and the outline of 1 on every side.
        assertEquals(text.body.width + 26f, pill.w, 0.01f)
        assertEquals(text.body.height + 10f, pill.h, 0.01f)
        assertEquals(16f, pill.radius, 0.001f)
        assertEquals(25.6f, pill.size, 0.001f)
        assertEquals(25.6f * 1.21f, text.body.height, 0.05f)
        assertEquals(12f, pill.x, 0.001f)
        // 8 under the line.
        assertEquals(32f + style.row + 8f, pill.y, 0.01f)
        assertEquals(pill.x + 13f, text.x, 0.01f)
        assertEquals(pill.y + 5f + text.body.font.ascent, text.y + text.body.layout.getLineBaseline(0), 0.01f)
        assertEquals(Math.round(pill.y + pill.h + 32f).toFloat(), line.height, 0f)
        assertEquals("君に\nkimi ni", line.spoken)
        assertNull(pill.words)
    }

    /** The desktop's own numbers at two sizes: the room at the sides and above, the corners, and where a second row goes. */
    @Test
    fun thePillIsTheDesktopsAtEverySize() {
        for ((em, x, y, radius) in listOf(listOf(30f, 8.5f, 3.5f, 10f), listOf(48f, 13f, 5f, 16f))) {
            val look = LyricsStyle(em, 1f, em * 12, RowAlign.Left, 1f, style.faces, null)
            val room = em * 11.5f - 2 * x
            for ((agent, side) in listOf("v1" to 0f, "v1000" to 0.5f, "v2" to 1f)) {
                val short = shape(LyricLine(0, 1000, "君に", agent = agent, romanization = "kimi ni"), look).roman!!
                assertEquals(short.still!!.body.width + 2 * x, short.w, 0.01f)
                assertEquals(short.still!!.body.height + 2 * y, short.h, 0.01f)
                assertEquals(radius, short.radius, 0.001f)
                assertEquals(em / 4 + side * (em * 11.5f - short.w), short.x, 0.01f)
                assertEquals(em * (2 / 3f + 1.333f + 1 / 6f), short.y, 0.01f)
            }
            val long = "kimi ni todoke ".repeat(5).trim()
            val still = shape(LyricLine(0, 1000, "君に", romanization = long), look).roman!!
            assertEquals(2, still.still!!.body.layout.lineCount)
            assertTrue(still.still!!.body.width <= room)
            assertEquals(2 * 1.21f * em * 1.6f / 3 + 2 * y, still.h, 0.1f)
            val timed = shape(LyricLine(0, 1000, "君に", words = listOf(part(0, 1000, "君に")), romanization = long, romanWords = listOf(part(0, 1000, long))), look).roman!!
            assertEquals(2, timed.words!!.body.rows.rows)
            assertEquals(still.h, timed.h, 0.1f)
        }
    }

    @Test
    fun aTimedRomanizationIsInWords() {
        val roman = listOf(part(0, 400, "kimi "), part(400, 600, "ni"))
        val source = LyricLine(0, 1000, "君に", words = listOf(part(0, 400, "君"), part(400, 600, "に")), agent = "v2", romanization = "kimi ni", romanWords = roman)
        val line = shape(source)
        val pill = line.roman!!
        val words = pill.words!!
        assertNull(pill.still)
        assertEquals(listOf("kimi", "ni"), words.body.rows.words.map { it.text })
        assertEquals(words.body.rows.width + 26f, pill.w, 0.01f)
        assertEquals(words.body.font.height + 10f, pill.h, 0.01f)
        assertEquals(pill.x + 13f, words.x, 0.01f)
        assertEquals(pill.y + 5f, words.y, 0.01f)
        assertEquals(0f, words.body.rows.words[0].x, 0f)
        // The second singer's, on the right.
        assertEquals(RowAlign.Right, line.align)
        assertEquals(style.inset + style.rowWidth, pill.x + pill.w, 0.01f)
        // They light too, but the page goes by the line's own.
        assertEquals(4, line.time.words.size)
        assertEquals(2, line.time.sungAt.size)
        // Without word times it is still text.
        assertNotNull(shape(lyrics(source), sync = LyricsSync.Line).lines.single().roman!!.still)
    }

    @Test
    fun whatSaysTheSameIsNotShown() {
        val same = shape(LyricLine(0, 1000, "Hello", romanization = " hello ", translations = mapOf("en" to "HELLO")))
        assertNull(same.roman)
        assertNull(same.translation)
        assertEquals("Hello", same.spoken)
        assertNull(shape(LyricLine(0, 1000, "君", romanization = "  ")).roman)
    }

    @Test
    fun aTranslationGoesUnderThePill() {
        val line = shape(LyricLine(0, 1000, "君に", romanization = "kimi ni", translations = mapOf("en" to "to you"), agent = "v1000"))
        val text = line.translation!!
        val pill = line.roman!!
        assertEquals(32f, text.body.font.size, 0.001f)
        assertEquals(pill.y + pill.h + 8f, text.y - text.body.font.ascent + text.body.layout.getLineBaseline(0), 0.01f)
        assertEquals(Math.round(pill.y + pill.h + 8f + text.body.height + 32f).toFloat(), line.height, 0f)
        // Everybody sings it: all in the middle.
        assertEquals(288f, pill.x + pill.w / 2, 0.01f)
        assertEquals(288f, text.x + text.body.layout.width / 2f, 0.01f)
    }

    @Test
    fun aLongTranslationWrapsOnTheLinesSide() {
        val long = "a rather long translation that does not fit on one row of this pane at all"
        val line = shape(LyricLine(0, 1000, "君に", translations = mapOf("en" to long), agent = "v2"))
        val layout = line.translation!!.body.layout
        assertTrue(layout.lineCount > 1)
        assertEquals(layout.lineCount * line.translation!!.body.font.height, line.translation!!.body.height, 0.01f)
        for (i in 0 until layout.lineCount) assertEquals(layout.width.toFloat(), layout.getLineRight(i), 1f)
        assertEquals(style.inset + style.rowWidth, line.right, 0.01f)
    }

    @Test
    fun backgroundVocalsHaveARowOfTheirOwn() {
        val both = shape(LyricLine(0, 1000, "one (ooh)", words = listOf(part(0, 500, "one "), part(500, 500, "(ooh)", background = true))))
        val under = both.background!!
        assertEquals(36f, under.body.font.size, 0.001f)
        assertEquals(32f + style.row + 4.8f, under.y, 0.01f)
        assertEquals(style.row, under.body.rows.height, 0.01f)
        assertEquals(Math.round(32f + style.row + 4.8f + style.row + 32f).toFloat(), both.height, 0f)
        assertEquals(1, both.time.sungAt.size)
        assertEquals(2, both.time.words.size)
        val alone = shape(LyricLine(0, 1000, "(ooh)", words = listOf(part(0, 500, "(ooh)", background = true))))
        assertNull(alone.main)
        assertEquals(Math.round(32f + 4.8f + style.row + 32f).toFloat(), alone.height, 0f)
    }

    @Test
    fun aBreakHasItsNoteAndABlankLineNothing() {
        val lines = shape(
            lyrics(LyricLine(0, 1000, "a", agent = "v1"), LyricLine(1000, 9000, "", instrumental = true), LyricLine(9000, 10_000, "b", agent = "v2"), LyricLine(10_000, 11_000, " ")),
        ).lines
        val pause = lines[1]
        assertEquals(128f, pause.height, 0f)
        assertEquals(RowAlign.Right, pause.align)
        assertEquals(48f, pause.note!!.side, 0f)
        assertEquals(32f + (style.row - 48f) / 2, pause.note!!.y, 0.001f)
        assertEquals(12f + 552f - 40f, pause.note!!.x, 0.001f)
        assertTrue(pause.time.instrumental)
        assertEquals("", pause.spoken)
        assertEquals(64f, lines[3].height, 0f)
        assertNull(lines[3].main)
        assertNull(lines[3].note)
        val left = shape(LyricLine(0, 9000, "", instrumental = true))
        assertEquals(4f, left.note!!.x, 0.001f)
    }

    // ---------------------------------------------------------------- the credits

    @Test
    fun theCreditIsOneRowIfItFits() {
        val links = listOf(CreditText("Lyrics from Unison", "a"), CreditText(" \u00B7 ", null), CreditText("submitted by somebody", "b"))
        val wide = shape(lyrics(LyricLine(0, 1000, "a")), credits = CreditTexts("Written by A", links)).credits!!
        assertEquals(19.2f, wide.writers!!.body.font.size, 0.001f)
        assertEquals(3, wide.links.size)
        assertEquals(1, wide.links.map { it.text.y }.distinct().size)
        assertEquals(12f, wide.links[0].text.x, 0.01f)
        assertTrue(wide.links[2].text.x > wide.links[1].text.x)
        assertEquals(Math.round(32f + wide.writers!!.body.height + 7.68f + wide.links[0].text.body.height + 32f).toFloat(), wide.height, 0f)

        val narrow = shape(lyrics(LyricLine(0, 1000, "a")), style.copy(width = 224f), credits = CreditTexts(null, links)).credits!!
        assertEquals(listOf("a", "b"), narrow.links.map { it.credit.url })
        assertTrue(narrow.links[1].text.y > narrow.links[0].text.y)
        assertNull(narrow.writers)
        assertNull(shape(lyrics(LyricLine(0, 1000, "a"))).credits)
    }

    // ---------------------------------------------------------------- again

    @Test
    fun whatStaysTheSameIsUsedAgain() {
        val source = lyrics(LyricLine(0, 1000, "one", words = listOf(part(0, 1000, "one")), romanization = "uan"), LyricLine(1000, 2000, "two"))
        val first = shape(source)
        val more = shape(source, before = first) { "a translation" }
        assertSame(first.lines[0].main!!.body, more.lines[0].main!!.body)
        assertSame(first.lines[0].roman!!.still!!.body, more.lines[0].roman!!.still!!.body)
        assertSame(first.lines[1].main!!.body, more.lines[1].main!!.body)
        assertNotNull(more.lines[1].translation)
        val wider = shape(source, style.copy(width = 600f), before = first)
        assertNotSame(first.lines[0].main!!.body, wider.lines[0].main!!.body)
        val other = shape(lyrics(LyricLine(0, 1000, "uno")), before = first)
        assertNotSame(first.lines[0].main!!.body, other.lines[0].main!!.body)
    }
}
