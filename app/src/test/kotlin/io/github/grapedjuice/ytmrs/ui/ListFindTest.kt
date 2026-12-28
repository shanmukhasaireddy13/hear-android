package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListFindTest {
    private fun song(id: String, title: String, artist: String? = null, album: String? = null, seconds: Int? = null) =
        Track(id, title, listOfNotNull(artist?.let { Link(it) }), album = album?.let { Link(it) }, duration = seconds)

    private val list = listOf(
        song("0", "Zebra", "Björk", "Post", 200),
        song("1", "été", "ABBA", null, 90),
        song("2", "Apple", null, "Arrival", null),
        song("3", "Eté 2", "abba", "Arrival", 300),
    )

    @Test
    fun sortsByEachOrderWithWhatIsMissingLast() {
        assertEquals(listOf(0, 1, 2, 3), SongList.order(list, SongSort.Default))
        assertEquals(listOf(3, 2, 1, 0), SongList.order(list, SongSort.Reversed))
        // Accents and case aside.
        assertEquals(listOf(2, 1, 3, 0), SongList.order(list, SongSort.Title))
        assertEquals(listOf(1, 3, 0, 2), SongList.order(list, SongSort.Artist))
        assertEquals(listOf(2, 3, 0, 1), SongList.order(list, SongSort.Album))
        assertEquals(listOf(1, 0, 3, 2), SongList.order(list, SongSort.Length))
    }

    @Test
    fun findsByEveryWordInAnyField() {
        val texts = list.map(SongList::text)
        val rows = SongList.order(list, SongSort.Title)
        assertEquals(rows, SongList.find(rows, texts, "  "))
        assertEquals(listOf(1, 3), SongList.find(rows, texts, "ETE"))
        assertEquals(listOf(3), SongList.find(rows, texts, "abba arrival"))
        assertEquals(listOf(0), SongList.find(rows, texts, "bjork"))
        assertEquals(emptyList<Int>(), SongList.find(rows, texts, "bjork arrival"))
        // Words across two fields are not run together.
        assertEquals(emptyList<Int>(), SongList.find(rows, texts, "zebrabjork"))
    }

    @Test
    fun whatIsShownPlaysInItsOrder() {
        val plain = SongList.shown(list, SongSort.Default, "")
        assertTrue(plain.plain)
        assertEquals(list, plain.songs)
        // Found, the rest still plays after it, and nothing can be moved.
        val found = SongList.shown(list, SongSort.Default, "arrival")
        assertFalse(found.plain)
        assertEquals(listOf(2, 3), found.rows)
        assertEquals(list, found.songs)
        val sorted = SongList.shown(list, SongSort.Title, "abba")
        assertEquals(listOf(1, 3), sorted.rows)
        assertEquals(listOf("2", "1", "3", "0"), sorted.songs.map { it.id })
        assertTrue(SongList.shown(emptyList(), SongSort.Title, "x").plain)
    }

    @Test
    fun noListIsSortedByWhatAllItsSongsShare() {
        val short = listOf(SongSort.Title, SongSort.Default, SongSort.Length)
        assertEquals(short, ListKind.Album.orders)
        assertEquals(short, ListKind.Podcast.orders)
        assertEquals(short, ListKind.Episodes.orders)
        assertEquals(listOf(SongSort.Title, SongSort.Default, SongSort.Album, SongSort.Length), ListKind.ArtistSongs.orders)
        assertEquals(listOf(SongSort.Title, SongSort.Default, SongSort.Artist, SongSort.Album, SongSort.Length), ListKind.Playlist.orders)
    }

    /** One kept from before the page left it out gives way to the list's own. */
    @Test
    fun aListIsNeverInAnOrderItDoesNotOffer() {
        for (kind in ListKind.entries) {
            for (sort in SongSort.entries) {
                val kept = SongSort.of(sort.name, kind)
                assertEquals("$kind, $sort", if (sort == SongSort.Reversed || sort in kind.orders) sort else SongSort.Default, kept)
            }
            assertEquals(SongSort.Default, SongSort.of(null, kind))
        }
        assertEquals(SongSort.Default, SongSort.of("Artist", ListKind.Album))
        assertEquals(SongSort.Default, SongSort.of("Album", ListKind.Album))
        assertEquals(SongSort.Reversed, SongSort.of("Reversed", ListKind.Album))
        assertEquals(SongSort.Default, SongSort.of("Artist", ListKind.ArtistSongs))
    }

    @Test
    fun aListIsWhatItWasOpenedAs() {
        assertEquals(ListKind.Album, ListKind.of(PlaySource(SourceKind.Album, "A", "MPREb_1")))
        assertEquals(ListKind.Podcast, ListKind.of(PlaySource(SourceKind.Playlist, "P", "MPSPPL1")))
        assertEquals(ListKind.Episodes, ListKind.of(PlaySource(SourceKind.Playlist, "P", Podcasts.LATER)))
        assertEquals(ListKind.Playlist, ListKind.of(PlaySource(SourceKind.Playlist, "P", "PL1")))
        // On the phone only.
        assertEquals(ListKind.Playlist, ListKind.of(PlaySource(SourceKind.Playlist, "P")))
        // All of an artist's songs; their podcast is still one.
        assertEquals(ListKind.ArtistSongs, ListKind.of(PlaySource(SourceKind.Playlist, "P", "OLAK5uy_1"), oneArtist = true))
        assertEquals(ListKind.Podcast, ListKind.of(PlaySource(SourceKind.Playlist, "P", "MPSPPL1"), oneArtist = true))
    }

    @Test
    fun aListsOrderIsKeptAndReadBack() {
        var s = ListSorts.with(emptyList(), "PL1", "Title")
        s = ListSorts.with(s, "LM", "Artist")
        s = ListSorts.with(s, "PL1", "Length")
        assertEquals(listOf("PL1" to "Length", "LM" to "Artist"), s)
        assertEquals(s, ListSorts.read(ListSorts.write(s)))
        assertEquals(SongSort.Artist, SongSort.of(ListSorts.of(s, "LM")))
        assertEquals(SongSort.Default, SongSort.of(ListSorts.of(s, "other")))
        assertEquals(SongSort.Default, SongSort.of("Mood"))
        assertEquals(SongSort.Reversed, SongSort.of("Reversed"))
        // Back to the list's own order: nothing to keep.
        assertEquals(listOf("LM" to "Artist"), ListSorts.with(s, "PL1", null))
        assertEquals(emptyList<Any>(), ListSorts.read("not json"))
        assertEquals(emptyList<Any>(), ListSorts.read("[[\"PL1\"],7]"))
    }

    @Test
    fun picksRowsNotSongs() {
        val twice = listOf(list[0], list[1], list[0], list[2].copy(setVideoId = "set2"))
        val keys = SongPicks.rowKeys(twice)
        assertEquals(4, keys.toSet().size)
        assertEquals("set2", keys[3])
        val p = SongPicks()
        p.start()
        p.toggle(keys[2])
        p.toggle(keys[3])
        assertEquals(listOf(2, 3), p.of(twice, keys))
        p.toggle(keys[3])
        assertEquals(listOf(2), p.of(twice, keys))
        // All that is shown, then none of it.
        p.all(keys)
        assertEquals(4, p.keys.size)
        p.all(keys.take(2))
        assertEquals(setOf(keys[2], keys[3]), p.keys)
        assertTrue(p.on)
        p.stop()
        assertFalse(p.on)
        assertTrue(p.keys.isEmpty())
    }
}
