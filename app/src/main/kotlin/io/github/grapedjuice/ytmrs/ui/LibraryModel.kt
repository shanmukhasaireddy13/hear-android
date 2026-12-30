package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.AddResult
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.HistoryShelf
import io.github.grapedjuice.ytmrs.innertube.Dedupe
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackPage
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.innertube.savedPodcasts
import io.github.grapedjuice.ytmrs.innertube.uploadProblem
import io.github.grapedjuice.ytmrs.innertube.who
import io.github.grapedjuice.ytmrs.player.Uploader
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.home.HomePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The signed-in account's library, each part loaded on its own (one failing leaves the others). */
data class RemoteLibrary(
    val liked: Load<List<Track>> = Load.Loading,
    val playlists: Load<List<Card>> = Load.Loading,
    val albums: Load<List<Card>> = Load.Loading,
    val artists: Load<List<Card>> = Load.Loading,
    val history: Load<List<HistoryShelf>> = Load.Loading,
    /** Saved shows: read only once they are looked at ([LibraryModel.loadPodcasts]). */
    val podcasts: Load<List<Card>> = Load.Loading,
    /** Only for LikedPage. Downloads and other whole-list readers wait for [liked]. */
    val likedPreview: List<Track>? = null,
)

/** As it looks while what is not there is asked for again: what is loaded stays. */
internal fun RemoteLibrary.retrying(): RemoteLibrary = copy(
    liked = liked.retrying(),
    playlists = playlists.retrying(),
    albums = albums.retrying(),
    artists = artists.retrying(),
    history = history.retrying(),
    podcasts = podcasts.retrying(),
)

private fun <T> Load<T>.retrying(): Load<T> = if (this is Load.Ready) this else Load.Loading

/** Whether a part could not load. */
internal val RemoteLibrary.failed: Boolean
    get() = listOf(liked, playlists, albums, artists, history).any { it is Load.Failed }

/**
 * Loads the five parts of the account's library side by side into [into]. Each part is set
 * once its own load is done, on the library as it is then: a part that finished first is not
 * put back to loading by one that finishes later. A part that is loaded already is not asked for.
 */
internal suspend fun loadRemoteParts(
    into: MutableStateFlow<RemoteLibrary>,
    liked: suspend () -> Load<List<Track>>,
    playlists: suspend () -> Load<List<Card>>,
    albums: suspend () -> Load<List<Card>>,
    artists: suspend () -> Load<List<Card>>,
    history: suspend () -> Load<List<HistoryShelf>>,
) = coroutineScope {
    val there = into.value
    if (there.liked !is Load.Ready) launch {
        val l = liked()
        into.update { it.copy(liked = l, likedPreview = if (l is Load.Ready) null else it.likedPreview) }
    }
    if (there.playlists !is Load.Ready) launch { val l = playlists(); into.update { it.copy(playlists = l) } }
    if (there.albums !is Load.Ready) launch { val l = albums(); into.update { it.copy(albums = l) } }
    if (there.artists !is Load.Ready) launch { val l = artists(); into.update { it.copy(artists = l) } }
    if (there.history !is Load.Ready) launch { val l = history(); into.update { it.copy(history = l) } }
}

/** The waits before each look for songs that were uploaded, in ms. */
private val ARRIVAL_WAITS = listOf(10_000L, 20_000L, 40_000L, 60_000L)

/** Several uploads being deleted, one after the other: [done] of [total] are over with. */
internal class Deletion(val total: Int) {
    val done = MutableStateFlow(0)
}

/**
 * Whether the songs after an upload whose delete ended with [e] would fail as well: there is no
 * network or no answer, YouTube Music asks to slow down, or who asked is no longer signed in.
 */
internal fun endsDeleting(e: Exception): Boolean = (e as? ApiError)?.status == 429 ||
    uploadProblem(e) in setOf(UploadProblem.Offline, UploadProblem.SignedOut, UploadProblem.OtherAccount)

/** Where a song can be added: a playlist on the phone or on the account. */
data class PlaylistChoice(val id: String, val name: String, val local: Boolean)

/**
 * The library both ways: on the phone while signed out (likes, history, playlists), the
 * account's while signed in. Likes, dislikes and "Add to playlist" go to the account when
 * signed in, else stay on the phone.
 */
class LibraryModel(
    context: Context,
    private val services: YtmServices,
    private val account: AccountModel,
    private val scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val api = services.api
    private val likes = Likes.get(context)
    val local = likes.local
    val playlists = likes.playlists

    /** The order each song list was last put in. */
    val sorts = ListSorts(context)

    /** The Library page as it was left. */
    val view = LibraryViews(context)

    /** What is pinned to Home, hidden from it and moved on it. */
    val home = HomePrefs(context)
    val history: StateFlow<List<Track>> = services.history.tracks

    private val _remote = MutableStateFlow(RemoteLibrary())
    val remote: StateFlow<RemoteLibrary> = _remote.asStateFlow()
    private var likedPages = LikedPages()
    private var remoteJob: Job? = null
    private var remoteLoaded = false
    private var podcastsJob: Job? = null

    val signedIn: Boolean get() = account.signedIn

    /** The account's uploaded songs: null until Library › Uploads is first opened. */
    private val _uploads = MutableStateFlow<Load<List<Track>>?>(null)
    val uploads: StateFlow<Load<List<Track>>?> = _uploads.asStateFlow()
    private var uploadsJob: Job? = null

    /** Songs from this phone on their way there. */
    val uploader: Uploader = services.uploader

    /** Songs uploaded from here that are not in [uploads] yet. */
    private val _arrivals = MutableStateFlow(Arrivals())
    internal val arrivals: StateFlow<Arrivals> = _arrivals.asStateFlow()
    private var arrivalsJob: Job? = null

    /** The songs picked in Library › Uploads on their way out, for as long as they are to go. */
    private val _deletion = MutableStateFlow<Deletion?>(null)
    internal val deletion: StateFlow<Deletion?> = _deletion.asStateFlow()

    /** Songs liked on the account, as far as this run knows (the Liked list, and likes made here). */
    private val remoteLiked = likes.onAccount
    private val remoteDisliked = likes.dislikedOnAccount

    /** The liked song ids to show: the account's while signed in, else the phone's. */
    val liked: StateFlow<Set<String>> = combine(account.state, local.liked, remoteLiked) { s, l, r ->
        if (s is AccountState.SignedIn) r else l
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val disliked: StateFlow<Set<String>> = combine(account.state, local.disliked, remoteDisliked) { s, l, r ->
        if (s is AccountState.SignedIn) r else l
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Lists of the account's, for the records of the downloaded ones. */
    private fun noted(cards: List<Card>): List<Card> = cards.also { services.offline.seenLists(it.mapNotNull { c -> c.asDownloadedList() }) }

    /** Asks again for what could not load, once the library was asked for. */
    fun retryFailed() {
        val plan = retryPlan(account.signedIn, remoteLoaded, _remote.value, _uploads.value)
        if (plan.library) loadRemote()
        if (plan.podcasts) loadPodcasts(again = true)
        if (plan.uploads) loadUploads(again = true)
    }

    init {
        // What could not load loads by itself once a network is back.
        scope.launch { onNetworkReturn(services.networkReturns, ::retryFailed) }
        // Another account or channel: its library is another one.
        scope.launch {
            account.epoch.drop(1).collect { epoch ->
                remoteJob?.cancel()
                podcastsJob?.cancel()
                likedPages = LikedPages()
                remoteLoaded = false
                _remote.value = RemoteLibrary()
                likes.accountChanged(sameAccount = epoch == account.lateEpoch)
                uploadsJob?.cancel()
                _uploads.value = null
                forgetArrivals()
                stopDeleting()
                uploader.accountChanged()
                if (account.signedIn) loadRemote()
            }
        }
        scope.launch {
            account.state.collect { s -> if (s is AccountState.SignedIn && !remoteLoaded) loadRemote() }
        }
        scope.launch {
            var seen = uploader.state.value.finished
            uploader.state.collect { s ->
                val more = s.finished - seen
                seen = s.finished
                if (more > 0) {
                    val before = (_uploads.value as? Load.Ready)?.value?.mapTo(HashSet()) { it.id }
                    _arrivals.update { it.uploaded(more, before) }
                }
                // However the batch ended: some of it may have been uploaded.
                if (!s.busy && _arrivals.value.fresh) followArrivals()
            }
        }
        // A like the account has taken, from here or the notification, shows in the Liked list.
        scope.launch {
            likes.taken.collect { (t, on) ->
                val edited = likedPages.edit(t, on)
                _remote.update { lib ->
                    when {
                        lib.liked is Load.Ready -> lib.copy(liked = Load.Ready(edited))
                        lib.likedPreview != null -> lib.copy(likedPreview = edited)
                        else -> lib
                    }
                }
            }
        }
    }

    private suspend fun <T> io(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.IO, block)

    private suspend fun <T> loadOf(block: suspend () -> T): Load<T> = try {
        Load.Ready(io { block() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Load.Failed(AppModel.messageFor(e))
    }

    private suspend fun loadLiked(): Load<List<Track>> {
        val result = likedPages.read(
            fetch = { token ->
                loadOf {
                    if (token == null) api.playlistStart("LM").let { TrackPage(it.tracks, it.continuation) }
                    else api.playlistMore(token)
                }
            },
            preview = { tracks ->
                likes.accountPage(tracks.map { it.id })
                _remote.update { it.copy(likedPreview = tracks) }
            },
        )
        if (result is Load.Ready) likes.accountLists(result.value.map { it.id })
        return result
    }

    /** Loads the account's library, or what of it is not loaded yet. */
    fun loadRemote() {
        if (!account.signedIn) return
        remoteLoaded = true
        remoteJob?.cancel()
        _remote.update { it.retrying() }
        remoteJob = scope.launch {
            loadRemoteParts(
                _remote,
                liked = ::loadLiked,
                playlists = { loadOf { noted(api.savedPlaylists()) } },
                albums = { loadOf { noted(api.savedAlbums()) } },
                artists = { loadOf { api.subscribedArtists() } },
                history = { loadOf { api.history() } },
            )
        }
    }

    /** Changes the loaded account library in place (a playlist deleted, an album saved) so the lists show it at once. */
    fun editRemote(f: (RemoteLibrary) -> RemoteLibrary) {
        _remote.update(f)
    }

    /** Asks for the saved playlists again, quietly: the lists keep what they show until the answer is there. */
    fun reloadPlaylists() {
        if (!account.signedIn) return
        val asked = account.epoch.value
        scope.launch { val l = loadOf { noted(api.savedPlaylists()) }; if (l is Load.Ready && account.epoch.value == asked) _remote.update { it.copy(playlists = l) } }
    }

    /** Asks for the saved albums again, quietly. */
    fun reloadAlbums() {
        if (!account.signedIn) return
        val asked = account.epoch.value
        scope.launch { val l = loadOf { noted(api.savedAlbums()) }; if (l is Load.Ready && account.epoch.value == asked) _remote.update { it.copy(albums = l) } }
    }

    /** Loads the saved podcasts when they are not there yet, or again with [again]; what is there stays until the answer. */
    fun loadPodcasts(again: Boolean = false) {
        if (!account.signedIn || (!again && (podcastsJob?.isActive == true || _remote.value.podcasts is Load.Ready))) return
        podcastsJob?.cancel()
        if (_remote.value.podcasts is Load.Failed) _remote.update { it.copy(podcasts = Load.Loading) }
        podcastsJob = scope.launch {
            val l = loadOf { noted(api.savedPodcasts()) }
            _remote.update { if (l is Load.Ready || it.podcasts !is Load.Ready) it.copy(podcasts = l) else it }
        }
    }

    /** Loads the uploads the first time they are asked for, or again with [again]; a list that is there stays until the answer. */
    fun loadUploads(again: Boolean = false) {
        if (!account.signedIn) return
        if (!again && _uploads.value != null) return
        uploadsJob?.cancel()
        // An empty one is not worth keeping: "Check again" shows that it looks, and how it went.
        if ((_uploads.value as? Load.Ready)?.value.isNullOrEmpty()) _uploads.value = Load.Loading
        uploadsJob = scope.launch {
            val l = loadOf { api.uploads() }
            if (l is Load.Ready || _uploads.value !is Load.Ready) showUploads(l)
        }
    }

    private fun showUploads(l: Load<List<Track>>) {
        _uploads.value = l
        if (l is Load.Ready) _arrivals.update { it.listed(l.value.mapTo(HashSet()) { t -> t.id }) }
    }

    /**
     * Songs were uploaded. Processing them takes YouTube Music a while: the list is read again a few
     * times, quietly, until they are in it. It keeps what it shows meanwhile, and when that fails.
     */
    private fun followArrivals() {
        arrivalsJob?.cancel()
        _arrivals.update { it.followed() }
        arrivalsJob = scope.launch {
            for (wait in ARRIVAL_WAITS) {
                delay(wait)
                val l = loadOf { api.uploads() }
                if (l is Load.Ready) showUploads(l)
                if (_arrivals.value.waiting == 0) return@launch
            }
            _arrivals.update { it.lastLook() }
        }
    }

    /** Puts the note about them away. The list is still read again for them. */
    fun hideArrivals() = _arrivals.update { a -> a.hide().let { if (arrivalsJob?.isActive == true) it else it.lastLook() } }

    /** Stops waiting for uploaded songs to show up. */
    private fun forgetArrivals() {
        arrivalsJob?.cancel()
        _arrivals.value = Arrivals()
    }

    /**
     * Deletes the uploads [tracks] from the account, one after the other. Each leaves the list and
     * the phone as it goes, and one that is refused doesn't keep the rest. [done] hears how many went.
     */
    fun deleteUploads(tracks: List<Track>, done: (Int) -> Unit) {
        val who = api.who ?: return done(0)
        val several = if (tracks.size > 1) Deletion(tracks.size) else null
        if (several != null) _deletion.value = several
        scope.launch {
            var gone = 0
            for (t in tracks) {
                val entity = t.uploadEntity ?: continue
                val went = try {
                    io { api.deleteUpload(who, entity) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (endsDeleting(e)) break
                    false
                }
                if (went) {
                    gone++
                    services.offline.remove(listOf(t.id))
                    _uploads.update { l -> (l as? Load.Ready)?.let { r -> Load.Ready(r.value.filter { it.id != t.id }) } ?: l }
                }
                if (several != null) {
                    several.done.value++
                    if (_deletion.value !== several) break
                }
            }
            if (several != null) _deletion.compareAndSet(several, null)
            done(gone)
        }
    }

    /** Leaves the uploads that are still to be deleted. The one being deleted goes, as it was asked for already. */
    fun stopDeleting() {
        _deletion.value = null
    }

    /** Fills in the titles of likes an older version kept as bare ids. */
    fun fillOldLikes() {
        val ids = local.bareIds.take(50)
        if (ids.isEmpty()) return
        scope.launch {
            for (id in ids) {
                val t = try {
                    io { api.next(id).let { n -> n.tracks.getOrNull(n.selected) ?: n.tracks.firstOrNull { it.id == id } } }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (t != null && t.id == id) local.fill(t)
            }
        }
    }

    // ------------------------------------------------------------------ ratings

    /** Likes or unlikes [t]; returns whether it is liked now. [onError] hears a failed account change. */
    fun toggleLike(t: Track, onError: (Int) -> Unit): Boolean {
        if (!account.signedIn) return local.toggleLike(t)
        return likes.toggleOnAccount(t, onError)
    }

    /**
     * Dislikes [t] or takes the dislike back; whether it is disliked now. [saved] hears that the
     * change is kept (on the account once it has said so; at once on the phone).
     */
    fun toggleDislike(t: Track, onError: (Int) -> Unit, saved: () -> Unit = {}): Boolean {
        if (!account.signedIn) return local.toggleDislike(t.id).also { saved() }
        val on = t.id !in remoteDisliked.value
        likes.dislikeOnAccount(t, on, onError, saved)
        return on
    }

    // ------------------------------------------------------------------ playlists

    /** The playlists a song can go into: the account's while signed in, else the phone's. */
    fun choices(): List<PlaylistChoice> = if (account.signedIn) {
        (_remote.value.playlists as? Load.Ready)?.value.orEmpty()
            .mapNotNull { c -> (c.target as? io.github.grapedjuice.ytmrs.innertube.Target.Playlist)?.let { PlaylistChoice(it.id, c.title, false) } }
            // Liked Music and the like are not edited by hand.
            .filter { it.id != "LM" && !it.id.startsWith("RD") && it.id != "SE" && !Podcasts.isShow(it.id) }
    } else {
        playlists.all.value.map { PlaylistChoice(it.id, it.name, true) }
    }

    /**
     * Adds [t] to [to]; [done] gets the toast's words. On the account, a playlist that has the
     * song already adds nothing and [duplicate] is called instead, for the listener to choose
     * ([addAnyway]); without [duplicate] the song is left out and the toast says so.
     */
    fun addTo(to: PlaylistChoice, t: Track, duplicate: (() -> Unit)? = null, done: (String) -> Unit) {
        if (to.local) {
            val added = playlists.add(to.id, t)
            done(app.getString(if (added) R.string.toast_added_to_playlist else R.string.toast_already_in_playlist, to.name))
            return
        }
        scope.launch {
            try {
                val how = if (duplicate != null) Dedupe.Check else Dedupe.Drop
                when (io { api.addToPlaylist(to.id, listOf(t.id), how) }) {
                    AddResult.Added -> done(app.getString(R.string.toast_added_to_playlist, to.name))
                    AddResult.HasDuplicates -> duplicate?.invoke() ?: done(app.getString(R.string.toast_already_in_playlist, to.name))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                done(app.getString(AppModel.messageFor(e)))
            }
        }
    }

    /**
     * Adds [tracks] to every one of [to], leaving out the ones a playlist has already; [done]
     * gets the toast's words: what went in, or why nothing did.
     */
    fun addAll(to: List<PlaylistChoice>, tracks: List<Track>, done: (String) -> Unit) {
        val songs = tracks.distinctBy { it.id }
        if (to.isEmpty() || songs.isEmpty()) return
        scope.launch {
            var took = 0
            var added = 0
            var why: Int? = null
            for (p in to) {
                val n = if (p.local) {
                    playlists.addAll(p.id, songs)
                } else {
                    try {
                        // YouTube Music does not say how many it had.
                        io { api.addToPlaylist(p.id, songs.map { it.id }, Dedupe.Drop) }
                        songs.size
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        why = AppModel.messageFor(e)
                        0
                    }
                }
                if (n > 0) took++
                added = maxOf(added, n)
            }
            val one = to.singleOrNull()?.name
            done(
                when {
                    took > 0 && one != null -> app.resources.getQuantityString(R.plurals.toast_n_added, added, added, one)
                    took > 0 -> app.resources.getQuantityString(R.plurals.toast_added_to_playlists, took, took)
                    why != null -> app.getString(why)
                    one != null -> app.getString(R.string.toast_already_in_playlist, one)
                    else -> app.getString(R.string.toast_all_in_playlists)
                },
            )
        }
    }

    /** Adds [t] to [to] again, though it has it (the listener said to). */
    fun addAnyway(to: PlaylistChoice, t: Track, done: (String) -> Unit) {
        scope.launch {
            try {
                io { api.addToPlaylist(to.id, listOf(t.id), Dedupe.Add) }
                done(app.getString(R.string.toast_added_to_playlist, to.name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                done(app.getString(AppModel.messageFor(e)))
            }
        }
    }

    /** A new playlist named [name] holding [t] (when given), on the account or the phone. */
    fun createWith(name: String, t: Track?, done: (String) -> Unit) = createWith(name, listOfNotNull(t), done)

    /** The same holding all of [tracks]. */
    fun createWith(name: String, tracks: List<Track>, done: (String) -> Unit) {
        if (PlaylistOps.cleanName(name).isEmpty()) return
        if (!account.signedIn) {
            playlists.create(name, tracks)
            done(app.getString(R.string.toast_playlist_created, PlaylistOps.cleanName(name)))
            return
        }
        scope.launch {
            try {
                io { api.createPlaylist(PlaylistOps.cleanName(name), tracks.map { it.id }) }
                done(app.getString(R.string.toast_playlist_created, PlaylistOps.cleanName(name)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                done(app.getString(AppModel.messageFor(e)))
            }
            // The new one shows in the list once YouTube Music has it. After a failure too: it may
            // have been made and only the answer lost, and then nobody has to make it again.
            reloadPlaylists()
        }
    }

    // ------------------------------------------------------------------ artists

    private val subs = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** Subscriptions changed in this run, by channel id (the page's own state is used otherwise). */
    val subscriptions: StateFlow<Map<String, Boolean>> = subs.asStateFlow()

    fun setSubscribed(channelId: String, on: Boolean, onError: (Int) -> Unit) {
        val before = subs.value[channelId]
        subs.value = subs.value + (channelId to on)
        scope.launch {
            try {
                io { api.setSubscribed(channelId, on) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                subs.value = if (before == null) subs.value - channelId else subs.value + (channelId to before)
                onError(AppModel.messageFor(e))
            }
        }
    }
}
