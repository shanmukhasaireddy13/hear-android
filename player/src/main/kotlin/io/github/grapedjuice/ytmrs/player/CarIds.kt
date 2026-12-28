/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

/**
 * The names of what the car is shown. A list is one of the tree's own ("liked"), or a kind and
 * an id ("playlist/PL12"). A song in it is the list, a slash and the song ("playlist/PL12/dQw4"),
 * so that a press plays the rest of the list after it. "shuffle/" and a list is that list mixed.
 *
 * The song is what comes after the last slash and the kind what comes before the first, because
 * a search can have slashes of its own ("search/AC/DC/dQw4").
 */
internal object CarIds {
    const val ROOT = "root"
    const val HOME = "home"
    const val LIBRARY = "library"
    const val LIKED = "liked"
    const val DOWNLOADS = "downloads"
    const val RECENT = "recent"
    const val PLAYLISTS = "playlists"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"

    const val PLAYLIST = "playlist"
    const val LOCAL = "local"
    const val ALBUM = "album"
    const val ARTIST = "artist"
    const val SEARCH = "search"
    private const val SHUFFLE = "shuffle"

    /** The lists of songs with a name of their own. */
    private val named = setOf(HOME, RECENT, LIKED, DOWNLOADS)

    /** The kinds of list that take an id. */
    private val kinds = setOf(PLAYLIST, LOCAL, ALBUM, ARTIST, SEARCH)

    /** The nodes that hold other nodes, and no songs to play from. */
    private val folders = setOf(ROOT, LIBRARY, PLAYLISTS, ALBUMS, ARTISTS)

    fun list(kind: String, id: String): String = "$kind/$id"

    fun song(list: String, id: String): String = "$list/$id"

    fun shuffle(list: String): String = "$SHUFFLE/$list"

    /** Whether [id] is a list of songs. */
    fun isList(id: String): Boolean = id in named || (id.substringBefore('/') in kinds && id.substringAfter('/', "").isNotEmpty())

    /** Whether [id] is a node the car can open. */
    fun isNode(id: String): Boolean = id in folders || isList(id)

    /** A list's kind: its own name, or what comes before its id. */
    fun kind(list: String): String = list.substringBefore('/')

    /** A list's id within its [kind], empty for the tree's own. */
    fun key(list: String): String = list.substringAfter('/', "")

    /** What a press on [id] plays, or null when it is none of ours (a song's own id, as the app sends it). */
    fun play(id: String): CarPlay? {
        if (id.startsWith("$SHUFFLE/")) return id.removePrefix("$SHUFFLE/").takeIf(::isList)?.let { CarPlay(it, null, shuffle = true) }
        val list = id.substringBeforeLast('/', "")
        val song = id.substringAfterLast('/')
        return if (song.isNotEmpty() && isList(list)) CarPlay(list, song, shuffle = false) else null
    }
}

/** A press in the car: the [song] of [list], or the whole list, mixed when [shuffle] is set. */
internal data class CarPlay(val list: String, val song: String?, val shuffle: Boolean) {
    /** Played as in the app: a song from Home or a search goes on with its radio, one from a list with the list. */
    val radio: Boolean get() = song != null && (list == CarIds.HOME || CarIds.kind(list) == CarIds.SEARCH)
}

internal object CarPages {
    /** The most a list gives when the car asks for all of it at once: more would not fit in one message between apps. */
    const val MOST = 400

    /** Page [page] of [all], [size] at a time. Anything the car makes up beyond the end is empty. */
    fun <T> page(all: List<T>, page: Int, size: Int): List<T> {
        if (page < 0 || size < 1) return emptyList()
        val step = size.coerceAtMost(MOST)
        val from = page.toLong() * step
        if (from >= all.size) return emptyList()
        return all.subList(from.toInt(), (from + step).coerceAtMost(all.size.toLong()).toInt()).toList()
    }
}
