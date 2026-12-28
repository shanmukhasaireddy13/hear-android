package io.github.grapedjuice.ytmrs.player

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * The song playing, or the last one, as the widgets and the Quick Settings tile show it. They
 * outlive the app, so it is kept on disk too and is right after a restart of the phone.
 */
data class PlayingNow(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    /** The cover's address, in the size the queue has it. */
    val cover: String? = null,
    /** Set to play, whether or not the song has loaded yet: a press on Play shows at once. */
    val playing: Boolean = false,
    val hasNext: Boolean = false,
    val liked: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** The position moves on from [positionMs], which was read at [at] (the phone's time since it started), at [speed]. */
    val moving: Boolean = false,
    val at: Long = 0,
    val speed: Float = 1f,
) {
    /** How far the song is at [now], 0 to 1; 0 when its length is not known. */
    fun progress(now: Long): Float {
        if (durationMs <= 0) return 0f
        val position = if (moving) positionMs + ((now - at).coerceAtLeast(0) * speed).toLong() else positionMs
        return (position.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** As it is once nothing plays: after the service is gone, or read from disk. */
    fun stopped(): PlayingNow = copy(playing = false, moving = false)

    /** Whether [other] looks the same but for how far the song is. */
    fun sameButPlace(other: PlayingNow?): Boolean =
        other != null && copy(positionMs = 0, at = 0) == other.copy(positionMs = 0, at = 0)

    fun encode(): JsonElement = buildJsonObject {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        cover?.let { put("cover", it) }
        put("hasNext", hasNext)
        put("liked", liked)
        put("position", positionMs)
        put("duration", durationMs)
    }

    companion object {
        /** Reads what [encode] wrote: always [stopped]. Null when there is no song in it. */
        fun decode(v: JsonElement?): PlayingNow? = PlayingNow(
            id = v["id"].str?.takeIf { it.isNotEmpty() } ?: return null,
            title = v["title"].str.orEmpty(),
            artist = v["artist"].str.orEmpty(),
            album = v["album"].str.orEmpty(),
            cover = v["cover"].str,
            hasNext = v["hasNext"].bool ?: false,
            liked = v["liked"].bool ?: false,
            positionMs = (v["position"].long ?: 0).coerceAtLeast(0),
            durationMs = (v["duration"].long ?: 0).coerceAtLeast(0),
        )
    }
}

/**
 * Keeps [PlayingNow] for the whole process. It needs nothing else of the app, so drawing a
 * widget after the phone starts reads one small file and no more.
 */
class PlayingNowStore internal constructor(path: () -> File) {
    private val file = JsonFile(path)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val reading = CompletableDeferred<Unit>()
    private val _now = MutableStateFlow<PlayingNow?>(null)

    /** Null until it is read ([read] waits for that), and while nothing has played yet. */
    val now: StateFlow<PlayingNow?> = _now.asStateFlow()

    init {
        scope.launch {
            try {
                // Something may play already: that is newer.
                _now.compareAndSet(null, PlayingNow.decode(file.read()))
            } finally {
                reading.complete(Unit)
            }
        }
    }

    suspend fun read(): PlayingNow? {
        reading.await()
        return _now.value
    }

    internal fun publish(playing: PlayingNow) {
        val before = _now.value
        _now.value = playing
        // The place alone is saved when the song stops, not each time it is looked at.
        if (playing.sameButPlace(before) && playing.playing) return
        scope.launch { file.write(playing.encode()) }
    }

    companion object {
        @Volatile private var instance: PlayingNowStore? = null

        fun get(context: Context): PlayingNowStore = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app -> PlayingNowStore { File(app.filesDir, "playing.json") } }.also { instance = it }
        }
    }
}
