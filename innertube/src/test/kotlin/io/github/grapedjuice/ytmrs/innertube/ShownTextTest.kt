package io.github.grapedjuice.ytmrs.innertube

import java.text.Bidi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShownTextTest {
    @Test
    fun nothingInANameTurnsTheTextAroundIt() {
        val turning = listOf('\u061c', '\u200e', '\u200f') + ('\u202a'..'\u202e') + ('\u2066'..'\u2069')
        assertEquals(12, turning.size)
        for (c in turning) assertEquals("My PC", shown("${c}My$c PC$c", 40), "U+%04X".format(c.code))
        // What a stranger could do with one: this would read as "exe.png".
        assertEquals("gnp.exe", shown("\u202egnp.exe", 40))
        assertEquals("", shown(" \u200f\u0000\n ", 40))
    }

    @Test
    fun aRightToLeftNameStillReadsAsOne() {
        val hebrew = "\u05d4\u05de\u05d7\u05e9\u05d1 \u05e9\u05dc\u05d9"
        val arabic = "\u063a\u0631\u0641\u0629 \u0627\u0644\u0645\u0639\u064a\u0634\u0629"
        for (name in listOf(hebrew, arabic)) {
            assertEquals(name, shown(name, 40))
            val marked = shown("\u200f\u202b$name\u202c", 40)
            assertEquals(name, marked)
            // Its letters are enough: the line runs from right to left without any mark.
            assertTrue(Bidi(marked, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).isRightToLeft)
        }
        // Among other text it stays in its place, and what is around it runs as before.
        val row = Bidi("PC " + shown("\u202e$hebrew", 40) + " PC", Bidi.DIRECTION_LEFT_TO_RIGHT)
        assertEquals(listOf(0, 1, 0), List(row.runCount) { row.getRunLevel(it) })
        assertFalse(Bidi(shown("\u202eMy PC", 40), Bidi.DIRECTION_LEFT_TO_RIGHT).isMixed)
    }

    @Test
    fun whatJoinsLettersAndPicturesStays() {
        // Between two letters of a Persian word, and in a family of three.
        for (name in listOf("\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645", "\ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67")) assertEquals(name, shown(name, 40))
    }

    @Test
    fun aLongNameIsCutBetweenLetters() {
        assertEquals("x".repeat(40), shown("x".repeat(500), 40))
        assertEquals("\ud83c\udfb5".repeat(40), shown("\ud83c\udfb5".repeat(500), 40))
    }
}
