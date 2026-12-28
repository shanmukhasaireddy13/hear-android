package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelf
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.PlayEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnRulesTest {
    private val day = 86_400_000L
    private val now = 1_000 * day
    private fun song(id: String, artist: Link = Link("Someone", "UC1")) = Track(id, id, listOf(artist))
    private fun play(t: Track, daysAgo: Int, heardMs: Long = 200_000) = Play(t, now - daysAgo * day, 0, heardMs, 200_000, PlayEnd.Done)

    @Test
    fun aFavoriteIsForgottenAfterAMonth() {
        val plays = listOf(40, 50, 60).map { play(song("gone"), it) } +
            // Played as much, and still now.
            listOf(40, 50, 60, 2).map { play(song("still"), it) } +
            // Heard again, for a moment.
            listOf(41, 51, 61, 71).map { play(song("nearly"), it) } + play(song("nearly"), 3, 10_000) +
            // Twice is no favorite, and neither is what was always skipped.
            listOf(40, 50).map { play(song("twice"), it) } +
            listOf(40, 50, 60).map { play(song("skipped"), it, 20_000) } +
            // An episode is heard and done with.
            listOf(40, 50, 60).map { play(song("episode", Link("A show", "MPSPPL1")), it) } +
            listOf(1, 2, 3).map { play(song("new"), it) }
        assertEquals(listOf("nearly", "gone"), OwnRules.forgotten(plays, now).map { it.id })
        assertEquals(1, OwnRules.forgotten(plays, now, max = 1).size)
    }

    @Test
    fun theArtistsAreThoseHeardLatelyWithAChannel() {
        val known = Link("Known", "UC1")
        val hidden = Link("Hidden", "UC2")
        val nameless = Link("No channel")
        val plays = listOf(1, 2, 3).flatMap { listOf(play(song("a$it", known), it), play(song("b$it", hidden), it), play(song("c$it", nameless), it)) } +
            listOf(100, 101, 102).map { play(song("d$it", Link("Long ago", "UC3")), it) } +
            play(song("e", Link("Once", "UC4")), 1)
        assertEquals(listOf(known), OwnRules.artists(plays, now) { it == "UC2" })
    }

    @Test
    fun anotherDayBringsOtherArtists() {
        val plays = (1..8).flatMap { a -> (1..3).map { play(song("s$a-$it", Link("A$a", "UC$a")), it) } }
        val today = OwnRules.artists(plays, now) { false }
        val tomorrow = OwnRules.artists(plays, now + day) { false }
        assertEquals(5, today.distinct().size)
        assertTrue(today != tomorrow)
        assertEquals(today, OwnRules.artists(plays, now + 1000) { false })
    }

    @Test
    fun eachArtistHasATurnAndNothingHeardComes() {
        fun album(id: String) = Card(id, "", emptyList(), Target.Album(id), round = false)
        fun page(n: Int) = ArtistPage(
            "UC$n", "A$n", emptyList(), null, null, null, null, null, channelId = "UC$n", play = null, shuffle = null, radio = null,
            topSongs = (1..3).map { song("s$n$it") }, topSongsMore = null,
            shelves = listOf(ArtistShelf(ArtistShelfKind.Albums, "Albums", listOf(album("MPRE$n")), null)),
        )
        val cards = OwnRules.fromArtists(listOf(page(1), page(2)), heard = setOf("s11"))
        assertEquals(
            listOf("song s12", "song s21", "MPRE1", "MPRE2", "song s13", "song s22", "song s23"),
            cards.map { c -> (c.target as? Target.Song)?.let { "song ${it.track.id}" } ?: (c.target as Target.Album).id },
        )
        // Whose they are, for the line under them and for hiding an artist.
        assertEquals("A1", cards[2].detail)
        assertEquals(listOf(Link("A1", "UC1")), cards[2].links)
    }
}
