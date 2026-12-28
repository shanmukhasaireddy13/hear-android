package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A hidden artist's name, and the id that stands for all the ids hidden together ([Hidden.artistIds]). */
data class HiddenArtist(val name: String, val main: String)

/**
 * Songs and artists hidden from their menus (Hide song, Hide artist): playback skips their
 * songs, and autoplay, radio and Smart shuffle don't add them to the queue. Matched by id,
 * never by name, so another artist of the same name isn't caught.
 */
data class Hidden(
    /** Song ids. */
    val songs: Set<String> = emptySet(),
    /** A hidden song's title by its id, for the list in Settings. */
    val titles: Map<String, String> = emptyMap(),
    /** Artist channel ids. */
    val artists: Map<String, HiddenArtist> = emptyMap(),
) {
    val isEmpty: Boolean get() = songs.isEmpty() && artists.isEmpty()

    fun song(id: String): Boolean = id in songs

    fun artist(id: String?): Boolean = id != null && artists.containsKey(id)

    /** [t] is by a hidden artist: lists leave it out too. (A song hidden itself stays in them, dimmed.) */
    fun byArtist(t: Track): Boolean = artists.isNotEmpty() && t.artists.any { artist(it.id) }

    /** [t] is skipped: hidden itself, or by any of its artists. */
    fun hides(t: Track): Boolean = t.id in songs || byArtist(t)

    fun withSong(t: Track, hide: Boolean): Hidden =
        if (hide) copy(songs = songs + t.id, titles = titles + (t.id to t.title)) else withoutSong(t.id)

    fun withoutSong(id: String): Hidden = copy(songs = songs - id, titles = titles - id)

    /**
     * Whether a list is a hidden artist's own, asked for as such: it is [by] one, or every song in
     * it is by the same one. Their songs are listed and played there.
     */
    fun owns(by: List<Link>, tracks: List<Track>): Boolean {
        if (artists.isEmpty()) return false
        if (by.any { artist(it.id) }) return true
        // The hidden artists on every song so far, by the id that stands for each.
        fun mains(t: Track): Set<String> = t.artists.mapNotNullTo(HashSet()) { a -> a.id?.let { artists[it]?.main } }
        var shared = mains(tracks.firstOrNull() ?: return false)
        for (t in tracks) {
            if (shared.isEmpty()) return false
            shared = shared intersect mains(t)
        }
        return shared.isNotEmpty()
    }

    /**
     * An artist hidden by all of [ids], or shown again. Either way any id hidden with one of those
     * goes along, so the artist stays one in the list in Settings.
     */
    fun withArtist(ids: List<String>, name: String, hide: Boolean): Hidden {
        if (ids.isEmpty()) return this
        val mains = ids.mapNotNullTo(HashSet()) { artists[it]?.main }
        if (!hide) return copy(artists = artists.filterValues { it.main !in mains })
        val moved = artists.mapValues { (_, a) -> if (a.main in mains) a.copy(main = ids[0]) else a }
        return copy(artists = moved + ids.associateWith { HiddenArtist(name, ids[0]) })
    }

    /** Each hidden artist once, by name: the id that stands for them, and the name. */
    fun artistList(): List<Link> = artists.filter { (id, a) -> id == a.main }.map { (id, a) -> Link(a.name, id) }.sortedBy { it.name.lowercase() }

    /** Each hidden song by title; one with no title kept goes by its id. */
    fun songList(): List<Link> = songs.map { Link(titles[it] ?: it, it) }.sortedBy { it.name.lowercase() }

    /** What is kept, in the shape every app of ours keeps it: [SONGS], [TITLES] and [ARTISTS]. */
    fun saved(): Map<String, JsonElement> = mapOf(
        SONGS to JsonArray(songs.sorted().map(::JsonPrimitive)),
        TITLES to JsonObject(titles.toSortedMap().mapValues { JsonPrimitive(it.value) }),
        ARTISTS to JsonObject(artists.toSortedMap().mapValues { (_, a) -> JsonArray(listOf(JsonPrimitive(a.name), JsonPrimitive(a.main))) }),
    )

    companion object {
        val NONE = Hidden()

        /** An array of song ids. */
        const val SONGS = "hidden_tracks"
        /** An object of titles by song id. */
        const val TITLES = "hidden_song_titles"
        /** An object by channel id of `[name, main channel id]`. */
        const val ARTISTS = "hidden_artists"

        /** From what [saved] made; whatever does not read is left empty. */
        fun load(songs: JsonElement?, titles: JsonElement?, artists: JsonElement?): Hidden = Hidden(
            songs = songs.items.mapNotNullTo(LinkedHashSet()) { it.str },
            titles = (titles as? JsonObject).orEmpty().mapNotNull { (id, t) -> t.str?.let { id to it } }.toMap(),
            artists = (artists as? JsonObject).orEmpty().mapNotNull { (id, a) ->
                val name = a[0].str ?: return@mapNotNull null
                id to HiddenArtist(name, a[1].str ?: id)
            }.toMap(),
        )

        /**
         * The channel ids one artist goes by. YouTube has two for most: their music's, which songs
         * link to, and their official channel's, which their page may be opened by.
         */
        fun artistIds(page: String, name: String, channel: String?, top: List<Track>): List<String> =
            (listOfNotNull(page, channel) + top.flatMap { it.artists }.filter { it.name == name }.mapNotNull { it.id }).distinct()
    }
}

/**
 * The hidden songs and artists, shared by the screens, the player and what syncs them (one
 * process). Read from disk once, off the main thread; until then nothing is hidden.
 */
class HiddenStore(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("hidden", Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow(Hidden.NONE)

    /** What is hidden now, and every change of it. */
    val state: StateFlow<Hidden> = _state.asStateFlow()

    /** Done once the saved list is read. */
    val loaded = CompletableDeferred<Unit>()

    /**
     * The queue plays a hidden artist's own page, album or playlist, asked for as such: their
     * songs in it play. For this queue only.
     */
    @Volatile var ownList: Boolean = false

    /** The song picked by hand last (tapped in a list or in Up next): it plays, hidden or not. */
    @Volatile var picked: String? = null

    init {
        scope.launch {
            fun read(key: String) = prefs.getString(key, null)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            val saved = Hidden.load(read(Hidden.SONGS), read(Hidden.TITLES), read(Hidden.ARTISTS))
            _state.update { now -> if (now.isEmpty) saved else Hidden(saved.songs + now.songs, saved.titles + now.titles, saved.artists + now.artists) }
            loaded.complete(Unit)
        }
    }

    fun setSong(t: Track, hide: Boolean) = change { it.withSong(t, hide) }

    fun showSong(id: String) = change { it.withoutSong(id) }

    /** Hides the artist who goes by [ids] (the main one first), or shows them again. */
    fun setArtist(ids: List<String>, name: String, hide: Boolean) = change { it.withArtist(ids, name, hide) }

    /** Takes in a whole list: from sync or a backup, or as it was before a change (Undo). */
    fun replace(all: Hidden) = change { all }

    /** Makes what [f] says of the list there is, and saves it. */
    internal fun change(f: (Hidden) -> Hidden) {
        _state.update(f)
        scope.launch { prefs.edit { put(_state.value) } }
    }

    private fun SharedPreferences.Editor.put(all: Hidden) {
        for ((key, v) in all.saved()) putString(key, v.toString())
    }

    /** Has the list as it is on the disk before it returns, with [stamp] beside it ([LINK_STAMP]). False when it could not be saved. */
    internal suspend fun keep(stamp: Long): Boolean = withContext(disk) {
        prefs.edit().apply { put(_state.value) }.putLong(LINK_STAMP, stamp).commit()
    }

    /** The number that is beside it. */
    internal suspend fun number(): Long = withContext(disk) { prefs.getLong(LINK_STAMP, 0) }

    /** A new queue of [tracks] plays from [source]: notes whether it is a hidden artist's own list. */
    fun playing(tracks: List<Track>, source: PlaySource?) {
        val by = if (source?.kind == SourceKind.Artist) source.browseId?.let { listOf(Link(source.name, it)) }.orEmpty() else source?.by.orEmpty()
        ownList = _state.value.owns(by, tracks)
    }

    /** Whether playback goes past the queue's [track]: hidden, and not asked for with its own list. */
    fun skips(track: Track, origin: Origin): Boolean = skips(_state.value, track, origin, ownList)

    companion object {
        /** [ownList]: the queue is a hidden artist's own list, whose songs play; ones added to it later don't. */
        fun skips(hidden: Hidden, track: Track, origin: Origin, ownList: Boolean): Boolean =
            hidden.song(track.id) || (hidden.byArtist(track) && !(ownList && origin == Origin.Context))
    }
}
