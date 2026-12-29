package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.ui.Load
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HomePagingTest {
    private fun shelf(title: String) = Shelf(title, kind = ShelfKind.Cards(listOf(Card(title, "", emptyList(), Target.Album(title), round = false))))
    private fun page(token: String?, vararg titles: String) = HomePage(emptyList(), titles.map(::shelf), token)

    /** Lets everything that can go on do so. */
    private suspend fun settle() = repeat(60) { yield() }

    /** A feed whose first page is [start] and whose other pages are by their token; [asked] is what it was asked for. */
    private inner class Feed(scope: CoroutineScope, var start: HomePage, val pages: MutableMap<String, HomePage>) {
        val asked = ArrayList<String>()
        var fails: Exception? = null
        val said = ArrayList<Int>()
        val paging = HomePaging(
            scope,
            first = { p -> asked += "first $p"; fails?.let { throw it }; start },
            next = { t -> asked += t; fails?.let { throw it }; pages.getValue(t) },
            message = { 7 },
            failed = { said += it },
        )
        val now: HomePage get() = (paging.page.value as Load.Ready).value
        val titles: List<String> get() = now.shelves.map { it.title }
    }

    @Test
    fun startsWithAFewScreensAndGoesOnWhenAsked() = runBlocking<Unit> {
        val f = Feed(this, page("1", "a", "b", "c"), mutableMapOf("1" to page("2", "d", "e", "f"), "2" to page("3", "g", "h", "i"), "3" to page("4", "j"), "4" to page(null, "k")))
        f.paging.load()
        settle()
        assertEquals(listOf("first null", "1", "2"), f.asked)
        assertEquals(9, f.titles.size)
        assertEquals(HomeMore.Idle, f.paging.more.value)
        f.paging.more()
        assertEquals(HomeMore.Idle, f.paging.more.value)
        settle()
        assertEquals("j", f.titles.last())
        f.paging.more()
        settle()
        assertEquals("k", f.titles.last())
        // The end: nothing more is asked for.
        assertNull(f.now.continuation)
        f.paging.more()
        settle()
        assertEquals(listOf("first null", "1", "2", "3", "4"), f.asked)
    }

    @Test
    fun aShelfThatIsThereIsNotPutThereTwice() = runBlocking<Unit> {
        val f = Feed(this, page("1", "a", "b", "c", "d", "e", "f", "g", "h"), mutableMapOf("1" to page("2", "a", "b"), "2" to page("3", "h", "i", "i")))
        f.paging.load()
        settle()
        f.paging.more()
        settle()
        // The page with nothing new is passed over in the same go.
        assertEquals(listOf("first null", "1", "2"), f.asked)
        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g", "h", "i"), f.titles)
        assertEquals("3", f.now.continuation)
    }

    @Test
    fun pagesThatBringNothingEndTheFeed() = runBlocking<Unit> {
        val start = page("1", "a", "b", "c", "d", "e", "f", "g", "h")
        val f = Feed(this, start, mutableMapOf("1" to page("2"), "2" to page("3"), "3" to page("4", "a"), "4" to page("5", "z")))
        f.paging.load()
        settle()
        f.paging.more()
        settle()
        assertEquals(listOf("first null", "1", "2", "3"), f.asked)
        assertNull(f.now.continuation)
        // The same token again would never end.
        assertNull(start.followedBy(page("1", "y")).continuation)
        assertEquals("y", start.followedBy(page("1", "y")).shelves.last().title)
    }

    @Test
    fun aFailureKeepsTheFeedAndCanBeTriedAgain() = runBlocking<Unit> {
        val f = Feed(this, page("1", "a", "b", "c", "d", "e", "f", "g", "h"), mutableMapOf("1" to page(null, "i")))
        f.paging.load()
        settle()
        f.fails = IOException()
        f.paging.more()
        settle()
        assertEquals(HomeMore.Failed, f.paging.more.value)
        assertEquals(8, f.titles.size)
        f.fails = null
        f.paging.more()
        settle()
        assertEquals(HomeMore.Idle, f.paging.more.value)
        assertEquals("i", f.titles.last())
    }

    @Test
    fun aFeedThatDoesNotStartSaysWhy() = runBlocking<Unit> {
        val f = Feed(this, page(null, "a"), mutableMapOf())
        f.fails = IOException()
        f.paging.load()
        settle()
        assertEquals(Load.Failed(7), f.paging.page.value)
        f.fails = null
        f.paging.load()
        settle()
        assertEquals(listOf("a"), f.titles)
        // Home loaded again and failing keeps what is there; a mood does not show Home in its place.
        f.fails = IOException()
        f.paging.load()
        settle()
        assertEquals(listOf("a"), f.titles)
        f.paging.load("mood")
        settle()
        assertEquals(Load.Failed(7), f.paging.page.value)
    }

    @Test
    fun anotherFeedStopsTheOneThatWasLoading() = runBlocking<Unit> {
        val held = CompletableDeferred<HomePage>()
        val paging = HomePaging(this, first = { p -> if (p == null) held.await() else page(null, "mood") }, next = { error("not asked for") }, message = { 7 })
        paging.load()
        settle()
        assertEquals(Load.Loading, paging.page.value)
        paging.load("mood")
        settle()
        held.complete(page(null, "home"))
        settle()
        assertEquals(listOf("mood"), (paging.page.value as Load.Ready).value.shelves.map { it.title })
        paging.clear()
        assertTrue(paging.page.value is Load.Loading)
    }

    @Test
    fun whoseFeedItIsIsKnownBeforeItLoads() = runBlocking<Unit> {
        val f = Feed(this, page(null, "a"), mutableMapOf())
        f.paging.load()
        settle()
        val seen = ArrayList<String?>()
        val watch = launch(Dispatchers.Unconfined) { f.paging.page.collect { if (it is Load.Loading) seen += f.paging.params.value } }
        f.paging.load("mood")
        assertEquals(listOf<String?>("mood"), seen)
        settle()
        f.paging.clear()
        assertEquals(listOf("mood", null), seen)
        watch.cancel()
    }

    @Test
    fun aRefreshKeepsTheRowsUntilAllOfTheNewOnesAreThere() = runBlocking<Unit> {
        val f = Feed(this, page("1", "a", "b"), mutableMapOf("1" to page(null, "c")))
        f.paging.load()
        settle()
        val seen = ArrayList<List<String>>()
        val watch = launch { f.paging.page.collect { p -> seen += (p as Load.Ready).value.shelves.map { it.title } } }
        settle()
        f.start = page("x", "k", "l")
        f.pages["x"] = page("y", "m")
        f.pages["y"] = page(null, "n")
        assertTrue(f.paging.refresh())
        // A second pull meanwhile is the same one.
        assertTrue(f.paging.refresh())
        assertTrue(f.paging.refreshing.value)
        assertEquals(listOf("a", "b", "c"), f.titles)
        settle()
        assertEquals(listOf(listOf("a", "b", "c"), listOf("k", "l", "m", "n")), seen)
        assertEquals(false, f.paging.refreshing.value)
        assertEquals(listOf("first null", "1", "first null", "x", "y"), f.asked)
        // The same feed, refreshed once.
        assertEquals(HomeArrival(feed = 1, refreshes = 1), f.paging.arrival.value)
        watch.cancel()
    }

    @Test
    fun aRefreshThatFailsLeavesTheFeedAndSaysWhy() = runBlocking<Unit> {
        val f = Feed(this, page("1", "a", "b", "c", "d", "e", "f", "g", "h"), mutableMapOf("1" to page(null, "i")))
        f.paging.load()
        settle()
        f.fails = IOException()
        f.paging.refresh()
        settle()
        assertEquals(8, f.titles.size)
        assertEquals(listOf(7), f.said)
        assertEquals(false, f.paging.refreshing.value)
        assertEquals(HomeArrival(feed = 1), f.paging.arrival.value)
        // What comes after it can still be loaded.
        f.fails = null
        f.paging.more()
        settle()
        assertEquals("i", f.titles.last())
    }

    @Test
    fun aRefreshAsksForTheMoodThatShows() = runBlocking<Unit> {
        val f = Feed(this, page(null, "a"), mutableMapOf())
        f.paging.load("mood")
        // Nothing to refresh yet.
        assertEquals(false, f.paging.refresh())
        settle()
        f.paging.refresh()
        settle()
        assertEquals(listOf("first mood", "first mood"), f.asked)
        // One that never came is loaded, with its own shape in its place.
        f.fails = IOException()
        f.paging.load("other")
        settle()
        f.fails = null
        assertEquals(false, f.paging.refresh())
        settle()
        assertEquals("first other", f.asked.last())
        assertEquals(listOf("a"), f.titles)
    }

    @Test
    fun anotherFeedStopsARefresh() = runBlocking<Unit> {
        val held = CompletableDeferred<HomePage>()
        var times = 0
        val paging = HomePaging(this, first = { p -> if (p == null && times++ > 0) held.await() else page(null, p ?: "home") }, next = { error("not asked for") }, message = { 7 })
        paging.load()
        settle()
        assertTrue(paging.refresh())
        settle()
        paging.load("mood")
        assertEquals(false, paging.refreshing.value)
        held.complete(page(null, "new home"))
        settle()
        assertEquals(listOf("mood"), (paging.page.value as Load.Ready).value.shelves.map { it.title })
    }

    @Test
    fun theMoreOfTheOldFeedDoesNotComeAfterTheNewOne() = runBlocking<Unit> {
        val held = CompletableDeferred<HomePage>()
        val old = page("1", "a", "b", "c", "d", "e", "f", "g", "h")
        val new = page(null, "z")
        var times = 0
        val paging = HomePaging(this, first = { if (times++ == 0) old else new }, next = { held.await() }, message = { 7 })
        paging.load()
        settle()
        paging.more()
        settle()
        assertEquals(HomeMore.Busy, paging.more.value)
        paging.refresh()
        settle()
        held.complete(page(null, "i"))
        settle()
        assertEquals(listOf("z"), (paging.page.value as Load.Ready).value.shelves.map { it.title })
        assertEquals(HomeMore.Idle, paging.more.value)
    }
}
