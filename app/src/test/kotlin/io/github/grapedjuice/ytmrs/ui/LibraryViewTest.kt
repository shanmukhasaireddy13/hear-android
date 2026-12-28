package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Downloaded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewTest {
    private fun got(id: String, list: String? = null, size: Long = 9) = Downloaded(Track(id, id), at = 1, listId = list, size = size)
    private fun card(target: Target) = Card("A list", "", emptyList(), target, round = false)

    @Test
    fun opensAsItWasLeft() {
        val saved = LibView.read("Albums", true)
        assertEquals(LibView(LibChip.Albums, true), LibView().or(saved))
        // Picked before the file was read: that stands, the rest is as saved.
        assertEquals(LibView(LibChip.Songs, true), LibView(chip = LibChip.Songs).or(saved))
        assertEquals(LibView(LibChip.Albums, false), LibView(grid = false).or(saved))
        // The first time, and after a version that had another chip.
        assertEquals(LibView(), LibView.read(null, null))
        assertEquals(LibView(), LibView.read("Gone", null))
    }

    @Test
    fun aChipThatIsNotThereShowsPlaylists() {
        assertEquals(LibChip.Playlists, LibView.shown(null, signedIn = true, podcasts = true))
        assertEquals(LibChip.Songs, LibView.shown(LibChip.Songs, signedIn = false, podcasts = false))
        assertEquals(LibChip.Playlists, LibView.shown(LibChip.Albums, signedIn = false, podcasts = true))
        assertEquals(LibChip.Albums, LibView.shown(LibChip.Albums, signedIn = true, podcasts = false))
        assertEquals(LibChip.Playlists, LibView.shown(LibChip.Podcasts, signedIn = true, podcasts = false))
        assertEquals(LibChip.Podcasts, LibView.shown(LibChip.Podcasts, signedIn = true, podcasts = true))
    }

    @Test
    fun aListIsOnThePhoneOnceAllThatWasAskedForIs() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2", "PL1"), got("3", "PL2"), got("4", "PL2", size = 0), got("5")))
        assertTrue(phone.list("PL1"))
        assertTrue(phone.list("VLPL1"))
        assertFalse(phone.list("PL2"))
        assertFalse(phone.list("PL3"))
        assertTrue(ListsOnPhone(listOf(got("1", "VLPL1"))).list("PL1"))
    }

    @Test
    fun aListOfKnownSongsNeedsEveryOne() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2"), got("3", size = 0)))
        assertTrue(phone.all(listOf(Track("1", "1"), Track("2", "2"))))
        assertFalse(phone.all(listOf(Track("1", "1"), Track("3", "3"))))
        assertFalse(phone.all(listOf(Track("1", "1"), Track("9", "9"))))
        assertFalse(phone.all(emptyList()))
    }

    @Test
    fun onlyListsCarryTheMark() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2", "MPRE1")))
        assertTrue(phone.card(card(Target.Playlist("PL1"))))
        assertTrue(phone.card(card(Target.Album("MPRE1"))))
        assertFalse(phone.card(card(Target.Artist("PL1"))))
        assertFalse(phone.card(card(Target.Song(Track("1", "1")))))
    }
}
