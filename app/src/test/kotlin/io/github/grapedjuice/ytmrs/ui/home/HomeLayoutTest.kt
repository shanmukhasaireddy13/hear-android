package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.distinctKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private val art = listOf(Thumb("https://lh3.googleusercontent.com/a=w226-h226", 226, 226))

    private fun song(id: String, video: Boolean = false) = Track(id, "Song $id", thumbs = art, video = video)
    private fun card(t: Target, title: String = "Card", thumbs: List<Thumb> = art, round: Boolean = false) = Card(title, "", thumbs, t, round = round)
    private fun album(id: String) = card(Target.Album(id), "Album $id")
    private fun mix(n: Int) = card(Target.Playlist("RDTMAK5uy_$n"), "My Mix $n")
    private fun artist(id: String) = card(Target.Artist(id), "Artist $id", round = true)
    private fun songs(title: String, n: Int) = Shelf(title, kind = ShelfKind.Songs((1..n).map { song("s$it") }, 4))
    private fun cards(title: String, vararg c: Card) = Shelf(title, kind = ShelfKind.Cards(c.toList()))

    private val quick = songs("Quick picks", 20)
    private val again = cards("Listen again", album("a1"), artist("UC9"), album("a2"), album("a3")).copy(own = true)
    private val mixed = cards("Mixed for you", mix(1), mix(2), mix(3))
    private val fresh = cards("New releases", album("n1"), album("n2"), album("n3"))
    private val similar = cards("Similar to someone", artist("UC1"), album("m1"))

    private fun layout(vararg s: Shelf, token: String? = null) = HomeLayout(HomePage(emptyList(), s.toList(), token))
    private fun ids(l: HomeLayout) = l.hero.map { it.card.target }

    @Test
    fun theBigCardsComeFromTheFeedWithTheirReasons() {
        val l = layout(quick, mixed, fresh, similar)
        assertEquals(
            listOf(
                Target.Song(song("s9")) to HeroReason.QuickPick,
                Target.Song(song("s10")) to HeroReason.QuickPick,
                Target.Playlist("RDTMAK5uy_1") to HeroReason.ForYou,
                Target.Playlist("RDTMAK5uy_2") to HeroReason.ForYou,
                Target.Album("n1") to HeroReason.From("New releases"),
            ),
            l.hero.map { it.card.target to it.reason },
        )
        // None of them is a tile of the speed dial right under them.
        assertTrue(l.hero.none { p -> l.dial.any { Target.Song(it) == p.card.target } })
    }

    @Test
    fun whatWasPlayedLastComesFirstAndHasNoRow() {
        val l = layout(quick, again, mixed, fresh)
        assertEquals(listOf(Target.Album("a1"), Target.Album("a2"), Target.Song(song("s9")), Target.Song(song("s10")), Target.Playlist("RDTMAK5uy_1")), ids(l))
        assertEquals(listOf(HeroReason.From("Listen again")), l.hero.take(2).map { it.reason }.distinct())
        assertEquals(again, l.again)
        assertEquals(listOf(fresh), l.rest)
        // In another language it goes by the page behind it; a shelf of covers that is not the account's own is a row.
        val byPage = again.copy(title = "Nochmal anh\u00f6ren", own = false, more = BrowseRef("FEmusic_listen_again"))
        assertEquals(byPage, layout(quick, byPage).again)
        assertNull(layout(quick, fresh).again)
        assertEquals(listOf(fresh), layout(quick, fresh).rest)
    }

    @Test
    fun theHeadingOpensEverythingTheBigCardsArePickedFrom() {
        val l = layout(quick, again, fresh)
        assertEquals(l.hero.map { it.card }, l.picked.take(l.hero.size))
        assertTrue(l.picked.containsAll(again.cards()))
        assertTrue(l.picked.containsAll(quick.cards()))
        assertEquals(l.picked.size, l.picked.distinct().size)
        assertTrue(layout().picked.isEmpty())
    }

    @Test
    fun moreOfTheFeedAddsBigCardsAtTheEndOnly() {
        // The account's own shelf comes with the feed's first page.
        val all = listOf(again, quick, fresh, mixed, similar)
        var before = emptyList<HeroPick>()
        for (n in 1..all.size) {
            val now = layout(*all.take(n).toTypedArray()).hero
            assertEquals(before, now.take(before.size))
            assertTrue(now.size <= HeroPicks.MAX)
            before = now
        }
    }

    @Test
    fun aBigCardIsNeverEmptyOrThereTwice() {
        assertTrue(layout().hero.isEmpty())
        // No picture, no name, only artists: nothing to show large.
        assertTrue(layout(cards("Bare", card(Target.Album("x"), thumbs = emptyList())), cards("Unnamed", card(Target.Album("y"), title = " ")), cards("Artists", artist("UC1"))).hero.isEmpty())
        val twice = layout(quick, cards("One", album("z")), cards("Two", album("z")))
        assertEquals(1, ids(twice).count { it == Target.Album("z") })
        // The next one with a picture is taken instead.
        val l = layout(cards("Mixed", mix(1).copy(thumbs = emptyList()), mix(2), mix(3)))
        assertEquals(listOf(Target.Playlist("RDTMAK5uy_2"), Target.Playlist("RDTMAK5uy_3")), ids(l))
    }

    @Test
    fun aShortQuickPicksShelfStillGivesASong() {
        assertEquals(listOf(Target.Song(song("s3")), Target.Song(song("s2"))), ids(layout(songs("Quick picks", 3))))
    }

    @Test
    fun theLoadedSongHasItsOwnCardAndNoOther() {
        val picks = layout(quick, mixed, fresh).hero
        assertEquals(5, HeroPicks.beside(picks, null, null).size)
        // Four beside the loaded song's, whether or not it was among them.
        assertEquals(picks.take(4), HeroPicks.beside(picks, "other", null))
        assertEquals(picks.drop(1), HeroPicks.beside(picks, "s9", null))
        // A music video that plays as its song goes by the id lists have.
        assertEquals(picks.drop(1), HeroPicks.beside(picks, "plays", "s9"))
    }

    @Test
    fun shelvesGoToTheirPlaces() {
        val videos = Shelf("Live performances", kind = ShelfKind.Cards(listOf(card(Target.Song(song("v1", video = true))), card(Target.Song(song("v2", video = true))), card(Target.Song(song("v3", video = true))))))
        val clips = Shelf("Trending videos", kind = ShelfKind.Songs(listOf(song("v4", video = true)), 4))
        val l = layout(clips, videos, mixed, quick, again, fresh)
        assertEquals(quick, l.dialShelf)
        assertEquals(8, l.dial.size)
        assertEquals(again, l.again)
        assertEquals(mixed, l.mixes)
        assertEquals(listOf(clips, videos, fresh), l.rest)
        assertEquals(listOf(ShelfLook.Videos, ShelfLook.Videos, ShelfLook.Covers), l.rest.map { it.look })
        assertEquals(ShelfLook.Mixes, mixed.look)
        // YouTube Music's own playlists start like mixes and are not.
        assertEquals(ShelfLook.Covers, cards("Charts", card(Target.Playlist("RDCLAK5uy_1")), card(Target.Playlist("RDCLAK5uy_2"))).look)
        assertNull(layout(quick, fresh).mixes)
    }

    @Test
    fun aFeedIsEmptyOnlyWhenNoMoreIsComing() {
        assertTrue(layout().empty)
        assertFalse(layout(token = "next").empty)
        assertFalse(layout(quick).empty)
    }

    @Test
    fun keysAreNeverTwice() {
        assertEquals(listOf("a", "b", "a\n2", "a\n3"), distinctKeys(listOf("a", "b", "a", "a")) { it })
        val l = layout(again, fresh, similar, similar, fresh)
        assertEquals(l.rest.size, l.restKeys.distinct().size)
        // One that was there keeps its key when more come in.
        assertEquals(layout(again, fresh).restKeys, l.restKeys.take(1))
    }

    @Test
    fun theWordsFollowTheTimeOfDay() {
        assertEquals(PartOfDay.Night, PartOfDay.at(4))
        assertEquals(PartOfDay.Morning, PartOfDay.at(5))
        assertEquals(PartOfDay.Morning, PartOfDay.at(11))
        assertEquals(PartOfDay.Afternoon, PartOfDay.at(12))
        assertEquals(PartOfDay.Evening, PartOfDay.at(17))
        assertEquals(PartOfDay.Evening, PartOfDay.at(21))
        assertEquals(PartOfDay.Night, PartOfDay.at(22))
        assertEquals(PartOfDay.Night, PartOfDay.at(0))
    }
}
