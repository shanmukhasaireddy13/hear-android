package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.ReverbControls
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SpeedControls
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.pluralString

/** Settings › Speed and effects. */
internal val speedSection = SettingsSection(
    page = SettingsPage.Speed,
    group = R.string.grp_sound,
    icon = Icons.Gauge,
    title = R.string.speed_and_effects,
    detail = { stringResource(R.string.set_speed_detail) },
    words = "sound speed pitch transpose semitones reverb room hall echo remember songs own",
) { SpeedPage(it) }

@Composable
private fun SpeedPage(model: AppModel) {
    Column {
        SpeedGroup(model)
        SongsGroup(model)
    }
}

/** The songs that play with a sound of their own. */
@Composable
private fun SongsGroup(model: AppModel) {
    val ui = LocalUi.current
    val songs by model.services.soundMemory.songs.collectAsState()
    Group(stringResource(R.string.grp_song_sounds)) {
        NavRow(
            Icons.Gauge, stringResource(R.string.remembered_songs),
            if (songs.isEmpty()) stringResource(R.string.remembered_songs_detail) else pluralString(R.plurals.songs_remembered, songs.size, songs.size),
        ) { ui.go(Route.Settings(SettingsPage.SongSounds)) }
    }
}

/** "Speed and effects": the switch, the speed, the transpose and the reverb. */
@Composable
private fun SpeedGroup(model: AppModel) {
    val ui = LocalUi.current
    val prefs = model.services.playbackPrefs
    val on by prefs.tempoOn.collectAsState()
    val keep by prefs.keepPitch.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    val enabled = on && !jam.active
    Group(stringResource(R.string.grp_speed)) {
        Toggle(stringResource(R.string.speed_and_effects), stringResource(R.string.speed_and_effects_detail), on) { prefs.setTempoOn(it) }
        if (jam.active) {
            Text(stringResource(R.string.speed_jam_note), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp))
        }
        Divider()
        Column(Modifier.found(stringResource(R.string.speed)).found(stringResource(R.string.transpose))) {
            Spacer(Modifier.height(12.dp))
            SpeedControls(enabled, Ytm.surface)
            ControlDetail(stringResource(R.string.transpose_detail), enabled)
        }
        Divider()
        Toggle(stringResource(R.string.keep_pitch), stringResource(R.string.keep_pitch_detail), keep, enabled = enabled) { prefs.setKeepPitch(it) }
        Divider()
        Column(Modifier.found(stringResource(R.string.reverb))) {
            Spacer(Modifier.height(12.dp))
            ReverbControls(enabled, Ytm.surface)
            ControlDetail(stringResource(R.string.reverb_detail), enabled)
        }
    }
}
