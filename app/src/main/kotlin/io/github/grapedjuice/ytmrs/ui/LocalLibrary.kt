package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.player.JsonFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Likes and dislikes kept on the phone while signed out. Liked songs keep what is needed to
 * list them (newest first, in `likes.json`); dislikes are ids. Read once off the main thread.
 */
class LocalLibrary(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("library", Context.MODE_PRIVATE) }
    private val likesFile = JsonFile { File(app.filesDir, "likes.json") }

    private val _likedTracks = MutableStateFlow<List<Track>>(emptyList())
    /** The liked songs, newest first. */
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()
    private val _liked = MutableStateFlow<Set<String>>(emptySet())
    val liked: StateFlow<Set<String>> = _liked.asStateFlow()
    private val _disliked = MutableStateFlow<Set<String>>(emptySet())
    val disliked: StateFlow<Set<String>> = _disliked.asStateFlow()

    /** Ids liked by an older version, which kept no titles: the Library fills them in. */
    var bareIds: List<String> = emptyList()
        private set

    /** Done once the saved likes are read: until then a liked song looks like it is not. */
    val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            val saved = TrackJson.decodeList(likesFile.read())
            val old = prefs.getStringSet(LIKED, emptySet()).orEmpty().filter { id -> saved.none { it.id == id } }
            bareIds = old
            val all = (_likedTracks.value + saved + old.map { Track(it, "") }).distinctBy { it.id }
            _likedTracks.value = all
            _liked.value = all.map { it.id }.toSet()
            _disliked.value = _disliked.value + prefs.getStringSet(DISLIKED, emptySet()).orEmpty()
        }.invokeOnCompletion { loaded.complete(Unit) }
    }

    /** Likes or unlikes [t]; true when it is liked now. A like clears a dislike. */
    fun toggleLike(t: Track): Boolean {
        val on = t.id !in _liked.value
        setLiked(t, on)
        return on
    }

    fun setLiked(t: Track, on: Boolean) {
        _likedTracks.value = if (on) listOf(t) + _likedTracks.value.filter { it.id != t.id } else _likedTracks.value.filter { it.id != t.id }
        _liked.value = _likedTracks.value.map { it.id }.toSet()
        if (on && t.id in _disliked.value) _disliked.value = _disliked.value - t.id
        save()
    }

    /** Dislikes or clears the dislike of [id]; true when it is disliked now. A dislike clears a like. */
    fun toggleDislike(id: String): Boolean {
        val on = id !in _disliked.value
        _disliked.value = if (on) _disliked.value + id else _disliked.value - id
        if (on && id in _liked.value) {
            _likedTracks.value = _likedTracks.value.filter { it.id != id }
            _liked.value = _liked.value - id
        }
        save()
        return on
    }

    /** Fills in an older like's title and the rest, once found. */
    fun fill(t: Track) {
        _likedTracks.value = _likedTracks.value.map { if (it.id == t.id && it.title.isEmpty()) t else it }
        bareIds = bareIds - t.id
        save()
    }

    private fun save() {
        val l = _likedTracks.value
        val d = _disliked.value
        scope.launch {
            likesFile.write(TrackJson.encodeList(l))
            prefs.edit { putStringSet(LIKED, l.map { it.id }.toSet()).putStringSet(DISLIKED, d) }
        }
    }

    private companion object {
        const val LIKED = "liked"
        const val DISLIKED = "disliked"
    }
}
