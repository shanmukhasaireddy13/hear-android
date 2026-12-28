package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Target

/** A name for what a card opens, the same each time it is loaded: what a list keeps its place by. */
internal val Target.listKey: String
    get() = when (this) {
        is Target.Song -> "song ${track.id}"
        is Target.Album -> "album $id"
        is Target.Playlist -> "playlist $id"
        is Target.Artist -> "artist $id"
    }

/**
 * A key for each of [items], from its [name]. A list may not have a key twice, and YouTube can
 * list a thing twice: a second one of the same name is numbered.
 */
internal fun <T> distinctKeys(items: List<T>, name: (T) -> String): List<String> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val n = name(item)
        val nth = (seen[n] ?: 0) + 1
        seen[n] = nth
        if (nth == 1) n else "$n\n$nth"
    }
}
