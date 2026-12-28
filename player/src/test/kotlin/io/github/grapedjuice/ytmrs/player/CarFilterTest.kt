package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarFilterTest {
    private val artist = Link("Artist", "UC1")
    private val guest = Link("Guest", "UC2")
    private val theirs = Track("a", "Theirs", listOf(artist))
    private val other = Track("b", "Other", listOf(guest))
    private val explicit = Track("c", "Explicit", listOf(guest), explicit = true)
    private val video = Track("d", "Live", listOf(guest), video = true)
    private val all = listOf(theirs, other, explicit, video)
    private val hidden = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true)

    private fun card(t: Target, links: List<Link> = emptyList()) = Card("x", "", emptyList(), t, round = false, links = links)

    @Test
    fun withNothingHiddenEverythingIsThere() {
        val f = CarFilter()
        assertEquals(all, f.songs(CarSongs(all, null)))
        assertTrue(all.all { f.offers(it) })
    }

    @Test
    fun eachSettingLeavesItsOwnSongsOut() {
        assertEquals(listOf(theirs, other, video), CarFilter(explicit = true).songs(CarSongs(all, null)))
        assertEquals(listOf(other, explicit, video), CarFilter(hidden = hidden).songs(CarSongs(all, null)))
        assertEquals(listOf(theirs, other, explicit), CarFilter(videos = true).songs(CarSongs(all, null)))
        // A song hidden itself can't be dimmed in the car.
        val one = CarFilter(hidden = Hidden.NONE.withSong(other, true))
        assertEquals(listOf(theirs, explicit, video), one.songs(CarSongs(all, null)))
        assertFalse(one.offers(other))
    }

    @Test
    fun videosStayInTheListenersOwnLists() {
        val f = CarFilter(explicit = true, videos = true)
        assertEquals(listOf(theirs, other, video), f.songs(CarSongs(all, null, own = true)))
        assertFalse(f.offers(video))
    }

    @Test
    fun aHiddenArtistsOwnListHasTheirSongs() {
        val f = CarFilter(hidden = hidden)
        val album = PlaySource(SourceKind.Album, "Album", "MPRE1", listOf(artist))
        assertEquals(listOf(theirs, other), f.songs(CarSongs(listOf(theirs, other), album)))
        assertEquals(listOf(other), f.songs(CarSongs(listOf(theirs, other), album.copy(by = listOf(guest)))))
    }

    @Test
    fun offeredCardsOfAHiddenArtistGo() {
        val f = CarFilter(explicit = true, hidden = hidden)
        assertFalse(f.offers(card(Target.Artist("UC1"))))
        assertFalse(f.offers(card(Target.Album("MPRE1"), listOf(artist))))
        assertFalse(f.offers(card(Target.Song(explicit))))
        assertTrue(f.offers(card(Target.Album("MPRE2"), listOf(guest))))
        assertTrue(f.offers(card(Target.Playlist("PL1"))))
    }

    @Test
    fun theShortsRowGoesOnlyWhileItIsHidden() {
        val shelves = listOf("Quick picks", "Heard in Shorts").map { Shelf(it, kind = ShelfKind.Songs(listOf(other), 4)) }
        assertEquals(shelves, CarFilter().shelves(shelves))
        assertEquals(shelves.take(1), CarFilter(shorts = true).shelves(shelves))
    }
}
