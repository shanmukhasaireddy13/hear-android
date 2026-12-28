package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.flow.Flow

/**
 * The listener's library, which the app keeps and the playback service asks: for the
 * notification, the widgets and the car, all of which work with no screen open. The app gives
 * it in [YtmServices.libraryOf]. Called on the main thread.
 */
interface AppLibrary {
    /** Ticks when [isLiked] or [isDisliked] may answer differently. */
    val likeChanges: Flow<*>

    /** Whether the song [id] is liked: on the account while signed in, else on the phone. */
    fun isLiked(id: String): Boolean

    /** Likes [track], or takes the like back. [isLiked] says so at once; a change the account refuses is undone. */
    fun setLiked(track: Track, on: Boolean)

    /** Whether the song [id] is disliked, as far as is known here. */
    fun isDisliked(id: String): Boolean

    /** Dislikes [track], or takes the dislike back, as [setLiked]. [saved] hears that it is kept. */
    fun setDisliked(track: Track, on: Boolean, saved: () -> Unit)

    /** Finds out from the account whether [id] is liked, when nothing here knows yet. */
    fun lookUpLike(id: String)

    /** Ticks once, and again when a song was put in the liked songs or taken out. */
    val likedListChanges: Flow<*>

    /** Ticks once the account is known (or that there is none), and again when it is another one. */
    val accountChanges: Flow<*>

    /** Ticks once, and again when the playlists kept on the phone change. */
    val playlistChanges: Flow<*>

    /** The songs liked on the phone, newest first, which are the liked songs while signed out. From any thread. */
    suspend fun phoneLikes(): List<Track>

    /** The playlists kept on the phone. From any thread. */
    suspend fun phonePlaylists(): List<PhonePlaylist>
}

/** A playlist kept on the phone. */
class PhonePlaylist(val id: String, val name: String, val tracks: List<Track>)
