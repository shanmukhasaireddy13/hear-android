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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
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

    private data class Taken(val track: Track, val on: Boolean, val epoch: Int)
    private val _taken = MutableSharedFlow<Taken>(extraBufferCapacity = 16)

    /** Each like the account has taken (true) or taken back. */
    val taken: Flow<Pair<Track, Boolean>> = _taken.filter { it.epoch == account.value }.map { it.track to it.on }

    /** A lookup prevents another lookup, but only an edit takes precedence over a list page. */
    private val lookedUp = HashSet<String>()
    private val edited = HashSet<String>()

    // Writes run in order, but the next tap can arrive before the first answer. Keep the
    // last confirmed state separate from what the latest tap shows until all answers arrive.
    private enum class Rating { Like, Dislike, None }
    private class Pending(var confirmed: Rating, var count: Int = 0)
    private val pending = mutableMapOf<String, Pending>()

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
            readDislikes()
        }
    }

    /** The account's dislikes made here before, from the phone. */
    private suspend fun readDislikes() {
        val asked = account.value
        val kept = services.offline.dislikedIds
        kept.loaded()
        if (account.value == asked && signedIn) dislikedOnAccount.update { now -> now + kept.ids.value.filter { it !in edited && it !in pending && it !in onAccount.value } }
    }

    /** The account says [ids] are liked: a dislike made here was taken back somewhere else. */
    private fun notDisliked(ids: List<String>) {
        dislikedOnAccount.update { it - ids.toSet() }
        services.offline.dislikedIds.remove(ids.toSet())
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
        rate(t, if (on) Rating.Like else Rating.None, onError) {}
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
        rate(t, if (on) Rating.Dislike else Rating.None, onError, saved)
    }

    private fun show(id: String, rating: Rating) {
        set(id, rating == Rating.Like)
        dislikedOnAccount.update { if (rating == Rating.Dislike) it + id else it - id }
    }

    private fun rate(t: Track, rating: Rating, onError: (Int) -> Unit, saved: () -> Unit) {
        val id = t.id
        val asked = account.value
        val writes = pending.getOrPut(id) {
            Pending(when (id) {
                in onAccount.value -> Rating.Like
                in dislikedOnAccount.value -> Rating.Dislike
                else -> Rating.None
            })
        }
        writes.count++
        show(id, rating)
        scope.launch {
            writing.withLock {
                if (account.value != asked) return@launch
                try {
                    withContext(Dispatchers.IO) {
                        if (rating == Rating.Dislike) services.api.dislike(id)
                        else services.api.setLike(id, rating == Rating.Like)
                    }
                    if (account.value != asked) return@launch
                    writes.confirmed = rating
                    edited += id
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (account.value == asked) onError(AppModel.messageFor(e))
                    return@launch
                } finally {
                    if (account.value == asked && --writes.count == 0) {
                        pending.remove(id)
                        show(id, writes.confirmed)
                    }
                }
                val liked = rating == Rating.Like
                _taken.emit(Taken(t, liked, asked))
                if (account.value != asked) return@launch
                services.offline.likedIds.put(id, liked)
                services.offline.dislikedIds.put(id, rating == Rating.Dislike)
                saved()
            }
        }
    }

    override fun lookUpLike(id: String) {
        if (!signedIn || listed || id in edited || id in pending || id in lookedUp || id in onAccount.value) return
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
        if (liked == null || id in edited || id in pending || id in lookedUp || account.value != asked) return
        lookedUp += id
        if (liked) {
            set(id, true)
            notDisliked(listOf(id))
        }
    }

    /** Positive evidence only. A like or unlike made here meanwhile takes precedence. */
    fun accountPage(ids: List<String>) {
        val present = ids.filter { id ->
            if (id in edited) return@filter false
            // A page received during a failed write is still evidence for rollback.
            val writes = pending[id]
            if (writes != null) writes.confirmed = Rating.Like
            writes == null
        }
        onAccount.update { it + present }
        notDisliked(present)
    }

    /** The account's Liked list was read: [ids]. */
    fun accountLists(ids: List<String>) {
        accountPage(ids)
        listed = true
        services.offline.likedIds.set(ids)
    }

    /**
     * Signed in, out, or to another channel: its likes are others. With [sameAccount] (the saved
     * session was only read late) the ones kept on the phone are still its own.
     */
    fun accountChanged(sameAccount: Boolean = false) {
        lookedUp.clear()
        edited.clear()
        pending.clear()
        listed = false
        onAccount.value = emptySet()
        dislikedOnAccount.value = emptySet()
        if (!sameAccount) {
            services.offline.likedIds.clear()
            services.offline.dislikedIds.clear()
        }
        account.value++
        if (sameAccount) scope.launch { readDislikes() }
    }

    private fun set(id: String, liked: Boolean) = onAccount.update { if (liked) it + id else it - id }

    companion object {
        @Volatile private var instance: Likes? = null

        fun get(context: Context): Likes = instance ?: synchronized(this) {
            instance ?: Likes(context.applicationContext).also { instance = it }
        }
    }
}
