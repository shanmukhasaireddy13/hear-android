package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.ui.Load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the end of Home's feed is doing: nothing, loading more shelves, or they did not come. */
enum class HomeMore { Idle, Busy, Failed }

/** Which feed [HomePaging] has: how many were loaded by now, and how many times one was refreshed. */
internal data class HomeArrival(val feed: Int = 0, val refreshes: Int = 0)

/** The first screens: this many shelves before the feed waits to be scrolled. */
private const val FIRST_SHELVES = 8

/** Pages asked for in one go at most, when they bring few shelves or none. */
private const val PAGES_AT_ONCE = 3

/**
 * Home's feed, a page at a time: [load] gets its start, [more] what comes after it, and [refresh]
 * its start again. [first] and [next] ask YouTube Music, and [message] says why that failed;
 * [failed] hears that of a refresh, which the feed itself doesn't show. Everything here runs on
 * [scope]'s one thread.
 */
internal class HomePaging(
    private val scope: CoroutineScope,
    private val first: suspend (String?) -> HomePage,
    private val next: suspend (String) -> HomePage,
    private val message: (Exception) -> Int,
    private val failed: (Int) -> Unit = {},
) {
    private val _page = MutableStateFlow<Load<HomePage>>(Load.Loading)
    val page: StateFlow<Load<HomePage>> = _page.asStateFlow()

    private val _more = MutableStateFlow(HomeMore.Idle)
    val more: StateFlow<HomeMore> = _more.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Changes just before [page] does. */
    private val _arrival = MutableStateFlow(HomeArrival())
    val arrival: StateFlow<HomeArrival> = _arrival.asStateFlow()

    /** The mood chip whose feed [page] is or will be, or null for Home. Known before that loads. */
    private val _params = MutableStateFlow<String?>(null)
    val params: StateFlow<String?> = _params.asStateFlow()

    private var job: Job? = null
    private var refreshJob: Job? = null

    /** Nothing is left of the feed (someone else signed in): it shows as loading until [load]. */
    fun clear() {
        stop()
        _params.value = null
        _page.value = Load.Loading
    }

    /**
     * Home, or with [params] one of its mood chips' feeds, and as many pages as make it a few
     * screens long. Home loaded again stays as it is until the new one is there.
     */
    fun load(params: String? = null) {
        stop()
        _params.value = params
        if (_page.value !is Load.Ready || params != null) _page.value = Load.Loading
        job = scope.launch {
            try {
                val start = first(params)
                _arrival.value = _arrival.value.let { it.copy(feed = it.feed + 1) }
                _page.value = Load.Ready(start)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_page.value !is Load.Ready) _page.value = Load.Failed(message(e))
                return@launch
            }
            follow(FIRST_SHELVES)
        }
    }

    /**
     * Asks for the feed that shows again. It stays until as much of the new one as [load] gets is
     * there, then all of it changes at once; if that can't be, it stays for good. One that never
     * came is loaded instead. False when nothing is being refreshed.
     */
    fun refresh(showIndicator: Boolean = true): Boolean {
        if (_page.value is Load.Failed) load(params.value)
        if (_page.value !is Load.Ready) return false
        if (refreshJob?.isActive == true) return true
        if (showIndicator) _refreshing.value = true
        refreshJob = scope.launch {
            try {
                var now = first(params.value)
                var then = HomeMore.Idle
                try {
                    for (i in 1..PAGES_AT_ONCE) {
                        val token = now.continuation
                        if (token == null || now.shelves.size >= FIRST_SHELVES) break
                        now = now.followedBy(next(token))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    then = HomeMore.Failed
                }
                // More of the old feed may be on its way: it has no place in the new one.
                job?.cancel()
                _more.value = then
                _arrival.value = _arrival.value.let { it.copy(refreshes = it.refreshes + 1) }
                _page.value = Load.Ready(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(message(e))
            }
            if (showIndicator) _refreshing.value = false
        }
        return true
    }

    /** Whatever is on its way is not wanted any more. */
    private fun stop() {
        job?.cancel()
        refreshJob?.cancel()
        _refreshing.value = false
        _more.value = HomeMore.Idle
    }

    /** The next shelves, unless some are loading or there are none; after a failure, tries again. */
    fun more() {
        val now = (_page.value as? Load.Ready)?.value ?: return
        if (now.continuation == null || job?.isActive == true) return
        job = scope.launch {
            follow(now.shelves.size + 1)
            // Page after page with nothing new in it: that is the end, or it would go on for ever.
            val then = (_page.value as? Load.Ready)?.value ?: return@launch
            if (_more.value == HomeMore.Idle && then.shelves.size == now.shelves.size) _page.value = Load.Ready(then.copy(continuation = null))
        }
    }

    /** Asks for pages until there are [enough] shelves, the feed ends, or it has asked for a few. */
    private suspend fun follow(enough: Int) {
        try {
            for (i in 1..PAGES_AT_ONCE) {
                val now = (_page.value as? Load.Ready)?.value ?: break
                val token = now.continuation
                if (token == null || now.shelves.size >= enough) break
                _more.value = HomeMore.Busy
                _page.value = Load.Ready(now.followedBy(next(token)))
            }
            _more.value = HomeMore.Idle
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _more.value = HomeMore.Failed
        }
    }
}

/**
 * This feed with the page [after] it. A shelf that is there already is not put there twice, and a
 * page whose token is the one that asked for it is the last.
 */
internal fun HomePage.followedBy(after: HomePage): HomePage {
    val had = shelves.toHashSet()
    return copy(shelves = shelves + after.shelves.filter { had.add(it) }, continuation = after.continuation?.takeIf { it != continuation })
}
