package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CarIdsTest {
    @Test
    fun aSongNamesItsListAndItself() {
        assertEquals(CarPlay("liked", "dQw4w9WgXcQ", false), CarIds.play(CarIds.song(CarIds.LIKED, "dQw4w9WgXcQ")))
        val list = CarIds.list(CarIds.PLAYLIST, "PL12")
        assertEquals("playlist/PL12", list)
        assertEquals(CarPlay("playlist/PL12", "dQw4w9WgXcQ", false), CarIds.play(CarIds.song(list, "dQw4w9WgXcQ")))
        assertEquals("playlist", CarIds.kind(list))
        assertEquals("PL12", CarIds.key(list))
        assertEquals("", CarIds.key(CarIds.LIKED))
    }

    @Test
    fun aSearchKeepsItsSlashes() {
        val play = CarIds.play("search/AC/DC/dQw4w9WgXcQ")!!
        assertEquals("search/AC/DC", play.list)
        assertEquals("AC/DC", CarIds.key(play.list))
        assertEquals("dQw4w9WgXcQ", play.song)
        assertTrue(play.radio)
    }

    @Test
    fun aWholeListIsMixed() {
        assertEquals(CarPlay("playlist/PL12", null, true), CarIds.play(CarIds.shuffle("playlist/PL12")))
        assertEquals(CarPlay("liked", null, true), CarIds.play(CarIds.shuffle(CarIds.LIKED)))
        assertNull(CarIds.play("shuffle/library"))
        assertNull(CarIds.play("shuffle/playlist/"))
        assertFalse(CarIds.play("shuffle/liked")!!.radio)
    }

    @Test
    fun theAppsOwnSongsAreLeftAlone() {
        // The app plays songs by their bare ids, and any id may look like anything.
        for (id in listOf("dQw4w9WgXcQ", "", "liked", "playlist/PL12", "nonsense/dQw4w9WgXcQ", "liked/", "library/dQw4w9WgXcQ")) assertNull(CarIds.play(id), id)
    }

    @Test
    fun nodesAreFoldersAndLists() {
        for (id in listOf("root", "home", "library", "liked", "downloads", "recent", "playlists", "albums", "artists", "album/MPRE1", "artist/UC1", "local/9")) assertTrue(CarIds.isNode(id), id)
        for (id in listOf("", "album/", "album", "somewhere", "somewhere/else")) assertFalse(CarIds.isNode(id), id)
        assertFalse(CarIds.isList("library"))
        assertTrue(CarIds.isList("recent"))
    }

    @Test
    fun pagesCoverTheListOnceAndEnd() {
        val all = (1..25).toList()
        assertEquals((1..10).toList(), CarPages.page(all, 0, 10))
        assertEquals((21..25).toList(), CarPages.page(all, 2, 10))
        assertEquals(emptyList(), CarPages.page(all, 3, 10))
        assertEquals(all, (0..3).flatMap { CarPages.page(all, it, 10) })
        assertEquals(emptyList(), CarPages.page(all, -1, 10))
        assertEquals(emptyList(), CarPages.page(all, 0, 0))
        // Far past the end, where page times size no longer fits an Int.
        assertEquals(emptyList(), CarPages.page(all, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun askedForAllAtOnceALongListIsCut() {
        val all = (1..2_000).toList()
        assertEquals(CarPages.MOST, CarPages.page(all, 0, Int.MAX_VALUE).size)
        assertEquals(25, CarPages.page((1..25).toList(), 0, Int.MAX_VALUE).size)
    }
}
