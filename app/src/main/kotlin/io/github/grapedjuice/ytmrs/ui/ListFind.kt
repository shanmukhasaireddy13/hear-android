package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/** The order a song list is shown and played in. The list's own goes by what the list is ([label] is for one that is just a list). */
enum class SongSort(@param:StringRes val label: Int) {
    /** The list's own. */
    Default(R.string.sort_list_order),

    /** The list's own turned around: oldest first, where it comes newest first. */
    Reversed(R.string.sort_list_order),
    Title(R.string.sort_title),
    Artist(R.string.sort_artist),
    Album(R.string.sort_album),

    /** Shortest first. */
    Length(R.string.sort_length);

    /** It goes by a name, so what comes next can be found by its letter. */
    val byName: Boolean get() = this == Title || this == Artist || this == Album

    /** The name [t] is put in order by, if this order goes by one and the song has it. */
    fun nameOf(t: Track): String? = when (this) {
        Title -> t.title
        Artist -> t.artists.firstOrNull()?.name
        Album -> t.album?.name
        else -> null
    }

    companion object {
        /** The order kept as [name]; the list's own when there is none, none by that name, or none that a list of this [kind] has. */
        internal fun of(name: String?, kind: ListKind = ListKind.Playlist): SongSort =
            entries.firstOrNull { it.name == name && (it == Reversed || it in kind.orders) } ?: Default
    }
}

/** The orders of a list whose songs all have the same artist and album, or none. */
private val shortOrders = listOf(SongSort.Title, SongSort.Default, SongSort.Length)

/**
 * What a list of songs is. It says what the page calls itself over them, in its find box ([find]), when that finds
 * nothing ([none]) and for its own order ([own]), and the [orders] it offers, as their chips stand: none by
 * what is the same for all of its songs. Its own order turned around is a second tap on that chip.
 */
internal enum class ListKind(@param:StringRes val find: Int, @param:StringRes val none: Int, @param:StringRes val own: Int, val orders: List<SongSort>) {
    Playlist(
        R.string.find_in_playlist, R.string.no_match_playlist, R.string.sort_list_order,
        listOf(SongSort.Title, SongSort.Default, SongSort.Artist, SongSort.Album, SongSort.Length),
    ),
    Album(R.string.find_in_album, R.string.no_match_album, R.string.sort_album_order, shortOrders),

    /** One artist's songs, as their page lists all of them. */
    ArtistSongs(
        R.string.find_in_playlist, R.string.no_match_playlist, R.string.sort_list_order,
        listOf(SongSort.Title, SongSort.Default, SongSort.Album, SongSort.Length),
    ),
    Podcast(R.string.find_in_podcast, R.string.no_match_podcast, R.string.sort_list_order, shortOrders),

    /** Episodes of several shows. */
    Episodes(R.string.find_in_playlist, R.string.no_match_playlist, R.string.sort_list_order, shortOrders);

    companion object {
        /** What the list played from [source] is; [oneArtist] when an artist's page opened it as their songs. */
        fun of(source: PlaySource, oneArtist: Boolean = false): ListKind = when {
            source.kind == SourceKind.Album -> Album
            Podcasts.isShow(source.browseId) -> Podcast
            source.browseId?.let(Podcasts::listsEpisodes) == true -> Episodes
            oneArtist -> ArtistSongs
            else -> Playlist
        }
    }
}

/** A list as a page shows it: every one of [tracks] in the chosen order ([order], places in it), and those of them found ([rows]). */
class ListShown(val tracks: List<Track>, val order: List<Int>, val rows: List<Int>) {
    /** The list's own order with nothing left out: its rows can be moved. */
    val plain: Boolean = order.size == rows.size && order.indices.all { order[it] == it }

    /** The songs in the order they play. */
    val songs: List<Track> by lazy { if (plain) tracks else order.map { tracks[it] } }
}

/** Finding and sorting in a list of songs. Rows are places in the whole list, so a song shown elsewhere can still be removed from it. */
object SongList {
    /** Lists shorter than this are easy enough to look through: no box to find in, no sort. */
    const val MIN_SONGS = 12

    private val marks = Regex("\\p{Mn}+")

    /** Lowercase without accents, so "Été" sorts among the e's and "ete" finds it. */
    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase()

    /** The places of [tracks] in [sort]'s order. Songs alike keep the list's own; those without an artist, album or length go last. */
    fun order(tracks: List<Track>, sort: SongSort): List<Int> {
        val rows = tracks.indices.toList()
        return when (sort) {
            SongSort.Default -> rows
            SongSort.Reversed -> rows.asReversed()
            SongSort.Title, SongSort.Artist, SongSort.Album -> {
                val keys = tracks.map { t -> sort.nameOf(t)?.let(::fold)?.takeIf { it.isNotEmpty() } to fold(t.title) }
                rows.sortedWith(compareBy({ keys[it].first == null }, { keys[it].first }, { keys[it].second }))
            }
            SongSort.Length -> rows.sortedBy { tracks[it].duration ?: Int.MAX_VALUE }
        }
    }

    /** [tracks] in [sort]'s order, and what [query] finds of them. */
    fun shown(tracks: List<Track>, sort: SongSort, query: String): ListShown {
        val order = order(tracks, sort)
        return ListShown(tracks, order, if (query.isBlank()) order else find(order, tracks.map(::text), query))
    }

    /** What a song is found by: its title, artists and album, folded. */
    fun text(t: Track): String = fold((listOf(t.title) + t.artists.map { it.name } + listOfNotNull(t.album?.name)).joinToString("\n"))

    /** Which [rows] match every word of [query], by each song's [text]. */
    fun find(rows: List<Int>, texts: List<String>, query: String): List<Int> {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        return if (words.isEmpty()) rows else rows.filter { i -> words.all { it in texts[i] } }
    }
}

/** Each list's order by its name (a [SongSort]'s, or the Library's own), kept for next time: by the list's id, the one sorted last first. */
class ListSorts(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("sorts", Context.MODE_PRIVATE) }
    private val _sorts = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val sorts: StateFlow<List<Pair<String, String>>> = _sorts.asStateFlow()

    init {
        scope.launch {
            val saved = prefs.getString(KEY, null)?.let(::read).orEmpty()
            // One sorted before the file was read stands.
            _sorts.update { now -> now + saved.filter { s -> now.none { it.first == s.first } } }
        }
    }

    /** Keeps [list] in [sort]'s order; null is its own. */
    fun set(list: String, sort: String?) {
        _sorts.update { with(it, list, sort) }
        scope.launch { prefs.edit { putString(KEY, write(_sorts.value)) } }
    }

    companion object {
        private const val KEY = "sorts"

        /** How many lists' orders are kept. */
        private const val KEPT = 100

        fun of(sorts: List<Pair<String, String>>, list: String?): String? = sorts.firstOrNull { it.first == list }?.second

        internal fun with(sorts: List<Pair<String, String>>, list: String, sort: String?): List<Pair<String, String>> {
            val others = sorts.filter { it.first != list }
            return if (sort == null) others else (listOf(list to sort) + others).take(KEPT)
        }

        internal fun write(sorts: List<Pair<String, String>>): String =
            TrackJson.write(JsonArray(sorts.map { (id, s) -> JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(s))) }))

        internal fun read(text: String): List<Pair<String, String>> = TrackJson.read(text).items.mapNotNull { p ->
            val id = p[0].str ?: return@mapNotNull null
            p[1].str?.let { id to it }
        }
    }
}
