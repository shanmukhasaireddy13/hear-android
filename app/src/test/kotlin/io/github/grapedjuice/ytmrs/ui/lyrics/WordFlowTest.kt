package io.github.grapedjuice.ytmrs.ui.lyrics

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.ui.LyricsTranslation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Splitting a line into words and setting them in rows, against what the desktop's own code gives. */
class WordFlowTest {
    private val golden = Json.parseToJsonElement(javaClass.getResource("/fixtures/lyrics-motion.json")!!.readText()).jsonObject

    private fun cases(block: String) = golden.getValue(block).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String = "text") = getValue(name).jsonPrimitive.content

    private fun JsonObject.whole(name: String) = getValue(name).jsonPrimitive.int

    private fun JsonObject.number(name: String) = getValue(name).jsonPrimitive.double

    private fun JsonObject.yes(name: String) = getValue(name).jsonPrimitive.boolean

    private fun JsonObject.list(name: String) = getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.part() = part(whole("startMs"), whole("durMs"), text())

    private fun part(start: Int, dur: Int, text: String, background: Boolean = false) = LyricWord(start, start + dur, text, background)

    /** Every character takes its share of 20 px: a half, narrow ones a quarter, a Japanese one all of it. */
    private object Even : PieceMeasure {
        override val size = 20f
        override val space = 4f
        override val height = 24f

        private fun wide(c: Int): Int = when {
            c > 0x2E80 -> 20
            c == 'i'.code -> 5
            else -> 10
        }

        private fun of(text: String) = text.codePoints().toArray().sumOf { wide(it) }.toFloat()

        override fun widths(pieces: List<String>) = FloatArray(pieces.size) { of(pieces[it]) }

        override fun units(group: String, from: Int, until: Int): Array<LyricUnit> {
            var at = 0
            var x = 0f
            return graphemes(group.substring(from, until)).map { letter ->
                LyricUnit(at, at + letter.length, x, of(letter)).also {
                    at = it.until
                    x += it.w
                }
            }.toTypedArray()
        }
    }

    private fun rows(parts: List<LyricWord>, width: Float = 1000f, align: RowAlign = RowAlign.Left, rtl: Boolean = false) =
        flow(parts.flatMap(::splitPart), Even, width, 27f, align, rtl)

    private fun rows(text: String, width: Float = 1000f, align: RowAlign = RowAlign.Left, rtl: Boolean = false) =
        rows(staggered(LyricLine(0, 1000, text)), width, align, rtl)

    private fun WordRows.at(word: String) = words.first { it.text == word }

    // ---------------------------------------------------------------- times

    @Test
    fun aPartSharesItsTimeByLetters() {
        for (case in cases("splitPart")) {
            val got = splitPart(case.part()).filterNot { it.space }
            val want = case.list("words")
            assertEquals(case.text(), want.map { it.text() }, got.map { it.text })
            for ((g, w) in got.zip(want)) {
                assertEquals(case.text(), w.number("start"), g.start, 1e-6)
                assertEquals(case.text(), w.number("dur"), g.dur, 1e-6)
            }
        }
        val three = splitPart(part(1000, 1000, "ab cd"))
        assertEquals(listOf("ab", " ", "cd"), three.map { it.text })
        assertTrue(three[1].space)
        assertTrue(splitPart(part(0, 500, "(ooh) ", background = true)).all { it.background })
    }

    @Test
    fun wordsWithoutTimesFollowEachOther() {
        for (case in cases("lineSyncedWords")) {
            val got = staggered(LyricLine(case.whole("startMs"), case.whole("startMs") + 3000, case.text())).flatMap(::splitPart).filterNot { it.space }
            val want = case.list("words")
            assertEquals(want.map { it.text() }, got.map { it.text })
            for ((g, w) in got.zip(want)) {
                assertEquals(case.text(), w.number("start"), g.start, 1e-6)
                assertEquals(0.0, g.dur, 0.0)
            }
        }
    }

    @Test
    fun aRomanizationInPlaceOfItsLineSharesItsTime() {
        for (case in cases("spread")) {
            val start = case.whole("startMs")
            val got = LyricsTranslation.spread(case.text(), start, start + case.whole("durMs"))
            // The spaces around words take no time, and aren't drawn.
            val want = case.list("parts").filter { it.text().isNotBlank() }
            assertEquals(want.map { it.text().trim() }, got.map { it.text.trim() })
            assertEquals(want.map { it.whole("startMs") to it.whole("durMs") }, got.map { it.startMs to it.endMs - it.startMs })
        }
    }

    // ---------------------------------------------------------------- groups

    @Test
    fun groupsAreTheDesktops() {
        for (case in cases("wordGroups")) {
            val name = case.text("name")
            val got = rows(case.list("parts").map { it.part() }, if (case.yes("widerThanRow")) 80f else 10_000f)
            val want = case.list("words")
            assertEquals(name, want.map { it.text() }, got.words.map { it.text })
            for ((g, w) in got.words.zip(want)) {
                assertEquals(name, w.number("start"), g.start, 1e-6)
                assertEquals(name, w.number("dur"), g.dur, 1e-6)
                assertEquals(name, w.whole("group"), g.group)
                assertEquals(name, w.yes("lineSynced"), g.whole)
                assertEquals(name, w.yes("long"), g.long)
                assertEquals(name, w.yes("letters"), g.letters)
                assertEquals(name, w.yes("rtl"), g.rtl)
                assertEquals(name, w.yes("wobbles"), got.groups[g.group].pops)
            }
        }
    }

    @Test
    fun aGroupKnowsItsWordsAndItsMiddle() {
        val rows = rows(listOf(part(0, 300, "hel"), part(300, 200, "lo "), part(500, 400, "you")))
        val (hello, you) = rows.groups.toList()
        assertEquals("hello", hello.text)
        assertEquals(0 to 2, hello.first to hello.until)
        assertEquals(25f, hello.mid, 0f)
        assertEquals(listOf(0, 3, 0), rows.words.map { it.at })
        assertEquals(30f, rows.words[1].x, 0f)
        // A space is at least a quarter of the size.
        assertEquals(55f, rows.words[2].x, 0f)
        assertEquals(70f, you.mid, 0f)
        assertEquals(85f, rows.width, 0f)
        // Its letters, and a delay and a length for each.
        assertEquals(3, rows.words[0].units.size)
        assertArrayEquals(letterWaves(3, 0.3), rows.words[0].waves, 0.0)
    }

    @Test
    fun wordsThatStayWholeAreOneUnit() {
        val word = rows("नमस्ते").words.single()
        assertFalse(word.letters)
        assertEquals(1, word.units.size)
        assertEquals(word.text.length, word.units[0].until)
        assertEquals(word.w, word.units[0].w, 0f)
        assertEquals(0, word.waves.size)
    }

    // ---------------------------------------------------------------- rows

    @Test
    fun aLongLineWraps() {
        val rows = rows("word ".repeat(40), width = 300f)
        // Six words of 40 and five spaces of 5.
        assertEquals(7, rows.rows)
        assertEquals(7 * 27f, rows.height, 0f)
        assertEquals(265f, rows.width, 0f)
        assertTrue(rows.words.all { it.x >= 0f && it.x + it.w <= 300f })
        assertEquals(1.5f, rows.words[0].y, 0f)
        assertEquals(28.5f, rows.words[6].y, 0f)
        assertEquals(0f, rows.words[6].x, 0f)
    }

    @Test
    fun aGroupOnlyBreaksWhenItMust() {
        // "abcdef" fits a row, but not beside "xx": it goes on, whole, below.
        val whole = rows(listOf(part(0, 100, "xx "), part(100, 100, "abc"), part(200, 100, "def")), width = 65f)
        assertEquals(listOf(1.5f, 28.5f, 28.5f), whole.words.map { it.y })
        // Wider than a row: it breaks between its pieces, and starts where the row is.
        val wide = rows(listOf(part(0, 100, "x "), part(100, 100, "abcd"), part(200, 100, "efgh")), width = 65f)
        assertEquals(listOf(1.5f, 1.5f, 28.5f), wide.words.map { it.y })
        assertEquals(listOf(0f, 15f, 0f), wide.words.map { it.x })
    }

    @Test
    fun aPhraseWiderThanARowWrapsByLetters() {
        val rows = rows(listOf(part(0, 900, "君を見ている")), width = 80f)
        assertEquals(2, rows.rows)
        assertEquals(listOf(0f, 20f, 40f, 60f, 0f, 20f), rows.words.map { it.x })
        assertEquals(1, rows.groups.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), rows.words.map { it.at })
    }

    @Test
    fun rowsGoToTheirSide() {
        val text = "aaaa bbbb cc"
        val right = rows(text, width = 90f, align = RowAlign.Right)
        assertEquals(listOf(5f, 50f, 70f), right.words.map { it.x })
        val center = rows(text, width = 90f, align = RowAlign.Center)
        assertEquals(listOf(2.5f, 47.5f, 35f), center.words.map { it.x })
        assertEquals(45f, center.groups[2].mid, 0f)
    }

    @Test
    fun rightToLeftLinesRunFromTheRight() {
        // Hebrew reads from the right; the English in it keeps its order.
        val hebrew = rows("שלום עולם hello world", align = RowAlign.Right, rtl = true)
        assertTrue(hebrew.at("שלום").x > hebrew.at("עולם").x)
        assertTrue(hebrew.at("עולם").x > hebrew.at("world").x)
        assertTrue(hebrew.at("world").x > hebrew.at("hello").x)
        assertEquals(1000f, hebrew.at("שלום").x + hebrew.at("שלום").w, 0.01f)
        // An English line with a Hebrew phrase: only the phrase turns around.
        val english = rows("my song שלום עולם remix")
        assertTrue(english.at("song").x < english.at("עולם").x)
        assertTrue(english.at("עולם").x < english.at("שלום").x)
        assertTrue(english.at("שלום").x < english.at("remix").x)
        // With the brackets and the comma around it where they are written.
        val around = rows("song (שלום עולם), remix")
        assertEquals(listOf("song", "(", "עולם", "שלום", "),", "remix"), around.words.sortedBy { it.x }.map { it.text })
        // Numbers in Arabic digits follow each other from the right, as the words do.
        val counted = rows("سنة ١ ٢ ٣", rtl = true)
        assertEquals(listOf("٣", "٢", "١", "سنة"), counted.words.sortedBy { it.x }.map { it.text })
        assertFalse(counted.at("١").rtl)
    }

    @Test
    fun halfAnEmojiAndAVeryLongWordAreLaidOut() {
        val halves = rows(listOf(part(0, 100, "\uD83D"), part(100, 100, "\uDE00")))
        assertEquals(1, halves.groups.size)
        assertEquals(listOf(0, 1), halves.words.map { it.at })
        val long = rows("o".repeat(100), width = 85f)
        assertEquals(13, long.rows)
        assertTrue(long.words.all { it.x + it.w <= 85f })
        assertFalse(long.groups.single().pops)
    }

    @Test
    fun aNumberInARightToLeftWordKeepsItsDigitsInOrder() {
        val rows = rows(listOf(part(0, 600, "ב-2024")), rtl = true, align = RowAlign.Right)
        assertEquals(listOf("ב-", "2024"), rows.words.map { it.text })
        assertEquals(listOf(true, false), rows.words.map { it.rtl })
        assertEquals(1, rows.groups.size)
        assertTrue(rows.words[0].x > rows.words[1].x)
        assertEquals(0.2, rows.words[1].start, 1e-9)
        assertEquals(0.4, rows.words[1].dur, 1e-9)
    }

    @Test
    fun nothingIsNoRows() {
        for (text in listOf("", "   ")) {
            val rows = rows(text)
            assertEquals(0, rows.words.size)
            assertEquals(0, rows.rows)
            assertEquals(0f, rows.height, 0f)
            assertEquals(0f, rows.width, 0f)
        }
    }

    // ---------------------------------------------------------------- sides

    @Test
    fun singersHaveTheirSides() {
        assertEquals(RowAlign.Left, sideOf(null, RowAlign.Left, false))
        assertEquals(RowAlign.Center, sideOf("v1", RowAlign.Center, false))
        assertEquals(RowAlign.Right, sideOf("v2", RowAlign.Left, false))
        assertEquals(RowAlign.Right, sideOf("v3", RowAlign.Center, false))
        assertEquals(RowAlign.Left, sideOf("v4", RowAlign.Left, false))
        assertEquals(RowAlign.Center, sideOf("v1000", RowAlign.Left, false))
        assertEquals(RowAlign.Right, sideOf("v1", RowAlign.Left, true))
        assertEquals(RowAlign.Left, sideOf("v2", RowAlign.Left, true))
        assertEquals(RowAlign.Center, sideOf("v1000", RowAlign.Left, true))
    }

    @Test
    fun aBreakGoesWithTheNextSinger() {
        fun line(agent: String?, instrumental: Boolean = false) = LyricLine(0, 0, "a", agent = agent, instrumental = instrumental)
        val lines = listOf(line("v1"), line(null, true), line(null), line("v2"), line(null, true), line(null))
        assertEquals("v2", nearestAgent(lines, 1))
        assertEquals("v2", nearestAgent(lines, 4))
        assertNull(nearestAgent(listOf(line(null, true), line(null)), 0))
    }
}
