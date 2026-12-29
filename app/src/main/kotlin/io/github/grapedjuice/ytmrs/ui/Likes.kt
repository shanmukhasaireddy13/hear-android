package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.isLiked
import io.github.grapedjuice.ytmrs.player.AppLibrary
import io.github.grapedjuice.ytmrs.player.PhonePlaylist
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The likes and the phone's playlists, one set of them for the whole process: the app's screens,
 * and the notification, the widgets and the car, which work with no screen open. Signed out the
 * likes are the phone's ([local]), signed in the account's. Used on the main thread.
 */
class Likes private constructor(context: Context) : AppLibrary {
    private val services = YtmServices.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The likes and dislikes kept on the phone. */
    val local = LocalLibrary(context)

    /** The playlists kept on the phone. */
    val playlists = LocalPlaylists(context)

    /** Songs liked on the account, as far as this run knows (its Liked list, songs asked about, likes made here). */
    val onAccount = MutableStateFlow<Set<String>>(emptySet())
    val dislikedOnAccount = MutableStateFlow<Set<String>>(emptySet())

    private val _taken = MutableSharedFlow<Pair<Track, Boolean>>(extraBufferCapacity = 16)

    /** Each like the account has taken (true) or taken back. */
    val taken: SharedFlow<Pair<Track, Boolean>> = _taken.asSharedFlow()

    /** Songs asked about already, or liked and unliked here: not looked up. */
    private val settled = HashSet<String>()

    /** The account's whole Liked list has been read, so what is not in it is not liked. */
    private var listed = false

    /** Likes go to the account one at a time, so the last press is what stays. */
    private val writing = Mutex()

    /** Counts up once the saved account is read, and each time it is another one. */
    private val account = MutableStateFlow(0)

    init {
        scope.launch {
            services.accountLoaded.await()
            account.value++
        }
    }

    private val signedIn: Boolean get() = services.api.account != null

    override val likeChanges: Flow<*> = combine(local.liked, onAccount, local.disliked, dislikedOnAccount, account) { phone, there, not, notThere, n -> listOf(phone, there, not, notThere, n) }

    override val likedListChanges: Flow<*> = merge(local.liked, taken)

    override val accountChanges: Flow<*> = account.filter { it > 0 }

    override val playlistChanges: Flow<*> get() = playlists.all

    override suspend fun phoneLikes(): List<Track> {
        local.loaded.await()
        return local.likedTracks.value
    }

    override suspend fun phonePlaylists(): List<PhonePlaylist> {
        playlists.loaded.await()
        return playlists.all.value.map { PhonePlaylist(it.id, it.name, it.tracks) }
    }

    override fun isLiked(id: String): Boolean = id in (if (signedIn) onAccount.value else local.liked.value)

    override fun setLiked(track: Track, on: Boolean) {
        scope.launch {
            // The process may have started for this press.
            services.accountLoaded.await()
            if (signedIn) {
                setOnAccount(track, on) {}
            } else {
                local.loaded.await()
                local.setLiked(track, on)
            }
        }
    }

    /** Likes or unlikes [t] on the account; whether it is liked now. [onError] hears that the account refused, and the like is as before. */
    fun toggleOnAccount(t: Track, onError: (Int) -> Unit): Boolean {
        val on = t.id !in onAccount.value
        setOnAccount(t, on, onError)
        return on
    }

    private fun setOnAccount(t: Track, on: Boolean, onError: (Int) -> Unit) {
        val wasDisliked = t.id in dislikedOnAccount.value
        settled += t.id
        set(t.id, on)
        if (on) dislikedOnAccount.update { it - t.id }
        val asked = account.value
        scope.launch {
            try {
                writing.withLock { withContext(Dispatchers.IO) { services.api.setLike(t.id, on) } }
                // Another account's by now: it has its own likes.
                if (account.value != asked) return@launch
                _taken.tryEmit(t to on)
                services.offline.likedIds.put(t.id, on)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (account.value == asked) {
                    set(t.id, !on)
                    if (wasDisliked) dislikedOnAccount.update { it + t.id }
                }
                onError(AppModel.messageFor(e))
            }
        }
    }

    override fun isDisliked(id: String): Boolean = id in (if (signedIn) dislikedOnAccount.value else local.disliked.value)

    override fun setDisliked(track: Track, on: Boolean, saved: () -> Unit) {
        scope.launch {
            services.accountLoaded.await()
            if (signedIn) {
                dislikeOnAccount(track, on, {}, saved)
            } else {
                local.loaded.await()
                if (isDisliked(track.id) != on) local.toggleDislike(track.id)
                saved()
            }
        }
    }

    /** Dislikes [t] on the account, or takes that back. [onError] hears that it refused, and all is as before. */
    fun dislikeOnAccount(t: Track, on: Boolean, onError: (Int) -> Unit, saved: () -> Unit) {
        val wasLiked = t.id in onAccount.value
        val wasDisliked = t.id in dislikedOnAccount.value
        settled += t.id
        if (on) set(t.id, false)
        dislikedOnAccount.update { if (on) it + t.id else it - t.id }
        val asked = account.value
        scope.launch {
            try {
                writing.withLock { withContext(Dispatchers.IO) { if (on) services.api.dislike(t.id) else services.api.setLike(t.id, false) } }
                if ((on || wasLiked) && account.value == asked) services.offline.likedIds.put(t.id, false)
                saved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (account.value == asked) {
                    set(t.id, wasLiked)
                    dislikedOnAccount.update { if (wasDisliked) it + t.id else it - t.id }
                }
                onError(AppModel.messageFor(e))
            }
        }
    }

    override fun lookUpLike(id: String) {
        if (!signedIn || listed || id in settled || id in onAccount.value) return
        scope.launch { ask(id) }
    }

    private suspend fun ask(id: String) {
        val asked = account.value
        val liked = try {
            withContext(Dispatchers.IO) { services.api.isLiked(id) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        // Liked or unliked here meanwhile, or another account's by now: that stands.
        if (liked == null || id in settled || account.value != asked) return
        settled += id
        if (liked) set(id, true)
    }

    /** The account's Liked list was read: [ids]. */
    fun accountLists(ids: List<String>) {
        onAccount.update { it + ids }
        listed = true
        services.offline.likedIds.set(ids)
    }

    /**
     * Signed in, out, or to another channel: its likes are others. With [sameAccount] (the saved
     * session was only read late) the ones kept for offline are still its own.
     */
    fun accountChanged(sameAccount: Boolean = false) {
        settled.clear()
        listed = false
        onAccount.value = emptySet()
        dislikedOnAccount.value = emptySet()
        if (!sameAccount) services.offline.likedIds.clear()
        account.value++
    }

    private fun set(id: String, liked: Boolean) = onAccount.update { if (liked) it + id else it - id }

    companion object {
        @Volatile private var instance: Likes? = null

        fun get(context: Context): Likes = instance ?: synchronized(this) {
            instance ?: Likes(context.applicationContext).also { instance = it }
        }
    }
}
