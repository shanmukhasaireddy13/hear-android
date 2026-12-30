package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Hidden
import io.github.grapedjuice.ytmrs.player.ShortsShelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentFilterTest {
    private val hiddenLink = Link("Artist", "UC1")
    private val theirs = Track("a", "Theirs", listOf(hiddenLink))
    private val other = Track("b", "Other", listOf(Link("Guest", "UC2")))
    private val explicit = Track("c", "Explicit", listOf(Link("Guest", "UC2")), explicit = true)
    private val hidden = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true)

    private fun card(t: Target, links: List<Link> = emptyList()) = Card("x", "", emptyList(), t, round = false, links = links)

    @Test
    fun nothingHiddenGivesTheListsBackAsTheyAre() {
        val list = listOf(theirs, explicit)
        assertSame(list, ContentFilter().tracks(list))
        // A song hidden itself stays in its lists, dimmed.
        val one = ContentFilter(hidden = Hidden.NONE.withSong(theirs, true))
        assertSame(list, one.tracks(list))
        assertTrue(one.dims(theirs) && !one.dims(explicit))
    }

    @Test
    fun leavesOutExplicitSongsAndAHiddenArtists() {
        val f = ContentFilter(explicit = true, hidden = hidden)
        assertEquals(listOf(other), f.tracks(listOf(theirs, other, explicit)))
        assertEquals(listOf(other), f.items(listOf(theirs, other)))
        val r = f.search(SearchResults("q", listOf(theirs, other), listOf(card(Target.Album("MPRE1"), listOf(hiddenLink))), listOf(card(Target.Artist("UC1"))), emptyList(), listOf(theirs)))
        assertEquals(listOf(other), r.songs)
        assertTrue(r.videos.isEmpty())
        // Searched for by name, their page can still be reached.
        assertEquals(1, r.artists.size)
        assertEquals(1, r.albums.size)
    }

    @Test
    fun leavesOutVideosButNotUploads() {
        val f = ContentFilter(videos = true)
        val video = Track("v", "Live", listOf(Link("Guest", "UC2")), video = true)
        val upload = video.copy(id = "u", uploadEntity = "e")
        assertEquals(listOf(other, upload), f.tracks(listOf(other, video, upload)))
        assertTrue(f.leavesNothing(listOf(video)) && !f.leavesNothing(listOf(video, other)) && !f.leavesNothing(emptyList()))
        // In the listener's own lists they stay.
        assertEquals(listOf(video), f.withVideos().tracks(listOf(video)))
    }

    @Test
    fun dimsDislikedSongs() {
        val f = ContentFilter(disliked = setOf("b"))
        assertTrue(f.dims(other) && !f.dims(theirs))
        assertEquals(listOf(other), f.tracks(listOf(other)))
    }

    @Test
    fun theShortsRowIsKnownByItsTitle() {
        for (t in listOf("Heard in Shorts", "Shorts", "Escuchado en Shorts", "\u30b7\u30e7\u30fc\u30c8\u3067\u8074\u3044\u305f\u66f2", "Shorts\uc5d0\uc11c \ub4e4\uc740 \ub178\ub798")) assertTrue(t, ShortsShelf.named(t))
        for (t in listOf("Quick picks", "Shortstop anthems", "Short songs", "")) assertFalse(t, ShortsShelf.named(t))
        val songs = ShelfKind.Songs(listOf(other), 4)
        val page = HomePage(
            emptyList(),
            listOf(Shelf("Heard in Shorts", kind = songs), Shelf("Quick picks", kind = songs), Shelf("Shorts mixes", kind = ShelfKind.Cards(listOf(card(Target.Playlist("p")))))),
            null,
        )
        assertEquals(listOf("Quick picks", "Shorts mixes"), ContentFilter(shorts = true).home(page).shelves.map { it.title })
        assertSame(page, ContentFilter().home(page))
    }

    @Test
    fun homeOffersNothingOfAHiddenArtist() {
        val f = ContentFilter(hidden = hidden)
        val cards = listOf(card(Target.Song(theirs)), card(Target.Artist("UC1")), card(Target.Album("MPRE1"), listOf(hiddenLink)), card(Target.Album("MPRE2"), listOf(Link("Guest", "UC2"))))
        val page = HomePage(
            emptyList(),
            listOf(
                Shelf("Cards", kind = ShelfKind.Cards(cards)),
                Shelf("Songs", kind = ShelfKind.Songs(listOf(theirs), 4)),
                Shelf("Theirs", kind = ShelfKind.Cards(cards.take(3))),
            ),
            null,
        )
        // The shelves left empty go.
        assertEquals(listOf(Shelf("Cards", kind = ShelfKind.Cards(cards.drop(3)))), f.home(page).shelves)
    }

    @Test
    fun aHiddenArtistsOwnListShowsTheirSongs() {
        val f = ContentFilter(hidden = hidden.withSong(other, true))
        val own = f.forPageOf(listOf(hiddenLink), listOf(theirs, other))
        assertEquals(listOf(theirs, other), own.tracks(listOf(theirs, other)))
        assertFalse(own.dims(theirs))
        assertTrue(own.dims(other))
        assertSame(f, f.forPageOf(emptyList(), listOf(theirs, other)))
    }

    @Test
    fun aTopResultThatIsLeftOutMakesWayForTheNext() {
        val video = Track("v", "Live", listOf(Link("Guest", "UC2")), video = true)
        for ((f, t) in listOf(ContentFilter(explicit = true) to explicit, ContentFilter(videos = true) to video, ContentFilter(hidden = hidden) to theirs)) {
            val r = f.search(SearchResults("q", listOf(t, other), emptyList(), emptyList(), emptyList(), emptyList(), lead = card(Target.Song(t))))
            assertNull(t.title, r.lead)
            assertEquals(t.title, Target.Song(other), r.top?.target)
        }
        // The artist the query names comes before the first song.
        val named = Card("Guest", "", emptyList(), Target.Artist("UC2"), round = true)
        val r = ContentFilter(explicit = true).search(SearchResults("guest", listOf(other), emptyList(), listOf(named), emptyList(), emptyList(), lead = card(Target.Song(explicit))))
        assertEquals(named, r.top)
    }

    @Test
    fun anArtistOrAlbumAsTopResultStays() {
        val f = ContentFilter(explicit = true, videos = true, hidden = hidden)
        for (lead in listOf(card(Target.Artist("UC1")), card(Target.Album("MPRE1"), listOf(hiddenLink)))) {
            assertEquals(lead, f.search(SearchResults("q", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), lead = lead)).top)
        }
    }

    @Test
    fun aSearchWithEverythingLeftOutIsEmpty() {
        val r = SearchResults("q", listOf(explicit), emptyList(), emptyList(), emptyList(), listOf(explicit), episodes = listOf(explicit), lead = card(Target.Song(explicit)))
        assertFalse(r.isEmpty)
        assertTrue(ContentFilter(explicit = true).search(r).isEmpty)
        // With nothing hidden the top result stays.
        assertSame(r, ContentFilter().search(r))
    }

    @Test
    fun saysWhenEverySongIsExplicit() {
        val f = ContentFilter(explicit = true)
        assertEquals(1, f.allExplicit(listOf(explicit)))
        assertEquals(0, f.allExplicit(listOf(explicit, other)))
        assertEquals(0, ContentFilter().allExplicit(listOf(explicit)))
    }
}
