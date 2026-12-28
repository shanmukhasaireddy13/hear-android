package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track

internal object HideIcons {
    val EyeOff = icon("eye_off", "M10.7 5.1A10.7 10.7 0 0 1 21.9 11.7a1 1 0 0 1 0 .7 10.8 10.8 0 0 1-1.4 2.5", "M14.1 14.2a3 3 0 0 1-4.2-4.3", "M17.5 17.5A10.8 10.8 0 0 1 2.1 12.3a1 1 0 0 1 0-.7 10.8 10.8 0 0 1 4.4-5.1", "M2 2l20 20")
    val Eye = icon("eye", "M2.1 12.3a1 1 0 0 1 0-.7 10.8 10.8 0 0 1 19.8 0 1 1 0 0 1 0 .7 10.8 10.8 0 0 1-19.8 0z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
}

/** Hides the song from what plays by itself, or shows it again; with Undo. */
fun Ui.hideSong(track: Track, hide: Boolean) {
    val before = player.hidden.state.value
    player.hidden.setSong(track, hide)
    toast(string(if (hide) R.string.toast_hidden else R.string.toast_unhidden, track.title), { player.hidden.replace(before) })
}

/** Hides the artist who goes by [ids] everywhere, or shows them again; with Undo. */
fun Ui.hideArtist(ids: List<String>, name: String, hide: Boolean) {
    val before = player.hidden.state.value
    player.hidden.setArtist(ids, name, hide)
    toast(string(if (hide) R.string.toast_hidden else R.string.toast_unhidden, name), { player.hidden.replace(before) })
}

/** Hide song in a song's menu; on a hidden one, Unhide song. */
internal val hideSongItem = SongMenuItem(92, MenuPart.Away) { ui, track, _ -> HideSongRow(ui, track) }

/** Hide artist: the song's artist, or a pick of them when it has several. */
internal val hideArtistItem = SongMenuItem(94, MenuPart.Away, show = { _, track, _ -> hideable(track).isNotEmpty() }) { ui, track, _ -> HideArtistRow(ui, track) }

/** The artists of [t] with a channel, which is what they are hidden by. */
private fun hideable(t: Track): List<Link> = t.artists.filter { it.id?.startsWith("UC") == true }.distinctBy { it.id }

@Composable
private fun HideSongRow(ui: Ui, track: Track) {
    val hidden by ui.player.hidden.state.collectAsState()
    val on = hidden.song(track.id)
    MenuItem(if (on) HideIcons.Eye else HideIcons.EyeOff, stringResource(if (on) R.string.unhide_song else R.string.hide_song)) {
        ui.closeSheet()
        ui.hideSong(track, !on)
    }
}

@Composable
private fun HideArtistRow(ui: Ui, track: Track) {
    val hidden by ui.player.hidden.state.collectAsState()
    val artists = hideable(track)
    val one = artists.singleOrNull()
    val on = one != null && hidden.artist(one.id)
    MenuItem(if (on) HideIcons.Eye else HideIcons.EyeOff, stringResource(if (on) R.string.unhide_artist else R.string.hide_artist)) {
        ui.closeSheet()
        if (one != null) {
            ui.hideArtist(listOf(one.id!!), one.name, !on)
        } else {
            ui.openChoice(
                ChoiceMenu(ui.string(R.string.hide_artist), artists.map { Choice(it.name, null, hidden.artist(it.id)) }) { i ->
                    val a = artists[i]
                    ui.hideArtist(listOf(a.id!!), a.name, !hidden.artist(a.id))
                },
            )
        }
    }
}

/** Hide artist (or Unhide) for an artist's page menu, by every id they go by; null for an uploaded artist, who has no channel. */
internal fun hideArtistAction(ui: Ui, p: ArtistPage): Action? {
    val ids = ContentFilter.idsOf(p).filter { it.startsWith("UC") }.ifEmpty { return null }
    val hidden = ui.player.hidden.state.value
    val on = ids.any(hidden::artist)
    return Action(if (on) HideIcons.Eye else HideIcons.EyeOff, ui.string(if (on) R.string.unhide_artist else R.string.hide_artist), part = MenuPart.Away) { ui.hideArtist(ids, p.name, !on) }
}
