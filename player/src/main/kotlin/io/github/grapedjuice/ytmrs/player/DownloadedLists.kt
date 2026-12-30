package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** What a downloaded list is. */
enum class SavedKind { Playlist, Album, Podcast }

/**
 * An album, playlist or show that was downloaded, as the phone keeps it to show it with no
 * network: its name, cover and songs in order. [tracks] is empty when the songs aren't known.
 */
data class DownloadedList(
    /** Without the VL a playlist's page id has before it. */
    val id: String,
    val kind: SavedKind,
    val title: String,
    val subtitle: String = "",
    val thumbs: List<Thumb> = emptyList(),
    val tracks: List<String> = emptyList(),
    /** [tracks] were the whole list when noted; not when only the downloads told which there are. */
    val complete: Boolean = false,
)

/** [DownloadedList] entries as `lists.json` holds them, newest first. Plain data, no Android. */
object DownloadedListsJson {
    fun key(id: String): String = id.removePrefix("VL")

    fun encode(list: List<DownloadedList>): JsonElement = JsonArray(
        list.map { l ->
            buildJsonObject {
                put("id", l.id)
                put("kind", l.kind.name)
                put("title", l.title)
                if (l.subtitle.isNotEmpty()) put("subtitle", l.subtitle)
                if (l.thumbs.isNotEmpty()) {
                    put("thumbs", JsonArray(l.thumbs.map { t -> buildJsonObject { put("url", t.url); put("w", t.width); put("h", t.height) } }))
                }
                put("tracks", JsonArray(l.tracks.map { JsonPrimitive(it) }))
                if (l.complete) put("complete", true)
            }
        },
    )

    fun decode(v: JsonElement?): List<DownloadedList> = v.items.mapNotNull { e ->
        val id = e["id"].str ?: return@mapNotNull null
        val kind = SavedKind.entries.firstOrNull { it.name == e["kind"].str } ?: return@mapNotNull null
        DownloadedList(
            id = id,
            kind = kind,
            title = e["title"].str.orEmpty(),
            subtitle = e["subtitle"].str.orEmpty(),
            thumbs = e["thumbs"].items.mapNotNull { t -> Thumb(t["url"].str ?: return@mapNotNull null, t["w"].long?.toInt() ?: 0, t["h"].long?.toInt() ?: 0) },
            tracks = e["tracks"].items.mapNotNull { it.str },
            complete = e["complete"].bool == true,
        )
    }.distinctBy { it.id }

    /** [list] with [l] as its record, whole: it was just downloaded. */
    fun put(list: List<DownloadedList>, l: DownloadedList): List<DownloadedList> =
        listOf(l.copy(id = key(l.id))) + list.filter { it.id != key(l.id) }

    /**
     * [list] after [seen] was loaded from the account. A record takes its name, cover and, when
     * [seen] has all its songs, their order; what [seen] leaves out stays as it was, and so do
     * the downloaded songs of a list none of whose new ones is downloaded. A list with
     * no record gets one when some of [downloads] were downloaded with it.
     */
    fun seen(list: List<DownloadedList>, seen: DownloadedList, downloads: List<Downloaded>): List<DownloadedList> {
        val id = key(seen.id)
        val old = list.firstOrNull { it.id == id }
        if (old != null) {
            var tracks = seen.tracks.ifEmpty { old.tracks }
            var complete = seen.tracks.isNotEmpty() || old.complete
            val have = downloads.mapTo(HashSet()) { it.id }
            // A list that moves on (new episodes): the downloaded songs that left it stay in its record.
            if (tracks.none { it in have }) {
                val left = old.tracks.filter { it in have && it !in tracks }
                if (left.isNotEmpty()) {
                    tracks = tracks + left
                    complete = false
                }
            }
            val new = old.copy(
                title = seen.title.ifBlank { old.title },
                subtitle = seen.subtitle.ifBlank { old.subtitle },
                thumbs = seen.thumbs.ifEmpty { old.thumbs },
                tracks = tracks,
                complete = complete,
            )
            return if (new == old) list else list.map { if (it.id == id) new else it }
        }
        if (seen.title.isBlank()) return list
        // Each song was asked for a millisecond before the one after it in the list.
        val with = downloads.filter { it.listId?.let(::key) == id }.sortedByDescending { it.at }.map { it.id }
        if (with.isEmpty()) return list
        return put(list, seen.copy(tracks = seen.tracks.ifEmpty { with }, complete = seen.tracks.isNotEmpty()))
    }

    /** [list] without the records none of whose songs is among [downloaded]. */
    fun prune(list: List<DownloadedList>, downloaded: Set<String>): List<DownloadedList> =
        list.filter { l -> l.tracks.any { it in downloaded } }
}

/** `lists.json`: the records of the downloaded albums, playlists and shows, next to `downloads.json`. */
class DownloadedLists(path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)
    private val _entries = MutableStateFlow<List<DownloadedList>>(emptyList())
    val entries: StateFlow<List<DownloadedList>> = _entries.asStateFlow()
    private var read = false

    private val _covers = MutableSharedFlow<List<Thumb>>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each cover a record got, to be kept for when there is no network. */
    val covers: SharedFlow<List<Thumb>> = _covers.asSharedFlow()

    init {
        scope.launch { load() }
    }

    private fun load() {
        if (read) return
        read = true
        _entries.value = DownloadedListsJson.decode(file.read())
    }

    /** Waits until the file is read and what was asked for before is done. */
    suspend fun loaded() = withContext(disk) { load() }

    // One at a time on [disk], after the file is read.
    private fun change(f: (List<DownloadedList>) -> List<DownloadedList>) {
        scope.launch {
            load()
            val before = _entries.value
            val after = f(before)
            if (after == before) return@launch
            _entries.value = after
            file.write(DownloadedListsJson.encode(after))
            val had = before.associate { it.id to it.thumbs }
            for (l in after) if (l.thumbs.isNotEmpty() && had[l.id] != l.thumbs) _covers.tryEmit(l.thumbs)
        }
    }

    fun put(l: DownloadedList) = change { DownloadedListsJson.put(it, l) }

    fun seen(lists: List<DownloadedList>, downloads: List<Downloaded>) =
        change { all -> lists.fold(all) { now, l -> DownloadedListsJson.seen(now, l, downloads) } }

    /** [downloaded] is read in turn with the other changes, so a record put meanwhile is kept. */
    fun prune(downloaded: () -> Set<String>) = change { DownloadedListsJson.prune(it, downloaded()) }

    fun clear() = change { emptyList() }
}

/**
 * `liked.json`: the ids of the songs liked on the account, newest first, as last read, so the
 * downloaded ones among them are known with no network.
 */
class LikedIds(path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)
    private val _ids = MutableStateFlow<List<String>>(emptyList())
    val ids: StateFlow<List<String>> = _ids.asStateFlow()
    private var read = false

    init {
        scope.launch { load() }
    }

    private fun load() {
        if (read) return
        read = true
        _ids.value = file.read().items.mapNotNull { it.str }
    }

    suspend fun loaded() = withContext(disk) { load() }

    private fun change(f: (List<String>) -> List<String>) {
        scope.launch {
            load()
            val after = f(_ids.value)
            if (after == _ids.value) return@launch
            _ids.value = after
            file.write(JsonArray(after.map { JsonPrimitive(it) }))
        }
    }

    /** The account's Liked list was read. */
    fun set(ids: List<String>) = change { ids.distinct() }

    fun put(id: String, liked: Boolean) = change { l -> if (liked) listOf(id) + (l - id) else l - id }

    fun add(ids: Collection<String>) = change { l -> (ids + l).distinct() }

    fun remove(ids: Set<String>) = change { l -> l.filter { it !in ids } }

    /** Another account: its likes are others. */
    fun clear() = change { emptyList() }
}
