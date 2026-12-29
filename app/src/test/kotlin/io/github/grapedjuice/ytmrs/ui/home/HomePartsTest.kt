package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.ContentFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePartsTest {
    private val art = listOf(Thumb("https://lh3.googleusercontent.com/a=w226-h226", 226, 226))
    private fun song(id: String) = Track(id, "Song $id", thumbs = art)
    private fun album(id: String) = Card("Album $id", "", art, Target.Album(id), round = false, kind = ItemKind.Album)
    private fun shelf(title: String, vararg ids: String) = Shelf(title, kind = ShelfKind.Cards(ids.map(::album)))

    private val quick = Shelf("Quick picks", kind = ShelfKind.Songs((1..12).map { song("s$it") }, 4))
    private val again = shelf("Listen again", "a1", "a2", "a3").copy(own = true)
    private val fresh = shelf("New releases", "n1")
    private val live = shelf("Live", "l1")
    private val covers = shelf("Covers", "c1")
    private val layout = HomeLayout(HomePage(emptyList(), listOf(quick, again, fresh, live, covers), null))
    private val own = Own(forgotten = (1..4).map { song("f$it") }, artists = (1..4).map { album("o$it") }, ready = true)
    private val word = { id: Int -> if (id == R.string.speed_dial) "Speed dial" else "word" }

    private fun parts(layout: HomeLayout? = this.layout, main: Boolean = true, setup: HomeSetup = HomeSetup(), own: Own = this.own, top: TopSongs = TopSongs(), loaded: Boolean = false) =
        HomeParts.of(layout, main, setup, own, top, emptyList(), loaded, word)

    @Test
    fun theAppsOwnRowsStandAmongTheFeeds() {
        assertEquals(
            listOf(HomeParts.HERO, HomeParts.DIAL, HomeParts.FORGOTTEN, "New releases", "Live", HomeParts.ARTISTS, "Covers"),
            parts().map { it.name },
        )
        // Too few to make a row of.
        assertTrue(parts(own = Own(forgotten = own.forgotten.take(3))).none { it.kind == PartKind.Forgotten })
    }

    @Test
    fun theChartsStandAfterTheFirstShelvesUnderTheirOwnName() {
        val songs = (1..5).map { song("t$it") }.withIndex().toList()
        val list = Card("Trending 20", "", art, Target.Playlist("OLAK5uy_1"), round = false, kind = ItemKind.Playlist)
        val all = parts(own = Own(), top = TopSongs(songs, list))
        assertEquals(listOf(HomeParts.HERO, HomeParts.DIAL, "New releases", "Live", HomeParts.TOP_SONGS, "Covers"), all.map { it.name })
        assertEquals("Trending 20", all.single { it.kind == PartKind.TopSongs }.title)
        // Too few for the row, or no feed to put it in.
        assertTrue(parts(top = TopSongs(songs.take(2))).none { it.kind == PartKind.TopSongs })
        assertTrue(parts(layout = null, top = TopSongs(songs)).none { it.kind == PartKind.TopSongs })
    }

    @Test
    fun aSongKeepsItsPlaceWhenAnotherIsLeftOut() {
        val songs = listOf(song("t1"), song("t2").copy(explicit = true), song("t3"))
        val top = TopSongs(songs.withIndex().toList()).by(ContentFilter(explicit = true))
        assertEquals(listOf(0 to "t1", 2 to "t3"), top.songs.map { it.index to it.value.id })
    }

    @Test
    fun theChartIsTheListOfSongs() {
        fun list(id: String) = Card(id, "", art, Target.Playlist(id), round = false, kind = ItemKind.Playlist)
        assertEquals("OLAK5uy_b", TopSongs.listOf(listOf(list("PL4fGSI1pDJn4yCNz"), list("OLAK5uy_b"), list("PLc")))?.title)
        assertNull(TopSongs.listOf(listOf(list("PLa"), album("OLAK5uy_x"))))
    }

    @Test
    fun withoutAFeedThereAreThePinsAndTheOwnRows() {
        assertEquals(listOf(HomeParts.DIAL, HomeParts.FORGOTTEN, HomeParts.ARTISTS), parts(layout = null, setup = HomeSetup(pins = listOf(album("p")))).map { it.name })
        assertEquals(emptyList<HomePart>(), parts(layout = null, own = Own(), loaded = true))
    }

    @Test
    fun hidingTheSpeedDialLeavesAMoodsSongs() {
        val setup = HomeSetup(hidden = listOf(HomeParts.DIAL to "Speed dial"))
        assertTrue(HomeParts.shown(parts(), setup).none { it.kind == PartKind.Dial })
        assertTrue(HomeParts.shown(parts(main = false), setup).any { it.kind == PartKind.Dial })
    }

    @Test
    fun aHiddenTitleHidesEveryShelfOfThatName() {
        val twice = HomeLayout(HomePage(emptyList(), listOf(quick, again, fresh, live, fresh), null))
        val all = parts(twice, own = Own())
        assertEquals(all.size, all.map { it.key }.distinct().size)
        val setup = HomeSetup(hidden = listOf("New releases" to "New releases"))
        assertEquals(listOf(HomeParts.HERO, HomeParts.DIAL, "Live"), HomeParts.shown(all, setup).map { it.name })
    }

    @Test
    fun theDialHasOneKeyOnEveryFeed() {
        assertEquals(HomeParts.DIAL to HomeParts.DIAL, parts().single { it.kind == PartKind.Dial }.let { it.key to it.name })
        assertEquals(HomeParts.DIAL to "Quick picks", parts(main = false).single { it.kind == PartKind.Dial }.let { it.key to it.name })
        // Another shelf of its title is numbered as ever, and one that is called what the dial goes by has another key.
        val all = parts(HomeLayout(HomePage(emptyList(), listOf(quick, shelf("Quick picks", "q1"), shelf(HomeParts.DIAL, "d1")), null)), main = false, own = Own())
        assertEquals(listOf(HomeParts.HERO, HomeParts.DIAL, "Quick picks\n2", "speed_dial\n2"), all.map { it.key })
    }

    @Test
    fun anOrderMadeOnHomeMovesAMoodsDial() {
        val order = listOf(HomeParts.DIAL, HomeParts.HERO, "New releases")
        for (main in listOf(true, false)) {
            assertEquals(listOf(PartKind.Dial, PartKind.Hero), HomeParts.shown(parts(main = main), HomeSetup(order = order)).map { it.kind }.take(2))
        }
    }

    @Test
    fun anOrderFromBeforeHasTheDialByItsTitle() {
        val mood = parts(main = false, own = Own())
        val old = listOf("Quick picks", HomeParts.HERO, "New releases", "Live", "Covers")
        assertEquals(listOf(HomeParts.DIAL, HomeParts.HERO, "New releases", "Live", "Covers"), HomeParts.arranged(mood, old).map { it.key })
        // With the dial's key there, the title means nothing.
        assertEquals(PartKind.Hero, HomeParts.arranged(mood, listOf("Quick picks", HomeParts.HERO, HomeParts.DIAL))[0].kind)
        // Something else is moved: the dial keeps its place, and is in the order once.
        val keys = HomeParts.arranged(mood, old).map { it.key }
        val next = HomeParts.move(keys, keys, HomeParts.orderOf(mood, old), "Live", 2)
        assertEquals(listOf(HomeParts.DIAL, HomeParts.HERO, "Live", "New releases", "Covers"), next)
        assertEquals(next, HomeParts.arranged(mood, next).map { it.key })
        assertEquals(listOf(HomeParts.HERO, HomeParts.DIAL), HomeParts.move(keys, keys, HomeParts.orderOf(mood, old), HomeParts.DIAL, 1).take(2))
    }

    private val chart = TopSongs((1..3).map { song("t$it") }.withIndex().toList())

    private fun expected(order: List<String> = emptyList(), vararg hidden: String, main: Boolean = true, dial: String? = "Quick picks", own: Own = Own(), top: TopSongs = TopSongs(), followed: List<Card> = emptyList()) =
        HomeParts.expected(HomeSetup(hidden.map { it to it }, order), main, dial, own, top, followed)

    @Test
    fun aLoadingFeedStartsWithTheBigCardsAndTheDial() {
        val usual = listOf(PartKind.Hero, PartKind.Dial)
        for (dial in listOf(null, "Quick picks")) {
            assertEquals(usual, expected(dial = dial))
            assertEquals(usual, expected(dial = dial, main = false))
        }
        // What comes after them is not drawn.
        assertEquals(usual, expected(own = own, top = chart, followed = listOf(album("x"))))
        assertEquals(usual, expected(listOf(HomeParts.HERO, HomeParts.DIAL, "New releases")))
        assertEquals(usual, expected(listOf("gone", "Quick picks"), main = false, dial = null))
    }

    @Test
    fun aLoadingFeedIsInTheListenersOrder() {
        val turned = listOf(PartKind.Dial, PartKind.Hero)
        val order = listOf(HomeParts.DIAL, HomeParts.HERO)
        assertEquals(turned, expected(order))
        assertEquals(turned, expected(order, main = false))
        assertEquals(turned, expected(order, main = false, dial = null))
        // Made on a mood's feed, before the dial had one key.
        assertEquals(turned, expected(listOf("Quick picks", HomeParts.HERO), main = false))
        // There by the title of another mood's songs, or with a shelf moved up past a dial that never was.
        assertEquals(turned, expected(listOf("Relaxing songs", HomeParts.HERO), main = false))
        assertEquals(turned, expected(listOf("New releases", HomeParts.HERO), main = false))
        // Home then has its dial where it always was; the title is no shelf of its own there.
        assertEquals(listOf(PartKind.Hero, PartKind.Dial), expected(listOf("Quick picks", HomeParts.HERO)))
        assertEquals(listOf(PartKind.Hero, PartKind.Dial), expected(listOf("Quick picks", HomeParts.HERO), dial = null))
    }

    @Test
    fun aLoadingFeedLeavesOutWhatIsHidden() {
        assertEquals(listOf(PartKind.Dial, PartKind.Shelf), expected(emptyList(), HomeParts.HERO))
        assertEquals(listOf(PartKind.Hero, PartKind.Shelf), expected(emptyList(), HomeParts.DIAL))
        assertEquals(listOf(PartKind.Shelf, PartKind.Shelf), expected(emptyList(), HomeParts.HERO, HomeParts.DIAL))
        // A mood's songs stay when Home's own dial is hidden; they go by their title.
        assertEquals(listOf(PartKind.Hero, PartKind.Dial), expected(emptyList(), HomeParts.DIAL, main = false))
        assertEquals(listOf(PartKind.Hero, PartKind.Shelf), expected(emptyList(), "Quick picks", main = false))
    }

    @Test
    fun aLoadingHomeHasRoomForWhatWasMovedUp() {
        val order = listOf("Mixed for you", HomeParts.FORGOTTEN, HomeParts.DIAL, HomeParts.HERO, "Live")
        assertEquals(listOf(PartKind.Shelf, PartKind.Dial, PartKind.Hero), expected(order))
        assertEquals(listOf(PartKind.Shelf, PartKind.Forgotten, PartKind.Dial, PartKind.Hero), expected(order, own = own))
        // Too few for the row.
        assertEquals(listOf(PartKind.Shelf, PartKind.Dial, PartKind.Hero), expected(order, own = Own(forgotten = own.forgotten.take(3))))
        // A mood has none of them.
        assertEquals(listOf(PartKind.Dial, PartKind.Hero), expected(order, main = false, own = own))
        assertEquals(listOf(PartKind.Dial, PartKind.Hero), expected(order, "Mixed for you"))
        val rows = listOf(HomeParts.TOP_SONGS, HomeParts.ARTISTS, HomeParts.FOLLOWED, HomeParts.HERO, HomeParts.DIAL)
        assertEquals(listOf(PartKind.TopSongs, PartKind.Artists, PartKind.Followed, PartKind.Hero), expected(rows, own = Own(artists = own.artists), top = chart, followed = listOf(album("x"))))
    }

    @Test
    fun aSecondShelfOfATitleIsHiddenWithTheFirst() {
        val order = listOf("Live", "Live\n2", HomeParts.HERO, HomeParts.DIAL)
        assertEquals(listOf(PartKind.Shelf, PartKind.Shelf, PartKind.Hero, PartKind.Dial), expected(order))
        assertEquals(listOf(PartKind.Hero, PartKind.Dial), expected(order, "Live"))
    }

    @Test
    fun aLoadingFeedIsNoLongerThanAScreen() {
        assertEquals(List(4) { PartKind.Shelf }, expected(List(20) { "Shelf $it" } + HomeParts.DIAL + HomeParts.HERO))
        assertEquals(listOf(PartKind.Dial, PartKind.Shelf, PartKind.Shelf, PartKind.Shelf), expected(listOf(HomeParts.DIAL) + List(20) { "Shelf $it" } + HomeParts.HERO))
    }

    @Test
    fun theBigCardsAndTheDialComeInTheOrderTheyWereExpectedIn() {
        val names = listOf(HomeParts.HERO, HomeParts.DIAL, "Quick picks", "New releases", "Live", HomeParts.FORGOTTEN)
        val orders = names.flatMap { a -> names.flatMap { b -> names.map { c -> listOf(a, b, c).distinct() } } }.distinct() + listOf(emptyList(), names, names.dropLast(1).reversed())
        val hides = listOf(emptyList(), listOf(HomeParts.HERO), listOf(HomeParts.DIAL), listOf("Quick picks"), listOf("Live"))
        val two = setOf(PartKind.Hero, PartKind.Dial)
        for (order in orders) for (hidden in hides) for (main in listOf(true, false)) {
            val setup = HomeSetup(hidden.map { it to it }, order)
            val rows = if (main) own else Own()
            val page = HomeParts.shown(parts(main = main, setup = setup, own = rows), setup).map { it.kind }.filter { it in two }
            val before = HomeParts.expected(setup, main, "Quick picks", rows, TopSongs(), emptyList()).filter { it in two }
            assertEquals("$order without $hidden, main $main", page, before)
        }
    }

    @Test
    fun whatWasMovedStandsInItsOrderAndTheRestStays() {
        assertEquals(listOf("a", "b", "c"), HomeParts.arrange(listOf("a", "b", "c"), emptyList()))
        assertEquals(listOf("c", "new", "a", "b"), HomeParts.arrange(listOf("a", "new", "b", "c"), listOf("c", "gone", "a", "b")))
        // An order that names one twice.
        assertEquals(listOf("b", "a"), HomeParts.arrange(listOf("a", "b"), listOf("b", "b", "a")))
    }

    @Test
    fun movingGoesPastWhatIsShown() {
        val keys = listOf("a", "hidden", "b", "c")
        val shown = listOf("a", "b", "c")
        // Up past "a", not only past the hidden one.
        val up = HomeParts.move(keys, shown, emptyList(), "b", 0)
        assertEquals(listOf("b", "a", "hidden", "c"), up)
        assertEquals(listOf("a", "hidden", "c", "b"), HomeParts.move(keys, shown, emptyList(), "b", 2))
        // The ends stay where they are.
        assertEquals(up, HomeParts.move(keys, listOf("b", "a", "c"), up, "b", -1))
        assertEquals(up, HomeParts.move(keys, listOf("b", "a", "c"), up, "c", 3))
        // Put down where it was, or gone meanwhile.
        assertEquals(up, HomeParts.move(keys, shown, up, "b", 1))
        assertEquals(up, HomeParts.move(keys, shown, up, "gone", 1))
    }

    @Test
    fun aRowCanGoSeveralPlacesAtOnce() {
        val keys = listOf("a", "b", "c", "hidden", "d")
        val shown = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "hidden", "d", "a"), HomeParts.move(keys, shown, emptyList(), "a", 3))
        assertEquals(listOf("b", "c", "a", "hidden", "d"), HomeParts.move(keys, shown, emptyList(), "a", 2))
        assertEquals(listOf("d", "a", "b", "c", "hidden"), HomeParts.move(keys, shown, emptyList(), "d", 0))
    }

    @Test
    fun everyRowHasACoverToGoBy() {
        val all = parts(top = TopSongs((1..3).map { song("t$it") }.withIndex().toList()))
        assertTrue(all.all { it.art == art })
    }

    @Test
    fun aSectionNotThereTodayKeepsItsPlace() {
        val order = listOf("a", "away", "b")
        assertEquals(listOf("b", "a", "away"), HomeParts.move(listOf("a", "b"), listOf("a", "b"), order, "b", 0))
        assertEquals(listOf("away", "b", "a"), HomeParts.move(listOf("a", "b"), listOf("a", "b"), listOf("away", "a", "b"), "a", 1))
    }

    @Test
    fun pinsComeFirstOnTheDialAndOnce() {
        val pins = listOf(album("p1"), song("s2").asCard())
        val tiles = DialPins.tiles(pins, layout.dial)
        assertEquals(8, tiles.size)
        assertEquals(pins, tiles.take(2))
        assertEquals(1, tiles.count { it.target == Target.Song(song("s2")) })
        assertEquals(listOf(pins[1]), DialPins.toggle(pins, album("p1").copy(title = "Renamed")))
        assertEquals(pins + album("p3"), DialPins.toggle(pins, album("p3")))
        val full = (1..DialPins.MAX).map { album("p$it") }
        assertNull(DialPins.toggle(full, album("one more")))
        assertEquals(DialPins.MAX - 1, DialPins.toggle(full, album("p1"))?.size)
    }

    @Test
    fun theSetupIsReadAsItWasWritten() {
        val pins = listOf(
            song("s1").copy(artists = listOf(Link("Someone", "UC1"))).asCard(),
            album("MPRE1").copy(detail = "Someone"),
            Card("Mix", "", art, Target.Playlist("PL1"), round = false, kind = ItemKind.Playlist),
            Card("Someone", "", art, Target.Artist("UC1"), round = true, kind = ItemKind.Artist),
        )
        // The line under a card is kept once.
        assertEquals(pins.map { it.copy(subtitle = it.detail) }, HomeJson.readPins(HomeJson.writePins(pins)))
        val hidden = listOf("New releases" to "New releases", HomeParts.DIAL to "Speed dial")
        assertEquals(hidden, HomeJson.readHidden(HomeJson.writeHidden(hidden)))
        assertEquals(listOf("a", "b\n2"), HomeJson.readOrder(HomeJson.writeOrder(listOf("a", "b\n2"))))
        for (broken in listOf(null, "", "{", "{}", "[1,{}]")) {
            assertEquals(emptyList<Card>(), HomeJson.readPins(broken))
            assertEquals(emptyList<Pair<String, String>>(), HomeJson.readHidden(broken))
        }
    }
}
