package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkFail
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.LinkNews
import io.github.grapedjuice.ytmrs.player.link.LinkNow
import kotlin.math.roundToInt

/** The computers this phone is paired with, in the "Play on" sheet. Without one there is nothing of them there. */
internal val computersGroup = PlayOnGroup(
    at = { ui ->
        val now by ui.player.link.now.collectAsState()
        now.chosen?.computer?.name
    },
    bringBack = { ui -> ui.player.bringBack() },
    rows = { ui -> Computers(ui) },
)

/**
 * A tap on a computer moves the music that plays on this phone there. With nothing playing here
 * it shows what the computer has, to control it from Now Playing.
 */
@Composable
private fun Computers(ui: Ui) {
    val player = ui.player
    val now by player.link.now.collectAsState()
    if (now.computers.isEmpty()) return
    val network = rememberLocalNetwork()
    // Those that could not be reached are tried again: someone wants one.
    LaunchedEffect(network.allowed) { player.link.look() }
    PlaceTitle(stringResource(R.string.link_computers))
    for (c in now.computers) key(c.computer.id) { ComputerPlace(ui, now, c) }
}

@Composable
private fun ComputerPlace(ui: Ui, now: LinkNow, c: ComputerState) {
    val player = ui.player
    val id = c.computer.id
    val on = now.picked == id
    fun orJam(moved: Boolean) {
        if (!moved) ui.toast(ui.string(R.string.link_no_jam))
    }
    PlaceRow(PlaceIcons.Computer, c.computer.name, computerLine(c), on, busy = now.moving == id || (c.trying && !c.on)) {
        when {
            now.moving != null -> {}
            on -> ui.closeSheet()
            c.on -> orJam(player.playOnComputer(id))
            // Trying again changes nothing: it has to be paired again, there.
            c.trouble == LinkFail.Unpaired -> ui.go(Route.Settings(SettingsPage.Computer))
            else -> player.link.look()
        }
    }
    if (!c.on) {
        if (!c.trying) computerTrouble(c)?.let { PlaceNote(it) }
        return
    }
    val s = c.remote.playing?.state ?: return
    if (on) ComputerVolume(c.computer.name, s.volume) { player.link.volume(it) }
    // In a jam the music is everyone's in it: it can't be moved.
    val theirs = s.track
    if (theirs == null || s.jam || now.moving != null) return
    if (!on) {
        MenuItem(PlaceIcons.Phone, stringResource(R.string.play_here)) { orJam(player.playHere(id)) }
    } else if (s.playing || s.loading) {
        MenuItem(Icons.Close, stringResource(R.string.link_leave)) { player.leaveComputer() }
    }
    // What plays here goes there with a tap on the computer. What is only paused here has this.
    val state by player.state.collectAsState()
    val own = remember(state) { player.ownTrack.takeIf { !player.ownPlaying } }
    if (own != null && own.id != theirs.id) {
        MenuItem(Icons.Play, stringResource(R.string.link_send, own.title)) { orJam(player.playThere(id)) }
    }
}

/** What a computer plays right now, or that it isn't there. */
@Composable
internal fun computerLine(c: ComputerState): String {
    if (!c.on) return stringResource(if (c.trying) R.string.link_connecting else R.string.link_off)
    val s = c.remote.playing?.state ?: return stringResource(R.string.link_connecting)
    val song = songLine(s.track ?: return stringResource(R.string.nothing_playing))
    return if (s.playing || s.loading) song else stringResource(R.string.link_paused, song)
}

/** Why a computer could not be connected to, or null before it was tried. */
@Composable
internal fun computerTrouble(c: ComputerState): String? = when (c.trouble) {
    null -> null
    LinkFail.Unpaired -> stringResource(R.string.link_unpaired, c.computer.name)
    else -> unreachable(c.computer.name, c.trouble, c.tried)
}

/** That [name] could not be reached. The addresses that were [tried], and a VPN, may tell why. */
@Composable
internal fun unreachable(name: String, why: LinkFail?, tried: List<LinkAddress>): String = listOfNotNull(
    stringResource(R.string.link_unreachable, name),
    if (why == LinkFail.Vpn) stringResource(R.string.link_vpn) else null,
    if (tried.isNotEmpty()) stringResource(R.string.link_tried, tried.joinToString()) else null,
).joinToString(" ")

/** A song in one line: its title, and who it is by. */
@Composable
private fun songLine(t: Track): String = if (t.artistLine.isEmpty()) t.title else stringResource(R.string.link_song, t.title, t.artistLine)

/** The computer's own volume, which the phone's volume keys change too while Now Playing is open. */
@Composable
private fun ComputerVolume(name: String, volume: Float, onChange: (Float) -> Unit) {
    val percent = (volume * 100).roundToInt()
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(PlaceIcons.Volume, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        LineSlider(
            percent.toFloat(), 0f, 100f, 1f, 0f, enabled = true,
            stringResource(R.string.link_volume_label, name), stringResource(R.string.percent, percent), ring = Ytm.menu, modifier = Modifier.weight(1f),
        ) { onChange(it / 100f) }
    }
}

/** What to say when something about a computer did not go as asked. */
internal fun linkNewsText(ui: Ui, news: LinkNews): String = when (news) {
    is LinkNews.NotThere -> ui.string(R.string.link_not_there, news.name)
    is LinkNews.NotHere -> ui.string(R.string.link_not_here, news.name)
    is LinkNews.NotPlayed -> ui.string(R.string.link_not_played, news.name)
    is LinkNews.InJam -> ui.string(R.string.link_in_jam, news.name)
    is LinkNews.Lost -> ui.string(R.string.link_lost, news.name)
    is LinkNews.NotForgotten -> ui.string(R.string.link_not_forgotten, news.name)
    is LinkNews.Sources -> ui.plural(R.plurals.link_sources_added, news.count, news.count, news.name)
    is LinkNews.Synced -> ui.string(R.string.link_synced, news.name)
}
