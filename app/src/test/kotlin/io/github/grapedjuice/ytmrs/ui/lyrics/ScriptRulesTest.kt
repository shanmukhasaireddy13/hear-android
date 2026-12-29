package io.github.grapedjuice.ytmrs.ui.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptRulesTest {
    @Test
    fun aLineReadsTheWayOfItsFirstLetterWithADirection() {
        assertTrue(rtlBase("שלום world"))
        assertFalse(rtlBase("hello שלום"))
        assertTrue(rtlBase("... (مرحبا) ok"))
        assertFalse(rtlBase("hello"))
        assertFalse(rtlBase(""))
        assertTrue(hasRtl("hello שלום"))
        assertFalse(hasRtl("héllo 123 日本"))
    }

    @Test
    fun digitsAloneReadFromTheLeft() {
        assertTrue(readsRtl("שלום"))
        assertTrue(hasRtl("٢٠٢٤"))
        assertFalse(readsRtl("٢٠٢٤"))
        assertFalse(readsRtl("2024"))
    }

    @Test
    fun joinedLettersMoveAsAWord() {
        assertTrue(joiningScript("سلام"))
        assertTrue(joiningScript("ᠮᠣᠩ"))
        assertFalse(joiningScript("שלום"))
        assertTrue(joinedOnTop("नमस्ते"))
        assertTrue(joinedOnTop("বাংলা"))
        assertTrue(joinedOnTop("ਪੰਜਾਬੀ"))
        for (still in listOf("سلام", "ᠮᠣᠩ", "שלום", "नमस्ते", "okשל")) assertFalse(still, movesByLetter(still))
        for (moving in listOf("hello", "привет", "君を見て", "사랑", "ไทย", "don't", "😀")) assertTrue(moving, movesByLetter(moving))
    }

    @Test
    fun lettersKeepTheirAccentsAndEmojiStayWhole() {
        assertEquals(listOf("e\u0301", "t", "e\u0301"), graphemes("e\u0301te\u0301"))
        assertEquals(listOf("君", "を", "見"), graphemes("君を見"))
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val japan = "\uD83C\uDDEF\uD83C\uDDF5"
        val france = "\uD83C\uDDEB\uD83C\uDDF7"
        assertEquals(listOf("a", family, "b"), graphemes("a${family}b"))
        assertEquals(listOf(japan, france), graphemes(japan + france))
        assertEquals(listOf("\uD83D\uDC4B\uD83C\uDFFD", "!"), graphemes("\uD83D\uDC4B\uD83C\uDFFD!"))
        assertEquals(listOf("\u2764\uFE0F"), graphemes("\u2764\uFE0F"))
        assertEquals(listOf("1\uFE0F\u20E3", "é", "!"), graphemes("1\uFE0F\u20E3é!"))
        assertEquals(emptyList<String>(), graphemes(""))
        // Half an emoji, as when a source cuts one in two.
        assertEquals(listOf("\uD83D"), graphemes("\uD83D"))
    }

    @Test
    fun aWordIsCutWhereItTurns() {
        assertEquals(listOf("hello"), directions("hello", rtl = true))
        assertEquals(listOf("שלום!"), directions("שלום!", rtl = true))
        // The hyphen goes with the side that reads as the line does.
        assertEquals(listOf("ב-", "2024"), directions("ב-2024", rtl = true))
        assertEquals(listOf("ב", "-2024"), directions("ב-2024", rtl = false))
        assertEquals(listOf("DJ", "-ית"), directions("DJ-ית", rtl = true))
        assertEquals(listOf("٢٠٢٤"), directions("٢٠٢٤", rtl = true))
        assertEquals(listOf("سنة", "٢٠٢٤"), directions("سنة٢٠٢٤", rtl = true))
        // In a line from the left, what is around a right-to-left word stays on the side it is written.
        assertEquals(listOf("שלום", ","), directions("שלום,", rtl = false))
        assertEquals(listOf("(", "שלום", ")"), directions("(שלום)", rtl = false))
        assertEquals(listOf("(שלום)"), directions("(שלום)", rtl = true))
        assertEquals(listOf("ג'ז"), directions("ג'ז", rtl = false))
    }
}
