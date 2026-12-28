package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyTest {
    private fun score(query: String, name: String, words: String = "") =
        Fuzzy.score(query, listOf(Fuzzy.Field(Fuzzy.plain(name), 3), Fuzzy.Field(Fuzzy.plain(words), 2)))

    @Test
    fun aWordsStartBeatsAPartAndAPartBeatsASlip() {
        val start = score("skip", "Skip silence")!!
        val word = score("silence", "Skip silence")!!
        val part = score("lence", "Skip silence")!!
        val slip = score("silense", "Skip silence")!!
        assertTrue(start > word)
        assertTrue(word > part)
        assertTrue(part > slip)
    }

    @Test
    fun everyWordHasToMatchSomething() {
        assertNotNull(score("skip gaps", "Skip silence", "quiet gaps"))
        assertNull(score("skip lyrics", "Skip silence", "quiet gaps"))
        assertNull(score("", "Skip silence"))
        assertNull(score("  - ", "Skip silence"))
    }

    @Test
    fun slipsAndLeftOutLettersAreForgiven() {
        assertNotNull(score("equaliser", "Equalizer"))
        assertNotNull(score("eqaulizer", "Equalizer"))
        assertNotNull(score("nromal", "Normal volume"))
        assertNotNull(score("equalz", "Equalizer"))
        assertNotNull(score("croosfa", "Crossfade"))
        assertNotNull(score("cafe", "Café"))
        assertNull(score("lyrics", "Equalizer"))
        assertNull(score("xy", "Oxygen"))
    }

    @Test
    fun distanceCountsSwappedNeighborsOnce() {
        assertEquals(0, Fuzzy.distance("tide", "tide", 2))
        assertEquals(1, Fuzzy.distance("tied", "tide", 2))
        assertEquals(1, Fuzzy.distance("tidewatr", "tidewater", 2))
        assertEquals(3, Fuzzy.distance("abc", "xyz", 2))
        assertTrue(Fuzzy.distance("short", "much longer", 2) > 2)
    }

    @Test
    fun theRightSpellingIsTheClosestSuggestion() {
        assertEquals("neon tidewater", Fuzzy.spelled("neon tidewatr", listOf("neon tide", "neon tidewater lyrics", "neon tidewater")))
        assertEquals("neon tidewater", Fuzzy.spelled("neon tidewatr", listOf("neon tidewater lyrics")))
        assertEquals("Björk", Fuzzy.spelled("bjrok", listOf("Björk")))
    }

    @Test
    fun aSearchAlreadySpelledRightHasNone() {
        assertNull(Fuzzy.spelled("neon tidewater", listOf("Neon Tidewater", "neon tidewater live")))
        assertNull(Fuzzy.spelled("neon tidewatr", listOf("something else")))
        assertNull(Fuzzy.spelled("ab", listOf("abc")))
        assertNull(Fuzzy.spelled("neon", emptyList()))
    }
}
