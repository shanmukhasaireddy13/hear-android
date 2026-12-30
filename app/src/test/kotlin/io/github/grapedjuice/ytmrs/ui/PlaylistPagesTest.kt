package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.CardPage
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class PlaylistPagesTest {
    private fun page(token: String?, vararg ids: String) = CardPage(ids.map { Card("Playlist $it", "", emptyList(), Target.Playlist(it), round = false) }, token)

    /** What is asked for, by its token; the first pages are "own" and "listeners". One that is not here fails with [failure]. */
    private val answers = HashMap<String, CardPage>()
    private val asked = ArrayList<String>()
    private var failure: (String) -> Exception = { IOException(it) }

    private fun answer(at: String): CardPage {
        asked += at
        return answers[at] ?: throw failure(at)
    }

    private val pages = PlaylistPages(
        page = {
            answer(
                when (it) {
                    InnerTube.Filter.Playlists -> "own"
                    InnerTube.Filter.Community -> "listeners"
                    else -> error("No other kind is asked for")
                },
            )
        },
        more = { answer(it) },
    )

    private val List<Card>.ids: List<String> get() = map { (it.target as Target.Playlist).id }

    /** The whole list, page by page. */
    private suspend fun all(): List<List<String>> = buildList {
        val first = pages.first()
        add(first.items.ids)
        var token = first.token
        while (token != null) {
            val (cards, next) = pages.next(token)
            add(cards.ids)
            token = next
        }
    }

    /** The error [what] ends in. */
    private suspend fun failureOf(what: suspend () -> Unit): Exception {
        try {
            what()
        } catch (e: Exception) {
            return e
        }
        throw AssertionError("It did not fail")
    }

    @Test
    fun youTubeMusicsOwnComeFirst() = runBlocking<Unit> {
        answers["own"] = page("o2", "a", "b")
        answers["o2"] = page(null, "c")
        answers["listeners"] = page("l2", "d")
        answers["l2"] = page(null, "e")
        assertEquals(listOf(listOf("a", "b"), listOf("c"), listOf("d"), listOf("e")), all())
        assertEquals(listOf("own", "o2", "listeners", "l2"), asked)
    }

    @Test
    fun eachPlaylistIsThereOnce() = runBlocking<Unit> {
        answers["own"] = page("o2", "a", "b", "a")
        answers["o2"] = page(null, "b", "c")
        answers["listeners"] = page("l2", "c", "d")
        answers["l2"] = page(null, "a", "d", "e")
        assertEquals(listOf(listOf("a", "b"), listOf("c"), listOf("d"), listOf("e")), all())
        // Loaded again, all of them are there again.
        assertEquals(listOf("a", "b"), pages.first().items.ids)
    }

    @Test
    fun aPageWithNothingNewIsPassedOver() = runBlocking<Unit> {
        answers["own"] = page("o2", "a")
        answers["o2"] = page("o3", "a")
        answers["o3"] = page(null)
        answers["listeners"] = page("l2", "a")
        answers["l2"] = page(null, "b")
        assertEquals(listOf(listOf("a"), listOf("b")), all())
        assertEquals(listOf("own", "o2", "o3", "listeners", "l2"), asked)
    }

    @Test
    fun withoutOwnOnesTheListIsTheListeners() = runBlocking<Unit> {
        answers["own"] = page(null)
        answers["listeners"] = page(null, "a")
        val first = pages.first()
        assertEquals(listOf("a"), first.items.ids)
        assertNull(first.token)
    }

    @Test
    fun nothingAnywhereIsAnEmptyList() = runBlocking<Unit> {
        answers["own"] = page(null)
        answers["listeners"] = page(null)
        val first = pages.first()
        assertEquals(emptyList<Card>(), first.items)
        assertNull(first.token)
    }

    @Test
    fun ownOnesThatFailLeaveTheListeners() = runBlocking<Unit> {
        answers["listeners"] = page("l2", "a")
        answers["l2"] = page(null, "b")
        assertEquals(listOf(listOf("a"), listOf("b")), all())
        assertEquals(listOf("own", "listeners", "l2"), asked)
    }

    @Test
    fun whenBothFailTheFirstSaysWhy() = runBlocking<Unit> {
        assertEquals("own", failureOf { pages.first() }.message)
        assertEquals(listOf("own", "listeners"), asked)
    }

    @Test
    fun withoutOwnOnesAFailureOfTheListenersIsTheLists() = runBlocking<Unit> {
        answers["own"] = page(null)
        assertEquals("listeners", failureOf { pages.first() }.message)
    }

    @Test
    fun theListenersCanBeAskedForAgain() = runBlocking<Unit> {
        answers["own"] = page(null, "a")
        val token = pages.first().token
        assertNotNull(token)
        assertEquals("listeners", failureOf { pages.next(token!!) }.message)
        answers["listeners"] = page(null, "a", "b")
        val (cards, next) = pages.next(token!!)
        assertEquals(listOf("b"), cards.ids)
        assertNull(next)
    }

    @Test
    fun aPageThatFailedLosesNothing() = runBlocking<Unit> {
        answers["own"] = page("o2", "a")
        answers["o2"] = page("o3", "a")
        val token = pages.first().token!!
        // The one after a page with nothing new.
        assertEquals("o3", failureOf { pages.next(token) }.message)
        answers["o3"] = page(null, "b")
        assertEquals(listOf("b"), pages.next(token).first.ids)
    }

    @Test
    fun aTokenThatLeadsBackToItsPageIsTheEnd() = runBlocking<Unit> {
        answers["own"] = page("o2", "a")
        answers["o2"] = page("o2", "b")
        answers["listeners"] = page("l2", "c")
        answers["l2"] = page("l2", "d")
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c"), listOf("d")), all())
        assertEquals(listOf("own", "o2", "listeners", "l2"), asked)
    }

    @Test
    fun pagesThatLeadToEachOtherEnd() = runBlocking<Unit> {
        answers["own"] = page("o2", "a")
        answers["o2"] = page("o3", "a")
        answers["o3"] = page("o2", "a")
        answers["listeners"] = page("l2", "a")
        answers["l2"] = page("l3")
        answers["l3"] = page("l2")
        assertEquals(listOf(listOf("a"), emptyList()), all())
        assertEquals(listOf("own", "o2", "o3", "listeners", "l2", "l3"), asked)
    }

    @Test
    fun theListenersAnswerIsOnlyGoodForPlaylists() = runBlocking<Unit> {
        fun and(p: CardPage) = p.copy(cards = p.cards + Card("Someone", "", emptyList(), Target.Artist("UC1"), round = true))
        answers["own"] = page(null, "a")
        answers["listeners"] = and(page("l2", "b"))
        answers["l2"] = and(page(null, "c"))
        // A cast in [ids] fails for any other kind.
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), all())
    }

    @Test
    fun beingCancelledIsNoFailure() = runBlocking<Unit> {
        val cancelled = CancellationException("cancelled")
        failure = { cancelled }
        assertSame(cancelled, failureOf { pages.first() })
        // The listeners' are not asked for in its place.
        assertEquals(listOf("own"), asked)
        failure = { if (it == "own") IOException(it) else cancelled }
        assertSame(cancelled, failureOf { pages.first() })
    }
}
