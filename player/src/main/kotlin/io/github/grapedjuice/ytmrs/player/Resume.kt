package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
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
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** A song and how far into it it was left, in seconds. */
data class ResumePoint(val id: String, val at: Int)

/**
 * Long songs (podcast episodes, long mixes) pick up where they were left: played again later,
 * they start from there instead of from the top. A song is long by its length, since episodes
 * come in through many lists that don't mark them. The one left longest ago is first; the lists
 * are written as the desktop app writes them.
 */
object ResumePoints {
    /** From this long on, in seconds, a song is one people come back to rather than play through. */
    const val LONG = 20 * 60

    /** Less than this far in isn't worth coming back to, and this close to the end it starts from the top next time. */
    private const val MARGIN = 60

    /** How many songs are remembered. */
    const val KEPT = 200

    /**
     * Song [id], [length] seconds long, was left [at] seconds in. Left in its first minute
     * (skipped past, or it never got going), where it was left before still holds.
     */
    fun note(points: List<ResumePoint>, id: String, at: Int, length: Int): List<ResumePoint> {
        if (at < MARGIN) return points
        val others = forget(points, id)
        return if (length >= LONG && at + MARGIN < length) (others + ResumePoint(id, at)).takeLast(KEPT) else others
    }

    /** Song [id] was played to its end: it starts from the top next time. */
    fun forget(points: List<ResumePoint>, id: String): List<ResumePoint> = points.filter { it.id != id }

    fun encode(points: List<ResumePoint>): JsonElement =
        JsonArray(points.map { JsonArray(listOf(JsonPrimitive(it.id), JsonPrimitive(it.at))) })

    fun decode(v: JsonElement?): List<ResumePoint> = v.items.mapNotNull { p ->
        val id = p[0].str?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val at = p[1].long?.takeIf { it in 1L..Int.MAX_VALUE.toLong() } ?: return@mapNotNull null
        ResumePoint(id, at.toInt())
    }.takeLast(KEPT)
}

/** Where long songs were left, kept in the app's folder. Changed on the main thread; read and written off it. */
class ResumeStore(path: () -> File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val file = JsonFile(path)
    private val _points = MutableStateFlow<List<ResumePoint>>(emptyList())
    val points: StateFlow<List<ResumePoint>> = _points.asStateFlow()

    /** Completes once the places kept from before are there. */
    val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            val saved = ResumePoints.decode(file.read())
            // Ones noted while this loaded are newer.
            _points.update { now -> (saved.filter { s -> now.none { it.id == s.id } } + now).takeLast(ResumePoints.KEPT) }
            loaded.complete(Unit)
        }
    }

    /** Where to pick up song [id], in milliseconds, if it was left partway. */
    fun at(id: String): Long? = _points.value.firstOrNull { it.id == id }?.let { it.at * 1000L }

    fun note(id: String, atMs: Long, lengthMs: Long) = change { ResumePoints.note(it, id, (atMs / 1000).toInt(), (lengthMs / 1000).toInt()) }

    fun forget(id: String) = change { ResumePoints.forget(it, id) }

    private fun change(f: (List<ResumePoint>) -> List<ResumePoint>) {
        val before = _points.value
        _points.update(f)
        if (_points.value != before) scope.launch { file.write(ResumePoints.encode(_points.value)) }
    }
}

/** An episode of a podcast, not a song. */
val MediaItem.episode: Boolean get() = artistIds.any(Podcasts::isShow)

/**
 * Notes where long songs are left, and starts them there the next time ([ResumePoints]). Not one
 * that is started partway already: a link with a time, or the queue put back at launch. In a jam
 * everyone is at the same place, which is the host's.
 */
@OptIn(UnstableApi::class)
internal class ResumePart(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val store = services.resume

    /** How long the current song is by the player, with its id: a queue item does not always say. */
    private var length: Pair<String, Long>? = null

    /** Keeps the place while it plays, for when the app is ended without a word. */
    private val tick = object : Runnable {
        override fun run() {
            if (!player.isPlaying) return
            noteCurrent()
            main.postDelayed(this, NOTE_EVERY_MS)
        }
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        // One put on before the places were read goes to its own now.
        scope.launch {
            store.loaded.await()
            main.post { pickUp() }
        }
    }

    override fun detach() {
        main.removeCallbacks(tick)
        player.removeListener(this)
        noteCurrent()
    }

    // Comes before onMediaItemTransition, with the last place in the song that is left.
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val left = oldPosition.mediaItem ?: return
        when {
            reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> if (!services.jam.active) store.forget(left.mediaId)
            reason == Player.DISCONTINUITY_REASON_REMOVE || oldPosition.mediaItemIndex != newPosition.mediaItemIndex -> note(left, oldPosition.positionMs)
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        // Another part may have moved on already, past a hidden song.
        if (player.currentMediaItem?.mediaId == mediaItem.mediaId) pickUp()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        main.removeCallbacks(tick)
        if (isPlaying) main.postDelayed(tick, NOTE_EVERY_MS) else noteCurrent()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED)) return
        val id = player.currentMediaItem?.mediaId ?: return
        player.duration.takeIf { it > 0 }?.let { length = id to it }
    }

    private fun pickUp() {
        val item = player.currentMediaItem ?: return
        if (services.jam.active || player.currentPosition >= BEGUN_MS) return
        store.at(item.mediaId)?.let { player.seekTo(it) }
    }

    private fun noteCurrent() {
        player.currentMediaItem?.let { note(it, player.currentPosition) }
    }

    private fun note(item: MediaItem, positionMs: Long) {
        if (services.jam.active) return
        val lengthMs = length?.takeIf { it.first == item.mediaId }?.second ?: item.mediaMetadata.durationMs ?: return
        store.note(item.mediaId, positionMs.coerceAtLeast(0), lengthMs)
    }

    private companion object {
        /** Further in than this it was started there on purpose. */
        const val BEGUN_MS = 1_000L
        const val NOTE_EVERY_MS = 30_000L
    }
}
