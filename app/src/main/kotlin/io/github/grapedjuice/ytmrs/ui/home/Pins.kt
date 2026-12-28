package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.ui.Action
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.MenuItem
import io.github.grapedjuice.ytmrs.ui.SongMenuItem
import io.github.grapedjuice.ytmrs.ui.Ui

/** Pins [card] to the speed dial, or takes it off; with Undo. */
internal fun Ui.togglePin(card: Card) {
    val home = library.home
    val before = home.setup.value.pins
    val next = DialPins.toggle(before, card)
    if (next == null) {
        toast(string(R.string.toast_dial_full))
        return
    }
    home.setPins(next)
    toast(string(if (next.size > before.size) R.string.toast_pinned else R.string.toast_unpinned, card.title), { home.setPins(before) })
}

/** Pin to speed dial for a menu, or Unpin. */
internal fun Ui.pinAction(card: Card): Action {
    val on = DialPins.has(library.home.setup.value.pins, card.target)
    return Action(Icons.Pin, string(if (on) R.string.unpin_dial else R.string.pin_dial)) { togglePin(card) }
}

/** The same in a song's menu. */
internal val pinSongItem = SongMenuItem(105) { ui, track, _ ->
    val setup by ui.library.home.setup.collectAsState()
    // Without its place in the list it was picked from.
    val card = track.copy(setVideoId = null).asCard()
    val on = DialPins.has(setup.pins, Target.Song(track))
    MenuItem(Icons.Pin, stringResource(if (on) R.string.unpin_dial else R.string.pin_dial)) {
        ui.closeSheet()
        ui.togglePin(card)
    }
}
