package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** What the results show: the tab, and what it found ([results] is null on YT Music, whose results are the model's own). [offered] while signed in. */
internal data class SearchTab(val offered: Boolean, val scope: SearchScope, val results: Load<SearchResults>?)

/** The tab that shows when [picked] was: the library and the uploads are there only while [signedIn]. */
internal fun tabShown(picked: SearchScope, signedIn: Boolean): SearchScope = if (signedIn) picked else SearchScope.Everywhere

/** Whether [text] in the Search field is still to be searched for: the spaces around it don't make other words of it. */
internal fun toSearch(text: String, searched: String?): Boolean = text.isNotBlank() && text.trim() != searched

/** The chip a search for [query] starts at: the [picked] one when those words are [searched] already, All for any others. */
internal fun filterFor(query: String, searched: String?, picked: SearchFilter): SearchFilter = if (query == searched) picked else SearchFilter.All

/** Whether Back goes to All before it clears the search: from one kind of YT Music's results, while they show. */
internal fun backToAll(text: String, searched: String?, tab: SearchScope, filter: SearchFilter): Boolean =
    searched != null && text.isNotEmpty() && !toSearch(text, searched) && tab == SearchScope.Everywhere && filter != SearchFilter.All

/**
 * Where a search looks: all of YouTube Music, or the account's library or uploads. Those two are asked
 * ([ask]) once their tab is picked, and what they found is kept until another search. [message] says why
 * one failed. Everything here runs on [scope]'s one thread.
 */
internal class SearchTabs(
    private val scope: CoroutineScope,
    private val account: StateFlow<AccountState>,
    private val ask: suspend (String, SearchScope) -> SearchResults,
    private val message: (Exception) -> Int,
) {
    private var query: String? = null
    private var picked = SearchScope.Everywhere
    private val found = HashMap<SearchScope, Load<SearchResults>>()
    private val jobs = HashMap<SearchScope, Job>()

    private val _shown = MutableStateFlow(SearchTab(offered = false, SearchScope.Everywhere, null))
    val shown: StateFlow<SearchTab> = _shown.asStateFlow()

    /** Read from the account each time: it can have changed just before the collector below hears of it. */
    private val signedIn: Boolean get() = account.value is AccountState.SignedIn

    init {
        scope.launch {
            account.collect {
                if (it == AccountState.SignedOut) {
                    picked = SearchScope.Everywhere
                    drop()
                }
                publish()
            }
        }
    }

    /**
     * A search is made: what was found goes. Another query starts at YT Music; the same one again keeps
     * its tab, which is asked for again.
     */
    fun start(query: String) {
        if (query != this.query) picked = SearchScope.Everywhere
        this.query = query
        drop()
        retry()
    }

    /** Shows [tab], which is asked for unless it has its answer or that is on its way. */
    fun pick(tab: SearchScope) {
        if (tab != SearchScope.Everywhere && (query == null || !signedIn)) return
        picked = tab
        val now = found[tab]
        if (now == null || now is Load.Failed) retry() else publish()
    }

    /** The shown tab again. */
    fun retry() {
        val tab = tabShown(picked, signedIn)
        if (tab == SearchScope.Everywhere) publish() else load(tab)
    }

    /** The search is cleared, or someone else signed in: nothing is left of it. */
    fun clear() {
        query = null
        picked = SearchScope.Everywhere
        drop()
        publish()
    }

    private fun load(tab: SearchScope) {
        val q = query ?: return
        jobs.remove(tab)?.cancel()
        found[tab] = Load.Loading
        publish()
        // Started once it is noted: it can be done by the time it has started.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val answer = try {
                Load.Ready(ask(q, tab))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(message(e))
            }
            // A late answer, to an earlier search or an earlier try, is nobody's.
            if (query != q || jobs[tab] !== coroutineContext.job) return@launch
            found[tab] = answer
            publish()
        }
        jobs[tab] = job
        job.start()
    }

    /** What was found goes, and what is on its way with it. */
    private fun drop() {
        val going = jobs.values.toList()
        jobs.clear()
        found.clear()
        going.forEach { it.cancel() }
    }

    private fun publish() {
        val tab = tabShown(picked, signedIn)
        _shown.value = SearchTab(signedIn, tab, found[tab])
    }
}
