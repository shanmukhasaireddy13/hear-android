package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.AlbumPage
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.BrowsePage
import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Charts
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.MoodGroup
import io.github.grapedjuice.ytmrs.innertube.PlaylistPage
import io.github.grapedjuice.ytmrs.innertube.PlaylistPaging
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.isEndlessMix
import io.github.grapedjuice.ytmrs.innertube.isLibraryArtist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A list that loads in pages: what came with the first page ([head]), the items so far, and the token for more. */
data class Paged<H, I>(
    val head: H,
    val items: List<I>,
    val token: String?,
    val busy: Boolean = false,
    /** The last "more" failed; scrolling to the end tries again. */
    val failed: Boolean = false,
)

/** What [PagedSource.loadAll] got: every item, or with [complete] false those of the pages that did load. */
class Whole<I>(val items: List<I>, val complete: Boolean)

/** One paged list being loaded: its state, and [more] to load the next page. */
class PagedSource<H, I>(
    private val scope: CoroutineScope,
    private val first: suspend () -> Paged<H, I>,
    private val next: suspend (String) -> Pair<List<I>, String?>,
) {
    private val _state = MutableStateFlow<Load<Paged<H, I>>>(Load.Loading)
    val state: StateFlow<Load<Paged<H, I>>> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = Load.Loading
        scope.launch {
            _state.value = try {
                Load.Ready(withContext(Dispatchers.IO) { first() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(AppModel.messageFor(e))
            }
        }
    }

    /** Changes what is loaded in place (a song taken out, a new name), as an edit that went to the account shows at once. */
    fun update(f: (Paged<H, I>) -> Paged<H, I>) {
        _state.update { s -> if (s is Load.Ready) Load.Ready(f(s.value)) else s }
    }

    /** The next page, unless one is loading or there is none. */
    fun more() {
        val p = (_state.value as? Load.Ready)?.value ?: return
        val token = p.token ?: return
        if (p.busy) return
        _state.value = Load.Ready(p.copy(busy = true, failed = false))
        scope.launch {
            try {
                val (items, nextToken) = withContext(Dispatchers.IO) { next(token) }
                val now = (_state.value as? Load.Ready)?.value ?: return@launch
                // A page that brings nothing and the same token would loop: stop there.
                val stop = items.isEmpty() && nextToken == token
                _state.value = Load.Ready(now.copy(items = now.items + items, token = if (stop) null else nextToken, busy = false))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val now = (_state.value as? Load.Ready)?.value ?: return@launch
                _state.value = Load.Ready(now.copy(busy = false, failed = true))
            }
        }
    }

    /**
     * Loads every page left, for what needs the whole list. It goes on from the pages already
     * here, waits for one [more] is loading, and tries a page that failed once more. The items
     * are the list's as it is then, with the changes made to it ([update]).
     */
    suspend fun loadAll(): Whole<I> {
        var failedAt: String? = null
        while (true) {
            // The list may be loading again from the top.
            state.first { it !is Load.Loading }
            more()
            val load = state.first { it !is Load.Loading && (it as? Load.Ready)?.value?.busy != true }
            val p = (load as? Load.Ready)?.value ?: return Whole(emptyList(), false)
            val token = p.token ?: return Whole(p.items, true)
            if (p.failed) {
                if (token == failedAt) return Whole(p.items, false)
                failedAt = token
            }
        }
    }
}

/** Something loaded once, and again on [load] after it failed. */
class OneShot<T>(private val scope: CoroutineScope, private val fetch: suspend () -> T) {
    private val _state = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = Load.Loading
        scope.launch {
            _state.value = try {
                Load.Ready(withContext(Dispatchers.IO) { fetch() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(AppModel.messageFor(e))
            }
        }
    }

    /** Tries again if the last try failed. */
    fun retryIfFailed() {
        if (_state.value is Load.Failed) load()
    }
}

/**
 * The pages behind the tabs (albums, playlists, artists, browse pages), each loaded once and
 * kept for a while, so going back or rotating shows them at once. All calls run on the IO
 * pool; results are published on the main thread.
 */
class PageData(private val api: InnerTube, private val scope: CoroutineScope) {
    private val cache = object : LinkedHashMap<String, Any>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean = size > 32
    }

    /** Forgets every page (another account or language: they load again when opened). */
    fun clear() = cache.clear()

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> cached(key: String, make: () -> T): T {
        val hit = cache[key] as T?
        if (hit != null) {
            (hit as? OneShot<*>)?.retryIfFailed()
            return hit
        }
        return make().also { cache[key] = it }
    }

    /** Drops a playlist's kept page, so opening it asks again (songs were added to it from elsewhere). */
    fun forgetPlaylist(id: String) {
        cache.remove("playlist:${id.removePrefix("VL")}")
    }

    fun album(id: String): OneShot<AlbumPage> = cached("album:$id") { OneShot(scope) { api.album(id) } }

    fun artist(id: String): OneShot<ArtistPage> = cached("artist:$id") { OneShot(scope) { api.artist(id) } }

    fun playlist(id: String): PagedSource<PlaylistPage, Track> = cached("playlist:$id") { freshPlaylist(id) }

    /** The same pages loaded anew and not kept, for what must not take what was loaded before. */
    fun freshPlaylist(id: String): PagedSource<PlaylistPage, Track> {
        // The songs shown so far: a page that repeats them (the list again from the top) adds nothing and ends it.
        val seen = java.util.Collections.synchronizedSet(HashSet<String>())
        val asked = java.util.Collections.synchronizedSet(HashSet<String>())
        return PagedSource(
            scope,
            first = {
                // An artist's songs in the library come a few at a time: all of them at once, so Play and Shuffle take every one.
                val p = if (isLibraryArtist(id)) api.playlist(id) else api.playlistStart(id)
                seen.clear()
                asked.clear()
                val tracks = PlaylistPaging.fresh(p.tracks, seen)
                Paged(p.copy(tracks = tracks), tracks, p.continuation)
            },
            next = { token ->
                val page = api.playlistMore(token)
                val fresh = PlaylistPaging.fresh(page.tracks, seen)
                asked += token
                // Songs, and none of them new (the list again from the top), or a token already used,
                // ends it. A page with no songs that can be played does not, nor does the header's count.
                // Nor is a list read for ever: only a mix goes on past the most pages a playlist has.
                val done = (fresh.isEmpty() && page.tracks.isNotEmpty()) || page.continuation?.let { it in asked } == true ||
                    (asked.size >= InnerTube.MAX_PLAYLIST_PAGES && !isEndlessMix(id))
                fresh to (if (done) null else page.continuation)
            },
        )
    }

    fun mood(params: String): PagedSource<BrowsePage, Shelf> = cached("mood:$params") {
        PagedSource(scope, first = { api.mood(params).let { Paged(it, it.shelves, it.continuation) } }, next = { t -> api.browseMore(t).let { it.shelves to it.continuation } })
    }

    fun browse(ref: BrowseRef): PagedSource<BrowsePage, Shelf> = cached("browse:${ref.browseId}:${ref.params}") {
        PagedSource(
            scope,
            first = { api.browse(ref.browseId, ref.params).let { Paged(it, it.shelves, it.continuation) } },
            next = { t -> api.browseMore(t).let { it.shelves to it.continuation } },
        )
    }

    fun releases(ref: BrowseRef, artist: Link?): PagedSource<Unit, Card> = cached("releases:${ref.browseId}:${ref.params}") {
        PagedSource(
            scope,
            first = { api.artistReleases(ref, artist).let { Paged(Unit, it.cards, it.continuation) } },
            next = { t -> api.artistReleases(ref, artist, t).let { it.cards to it.continuation } },
        )
    }

    fun moods(): OneShot<List<MoodGroup>> = cached("moods") { OneShot(scope) { api.moods() } }

    /** The charts of the country the phone is set to (the worldwide ones when it has none). */
    fun charts(): OneShot<Charts> = cached("charts") { OneShot(scope) { api.charts(java.util.Locale.getDefault().country.ifEmpty { null }) } }

    fun newReleases(): OneShot<List<Card>> = cached("new") { OneShot(scope) { api.newReleases() } }
}
