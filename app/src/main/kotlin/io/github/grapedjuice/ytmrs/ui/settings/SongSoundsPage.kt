package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.SongSound
import io.github.grapedjuice.ytmrs.player.SoundMemory
import io.github.grapedjuice.ytmrs.player.Tempo
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight

/** Settings › Speed and effects › Remembered songs: opened from there. */
internal val songSoundsSection = SettingsSection(
    page = SettingsPage.SongSounds,
    group = null,
    icon = Icons.Gauge,
    title = R.string.remembered_songs,
) { SongSoundsPage(it) }

/** How many are listed at first, and how many more each time. */
private const val PAGE = 100

/** The songs with a sound of their own, the last one saved first, each to be forgotten. */
@Composable
private fun SongSoundsPage(model: AppModel) {
    val ui = LocalUi.current
    val memory = model.services.soundMemory
    val songs by memory.songs.collectAsState()
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    Column {
        if (songs.isEmpty()) {
            EmptyPage(Icons.Sliders, stringResource(R.string.no_songs_yet), stringResource(R.string.remembered_songs_none))
            return@Column
        }
        Group(stringResource(R.string.remembered_songs)) {
            songs.asReversed().take(shown).forEachIndexed { i, s ->
                if (i > 0) Divider()
                SongRow(s) { forget(ui, memory, setOf(s.id)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            if (songs.size > shown) SheetButton(stringResource(R.string.more), filled = false, enabled = true) { shown += PAGE }
            SheetButton(stringResource(R.string.forget_all), filled = false, enabled = true) {
                ui.ask(
                    ConfirmAsk(ui.string(R.string.forget_all), ui.string(R.string.forget_all_ask), ui.string(R.string.forget_all)) {
                        forget(ui, memory, songs.map { it.id }.toSet())
                    },
                )
            }
        }
    }
}

private fun forget(ui: Ui, memory: SoundMemory, ids: Set<String>) {
    val gone = memory.forget(ids)
    if (gone.isNotEmpty()) ui.toast(ui.plural(R.plurals.song_sounds_forgotten, gone.size, gone.size)) { memory.putBack(gone) }
}

@Composable
private fun SongRow(s: SongSound, onForget: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(s.title, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.artist.isNotEmpty()) Text(s.artist, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(soundLine(s), color = Ytm.faint, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(Icons.Close, stringResource(R.string.forget_song, s.title), onForget, iconSize = 20.dp)
    }
}

/** What the song is remembered with, in a few words: "0.85× · Reverb 40% · Bass boost". */
@Composable
private fun soundLine(s: SongSound): String {
    val parts = mutableListOf<String>()
    s.tempo?.let { t ->
        if (t.speed != 1f) parts += Tempo.times(t.speed)
        if (t.transpose != 0) parts += Tempo.semitones(t.transpose)
        if (t.reverb > 0) parts += stringResource(R.string.reverb_amount, t.reverb)
    }
    if (s.eq.on) parts += eqPresetName(s.eq.gains)
    return if (parts.isEmpty()) stringResource(R.string.sound_plain) else parts.joinToString(" · ")
}
