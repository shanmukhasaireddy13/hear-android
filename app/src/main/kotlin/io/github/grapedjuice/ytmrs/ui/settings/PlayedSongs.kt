package io.github.grapedjuice.ytmrs.ui.settings

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.SongCacheSize
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SheetButton
import kotlinx.coroutines.launch

/** Settings › Playback: the songs kept because they were played, how much space they may take, and Clear. */
@Composable
internal fun PlayedSongsGroup(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = model.services.playingPrefs
    val songs = model.services.songCache
    val limit by prefs.songCacheMb.collectAsState()
    var used by remember { mutableStateOf<Long?>(null) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round, limit) { used = songs.bytes() }
    fun size(mb: Int) = if (mb == 0) ui.string(R.string.off) else ui.string(if (mb < 1024) R.string.size_mb else R.string.size_gb, if (mb < 1024) mb else mb / 1024)
    Group(stringResource(R.string.grp_played_songs)) {
        Opt(
            stringResource(R.string.played_songs),
            stringResource(R.string.played_songs_detail, used?.let { Formatter.formatShortFileSize(context, it) } ?: "…"),
        ) {
            SheetButton(stringResource(R.string.clear), filled = false, enabled = (used ?: 0L) > 0L) {
                scope.launch {
                    songs.clear()
                    round++
                    ui.toast(ui.string(R.string.toast_cache_cleared))
                }
            }
        }
        Divider()
        NavRow(Icons.Drive, stringResource(R.string.played_songs_space), size(limit)) {
            val choices = SongCacheSize.CHOICES
            ui.openChoice(ChoiceMenu(ui.string(R.string.played_songs_space), choices.map { Choice(size(it), null, it == limit) }) { prefs.setSongCacheMb(choices[it]) })
        }
    }
}
