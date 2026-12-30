package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SearchTabsTest {
    private val someone = AccountState.SignedIn(null, null, emptyList())
    private val account = MutableStateFlow<AccountState>(someone)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    /** What was asked for, and the answers waited for, in that order. An answer comes even after its request was cancelled. */
    private val asked = ArrayList<String>()
    private val answers = ArrayList<CompletableDeferred<SearchResults>>()
    private val tabs = SearchTabs(
        scope, account,
        ask = { q, tab ->
            asked += "$q $tab"
            val answer = CompletableDeferred<SearchResults>().also { answers += it }
            withContext(NonCancellable) { answer.await() }
        },
        message = { 7 },
    )

    @After
    fun stop() = scope.cancel()

    private fun found(q: String, tab: SearchScope) = SearchResults(q, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), scope = tab)

    /** Answers request [i], which was for [q] in [tab]. */
    private fun answer(i: Int, q: String, tab: SearchScope) = found(q, tab).also { answers[i].complete(it) }

    private val now: SearchTab get() = tabs.shown.value

    @Test
    fun theLibraryAndUploadsAreForTheSignedIn() {
        for (s in SearchScope.entries) {
            assertEquals(s, tabShown(s, signedIn = true))
            assertEquals(SearchScope.Everywhere, tabShown(s, signedIn = false))
        }
    }

    @Test
    fun theSpacesAroundWhatWasSearchedAreNotTyping() {
        assertFalse(toSearch("tide", "tide"))
        assertFalse(toSearch(" tide  ", "tide"))
        assertTrue(toSearch("tides", "tide"))
        assertTrue(toSearch("tide", null))
        assertFalse(toSearch("  ", "tide"))
    }

    @Test
    fun otherWordsStartAtAllAndTheSameOnesKeepTheirChip() {
        assertEquals(SearchFilter.Songs, filterFor("tide", "tide", SearchFilter.Songs))
        assertEquals(SearchFilter.All, filterFor("ferry", "tide", SearchFilter.Songs))
        // Nothing is searched any more once the results are cleared.
        assertEquals(SearchFilter.All, filterFor("tide", null, SearchFilter.Songs))
    }

    @Test
    fun backGoesToAllFromTheKindThatShows() {
        fun back(text: String = "tide", searched: String? = "tide", tab: SearchScope = SearchScope.Everywhere, filter: SearchFilter = SearchFilter.Songs) =
            backToAll(text, searched, tab, filter)
        assertTrue(back())
        assertTrue(back(text = "tide "))
        assertFalse(back(filter = SearchFilter.All))
        assertFalse(back(searched = null))
        // The library has no kinds, and suggestions or the emptied field's page show in place of the results.
        assertFalse(back(tab = SearchScope.Library))
        assertFalse(back(text = "tides"))
        assertFalse(back(text = ""))
    }

    @Test
    fun nothingIsAskedForUntilItsTabIsPicked() {
        tabs.start("tide")
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        assertEquals(emptyList<String>(), asked)
        tabs.pick(SearchScope.Library)
        assertEquals(listOf("tide Library"), asked)
        assertEquals(SearchTab(true, SearchScope.Library, Load.Loading), now)
        val r = answer(0, "tide", SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Library, Load.Ready(r)), now)
    }

    @Test
    fun eachTabIsAskedOnceForASearch() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        // Picked while it is on its way, and left before it is here.
        tabs.pick(SearchScope.Library)
        tabs.pick(SearchScope.Uploads)
        val library = answer(0, "tide", SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Uploads, Load.Loading), now)
        val uploads = answer(1, "tide", SearchScope.Uploads)
        tabs.pick(SearchScope.Library)
        assertEquals(Load.Ready(library), now.results)
        tabs.pick(SearchScope.Everywhere)
        assertNull(now.results)
        tabs.pick(SearchScope.Uploads)
        assertEquals(Load.Ready(uploads), now.results)
        assertEquals(listOf("tide Library", "tide Uploads"), asked)
    }

    @Test
    fun anotherSearchStartsAtYtMusic() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        answer(0, "tide", SearchScope.Library)
        tabs.start("ferry")
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        tabs.pick(SearchScope.Library)
        assertEquals(listOf("tide Library", "ferry Library"), asked)
        assertEquals(Load.Loading, now.results)
    }

    @Test
    fun theSameSearchAgainKeepsItsTabAndAsksAgain() {
        tabs.start("tide")
        tabs.pick(SearchScope.Uploads)
        answer(0, "tide", SearchScope.Uploads)
        tabs.start("tide")
        assertEquals(SearchTab(true, SearchScope.Uploads, Load.Loading), now)
        assertEquals(listOf("tide Uploads", "tide Uploads"), asked)
        val again = answer(1, "tide", SearchScope.Uploads)
        assertEquals(Load.Ready(again), now.results)
    }

    @Test
    fun aSearchMadeBeforeTheAccountIsKnownHasItsTabs() {
        account.value = AccountState.Loading
        tabs.start("tide")
        assertEquals(SearchTab(false, SearchScope.Everywhere, null), now)
        account.value = someone
        tabs.start("tide")
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        assertEquals(emptyList<String>(), asked)
        tabs.pick(SearchScope.Library)
        assertEquals(listOf("tide Library"), asked)
        val r = answer(0, "tide", SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Library, Load.Ready(r)), now)
    }

    @Test
    fun aTabPickedBeforeTheSearchIsMadeAgainStays() {
        account.value = AccountState.Loading
        tabs.start("tide")
        account.value = someone
        tabs.pick(SearchScope.Uploads)
        tabs.start("tide")
        assertEquals(SearchTab(true, SearchScope.Uploads, Load.Loading), now)
        val r = answer(asked.lastIndex, "tide", SearchScope.Uploads)
        assertEquals(Load.Ready(r), now.results)
    }

    @Test
    fun aLateAnswerOfAnEarlierSearchNeverShows() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        tabs.start("ferry")
        tabs.pick(SearchScope.Library)
        answer(0, "tide", SearchScope.Library)
        assertEquals(Load.Loading, now.results)
        val r = answer(1, "ferry", SearchScope.Library)
        assertEquals(Load.Ready(r), now.results)
    }

    @Test
    fun aLateAnswerOfAnEarlierTryNeverShows() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        tabs.start("tide")
        answers[0].completeExceptionally(IOException())
        assertEquals(Load.Loading, now.results)
        val r = answer(1, "tide", SearchScope.Library)
        assertEquals(Load.Ready(r), now.results)
    }

    @Test
    fun aLateAnswerOfAClearedSearchNeverShows() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        tabs.clear()
        answer(0, "tide", SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        // The same words are a new search by then.
        tabs.start("tide")
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        tabs.pick(SearchScope.Library)
        assertEquals(Load.Loading, now.results)
        assertEquals(2, asked.size)
    }

    @Test
    fun signedOutThereIsOnlyYtMusic() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        account.value = AccountState.SignedOut
        assertEquals(SearchTab(false, SearchScope.Everywhere, null), now)
        answer(0, "tide", SearchScope.Library)
        // Someone else's library does not have what the former account's had.
        account.value = someone
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        tabs.pick(SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Library, Load.Loading), now)
        assertEquals(2, asked.size)
    }

    @Test
    fun moreAboutTheAccountChangesNothing() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        val r = answer(0, "tide", SearchScope.Library)
        account.value = someone.copy(pageId = "page")
        assertEquals(SearchTab(true, SearchScope.Library, Load.Ready(r)), now)
    }

    @Test
    fun aTabThatIsNotOfferedCantBePicked() {
        tabs.start("tide")
        for (state in listOf(AccountState.Loading, AccountState.SignedOut)) {
            account.value = state
            assertFalse(now.offered)
            tabs.pick(SearchScope.Library)
            assertEquals(SearchTab(false, SearchScope.Everywhere, null), now)
        }
        // Not kept for later either.
        account.value = someone
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun withoutASearchThereIsNothingToPick() {
        tabs.pick(SearchScope.Library)
        assertEquals(SearchTab(true, SearchScope.Everywhere, null), now)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aFailureSaysWhyAndCanBeTriedAgain() {
        tabs.start("tide")
        tabs.pick(SearchScope.Library)
        answers[0].completeExceptionally(IOException())
        assertEquals(Load.Failed(7), now.results)
        tabs.retry()
        assertEquals(Load.Loading, now.results)
        answers[1].completeExceptionally(IOException())
        // Coming back to it tries again too.
        tabs.pick(SearchScope.Everywhere)
        tabs.pick(SearchScope.Library)
        assertEquals(3, asked.size)
        val r = answer(2, "tide", SearchScope.Library)
        assertEquals(Load.Ready(r), now.results)
    }

    @Test
    fun anAnswerThatIsThereAtOnceShows() {
        val r = found("tide", SearchScope.Library)
        val quick = SearchTabs(scope, account, ask = { _, _ -> r }, message = { 7 })
        quick.start("tide")
        quick.pick(SearchScope.Library)
        assertEquals(Load.Ready(r), quick.shown.value.results)
        assertTrue(quick.shown.value.offered)
    }
}
