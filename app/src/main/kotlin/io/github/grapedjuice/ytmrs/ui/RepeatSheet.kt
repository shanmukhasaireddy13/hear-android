package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.np.formatTime

/** The menu of the song that plays: a part of it to play over and over. A jam's guest plays what the host does. */
@Composable
internal fun RepeatPartMenuItem(ui: Ui, track: Track) {
    val state by ui.player.state.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    if (state.mediaId != track.id || jam.guest || state.computer != null) return
    MenuItem(Icons.Repeat, stringResource(R.string.repeat_part)) {
        ui.closeSheet()
        ui.openSheet { RepeatPartSheet() }
    }
}

/** Where the part starts and ends, each set to where the song is when its button is tapped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatPartSheet() {
    val repeat = YtmServices.get(LocalContext.current).abRepeat
    val loop by repeat.state.collectAsState()
    val l = loop
    val end = l?.end
    val start = clock(l?.start ?: 0.0)
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.repeat_part))
        Text(
            when {
                l == null -> stringResource(R.string.repeat_part_note)
                end == null -> stringResource(R.string.repeat_part_from, start)
                else -> stringResource(R.string.repeat_part_from_to, start, clock(end))
            },
            color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.35.em, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
        )
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetButton(stringResource(R.string.repeat_part_start), filled = l == null, enabled = true) { repeat.startHere() }
            SheetButton(stringResource(R.string.repeat_part_end), filled = l != null && end == null, enabled = true) { repeat.endHere() }
            if (l != null) SheetButton(stringResource(R.string.repeat_part_stop), filled = false, enabled = true) { repeat.stop() }
        }
    }
}

/** Seconds as the seek bar shows them (3:07). */
private fun clock(secs: Double): String = formatTime((secs * 1000).toLong())
