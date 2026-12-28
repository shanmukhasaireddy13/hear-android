package io.github.grapedjuice.ytmrs.ui.settings

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.askToClearHistory
import io.github.grapedjuice.ytmrs.ui.pluralString
import java.text.NumberFormat

/** Settings › History and stats. */
internal val historySection = SettingsSection(
    page = SettingsPage.History,
    group = R.string.nav_library,
    icon = Icons.History,
    title = R.string.set_history,
    detail = { stringResource(R.string.set_history_detail) },
    words = "your data listening history plays keep clear private stats statistics recap",
) { HistoryGroup(it) }

/** Keep listening history, and what is kept so far. */
@Composable
private fun HistoryGroup(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val listening = model.services.listening
    val keep by listening.keep.collectAsState()
    val changes by listening.changes.collectAsState()
    var kept by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(changes) { kept = listening.plays().size to listening.bytes() }
    Group(stringResource(R.string.listening_history)) {
        Toggle(stringResource(R.string.keep_history), stringResource(R.string.keep_history_detail), keep) { listening.setKeep(it) }
        Divider()
        NavRow(Icons.Stats, stringResource(R.string.stats), stringResource(R.string.stats_detail)) { ui.go(Route.Stats) }
        Divider()
        val k = kept
        val detail = if (k == null) "…" else {
            pluralString(R.plurals.plays_count, k.first, NumberFormat.getIntegerInstance().format(k.first)) + " · " + Formatter.formatShortFileSize(context, k.second)
        }
        Opt(stringResource(R.string.history_data), detail) {
            val recent by model.services.history.tracks.collectAsState()
            SheetButton(stringResource(R.string.clear_history), filled = false, enabled = (k?.first ?: 0) > 0 || recent.isNotEmpty()) {
                askToClearHistory(model, ui)
            }
        }
    }
}
