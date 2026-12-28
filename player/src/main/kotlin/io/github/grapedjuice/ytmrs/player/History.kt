package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException

/** A JSON file written whole: to a temporary file first, then moved over the old one. */
class JsonFile(private val file: () -> File) {
    fun read(): JsonElement? = try {
        val f = file()
        if (f.exists()) TrackJson.read(f.readText()) else null
    } catch (_: IOException) {
        null
    }

    fun write(v: JsonElement) {
        try {
            val f = file()
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(TrackJson.write(v))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (_: IOException) {
            // A full disk only costs what was not saved.
        }
    }

    fun delete() {
        file().delete()
    }
}

/** Songs played on this phone, newest first, each once, at most [max]. */
object HistoryList {
    const val MAX = 200

    fun record(list: List<Track>, t: Track, max: Int = MAX): List<Track> =
        (listOf(t) + list.filter { it.id != t.id }).take(max)

    /** Most songs whose plays are counted; the least played go first. */
    const val MAX_COUNTS = 2000

    /** [counts] with one more play of [id], kept to [max] songs. */
    fun count(counts: Map<String, Int>, id: String, max: Int = MAX_COUNTS): Map<String, Int> {
        val next = LinkedHashMap(counts)
        next[id] = (next[id] ?: 0) + 1
        if (next.size <= max) return next
        val drop = next.entries.filter { it.key != id }.sortedBy { it.value }.take(next.size - max).map { it.key }.toSet()
        return next.filterKeys { it !in drop }
    }
}

/**
 * The phone's own play history: what played, newest first, kept to [HistoryList.MAX] songs.
 * Recorded by the playback service; read once off the main thread.
 */
class History(path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)
    private val countFile = JsonFile { File(path().parentFile, "play_counts.json") }
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()
    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** How many times each song has played on this phone (for Library's Most played). */
    val counts: StateFlow<Map<String, Int>> = _counts.asStateFlow()
    private var loaded = false

    init {
        scope.launch { load() }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val saved = TrackJson.decodeList(file.read())
        // Plays recorded while this loaded come first.
        _tracks.value = (_tracks.value + saved).distinctBy { it.id }.take(HistoryList.MAX)
        val savedCounts = (countFile.read() as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.intOrNull?.let { k to it } }?.toMap().orEmpty()
        _counts.value = savedCounts.toMutableMap().apply { for ((k, v) in _counts.value) merge(k, v, Int::plus) }
    }

    fun record(t: Track) {
        if (t.id.isEmpty()) return
        _tracks.value = HistoryList.record(_tracks.value, t)
        _counts.value = HistoryList.count(_counts.value, t.id)
        scope.launch {
            load()
            save()
        }
    }

    /** Takes the songs [ids] out, and what they were counted as. */
    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            load()
            _tracks.value = _tracks.value.filter { it.id !in ids }
            _counts.value = _counts.value - ids
            save()
        }
    }

    /** Puts [t] back where it was: before the first song that [older] says played before it. Not when it is there. */
    fun putBack(t: Track, older: (Track) -> Boolean) {
        scope.launch {
            load()
            val list = _tracks.value
            if (list.any { it.id == t.id }) return@launch
            val at = list.indexOfFirst(older).takeIf { it >= 0 } ?: list.size
            _tracks.value = (list.take(at) + t + list.drop(at)).take(HistoryList.MAX)
            save()
        }
    }

    private fun save() {
        file.write(TrackJson.encodeList(_tracks.value))
        countFile.write(JsonObject(_counts.value.mapValues { JsonPrimitive(it.value) }))
    }

    fun clear() {
        _tracks.value = emptyList()
        _counts.value = emptyMap()
        scope.launch {
            file.delete()
            countFile.delete()
        }
    }
}
