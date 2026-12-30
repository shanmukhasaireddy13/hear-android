package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.CoverClips
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AnimatedCovers
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import io.github.grapedjuice.ytmrs.innertube.Suggestion
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Unavailable
import io.github.grapedjuice.ytmrs.innertube.songsWithIds
import io.github.grapedjuice.ytmrs.player.SmartDownloads
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.ui.home.HomeArrival
import io.github.grapedjuice.ytmrs.ui.home.HomeMore
import io.github.grapedjuice.ytmrs.ui.home.HomePaging
import io.github.grapedjuice.ytmrs.ui.home.OwnRows
import io.github.grapedjuice.ytmrs.ui.home.TopSongsSource
import io.github.grapedjuice.ytmrs.ui.home.VideoLengths
import io.github.grapedjuice.ytmrs.ui.np.CommentDesk
import io.github.grapedjuice.ytmrs.ui.recognize.RecognizeModel
import io.github.grapedjuice.ytmrs.ui.settings.FoundSetting
import io.github.grapedjuice.ytmrs.ui.settings.SettingsTips
import io.github.grapedjuice.ytmrs.ui.steps.FirstSteps
import io.github.grapedjuice.ytmrs.ui.transfer.SpotifyModel
import io.github.grapedjuice.ytmrs.ui.transfer.importerFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.UnknownHostException

/** Something being fetched: loading, failed (with a message to show), or there. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(@param:StringRes val message: Int) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/** The chips over search results: everything, or one kind with its own paged list. */
enum class SearchFilter(val api: InnerTube.Filter?) {
    All(null), Songs(InnerTube.Filter.Songs), Videos(InnerTube.Filter.Videos), Albums(InnerTube.Filter.Albums),
    Artists(InnerTube.Filter.Artists), Playlists(InnerTube.Filter.Playlists),
    Podcasts(InnerTube.Filter.Podcasts), Episodes(InnerTube.Filter.Episodes);

    val tracks: Boolean get() = this == Songs || this == Videos || this == Episodes

    /** Only there while podcasts are shown. */
    val podcasts: Boolean get() = this == Podcasts || this == Episodes
}

/** One kind of result, loading page by page. */
sealed interface Filtered {
    val filter: SearchFilter
    class Tracks(override val filter: SearchFilter, val source: PagedSource<Unit, Track>) : Filtered
    class Cards(override val filter: SearchFilter, val source: PagedSource<Unit, Card>) : Filtered
}

/** What a search field's typing has turned up so far. */
data class Suggestions(val query: String, val terms: List<Suggestion>, val hits: List<Card>)

/**
 * The UI's data, kept for the whole process so it outlives the activity (rotation,
 * coming back from the background): Home's feed, and the Search tab's state.
 */
class AppModel private constructor(context: Context) {
    val services = YtmServices.get(context)
    /** The duration multiplier, Reduce motion and effects. */
    val motionPrefs = MotionPrefs(context)
    private val api = services.api
    /**
     * Work starts and publishes on the main thread; every API call runs on the IO pool
     * ([io]), since the HTTP client reads and parses on whatever thread awaits it.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * What any part of the app has to say in a toast: `notices.tryEmit(Notice(R.string.x))`, from
     * any thread. One said while no screen is there to show it is dropped.
     */
    val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)

    /** Who is signed in. */
    val account = AccountModel(services, scope)
    /** Likes, history and playlists: the phone's, or the account's while signed in. */
    val library = LibraryModel(context, services, account, scope)
    /** Content and region settings. */
    val contentPrefs = ContentPrefs(context, api)
    /** How the app looks: Settings › Theme and Appearance. */
    val look = LookPrefs(context)

    /** A jam code from a link (aeri://jam/CODE or the share link), waiting to be put in the Jam sheet. */
    val jamLink = MutableStateFlow<String?>(null)

    /**
     * The text of a link another app handed over (a YouTube Music or YouTube address opened or
     * shared to this app), waiting for the screen to open it.
     */
    val openLink = MutableStateFlow<String?>(null)

    /** The notification about an update was tapped: Settings › Updates is to open. */
    val openUpdates = MutableStateFlow(false)

    /** The notification about new releases was tapped: the page with them is to open. */
    val openReleases = MutableStateFlow(false)

    /** What a shortcut on the app's icon asked for, waiting for the screen to do it. */
    val shortcut = MutableStateFlow<Shortcut?>(null)

    /** The Quick Settings tile was tapped: the song around the phone is to be recognized. */
    val openRecognize = MutableStateFlow(false)

    /** The Search field is to take the keyboard. */
    val focusSearch = MutableStateFlow(false)

    /** The Library is to show this chip. */
    val libraryChip = MutableStateFlow<LibChip?>(null)

    /** The Library is to find this. */
    val libraryFind = MutableStateFlow<String?>(null)

    /** The page of Settings that opens next is to show this one of its settings. */
    internal var settingFound: FoundSetting? = null

    /** The app is on screen. */
    val inFront = MutableStateFlow(false)

    /** Playlists brought in from other services. */
    val importer: Importer by lazy { importerFor(context, this) }

    /** Being signed in to Spotify, to bring in one's own playlists. */
    internal val spotify = SpotifyModel(services, scope, notices) { importer }

    /** The tabs and their back stacks. */
    val nav = Nav()
    /** Album, playlist, artist and browse pages. */
    val pages = PageData(api, scope)
    /** What Search opens with, next to the recent searches. */
    internal val searchMemory = SearchMemory(context, services, pages, scope).also { nav.opened = it::note }
    /** The tip at the top of Settings. */
    internal val settingsTips by lazy { SettingsTips(context, services.playbackPrefs, scope) }
    /** The hints a new listener gets. */
    internal val firstSteps = FirstSteps(context, scope)
    /** The covers on Search's mood tiles. */
    internal val moodCovers by lazy { MoodCovers(context, services.listening.keep, scope) }
    /** Lyrics and their options. */
    val lyrics = LyricsModel(context, api, scope)
    /** Links, credits and Related. */
    val lookup = Lookup(api) { services.elsewhere }

    private val coverFolder by lazy { File(context.cacheDir, "covers") }

    /** Made on the IO pool, where it is first used: finding the cache folder reads the disk. */
    private val animatedCovers by lazy { AnimatedCovers(services.http, File(coverFolder, "index.json"), File(coverFolder, "clips")) }

    /** The clips that play in place of covers in Now Playing. */
    val coverClips = CoverClips(
        kept = { song, side -> io { animatedCovers.kept(song, side) } },
        find = { song -> io { animatedCovers.find(song) } },
        load = { url, side -> io { animatedCovers.load(url, side) } },
        album = { id -> lookup.song(id)?.album?.name },
        metered = services::isMetered,
        folder = { coverFolder },
    )

    /** Last.fm and ListenBrainz: signing in and out. */
    val connections = ConnectionsModel(context, services.scrobbler)
    /** Recognizing a song with the microphone; made when its sheet first opens. */
    val recognize by lazy { RecognizeModel(context, services, scope) }

    /** Changes to the account's playlists and library. */
    val editor = PlaylistEditor(api, scope, pages, library)

    /** The comments being written, and on their way to YouTube. */
    internal val commentDesk by lazy {
        CommentDesk(api, scope, account.epoch) { note -> notices.tryEmit(note.words?.let { Notice(it) } ?: Notice(note.id)) }
    }

    /** The rows Home makes from the listening history. */
    internal val ownRows = OwnRows(services)

    /** The charts' songs on Home. */
    internal val topSongs = TopSongsSource(pages)

    /** How long the videos on Home are. */
    internal val videoLengths = VideoLengths { ids -> io { api.songsWithIds(ids) } }

    /** Read and written only on [disk], one thing at a time: opening it reads the disk. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { context.getSharedPreferences("search", Context.MODE_PRIVATE) }

    private val feed = HomePaging(scope, first = { p -> io { api.home(p) } }, next = { t -> io { api.homeMore(t) } }, message = { messageFor(it) }, failed = { notices.tryEmit(Notice(it)) })
    val home: StateFlow<Load<HomePage>> = feed.page

    /** Whether more of Home's shelves are on their way. */
    val homeMore: StateFlow<HomeMore> = feed.more

    /** Whether Home's feed was asked for again and is not here yet. */
    val homeRefreshing: StateFlow<Boolean> = feed.refreshing

    /** The mood whose feed [home] is or will be, or null for Home itself. */
    internal val homeParams: StateFlow<String?> = feed.params

    /** Tells one of Home's feeds from the next. */
    internal val homeArrival: StateFlow<HomeArrival> = feed.arrival

    /** What the Search field's typing turns up. Past searches are the account's, and stay out while the listening history is off. */
    internal val suggesting = SuggestionModel(
        scope,
        find = { q -> io { api.searchSuggestions(q) } },
        forget = { token -> io { api.forgetSearch(token) } },
        past = combine(account.state, services.listening.keep) { who, keep -> who is AccountState.SignedIn && keep }.stateIn(scope, SharingStarted.Eagerly, false),
        failed = { notices.tryEmit(Notice(R.string.past_search_not_removed)) },
    )
    val suggestions: StateFlow<Suggestions> = suggesting.shown

    private val _results = MutableStateFlow<Load<SearchResults>?>(null)
    val results: StateFlow<Load<SearchResults>?> = _results.asStateFlow()
    private var searchJob: Job? = null
    private var lastQuery = ""

    /** The query whose results show, or null while the search tab browses. */
    private val _searched = MutableStateFlow<String?>(null)
    val searched: StateFlow<String?> = _searched.asStateFlow()

    private val _filter = MutableStateFlow(SearchFilter.All)
    val filter: StateFlow<SearchFilter> = _filter.asStateFlow()

    private val _filtered = MutableStateFlow<Filtered?>(null)
    val filtered: StateFlow<Filtered?> = _filtered.asStateFlow()
    private val filteredCache = HashMap<SearchFilter, Filtered>()

    /** Where the search looks: all of YouTube Music, or the account's library or uploads. */
    internal val searchTabs = SearchTabs(scope, account.state, ask = { q, tab -> io { api.searchIn(q, tab) } }, message = { messageFor(it) })

    /** The Search field's text, kept with the results for as long as the process lives. */
    val searchField = androidx.compose.foundation.text.input.TextFieldState()

    private val _recent = MutableStateFlow<List<String>>(emptyList())
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    init {
        scope.launch {
            val saved = withContext(disk) { prefs.getString(RECENT, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList() }
            // A search made while this loaded already updated the list.
            if (_recent.value.isEmpty()) _recent.value = saved
        }
        scope.launch {
            // Signed in, Home is the account's: wait for the saved session before asking.
            services.accountLoaded.await()
            contentPrefs.loaded.await()
            loadHome()
            // Another account, channel, language or Restricted mode: Home and pages again.
            kotlinx.coroutines.flow.merge(account.epoch.drop(1), contentPrefs.epoch.drop(1)).collect { reloadAll() }
        }
        // Home that could not load (the app opened offline) loads by itself once a network is
        // back, as Try again does.
        scope.launch {
            services.networkReturns.drop(1).collect { if (home.value is Load.Failed) loadHome() }
        }
    }

    /** Everything fetched as someone else (or in another language) goes. */
    private fun reloadAll() {
        feed.clear()
        pages.clear()
        clearResults()
        suggesting.again()
        if (_filter.value.podcasts && !contentPrefs.podcasts.value) _filter.value = SearchFilter.All
        loadHome()
    }

    private suspend fun <T> io(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO, block)

    /** Home, or with [params] one of its mood chips' feeds. */
    fun loadHome(params: String? = null) = feed.load(params)

    /** New picks for the feed that shows, which stays until they are here, and the charts again. False when there is no feed to refresh. */
    fun refreshHome(showIndicator: Boolean = true): Boolean {
        val started = feed.refresh(showIndicator)
        if (started && topSongs.top.value.songs.isNotEmpty()) scope.launch { topSongs.load(again = true) }
        return started
    }

    /** Home's next shelves. */
    fun moreHome() = feed.more()

    /** The typed text changed. A link is opened, not searched for: nothing to suggest. */
    fun type(query: String) = suggesting.type(if (AppLinks.parse(query) == null) query else "")

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        remember(q)
        _filter.value = filterFor(q, _searched.value, _filter.value)
        showResults(q)
    }

    private fun showResults(q: String, tab: SearchScope = SearchScope.Everywhere) {
        lastQuery = q
        searchJob?.cancel()
        _results.value = null
        filteredCache.clear()
        _filtered.value = null
        _searched.value = q
        searchTabs.start(q)
        // Not over one picked meanwhile.
        if (searchTabs.shown.value.scope == SearchScope.Everywhere) searchTabs.pick(tab)
        if (searchTabs.shown.value.scope == SearchScope.Everywhere) show(_filter.value)
    }

    /** Picks where the search looks; what YT Music has loads unless it is there. */
    fun pickTab(tab: SearchScope) {
        searchTabs.pick(tab)
        if (searchTabs.shown.value.scope == SearchScope.Everywhere && _searched.value != null) show(_filter.value)
    }

    /** Picks a result chip, which only YT Music has; the kind's first page loads unless it already has. */
    fun setFilter(f: SearchFilter) {
        _filter.value = f
        searchTabs.pick(SearchScope.Everywhere)
        if (_searched.value != null) show(f)
    }

    private fun show(f: SearchFilter) {
        val q = lastQuery
        if (f == SearchFilter.All) {
            _filtered.value = null
            if (_results.value == null || _results.value is Load.Failed) loadAll(q)
            return
        }
        val kind = f.api ?: return
        _filtered.value = filteredCache.getOrPut(f) {
            if (f.tracks) {
                Filtered.Tracks(
                    f,
                    PagedSource(
                        scope,
                        first = { api.searchTracks(q, kind).let { Paged(Unit, it.tracks, it.continuation) } },
                        next = { t -> (if (f == SearchFilter.Episodes) api.searchEpisodesMore(t) else api.searchMore(t)).let { it.tracks to it.continuation } },
                    ),
                )
            } else if (f == SearchFilter.Playlists) {
                val lists = PlaylistPages(page = { api.searchCardPage(q, it) }, more = { api.searchCardsMore(it) })
                Filtered.Cards(f, PagedSource(scope, first = { lists.first() }, next = { t -> lists.next(t) }))
            } else {
                Filtered.Cards(
                    f,
                    PagedSource(
                        scope,
                        first = { api.searchCardPage(q, kind).let { Paged(Unit, it.cards, it.continuation) } },
                        next = { t -> api.searchCardsMore(t).let { it.cards to it.continuation } },
                    ),
                )
            }
        }
    }

    private fun loadAll(q: String) {
        searchJob?.cancel()
        _results.value = Load.Loading
        searchJob = scope.launch {
            _results.value = try {
                Load.Ready(io { api.search(q) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(messageFor(e))
            }
        }
    }

    fun retrySearch() {
        if (searchTabs.shown.value.scope != SearchScope.Everywhere) return searchTabs.retry()
        val f = _filtered.value
        if (f == null) loadAll(lastQuery) else when (f) {
            is Filtered.Tracks -> f.source.load()
            is Filtered.Cards -> f.source.load()
        }
    }

    fun clearResults() {
        searchJob?.cancel()
        _results.value = null
        _searched.value = null
        _filtered.value = null
        filteredCache.clear()
        searchTabs.clear()
    }

    /** A search joins the recent ones, unless the listening history is off. */
    private fun remember(q: String) {
        if (!services.listening.keep.value) return
        val list = (listOf(q) + _recent.value.filter { !it.equals(q, ignoreCase = true) }).take(MAX_RECENT)
        saveRecent(list)
    }

    fun forget(q: String) = saveRecent(_recent.value - q)

    /** Undoes [forget] and [forgetAll]: [list] is what there was. */
    fun restoreRecent(list: List<String>) = saveRecent(list)

    fun forgetAll() = saveRecent(emptyList())

    private fun saveRecent(list: List<String>) {
        _recent.value = list
        scope.launch(disk) { prefs.edit { putString(RECENT, list.joinToString("\n")) } }
    }

    /** The first activity of this process has been made: what [restore] checks. */
    private var started = false

    private var startedOnce = false

    /** True the first time it is asked in this process (the app starting), false after (coming back to it). */
    fun firstStart(): Boolean = !startedOnce.also { startedOnce = true }

    init {
        // Once a day, with "Automatic updates" on: a newer version is said in a toast and on Settings' About row; its download follows by itself.
        services.updates.autoCheck { notices.tryEmit(Notice(R.string.update_available, it.version)) }
    }

    init {
        // Settings > Download liked songs: the account's liked songs not downloaded yet are,
        // when it is switched on, on start, and as more are liked. Wi-Fi only applies as ever.
        scope.launch {
            val offline = services.offline
            combine(services.playbackPrefs.downloadLiked, library.remote, account.state, offline.ready) { on, remote, acc, ready ->
                val liked = (remote.liked as? Load.Ready)?.value
                if (on && ready && acc is AccountState.SignedIn && liked != null) liked else null
            }.collect { liked ->
                if (liked == null) return@collect
                offline.index.loaded()
                // One Smart downloads has here is asked for all the same: it stays from then on.
                val (auto, own) = offline.index.entries.value.partition { it.auto }
                val known = offline.states.value.keys - auto.map { it.id }.toSet() + own.map { it.id }
                val missing = liked.filter { it.id !in known && !it.uploaded }
                if (missing.isNotEmpty()) offline.download(missing)
            }
        }
    }

    init {
        // Settings > Smart downloads: brought up to date as the app comes into view, but not again
        // within a few hours, and when it is switched on or asked for another number of songs.
        scope.launch {
            val prefs = services.playbackPrefs
            var count = 0
            var at = 0L
            combine(prefs.smartDownloads, prefs.smartDownloadsCount, services.offline.ready, inFront) { on, n, ready, front ->
                if (!on) 0 else if (ready && front) n else null
            }.distinctUntilChanged().collectLatest { n ->
                if (n == 0) count = 0
                if (n == null || n == 0) return@collectLatest
                val now = android.os.SystemClock.elapsedRealtime()
                if (n == count && now - at < SMART_EVERY_MS) return@collectLatest
                updateSmartDownloads(n)
                count = n
                at = now
            }
        }

        // A downloaded song's lyrics come along, when and where downloads run.
        scope.launch {
            val offline = services.offline
            offline.index.loaded()
            val allowed = combine(services.online, offline.ready, offline.notMet) { online, ready, notMet -> online && ready && notMet == 0 }
                .stateIn(this, SharingStarted.Eagerly, false)
            val songs = combine(offline.index.entries, offline.smartHeld, ::mayAskLyrics).stateIn(this, SharingStarted.Eagerly, emptyList())
            LyricsForDownloads(songs, allowed, lyrics::keep).run()
        }
    }

    private suspend fun updateSmartDownloads(count: Int) {
        val offline = services.offline
        val prefs = services.playbackPrefs
        offline.index.loaded()
        offline.likedIds.loaded()
        offline.leftOut.loaded()
        offline.dislikedIds.loaded()
        library.local.loaded.await()
        services.hidden.loaded.await()
        val plays = services.listening.plays()
        val leftOut = offline.leftOut.ids.value.toSet()
        val hidden = services.hidden.state.value
        val noExplicit = prefs.hideExplicit.value
        val disliked = library.disliked.value + offline.dislikedIds.ids.value
        val liked = if (prefs.downloadLiked.value) offline.likedIds.ids.value.toSet() else emptySet()
        val downloads = offline.index.entries.value
        val busy = offline.inUse
        val plan = withContext(Dispatchers.Default) {
            SmartDownloads.plan(plays, System.currentTimeMillis(), count, downloads, liked, busy) { t ->
                t.id in leftOut || t.id in disliked || t.uploaded || hidden.hides(t) || (noExplicit && t.explicit)
            }
        }
        // Switched off in the meantime: what it had here was dealt with then.
        if (prefs.smartDownloads.value) offline.smart(plan)
    }

    /** The tabs' pages and the Search tab's text and results, to keep through the process being ended. */
    fun save(out: android.os.Bundle) {
        out.putString(SAVED_NAV, nav.save())
        out.putString(SAVED_TEXT, searchField.text.toString())
        _searched.value?.let { out.putString(SAVED_SEARCHED, it) }
        searchTabs.shown.value.scope.takeIf { it != SearchScope.Everywhere }?.let { out.putString(SAVED_TAB, it.name) }
    }

    /**
     * Called as each activity is made: the first one in a process, made again after the system
     * ended the process in the background, gets back the pages and the search [save] kept.
     * Later ones (rotation) find everything still here.
     */
    fun restore(saved: android.os.Bundle?) {
        if (started) return
        started = true
        if (saved == null) return
        saved.getString(SAVED_NAV)?.let { nav.restore(it) }
        val text = saved.getString(SAVED_TEXT).orEmpty()
        if (text.isNotEmpty() && searchField.text.isEmpty()) searchField.setTextAndPlaceCursorAtEnd(text)
        val q = saved.getString(SAVED_SEARCHED) ?: return
        val tab = saved.getString(SAVED_TAB).let { name -> SearchScope.entries.find { it.name == name } } ?: SearchScope.Everywhere
        _searched.value = q
        // For a chip or tab picked before the results are asked for.
        lastQuery = q
        searchTabs.start(q)
        scope.launch {
            // As Home does: the results are the account's and in its language.
            services.accountLoaded.await()
            contentPrefs.loaded.await()
            // The tabs are there once it is known who is signed in.
            account.state.first { it != AccountState.Loading }
            // Not if the search was cleared or another made meanwhile.
            if (_searched.value == q && _results.value == null && _filtered.value == null) showResults(q, tab)
        }
    }

    /** A playlist's songs, as the player's queue gets them; null when it could not be read. */
    suspend fun playlistTracks(playlistId: String, failed: (Int) -> Unit = {}): List<Track>? = try {
        // A show has no queue of its own: its page is what lists the episodes.
        io { if (Podcasts.isShow(playlistId)) api.playlistStart(playlistId).tracks else api.queue(playlistId) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        failed(messageFor(e))
        null
    }

    /** Every song of a playlist (not only the first page), to download it; null when it did not load. */
    suspend fun allPlaylistTracks(playlistId: String): List<Track>? = try {
        io { api.playlist(playlistId).tracks }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun launch(block: suspend CoroutineScope.() -> Unit) {
        scope.launch(block = block)
    }

    companion object {
        private const val RECENT = "recent"
        private const val SAVED_NAV = "nav"
        private const val SAVED_TEXT = "search_text"
        private const val SAVED_SEARCHED = "searched"
        private const val SAVED_TAB = "search_tab"
        private const val MAX_RECENT = 20
        private const val SMART_EVERY_MS = 6 * 60 * 60_000L

        @Volatile private var instance: AppModel? = null

        fun get(context: Context): AppModel = instance ?: synchronized(this) {
            instance ?: AppModel(context.applicationContext).also { instance = it }
        }

        @StringRes
        fun messageFor(e: Exception): Int = when (e) {
            is UnknownHostException, is ConnectException -> R.string.error_offline
            is Unavailable -> R.string.error_region
            else -> R.string.error_generic
        }
    }
}
