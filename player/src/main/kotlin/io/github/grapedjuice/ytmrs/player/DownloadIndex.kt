package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.double
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * A downloaded (or downloading) song as the phone keeps it: the song itself, so Library ›
 * Downloaded lists it with no network, when it was asked for, and once its file is complete
 * what playing it needs ([mime], [size], [loudnessDb]).
 */
data class Downloaded(
    val track: Track,
    /** When the download was asked for (ms since 1970). */
    val at: Long,
    /** The album or playlist it was downloaded with, if any. */
    val listId: String? = null,
    val mime: String? = null,
    /** Bytes; 0 until the file is complete. */
    val size: Long = 0,
    val loudnessDb: Float? = null,
    /** The audio provider its file is from, by its id; null for YouTube's. */
    val from: String? = null,
    /** The song whose audio the file is, when [track] is a music video that has one. */
    val song: Track? = null,
) {
    val id: String get() = track.id
}

/** [Downloaded] entries as `downloads.json` holds them, newest first. Plain data, no Android. */
object DownloadsJson {
    fun encode(list: List<Downloaded>): JsonElement = JsonArray(
        list.map { d ->
            buildJsonObject {
                put("track", TrackJson.encode(d.track))
                put("at", d.at)
                d.listId?.let { put("list", it) }
                d.mime?.let { put("mime", it) }
                if (d.size > 0) put("size", d.size)
                d.loudnessDb?.let { put("loudness", it) }
                d.from?.let { put("from", it) }
                d.song?.let { put("song", TrackJson.encode(it)) }
            }
        },
    )

    fun decode(v: JsonElement?): List<Downloaded> = v.items.mapNotNull { e ->
        val track = TrackJson.decode(e["track"]) ?: return@mapNotNull null
        Downloaded(
            track = track,
            at = e["at"].long ?: 0,
            listId = e["list"].str,
            mime = e["mime"].str,
            size = e["size"].long ?: 0,
            loudnessDb = e["loudness"].double?.toFloat(),
            from = e["from"].str,
            song = TrackJson.decode(e["song"]),
        )
    }.distinctBy { it.id }.sortedByDescending { it.at }

    /** [list] with [d] in it (asked again: it keeps its place in time unless [d] is newer). */
    fun put(list: List<Downloaded>, d: Downloaded): List<Downloaded> {
        val old = list.firstOrNull { it.id == d.id }
        val merged = if (old == null) d else d.copy(mime = d.mime ?: old.mime, size = if (d.size > 0) d.size else old.size, loudnessDb = d.loudnessDb ?: old.loudnessDb, listId = d.listId ?: old.listId, from = d.from ?: old.from, song = d.song ?: old.song)
        return (listOf(merged) + list.filter { it.id != d.id }).sortedByDescending { it.at }
    }

    /** [list] with [id]'s file recorded as complete. */
    fun finish(list: List<Downloaded>, id: String, mime: String, size: Long, loudnessDb: Float?, from: String? = null, song: Track? = null): List<Downloaded> =
        list.map { if (it.id == id) it.copy(mime = mime, size = size, loudnessDb = loudnessDb, from = from, song = song) else it }
}

/**
 * `downloads.json`: the songs downloaded to this phone, with what they are. The files
 * themselves are in [Offline]'s cache; this is what lists and plays them with no network.
 */
class DownloadIndex(path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)
    private val _entries = MutableStateFlow<List<Downloaded>>(emptyList())

    /** Newest first. */
    val entries: StateFlow<List<Downloaded>> = _entries.asStateFlow()

    @Volatile private var byId: Map<String, Downloaded> = emptyMap()
    private var loaded = false

    init {
        scope.launch { load() }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val saved = DownloadsJson.decode(file.read())
        // What was added while this loaded stays on top.
        set((_entries.value + saved).distinctBy { it.id })
    }

    private fun set(list: List<Downloaded>) {
        _entries.value = list
        byId = list.associateBy { it.id }
    }

    /** Runs [f] on the entries once the file is read, off the main thread. */
    fun whenLoaded(f: (List<Downloaded>) -> Unit) {
        scope.launch {
            load()
            f(_entries.value)
        }
    }

    /** Waits until the file is read. */
    suspend fun loaded() = withContext(disk) { load() }

    /** The entry of [id], from any thread (the playback thread asks). */
    operator fun get(id: String): Downloaded? = byId[id]

    /** The music video kept as the song [id] ([Downloaded.song]), from any thread. */
    fun keeping(id: String): Downloaded? = entries.value.firstOrNull { it.song?.id == id }

    /**
     * The entry [id] plays from: its own, else that of a music video kept as it, which is all
     * that is known of the file once the song is what's queued. [whole]: whether an entry's file is.
     */
    fun playing(id: String, whole: (Downloaded) -> Boolean): Downloaded? =
        get(id)?.takeIf(whole) ?: entries.value.firstOrNull { it.song?.id == id && whole(it) }

    private fun change(f: (List<Downloaded>) -> List<Downloaded>) {
        synchronized(this) { set(f(_entries.value)) }
        scope.launch {
            load()
            file.write(DownloadsJson.encode(_entries.value))
        }
    }

    fun add(track: Track, listId: String?, now: Long) = change { DownloadsJson.put(it, Downloaded(track, now, listId)) }

    fun finish(id: String, mime: String, size: Long, loudnessDb: Float?, from: String? = null, song: Track? = null) =
        change { DownloadsJson.finish(it, id, mime, size, loudnessDb, from, song) }

    fun remove(id: String) = change { l -> l.filter { it.id != id } }

    fun clear() = change { emptyList() }
}
