package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.innertube.Track

/** The songs picked in a list, while several are being picked: by row, as a list can hold a song twice. */
@Stable
class SongPicks {
    /** Rows are picked with a tap. */
    var on by mutableStateOf(false)
        private set
    var keys by mutableStateOf(emptySet<String>())
        private set

    fun start(first: String? = null) {
        on = true
        keys = setOfNotNull(first)
    }

    fun stop() {
        on = false
        keys = emptySet()
    }

    fun toggle(key: String) {
        keys = if (key in keys) keys - key else keys + key
    }

    /** Picks all of [shown], or none of them when all are picked already. */
    fun all(shown: List<String>) {
        keys = if (keys.containsAll(shown)) keys - shown.toSet() else keys + shown
    }

    /** What is picked of [tracks], in the list's order; [rowKeys] are their keys. A row that is gone counts no longer. */
    fun of(tracks: List<Track>, rowKeys: List<String>): List<Int> = tracks.indices.filter { rowKeys[it] in keys }

    companion object {
        /** A key for each row that stays its own as the list changes: the playlist's own id for it, else the song and which copy this is. */
        fun rowKeys(tracks: List<Track>): List<String> {
            val seen = HashMap<String, Int>()
            return tracks.map { t ->
                t.setVideoId ?: seen.getOrDefault(t.id, 0).let { n ->
                    seen[t.id] = n + 1
                    "${t.id}-$n"
                }
            }
        }
    }
}
