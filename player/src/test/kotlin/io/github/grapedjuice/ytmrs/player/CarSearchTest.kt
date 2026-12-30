package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class CarSearchTest {
    private val theirs = Track("a", "Theirs", listOf(Link("Artist", "UC1")))
    private val other = Track("b", "Other", listOf(Link("Guest", "UC2")))

    private fun card(t: Target) = Card("x", "", emptyList(), t, round = false)

    private val album = card(Target.Album("MPRE1"))
    private val artist = card(Target.Artist("UC2"))
    private val playlist = card(Target.Playlist("PL1"))

    private fun results(lead: Card? = null, community: List<Card> = emptyList()) =
        SearchResults("x", listOf(theirs, other), listOf(album), listOf(artist), listOf(playlist), emptyList(), lead = lead, community = community)

    private fun titles(g: List<SearchGroup>) = g.map { it.title }

    private val usual = listOf(R.string.car_songs, R.string.car_artists, R.string.car_albums, R.string.car_playlists)
    private val artistsFirst = listOf(R.string.car_artists, R.string.car_songs, R.string.car_albums, R.string.car_playlists)

    @Test
    fun withNoTopResultSongsComeFirst() {
        val g = searchGroups(results(), CarFilter())
        assertEquals(usual, titles(g))
        assertEquals(listOf(theirs, other), g[0].songs)
        assertEquals(listOf(artist), g[1].cards)
        assertEquals(listOf(album), g[2].cards)
        assertEquals(listOf(playlist), g[3].cards)
    }

    @Test
    fun theTopResultsKindGoesFirstWithItOnTopAndOnlyOnce() {
        val g = searchGroups(results(lead = artist), CarFilter())
        assertEquals(artistsFirst, titles(g))
        assertEquals(listOf(artist), g[0].cards)
    }

    @Test
    fun aTopResultNotInItsListIsAdded() {
        val top = card(Target.Artist("UC9"))
        val g = searchGroups(results(lead = top), CarFilter())
        assertEquals(artistsFirst, titles(g))
        assertEquals(listOf(top, artist), g[0].cards)
    }

    @Test
    fun aSongOnTopLeadsTheSongs() {
        val g = searchGroups(results(lead = card(Target.Song(other))), CarFilter())
        assertEquals(usual, titles(g))
        assertEquals(listOf(other, theirs), g[0].songs)
    }

    @Test
    fun aTopResultThatIsLeftOutDoesNotCount() {
        val hidden = CarFilter(hidden = Hidden.NONE.withArtist(listOf("UC1"), "Artist", true))
        val g = searchGroups(results(lead = card(Target.Artist("UC1"))), hidden)
        assertEquals(usual, titles(g))
        assertEquals(listOf(other), g[0].songs)
        assertEquals(listOf(artist), g[1].cards)
        val explicit = Track("c", "Explicit", listOf(Link("Guest", "UC2")), explicit = true)
        val clean = searchGroups(results(lead = card(Target.Song(explicit))), CarFilter(explicit = true))
        assertEquals(usual, titles(clean))
        assertEquals(listOf(theirs, other), clean[0].songs)
    }

    @Test
    fun listenersPlaylistsCountAsPlaylists() {
        val more = card(Target.Playlist("PL2"))
        val g = searchGroups(results(community = listOf(playlist, more)), CarFilter())
        assertEquals(listOf(playlist, more), g[3].cards)
    }
}
