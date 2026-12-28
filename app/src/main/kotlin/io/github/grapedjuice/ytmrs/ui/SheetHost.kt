package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.settings.NotesSheet

/** Every sheet the app shows, over everything else. */
@Composable
fun Sheets(ui: Ui, state: PlayerState, queue: QueueView) {
    BottomSheet(open = ui.sheet == Sheet.Queue, onDismiss = ui::closeAll, tall = true) { drag ->
        UpNext(ui, state, queue, drag)
    }
    // A song's menu opens over Up next when that is up, which stays open under it.
    BottomSheet(open = ui.sheet == Sheet.Menu || ui.over == Sheet.Menu, onDismiss = ui::closeSheet) { _ ->
        ui.menuTrack?.let { SongMenu(ui, it, ui.menuQueued, ui.menuPlayer) }
    }
    BottomSheet(open = ui.sheet == Sheet.Actions, onDismiss = ui::closeSheet) { _ ->
        ui.actions?.let { ActionsMenu(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Sleep, onDismiss = ui::closeSheet) { _ ->
        SleepOptions(ui)
    }
    BottomSheet(open = ui.sheet == Sheet.LyricsOptions, onDismiss = ui::closeSheet) { _ ->
        LyricsOptionsSheet(ui, state)
    }
    BottomSheet(open = ui.sheet == Sheet.AddTo || ui.over == Sheet.AddTo, onDismiss = ui::closeSheet) { _ ->
        AddToPlaylistSheet(ui, ui.addTracks)
    }
    BottomSheet(open = ui.sheet == Sheet.Name || ui.over == Sheet.Name, onDismiss = ui::closeSheet, asks = true) { _ ->
        ui.nameAsk?.let { NameSheet(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Choice || ui.over == Sheet.Choice, onDismiss = ui::closeSheet) { _ ->
        ui.choice?.let { ChoiceSheet(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Confirm || ui.over == Sheet.Confirm, onDismiss = ui::closeSheet, asks = true) { _ ->
        ui.confirm?.let { ConfirmSheet(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Jam, onDismiss = ui::closeSheet) { _ ->
        JamSheet(ui)
    }
    BottomSheet(open = ui.sheet == Sheet.SongInfo || ui.over == Sheet.SongInfo, onDismiss = ui::closeSheet) { _ ->
        ui.infoTrack?.let { SongInfoSheet(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Related || ui.over == Sheet.Related, onDismiss = ui::closeSheet, tall = true) { drag ->
        ui.infoTrack?.let { RelatedSheet(ui, it, state, drag) }
    }
    BottomSheet(open = ui.sheet == Sheet.EditPlaylist, onDismiss = ui::closeSheet) { _ ->
        ui.editAsk?.let { EditPlaylistSheet(ui, it) }
    }
    BottomSheet(open = ui.sheet == Sheet.Notes, onDismiss = ui::closeSheet) { _ ->
        ui.notes?.let { NotesSheet(ui, it) }
    }
    CustomSheets(ui)
}

/** Inside a sheet opened with [Ui.openSheet]: whether it is up right now, which it isn't once it is closing. */
internal val LocalSheetUp = staticCompositionLocalOf<() -> Boolean> { { true } }

/**
 * The sheets opened with [Ui.openSheet]. Each has a [BottomSheet] of its own, so when one opens
 * another, the first slides out as the second comes in, whatever their heights.
 */
@Composable
private fun CustomSheets(ui: Ui) {
    for (s in ui.customs) key(s) {
        // Closed when it is first drawn, so it comes in the way every sheet does.
        var ready by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { ready = true }
        val up = remember { { ui.isUp(s) } }
        BottomSheet(open = ready && ui.isUp(s), onDismiss = ui::closeSheet, tall = s.tall) { drag ->
            CompositionLocalProvider(LocalSheetUp provides up) { s.content(this, drag) }
        }
    }
}
