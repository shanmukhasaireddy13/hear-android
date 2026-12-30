package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.isLibraryArtist
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.home.OwnRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray

/**
 * What Search opens with next to the recent searches: the albums, playlists and artists opened
 * lately, and the listener's artists. It stays on the phone, and nothing new is noted while the
 * listening history is off. [scope] runs on the main thread, where everything here is called.
 */
internal class SearchMemory(context: Context, private val services: YtmServices, private val pages: PageData, private val scope: CoroutineScope) {
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { context.getSharedPreferences("search", Context.MODE_PRIVATE) }

    private val _opened = MutableStateFlow<List<Route>>(emptyList())

    /** The pages opened lately, the last one first. */
    val opened: StateFlow<List<Route>> = _opened.asStateFlow()

    private val _left = MutableStateFlow<Set<String>>(emptySet())

    /** The artists taken out of "Your artists", by id. Opening one's page brings them back. */
    val left: StateFlow<Set<String>> = _left.asStateFlow()

    private val _played = MutableStateFlow<List<Card>>(emptyList())

    /** The artists played most lately, for who follows none. */
    val played: StateFlow<List<Card>> = _played.asStateFlow()

    private val ready = scope.launch {
        val (routes, gone) = withContext(disk) { SearchRules.read(prefs.getString(OPENED, null)) to prefs.getStringSet(LEFT, null)?.toSet().orEmpty() }
        _opened.value = routes
        _left.value = gone
    }

    /** A page was opened: an album, a playlist or an artist goes first in the list. */
    fun note(route: Route) {
        if (SearchRules.target(route) == null || !services.listening.keep.value) return
        scope.launch {
            ready.join()
            val page = named(route) ?: return@launch
            // The history may have been turned off while the page loaded.
            if (!services.listening.keep.value) return@launch
            saveOpened(SearchRules.with(_opened.value, page))
            if (page is Route.Artist && page.id in _left.value) saveLeft(_left.value - page.id)
        }
    }

    /** Takes the page of [t] out of the list: what [putBack] needs to undo it, or null when it was not there. */
    fun forget(t: Target): IndexedValue<Route>? {
        val gone = _opened.value.withIndex().firstOrNull { SearchRules.target(it.value) == t } ?: return null
        saveOpened(_opened.value - gone.value)
        return gone
    }

    fun putBack(gone: IndexedValue<Route>) {
        val rest = _opened.value - gone.value
        saveOpened(rest.toMutableList().apply { add(gone.index.coerceAtMost(size), gone.value) })
    }

    /** Takes an artist out of "Your artists", or ([away] false) puts them back. */
    fun leaveOut(artist: String, away: Boolean) = saveLeft(if (away) _left.value + artist else _left.value - artist)

    /** Works [played] out again from the listening history. */
    suspend fun readPlays() {
        val plays = services.listening.plays()
        ready.join()
        val photos = _opened.value.filterIsInstance<Route.Artist>().associate { it.id to it.thumbs }
        val hidden = services.hidden.state.value
        _played.value = withContext(Dispatchers.Default) { SearchRules.artists(plays, System.currentTimeMillis(), photos) { hidden.artist(it) } }
    }

    /** [r] with its page's name and picture, where it was opened without them (from a link or a name); null when the page does not load. */
    private suspend fun named(r: Route): Route? = when (r) {
        is Route.Album -> if (r.title != null && r.thumbs.isNotEmpty()) r else shown(pages.album(r.id).state)?.let { r.copy(title = it.title, thumbs = it.thumbs) }
        is Route.Playlist -> if (r.title != null && r.thumbs.isNotEmpty()) r else shown(pages.playlist(r.id).state)?.head?.let { r.copy(title = it.title, thumbs = it.thumbs) }
        is Route.Artist -> if (r.name != null && r.thumbs.isNotEmpty()) r else shown(pages.artist(r.id).state)?.let { r.copy(name = it.name, thumbs = it.banner) }
        else -> null
    }

    /** What a page loads, which it does anyway as it opens. */
    private suspend fun <T> shown(state: StateFlow<Load<T>>): T? = (state.first { it !is Load.Loading } as? Load.Ready)?.value

    private fun saveOpened(list: List<Route>) {
        _opened.value = list
        scope.launch(disk) { prefs.edit { putString(OPENED, SearchRules.write(list)) } }
    }

    private fun saveLeft(ids: Set<String>) {
        _left.value = ids
        scope.launch(disk) { prefs.edit { putStringSet(LEFT, ids) } }
    }

    private companion object {
        const val OPENED = "opened"
        const val LEFT = "artists_left_out"
    }
}

/** How what Search opens with is kept and picked. */
internal object SearchRules {
    /** How many opened pages are kept. */
    private const val OPENED_MAX = 12

    /** How many artists the row shows. */
    const val ARTISTS_MAX = 16

    /** What the page [r] is about, when it is one that is noted. */
    fun target(r: Route): Target? = when (r) {
        is Route.Album -> Target.Album(r.id)
        // An artist's songs in the library are a part of their page, not a playlist to save or share from a card.
        is Route.Playlist -> Target.Playlist(r.id).takeIf { !isLibraryArtist(r.id) }
        is Route.Artist -> Target.Artist(r.id)
        else -> null
    }

    /** [list] with [page] first, once, and no longer than what is kept. */
    fun with(list: List<Route>, page: Route): List<Route> = (listOf(page) + list.filter { target(it) != target(page) }).take(OPENED_MAX)

    fun write(list: List<Route>): String = buildJsonArray { for (r in list) RouteCodec.encode(r)?.let { add(it) } }.toString()

    /** What [write] wrote; a page that no longer reads is left out. */
    fun read(text: String?): List<Route> {
        if (text == null) return emptyList()
        val all = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return emptyList()
        return all.mapNotNull { (it as? JsonObject)?.let(RouteCodec::decode) }.filter { target(it) != null }
    }

    /** The card for an opened page: its name alone under its cover. */
    fun card(r: Route): Card? = when (r) {
        is Route.Album -> r.title?.let { Card(it, "", r.thumbs, Target.Album(r.id), round = false, kind = ItemKind.Album) }
        is Route.Playlist -> r.title?.let { Card(it, "", r.thumbs, Target.Playlist(r.id), round = false, kind = if (Podcasts.isShow(r.id)) ItemKind.Podcast else ItemKind.Playlist) }
        is Route.Artist -> r.name?.let { Card(it, "", r.thumbs, Target.Artist(r.id), round = true, kind = ItemKind.Artist) }
        else -> null
    }

    /**
     * The artists played most lately, the most played first. The history has no photos of them:
     * one whose page was opened has theirs ([photos]), the others the cover of the song heard last.
     */
    fun artists(plays: List<Play>, now: Long, photos: Map<String, List<Thumb>>, hidden: (String) -> Boolean): List<Card> {
        val covers = HashMap<String, List<Thumb>>()
        for (p in plays) p.song.artists.firstOrNull()?.id?.let { id -> if (p.song.thumbs.isNotEmpty()) covers[id] = p.song.thumbs }
        return OwnRules.artists(plays, now, ARTISTS_MAX, hidden).mapNotNull { a ->
            a.id?.let { Card(a.name, "", photos[it] ?: covers[it].orEmpty(), Target.Artist(it), round = true, kind = ItemKind.Artist) }
        }
    }
}
