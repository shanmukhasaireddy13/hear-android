package io.github.grapedjuice.ytmrs.ui.transfer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.transfer.ExportFormat
import io.github.grapedjuice.ytmrs.player.transfer.PlaylistFile
import io.github.grapedjuice.ytmrs.ui.Action
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Notice
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.settings.pick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/** A playlist to save as a file: [tracks] gets every song, null when they did not load. */
private class Export(val name: String, val format: ExportFormat, val tracks: suspend () -> List<Track>?)

/** The export whose place is being picked. Kept outside the activity, which Android may end under its file picker. */
private object Exports {
    val asked = MutableSharedFlow<Export>(extraBufferCapacity = 1)
    @Volatile var waiting: Export? = null
}

/** A playlist's menu row that saves it as a file. */
internal fun Ui.exportAction(name: String, enabled: Boolean = true, tracks: suspend () -> List<Track>?): Action =
    Action(Icons.Upload, string(R.string.export_playlist), enabled) {
        val kinds = ExportFormat.entries
        openChoice(
            ChoiceMenu(
                string(R.string.export_title),
                kinds.map { f ->
                    when (f) {
                        ExportFormat.M3u -> Choice(string(R.string.export_m3u), string(R.string.export_m3u_detail))
                        ExportFormat.Csv -> Choice(string(R.string.export_csv), string(R.string.export_csv_detail))
                    }
                },
            ) { i -> Exports.asked.tryEmit(Export(name, kinds[i], tracks)) },
        )
    }

/** Opens Android's own window to pick where an export goes, and writes it there. */
@Composable
internal fun ExportPicker(model: AppModel, ui: Ui) {
    val app = LocalContext.current.applicationContext
    val m3u = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.M3u.mime)) { to -> save(model, app, to) }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.Csv.mime)) { to -> save(model, app, to) }
    LaunchedEffect(ui) {
        Exports.asked.collect { e ->
            Exports.waiting = e
            val picker = when (e.format) {
                ExportFormat.M3u -> m3u
                ExportFormat.Csv -> csv
            }
            pick(ui, picker, PlaylistFile.nameFor(e.name, e.format, ui.string(R.string.kind_playlist)))
        }
    }
}

private fun save(model: AppModel, app: Context, to: Uri?) {
    val e = Exports.waiting
    Exports.waiting = null
    if (to == null) return
    val resolver = app.contentResolver
    model.launch {
        val done = try {
            val songs = e?.tracks?.invoke().orEmpty()
            if (e == null || songs.isEmpty()) {
                false
            } else {
                withContext(Dispatchers.IO) {
                    val text = PlaylistFile.write(e.name, songs, e.format)
                    (resolver.openOutputStream(to, "wt") ?: throw IOException("no place to write to")).use { it.write(text.toByteArray()) }
                }
                true
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            // The disk is full, or the app with the folder went away.
            false
        }
        // Android has made the file already: an empty one is no use to anyone.
        if (!done) withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(resolver, to) } }
        model.notices.tryEmit(if (done) Notice(R.string.toast_exported, e?.name.orEmpty()) else Notice(R.string.toast_export_failed))
    }
}
