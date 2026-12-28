package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The songs of which the cache of played songs holds a whole file, so they play without a
 * network. Kept up as the cache changes, so that a list can ask for each of its rows without a
 * look into the cache. [added], [removed] and [opened] are called with the cache's lock held.
 */
@OptIn(UnstableApi::class)
internal class KeptSongs(
    /** Whether songs are kept at all: while they aren't, what is there is not played. */
    private val on: () -> Boolean = { true },
) {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())

    /** Their ids; empty until the cache is [opened]. */
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    /** The whole files, by what the cache calls them: there can be more than one of a song. */
    private val files = HashSet<String>()
    private var open = false

    /** The cache has told of everything that was in it. */
    fun opened() {
        open = true
        _ids.value = files.mapTo(HashSet(), SongKey::song)
    }

    /** A piece of the file [key] came in, or something was noted beside it. */
    fun added(cache: Cache, key: String) {
        if (key in files || !on() || !SongCopies.playable(cache, key)) return
        files += key
        if (open) _ids.update { it + SongKey.song(key) }
    }

    /** A piece of the file [key] is gone, so it is whole no more. */
    fun removed(key: String) {
        if (!files.remove(key)) return
        val id = SongKey.song(key)
        if (open && files.none { SongKey.song(it) == id }) _ids.update { it - id }
    }

    /** The files of the song [id] would not play, and go before it is played again. Any thread. */
    fun doubted(id: String) = _ids.update { it - id }
}
