package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.Assert.assertEquals
import org.junit.Test

/** A collection page's rules: when Hide explicit leaves nothing, and which row is the song playing. */
class CollectionRulesTest {
    private fun t(id: String, title: String = "song $id", artist: String = "Artist", explicit: Boolean = false) =
        Track(id, title, artists = listOf(Link(artist, "UC1")), explicit = explicit)

    @Test
    fun allHiddenCountsOnlyWhenEverySongIsHidden() {
        val all = listOf(t("a", explicit = true), t("b", explicit = true), t("c", explicit = true))
        assertEquals(3, ContentFilter(explicit = true).allExplicit(all))
        // Hide explicit off: nothing is hidden.
        assertEquals(0, ContentFilter().allExplicit(all))
        // One song left to show.
        assertEquals(0, ContentFilter(explicit = true).allExplicit(all + t("d")))
        // An empty list hides nothing (it has its own empty text).
        assertEquals(0, ContentFilter(explicit = true).allExplicit(emptyList()))
        assertEquals(1, ContentFilter(explicit = true).allExplicit(listOf(t("a", explicit = true))))
    }

    @Test
    fun playingIndexByIdFirst() {
        val list = listOf(t("a", "Blank Space"), t("b", "Style"), t("c", "Blank Space"))
        assertEquals(2, playingIndex(list, t("c", "Blank Space")))
        assertEquals(-1, playingIndex(list, null))
    }

    @Test
    fun playingIndexFindsTheSameSongUnderAnotherId() {
        val list = listOf(t("a", "Welcome To New York"), t("b", "Blank Space"), t("c", "Style"))
        // A video of the song, as an artist's mix plays it: same title and first artist.
        assertEquals(1, playingIndex(list, t("video", " blank space ", "ARTIST")))
        // Another artist's song of the same name is not it.
        assertEquals(-1, playingIndex(list, t("video", "Blank Space", "Someone Else")))
        // Another title is not it.
        assertEquals(-1, playingIndex(list, t("video", "Blank Space (Remix)")))
        // No artist to compare: only the id counts.
        assertEquals(-1, playingIndex(list, Track("video", "Blank Space")))
    }
}
