package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** One song of a saved queue, and why it was there ([mixed]: Smart shuffle put it in). */
data class SavedItem(val track: Track, val origin: Origin, val mixed: Boolean = false)

/**
 * The queue as it was last saved: its songs, the one playing ([index]) and how far into it
 * ([positionMs]), the shuffle and repeat modes, and what it was started from. With shuffle on,
 * [order] is the play order (list indices), so the songs after the current one stay after it.
 */
data class SavedQueue(
    val items: List<SavedItem>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val source: PlaySource? = null,
    val order: List<Int>? = null,
) {
    /**
     * The shuffle order to put back with the queue, or null with shuffle off: the saved one,
     * else (saved before it was kept, or not valid) a fresh one that starts with the current
     * song and the person's added songs after it, so nothing after it is lost.
     */
    fun shuffleOrder(): IntArray? {
        if (!shuffle || items.isEmpty()) return null
        order?.toIntArray()?.let { if (QueueShuffleOrder.isPermutation(it, items.size)) return it }
        val added = (index + 1 until items.size).takeWhile { items[it].origin == Origin.User }
        return QueueShuffleOrder.startOrder(items.size, index, added)
    }

    /** Whether it may come back: not when it stopped on a song that is hidden now. */
    fun allowed(hideExplicit: Boolean): Boolean = !(hideExplicit && items.getOrNull(index)?.track?.explicit == true)
}

/** The song, [lengthMs] long by the player where it doesn't say itself (one from a card on Home); less than nothing is not known. */
internal fun Track.withLength(lengthMs: Long): Track =
    if ((duration ?: 0) > 0 || lengthMs < 1000) this else copy(duration = (lengthMs / 1000).toInt())

/** A [SavedQueue] as JSON and back. */
object QueueJson {
    /** Longer queues keep the songs around the current one (a long radio is cut, not the place in it). */
    const val MAX_ITEMS = 500

    fun encode(q: SavedQueue): JsonObject {
        // Keep at most MAX_ITEMS, from a little before the current song.
        val start = (q.index - 50).coerceIn(0, (q.items.size - MAX_ITEMS).coerceAtLeast(0))
        val kept = q.items.drop(start).take(MAX_ITEMS)
        return buildJsonObject {
            put("v", 1)
            put("index", q.index - start)
            put("position", q.positionMs)
            if (q.shuffle) put("shuffle", true)
            if (q.repeatMode != 0) put("repeat", q.repeatMode)
            // The play order of the songs kept, as indices among them.
            val order = q.order?.takeIf { q.shuffle && QueueShuffleOrder.isPermutation(it.toIntArray(), q.items.size) }
            if (order != null) put("order", JsonArray(order.filter { it - start in kept.indices }.map { JsonPrimitive(it - start) }))
            q.source?.let { s ->
                put(
                    "source",
                    buildJsonObject {
                        put("kind", s.kind.name)
                        put("name", s.name)
                        s.browseId?.let { put("browseId", it) }
                    },
                )
            }
            put(
                "items",
                JsonArray(
                    kept.map { i ->
                        buildJsonObject {
                            put("track", TrackJson.encode(i.track))
                            put("origin", i.origin.name)
                            if (i.mixed) put("mixed", true)
                        }
                    },
                ),
            )
        }
    }

    /** The queue saved in [v], or null when there is none (or it holds no songs). */
    fun decode(v: JsonElement?): SavedQueue? {
        val raw = v["items"].items
        val items = raw.mapNotNull { e ->
            val t = TrackJson.decode(e["track"]) ?: return@mapNotNull null
            val origin = Origin.entries.firstOrNull { it.name == e["origin"].str } ?: Origin.Context
            SavedItem(t, origin, e["mixed"].bool ?: false)
        }
        if (items.isEmpty()) return null
        val source = v["source"].let { s ->
            val kind = SourceKind.entries.firstOrNull { it.name == s["kind"].str }
            val name = s["name"].str
            if (kind != null && name != null) PlaySource(kind, name, s["browseId"].str) else null
        }
        val shuffle = v["shuffle"].bool ?: false
        // Only when every song came back: the indices are the saved list's.
        val order = v["order"].items.map { it.long?.toInt() ?: -1 }
            .takeIf { shuffle && raw.size == items.size && QueueShuffleOrder.isPermutation(it.toIntArray(), items.size) }
        return SavedQueue(
            items = items,
            index = (v["index"].long?.toInt() ?: 0).coerceIn(0, items.size - 1),
            positionMs = (v["position"].long ?: 0L).coerceAtLeast(0L),
            shuffle = shuffle,
            repeatMode = (v["repeat"].long?.toInt() ?: 0).coerceIn(0, 2),
            source = source,
            order = order,
        )
    }
}

/**
 * The queue kept on the phone, so it comes back after the app was closed, the phone restarted
 * or the system ended the app. Read and written off the main thread, one write at a time.
 */
class QueueStore(path: () -> File) {
    private val disk = Dispatchers.IO.limitedParallelism(1)

    // Not tied to the service: a save made as the service ends still finishes.
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val file = JsonFile(path)

    suspend fun read(): SavedQueue? = withContext(disk) { QueueJson.decode(file.read()) }

    fun save(q: SavedQueue?) {
        val json = q?.let(QueueJson::encode)
        scope.launch { if (json == null) file.delete() else file.write(json) }
    }
}
