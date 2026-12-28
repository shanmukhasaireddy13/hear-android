package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelf
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.PlayEnd
import io.github.grapedjuice.ytmrs.player.StatsMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistPartsTest {
    private val minute = StatsMath.MINUTE_MS
    private val ann = Link("Ann", "UCann")

    private fun release(id: String, detail: String, kind: ItemKind = ItemKind.Other) =
        Card("Release $id", detail, emptyList(), Target.Album(id), round = false, kind = kind, detail = detail)

    private fun page(albums: List<Card> = emptyList(), singles: List<Card> = emptyList()) = ArtistPage(
        "UCann", "Ann", emptyList(), null, null, null, null, null, channelId = "UCann", play = null, shuffle = null, radio = null,
        topSongs = emptyList(), topSongsMore = null,
        shelves = listOf(ArtistShelf(ArtistShelfKind.Albums, "Albums", albums, null), ArtistShelf(ArtistShelfKind.Singles, "Singles", singles, null)),
    )

    private fun song(id: String, artist: Link = ann) = Track(id, "Song $id", listOf(artist))

    private fun play(song: Track, day: Long, heard: Long = 3 * minute) =
        Play(song, day * StatsMath.DAY_MS + 12 * StatsMath.HOUR_MS, 0, heard, 3 * minute, if (heard < 3 * minute) PlayEnd.Changed else PlayEnd.Done)

    @Test
    fun theLatestReleaseIsTheOneOfTheNewestYear() {
        val p = page(listOf(release("a", "2023"), release("b", "2019")), listOf(release("c", "Single • 2026", ItemKind.Single), release("d", "Single • 2024")))
        val latest = LatestRelease.of(p)!!
        assertEquals("Release c", latest.card.title)
        assertEquals(2026, latest.year)
        assertEquals(ItemKind.Single, latest.kind)
    }

    @Test
    fun anAlbumGoesBeforeASingleOfTheSameYear() {
        val latest = LatestRelease.of(page(listOf(release("a", "2026"), release("b", "2026")), listOf(release("c", "2026"))))!!
        assertEquals("Release a", latest.card.title)
        assertEquals(ItemKind.Album, latest.kind)
    }

    @Test
    fun withNoYearNothingIsTheLatest() {
        assertNull(LatestRelease.of(page(listOf(release("a", "Album")))))
        assertNull(LatestRelease.of(page()))
    }

    @Test
    fun theTopSongsGoOnWithTheListBehindThem() {
        val own = List(5) { song("$it") }
        val rest = List(30) { song("$it") }
        assertEquals(List(12) { "$it" }, topSongs(own, rest).map { it.id })
        assertEquals(own, topSongs(own, emptyList()))
    }

    @Test
    fun whatWasHeardOfAnArtist() {
        val bob = Link("Bob", "UCbob")
        val h = ArtistHistory.of(
            listOf(play(song("a"), 100), play(song("x", bob), 90), play(song("b"), 101), play(song("b"), 102), play(song("b"), 103, heard = 4_000)),
            listOf("UCann"), "Ann",
        )
        assertNotNull(h)
        h!!
        // A few seconds are time heard, but not a play.
        assertEquals(3, h.plays)
        assertEquals(9 * minute + 4_000, h.heardMs)
        assertEquals(100L, h.firstDay)
        assertEquals("b", h.songs.first().item.id)
        assertEquals(2, h.songs.first().plays)
    }

    @Test
    fun anotherArtistOfTheSameNameIsNotCounted() {
        val other = play(song("a", Link("Ann", "UCother")), 100)
        assertNull(ArtistHistory.of(listOf(other), listOf("UCann"), "Ann"))
        // A play that came without a channel only has the name to go by.
        assertEquals(1, ArtistHistory.of(listOf(other, play(song("b", Link("ann")), 101)), listOf("UCann"), "Ann")!!.plays)
        assertNull(ArtistHistory.of(emptyList(), listOf("UCann"), "Ann"))
    }
}
