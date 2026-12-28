package io.github.grapedjuice.ytmrs.ui.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayingNowStore
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import io.github.grapedjuice.ytmrs.player.transfer.ImportState
import io.github.grapedjuice.ytmrs.player.transfer.ImportStep
import io.github.grapedjuice.ytmrs.player.transfer.ImportTo
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.player.transfer.PlaylistMaker
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyAccount
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyPlaylist
import io.github.grapedjuice.ytmrs.player.transfer.YtmSongSearch
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.PlaylistOps
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.Ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat

/** The app's one [Importer]: YouTube Music's search, the listener's Spotify, and the account's playlists and the phone's. */
internal fun importerFor(context: Context, model: AppModel): Importer {
    val app = context.applicationContext
    val services = model.services
    val playing = PlayingNowStore.get(app).now.map { it?.playing == true }
    val importer = Importer(
        file = { File(app.filesDir, "import.jsonl") },
        search = YtmSongSearch(services.api),
        spotify = { link -> withContext(Dispatchers.IO) { SpotifyPlaylist(services.http).read(link) } },
        library = SpotifyAccount(services.http, services.spotify),
        maker = AppPlaylists(app, model),
        awake = combine(model.inFront, playing) { shown, plays -> shown || plays },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
    )
    // Playlists made on the account show in the Library.
    model.launch { importer.stops.collect { if (it.to == ImportTo.Account && it.lists.any { l -> l.made.isNotEmpty() }) model.library.reloadPlaylists() } }
    return importer
}

private class AppPlaylists(private val app: Context, private val model: AppModel) : PlaylistMaker {
    private val api = model.services.api

    // A session saved before accounts' IDs were kept is told apart by its channel alone.
    override val account: String? get() = api.account?.let { it.historyKey() ?: it.copy(user = "").historyKey() }

    override suspend fun create(name: String, ids: List<String>): String = withContext(Dispatchers.IO) { api.createPlaylist(named(name), ids) }

    override suspend fun add(id: String, ids: List<String>) = withContext(Dispatchers.IO) { api.addToPlaylist(id, ids) }

    override suspend fun onPhone(name: String, tracks: List<Track>): String = withContext(Dispatchers.Main) { model.library.playlists.create(named(name), tracks) }

    private fun named(name: String): String = PlaylistOps.cleanName(name).ifEmpty { app.getString(R.string.import_unnamed) }
}

/** What the file picked is called; asks the app that has it, so off the main thread. */
internal fun fileName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        ?: uri.lastPathSegment.orEmpty()

internal fun number(n: Int): String = NumberFormat.getIntegerInstance().format(n)

/** An import that was cut off goes on a while after the app is up; and one that needs the listener says so, whatever page is open. */
@Composable
internal fun ImportNotices(model: AppModel, ui: Ui) {
    LaunchedEffect(ui) {
        model.services.accountLoaded.await()
        // Not among all that happens as the app opens.
        delay(5_000)
        model.importer.load()
        model.importer.stops.collect { s -> if (ui.nav.top.route != Route.Import) notice(ui, s)?.let { ui.toast(it) } }
    }
}

private fun notice(ui: Ui, s: ImportState): String? {
    val problem = s.problem
    return when {
        problem != null -> ui.string(R.string.toast_import_stopped, problemWords(problem, s.code) { id, args -> ui.string(id, *args) })
        s.step == ImportStep.Done -> ui.plural(R.plurals.toast_import_done, s.songs, number(s.found), number(s.songs))
        s.step == ImportStep.Review -> ui.plural(R.plurals.toast_import_check, s.doubtful.size, number(s.doubtful.size))
        else -> null
    }
}

/** What went wrong in words, and after them the [code] it came with, if any. [string] gets a text of the app's. */
internal inline fun problemWords(p: ImportProblem, code: String?, string: (Int, Array<out Any>) -> String): String {
    val words = string(problemText(p), emptyArray<Any>())
    return if (code == null) words else string(R.string.import_error_code, arrayOf<Any>(words, code))
}

@Composable
internal fun problemWords(p: ImportProblem, code: String?): String = problemWords(p, code) { id, args -> stringResource(id, *args) }

internal fun problemText(p: ImportProblem): Int = when (p) {
    ImportProblem.Empty -> R.string.import_error_empty
    ImportProblem.NotText -> R.string.import_error_not_text
    ImportProblem.NoTitles -> R.string.import_error_no_titles
    ImportProblem.NotSongs -> R.string.import_error_not_songs
    ImportProblem.NoSongs -> R.string.import_error_no_songs
    ImportProblem.Backup -> R.string.import_error_backup
    ImportProblem.TooBig -> R.string.import_error_too_big
    ImportProblem.Unreadable -> R.string.import_error_unreadable
    ImportProblem.NotALink -> R.string.import_error_not_a_link
    ImportProblem.NotPublic -> R.string.import_error_not_public
    ImportProblem.Offline -> R.string.import_error_offline
    ImportProblem.Refused -> R.string.import_error_refused
    ImportProblem.SpotifySignedOut -> R.string.import_error_spotify_signed_out
    ImportProblem.SpotifyRefused -> R.string.import_error_spotify_refused
    ImportProblem.Account -> R.string.import_error_account
    ImportProblem.NotSaved -> R.string.import_error_not_saved
}
