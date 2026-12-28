package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Downloaded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How the Library is looked at: its chip, and a grid or a list. Null is not picked yet. Each chip's order is with the lists' ([ListSorts]). */
data class LibView(val chip: LibChip? = null, val grid: Boolean? = null) {
    /** This one, and what is not picked in it as it is in [saved]. */
    fun or(saved: LibView): LibView = LibView(chip ?: saved.chip, grid ?: saved.grid)

    companion object {
        /** The chip that shows for [wanted]: Playlists while that one is not there. */
        fun shown(wanted: LibChip?, signedIn: Boolean, podcasts: Boolean): LibChip =
            wanted?.takeIf { it.there(signedIn, podcasts) } ?: LibChip.Playlists

        fun read(chip: String?, grid: Boolean?): LibView = LibView(LibChip.entries.firstOrNull { it.name == chip }, grid)
    }
}

/** The Library as it was left, kept for next time. */
class LibraryViews(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("library_view", Context.MODE_PRIVATE) }
    private val _view = MutableStateFlow(LibView())
    val view: StateFlow<LibView> = _view.asStateFlow()

    init {
        scope.launch {
            val saved = LibView.read(prefs.getString(CHIP, null), if (prefs.contains(GRID)) prefs.getBoolean(GRID, false) else null)
            // What was picked before the file was read stands.
            _view.update { it.or(saved) }
        }
    }

    fun setChip(chip: LibChip) {
        _view.update { it.copy(chip = chip) }
        scope.launch { prefs.edit { putString(CHIP, chip.name) } }
    }

    fun setGrid(on: Boolean) {
        _view.update { it.copy(grid = on) }
        scope.launch { prefs.edit { putBoolean(GRID, on) } }
    }

    private companion object {
        const val CHIP = "chip"
        const val GRID = "grid"
    }
}

/** Which lists are on the phone as a whole, going by the downloads ([entries]). */
class ListsOnPhone(entries: List<Downloaded>) {
    /** The songs whose file is complete. */
    private val songs: Set<String> = entries.filter { it.size > 0 }.mapTo(HashSet()) { it.id }

    /** The lists that were downloaded, with every song that was asked for with them there. */
    private val lists: Set<String> = HashMap<String, Boolean>().apply {
        for (e in entries) e.listId?.let { merge(key(it), e.size > 0) { a, b -> a && b } }
    }.filterValues { it }.keys

    /** The album or playlist [id]. Its songs aren't known here, only the ones downloaded with it. */
    fun list(id: String): Boolean = key(id) in lists

    /** A list of which every song is known. */
    fun all(tracks: List<Track>): Boolean = tracks.isNotEmpty() && tracks.all { it.id in songs }

    fun card(c: Card): Boolean = when (val t = c.target) {
        is Target.Playlist -> list(t.id)
        is Target.Album -> list(t.id)
        is Target.Song, is Target.Artist -> false
    }

    /** A playlist's page goes by its id with VL before it, or without. */
    private fun key(id: String) = id.removePrefix("VL")
}
