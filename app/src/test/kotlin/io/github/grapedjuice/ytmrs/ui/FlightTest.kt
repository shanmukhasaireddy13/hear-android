package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightTest {
    @Test
    fun theHandleGoesFromTheTopToTheEnd() {
        assertEquals(0f, Flight.share(0f, 10f, 110), 0f)
        assertEquals(0.5f, Flight.share(50f, 10f, 110), 0.001f)
        assertEquals(1f, Flight.share(100f, 10f, 110), 0f)
        // What scrolls no further is all there is.
        assertEquals(0f, Flight.share(0f, 8f, 8), 0f)
        assertEquals(0f, Flight.share(3f, 10f, 8), 0f)
    }

    @Test
    fun theListGoesWhereTheHandleIs() {
        assertEquals(0f, Flight.at(0f, 10f, 110), 0f)
        assertEquals(25f, Flight.at(0.25f, 10f, 110), 0.001f)
        assertEquals(100f, Flight.at(1f, 10f, 110), 0f)
        assertEquals(100f, Flight.at(1.4f, 10f, 110), 0f)
        assertEquals(0f, Flight.at(0.5f, 10f, 4), 0f)
        for (share in listOf(0f, 0.2f, 0.7f, 1f)) assertEquals(share, Flight.share(Flight.at(share, 9.5f, 300), 9.5f, 300), 0.001f)
    }

    @Test
    fun aNameIsUnderItsFirstLetter() {
        assertEquals("A", Flight.letter("apple"))
        assertEquals("E", Flight.letter(" Été"))
        assertEquals("Ж", Flight.letter("жук"))
        assertEquals("#", Flight.letter("99 Problems"))
        assertEquals("#", Flight.letter("(Intro)"))
        assertEquals("#", Flight.letter(""))
        assertEquals("#", Flight.letter(null))
    }

    @Test
    fun onlyAnOrderByNameHasLetters() {
        val t = Track("1", "Song", listOf(Link("Ann"), Link("Bob")), album = Link("Post"))
        assertEquals(listOf("Song", "Ann", "Post"), SongSort.entries.filter { it.byName }.map { it.nameOf(t) })
        for (sort in listOf(SongSort.Default, SongSort.Reversed, SongSort.Length)) {
            assertFalse(sort.byName)
            assertNull(sort.nameOf(t))
        }
        assertTrue(SongSort.Album.byName)
        assertNull(SongSort.Album.nameOf(Track("2", "Loose")))
    }
}
