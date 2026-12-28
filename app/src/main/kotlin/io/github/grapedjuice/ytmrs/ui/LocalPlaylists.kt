package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.player.JsonFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** A playlist kept on the phone. [updated] is when it last changed (ms). */
data class LocalPlaylist(val id: String, val name: String, val tracks: List<Track>, val created: Long, val updated: Long)

/** What can be done to the phone's playlists: each change returns the new list, the old one untouched. */
object PlaylistOps {
    /** Longest a name may be. */
    const val MAX_NAME = 150

    /** Most songs a playlist holds. */
    const val MAX_SONGS = 5000

    fun cleanName(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

    /** A new playlist (first in the list); unchanged when the name is blank. */
    fun create(all: List<LocalPlaylist>, id: String, name: String, now: Long, first: List<Track> = emptyList()): List<LocalPlaylist> {
        val n = cleanName(name)
        if (n.isEmpty()) return all
        return listOf(LocalPlaylist(id, n, first.distinctBy { it.id }.take(MAX_SONGS), now, now)) + all
    }

    fun rename(all: List<LocalPlaylist>, id: String, name: String, now: Long): List<LocalPlaylist> {
        val n = cleanName(name)
        if (n.isEmpty()) return all
        return all.map { if (it.id == id) it.copy(name = n, updated = now) else it }
    }

    fun delete(all: List<LocalPlaylist>, id: String): List<LocalPlaylist> = all.filter { it.id != id }

    /** Adds [t] at the end, unless the playlist has it already or is full. */
    fun add(all: List<LocalPlaylist>, id: String, t: Track, now: Long): List<LocalPlaylist> = all.map { p ->
        if (p.id != id || p.tracks.any { it.id == t.id } || p.tracks.size >= MAX_SONGS) p else p.copy(tracks = p.tracks + t, updated = now)
    }

    /** Adds those of [tracks] the playlist does not have, in their order, up to what it holds. */
    fun addAll(all: List<LocalPlaylist>, id: String, tracks: List<Track>, now: Long): List<LocalPlaylist> = all.map { p ->
        val has = if (p.id == id) p.tracks.mapTo(HashSet()) { it.id } else HashSet()
        val new = if (p.id == id) tracks.filter { has.add(it.id) }.take((MAX_SONGS - p.tracks.size).coerceAtLeast(0)) else emptyList()
        if (new.isEmpty()) p else p.copy(tracks = p.tracks + new, updated = now)
    }

    fun remove(all: List<LocalPlaylist>, id: String, index: Int, now: Long): List<LocalPlaylist> = all.map { p ->
        if (p.id != id || index !in p.tracks.indices) p else p.copy(tracks = p.tracks.filterIndexed { i, _ -> i != index }, updated = now)
    }

    /** Puts the song at [from] at [to] (both in the list before the move). */
    fun move(all: List<LocalPlaylist>, id: String, from: Int, to: Int, now: Long): List<LocalPlaylist> = all.map { p ->
        if (p.id != id || from !in p.tracks.indices || to !in p.tracks.indices || from == to) {
            p
        } else {
            val l = p.tracks.toMutableList()
            l.add(to, l.removeAt(from))
            p.copy(tracks = l, updated = now)
        }
    }

    /** Takes the song [songId] out; [at] hears where it was (it is not called when the song is not there). */
    fun removeSong(all: List<LocalPlaylist>, id: String, songId: String, now: Long, at: (Int) -> Unit = {}): List<LocalPlaylist> = all.map { p ->
        val i = if (p.id == id) p.tracks.indexOfFirst { it.id == songId } else -1
        if (i < 0) p else p.copy(tracks = p.tracks.filterIndexed { j, _ -> j != i }, updated = now).also { at(i) }
    }

    /** Takes the songs [songIds] out; [gone] hears each with the place it had. */
    fun removeSongs(all: List<LocalPlaylist>, id: String, songIds: Set<String>, now: Long, gone: (List<Pair<Int, Track>>) -> Unit = {}): List<LocalPlaylist> = all.map { p ->
        val out = if (p.id == id) p.tracks.withIndex().filter { it.value.id in songIds }.map { it.index to it.value } else emptyList()
        if (out.isEmpty()) p else p.copy(tracks = p.tracks.filter { it.id !in songIds }, updated = now).also { gone(out) }
    }

    /** Puts a removed song back where it was; not a second time when it is back already. */
    fun insert(all: List<LocalPlaylist>, id: String, index: Int, t: Track, now: Long): List<LocalPlaylist> = all.map { p ->
        if (p.id != id || p.tracks.any { it.id == t.id }) p else p.copy(tracks = p.tracks.toMutableList().apply { add(index.coerceIn(0, size), t) }, updated = now)
    }

    fun encode(all: List<LocalPlaylist>): JsonElement = JsonArray(
        all.map { p ->
            buildJsonObject {
                put("id", p.id)
                put("name", p.name)
                put("created", p.created)
                put("updated", p.updated)
                put("tracks", TrackJson.encodeList(p.tracks))
            }
        },
    )

    fun decode(v: JsonElement?): List<LocalPlaylist> = v.items.mapNotNull { o ->
        LocalPlaylist(
            id = o["id"].str ?: return@mapNotNull null,
            name = o["name"].str.orEmpty(),
            tracks = TrackJson.decodeList(o["tracks"]),
            created = o["created"].long ?: 0,
            updated = o["updated"].long ?: 0,
        )
    }
}

/** The playlists kept on the phone, in `playlists.json`. Read once off the main thread. */
class LocalPlaylists(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile { File(app.filesDir, "playlists.json") }
    private val _all = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val all: StateFlow<List<LocalPlaylist>> = _all.asStateFlow()

    /** Done once the saved playlists are read. */
    val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            val saved = PlaylistOps.decode(file.read())
            _all.update { now -> (now + saved).distinctBy { it.id } }
        }.invokeOnCompletion { loaded.complete(Unit) }
    }

    fun get(id: String): LocalPlaylist? = _all.value.firstOrNull { it.id == id }

    private fun change(f: (List<LocalPlaylist>, Long) -> List<LocalPlaylist>) {
        _all.update { f(it, System.currentTimeMillis()) }
        // As they are when it is written: a change made before the saved ones were read has them too by then.
        scope.launch { file.write(PlaylistOps.encode(_all.value)) }
    }

    /** A new playlist named [name], with [first] in it: its id. */
    fun create(name: String, first: List<Track> = emptyList()): String {
        val id = "local-" + java.util.UUID.randomUUID().toString()
        change { all, now -> PlaylistOps.create(all, id, name, now, first) }
        return id
    }

    fun rename(id: String, name: String) = change { all, now -> PlaylistOps.rename(all, id, name, now) }

    fun delete(id: String) = change { all, _ -> PlaylistOps.delete(all, id) }

    /** False when the playlist has the song already (or is full). */
    fun add(id: String, t: Track): Boolean {
        val before = get(id)?.tracks?.size ?: return false
        change { all, now -> PlaylistOps.add(all, id, t, now) }
        return (get(id)?.tracks?.size ?: 0) > before
    }

    fun remove(id: String, index: Int) = change { all, now -> PlaylistOps.remove(all, id, index, now) }

    /** Takes the song out by its id: where it was, or null when the playlist did not have it. */
    fun removeSong(id: String, songId: String): Int? {
        var at: Int? = null
        change { all, now -> PlaylistOps.removeSong(all, id, songId, now) { at = it } }
        return at
    }

    /** Adds those of [tracks] the playlist does not have: how many that was. */
    fun addAll(id: String, tracks: List<Track>): Int {
        val before = get(id)?.tracks?.size ?: return 0
        change { all, now -> PlaylistOps.addAll(all, id, tracks, now) }
        return (get(id)?.tracks?.size ?: before) - before
    }

    /** Takes the songs [songIds] out: each with the place it had, first to last, for [insertAll] to put back. */
    fun removeSongs(id: String, songIds: Set<String>): List<Pair<Int, Track>> {
        var out = emptyList<Pair<Int, Track>>()
        change { all, now -> PlaylistOps.removeSongs(all, id, songIds, now) { out = it } }
        return out
    }

    /** Puts songs [removeSongs] took out back in their places. */
    fun insertAll(id: String, songs: List<Pair<Int, Track>>) = change { all, now -> songs.fold(all) { l, (i, t) -> PlaylistOps.insert(l, id, i, t, now) } }

    fun insert(id: String, index: Int, t: Track) = change { all, now -> PlaylistOps.insert(all, id, index, t, now) }

    fun move(id: String, from: Int, to: Int) = change { all, now -> PlaylistOps.move(all, id, from, to, now) }

    /** Brings back a deleted playlist. */
    fun restore(p: LocalPlaylist) = change { all, _ -> if (all.any { it.id == p.id }) all else listOf(p) + all }
}
