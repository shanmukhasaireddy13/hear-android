package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.PlayEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRulesTest {
    private val cover = listOf(Thumb("https://x/a.jpg", 120, 120))
    private val orbit = Route.Album("MPREb_1", "Low Orbit", cover)
    private val list = Route.Playlist("PL1", "Late Night Drive", cover)
    private val vance = Route.Artist("UC1", "Marlow Vance", cover)

    @Test
    fun aPageOpenedAgainMovesToTheFront() {
        val kept = SearchRules.with(SearchRules.with(SearchRules.with(emptyList(), orbit), list), orbit.copy(title = "Low Orbit (Deluxe)"))
        assertEquals(listOf(orbit.copy(title = "Low Orbit (Deluxe)"), list), kept)
    }

    @Test
    fun onlyTheLastTwelveAreKept() {
        val kept = (1..20).fold(emptyList<Route>()) { l, i -> SearchRules.with(l, Route.Album("MPREb_$i", "$i", cover)) }
        assertEquals((20 downTo 9).map { "$it" }, kept.map { (it as Route.Album).title })
    }

    @Test
    fun openedPagesRoundTrip() {
        assertEquals(listOf(orbit, list, vance), SearchRules.read(SearchRules.write(listOf(orbit, list, vance))))
    }

    @Test
    fun aBrokenSaveReadsAsNothing() {
        assertEquals(emptyList<Route>(), SearchRules.read(null))
        assertEquals(emptyList<Route>(), SearchRules.read("not json"))
        assertEquals(emptyList<Route>(), SearchRules.read("[{\"k\":\"settings\",\"page\":\"Lyrics\"}, 3]"))
    }

    @Test
    fun onlyAlbumsPlaylistsAndArtistsAreNoted() {
        assertNull(SearchRules.target(Route.Settings()))
        assertNull(SearchRules.target(Route.Charts))
        assertNull(SearchRules.target(Route.LocalPlaylist("local-1")))
        assertNull(SearchRules.target(Route.Playlist("MPLAUC1", "Vance · From your library")))
        assertEquals(Target.Playlist("PL1"), SearchRules.target(Route.Playlist("PL1", "Mix")))
        assertEquals(Target.Artist("UC1"), SearchRules.target(vance))
    }

    @Test
    fun cardsShowTheNameAlone() {
        val c = SearchRules.card(orbit)!!
        assertEquals("Low Orbit", c.title)
        assertEquals("", c.detail)
        assertEquals(ItemKind.Album, c.kind)
        assertTrue(SearchRules.card(vance)!!.round)
        assertNull(SearchRules.card(Route.Album("MPREb_2")))
    }

    @Test
    fun yourArtistsAreTheMostPlayed() {
        val now = 100L * 86_400_000L
        fun play(song: String, artist: String, at: Long) = Play(
            Track(song, song, listOf(Link(artist, artist)), duration = 200, thumbs = listOf(Thumb("https://x/$song.jpg", 120, 120))),
            startedMs = now - at, utcOffsetMin = 0, heardMs = 200_000, lengthMs = 200_000, ended = PlayEnd.Done,
        )
        val plays = List(5) { play("a", "UC1", 9_000_000L - it) } + List(3) { play("b", "UC2", 8_000_000L - it) } + play("c", "UC3", 5_000_000L) + List(4) { play("d", "UC4", 4_000_000L - it) }
        val cards = SearchRules.artists(plays, now, mapOf("UC2" to cover)) { it == "UC4" }
        assertEquals(listOf(Target.Artist("UC1"), Target.Artist("UC2")), cards.map { it.target })
        assertEquals("https://x/a.jpg", cards[0].thumbs.single().url)
        assertEquals(cover, cards[1].thumbs)
    }
}
